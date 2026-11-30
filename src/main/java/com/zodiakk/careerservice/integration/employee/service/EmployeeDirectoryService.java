package com.zodiakk.careerservice.integration.employee.service;

import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;

import com.zodiakk.careerservice.common.exception.IntegrationUnavailableException;
import com.zodiakk.careerservice.common.exception.domain.ReferenceDataException;
import com.zodiakk.careerservice.integration.employee.client.EmployeeInternalClient;
import com.zodiakk.careerservice.integration.employee.dto.EmployeeAccessScopeDto;
import com.zodiakk.careerservice.integration.employee.dto.EmployeeLookupItemDto;
import com.zodiakk.careerservice.integration.employee.dto.EmployeeLookupRequestDto;
import com.zodiakk.careerservice.integration.employee.dto.EmployeeLookupResponseDto;
import com.zodiakk.careerservice.integration.employee.dto.ReferenceLookupItemDto;
import com.zodiakk.careerservice.integration.employee.dto.ReferenceLookupRequestDto;
import com.zodiakk.careerservice.integration.employee.dto.ReferenceLookupResponseDto;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmployeeDirectoryService {

    private static final String EMPLOYEE_LOOKUP_FAILED = "Сервис сотрудников недоступен. Попробуйте позднее";
    private static final String ACCESS_SCOPE_FAILED = "Не удалось получить область доступа к сотруднику";

    private final EmployeeInternalClient client;

    public EmployeeLookupItemDto requireEmployee(UUID employeeId) {
        EmployeeLookupItemDto employee = findEmployees(List.of(employeeId)).get(employeeId);

        if (employee == null) {
            throw ReferenceDataException.employeeNotFound(employeeId);
        }

        return employee;
    }

    public Map<UUID, EmployeeLookupItemDto> findEmployees(Collection<UUID> employeeIds) {
        if (employeeIds == null || employeeIds.isEmpty()) {
            return Map.of();
        }

        return call(
                () -> toEmployeeMap(client.lookupEmployees(
                        new EmployeeLookupRequestDto(List.copyOf(new LinkedHashSet<>(employeeIds)))
                )),
                EMPLOYEE_LOOKUP_FAILED,
                null
        );
    }

    public ReferenceLookupItemDto requirePosition(UUID positionId) {
        return requireReference(
                findPositions(List.of(positionId)),
                positionId,
                () -> ReferenceDataException.positionNotFound(positionId)
        );
    }

    public ReferenceLookupItemDto requireGrade(UUID gradeId) {
        return requireReference(
                findGrades(List.of(gradeId)),
                gradeId,
                () -> ReferenceDataException.gradeNotFound(gradeId)
        );
    }

    public ReferenceLookupItemDto requireSkill(UUID skillId) {
        return requireReference(
                findSkills(List.of(skillId)),
                skillId,
                () -> ReferenceDataException.skillNotFound(skillId)
        );
    }

    public Map<UUID, ReferenceLookupItemDto> findPositions(Collection<UUID> ids) {
        return lookupReferences(ids, client::lookupPositions);
    }

    public Map<UUID, ReferenceLookupItemDto> findGrades(Collection<UUID> ids) {
        return lookupReferences(ids, client::lookupGrades);
    }

    public Map<UUID, ReferenceLookupItemDto> findSkills(Collection<UUID> ids) {
        return lookupReferences(ids, client::lookupSkills);
    }

    public EmployeeLookupItemDto findByUserId(UUID userId) {
        return call(
                () -> client.getByUserId(userId),
                EMPLOYEE_LOOKUP_FAILED,
                () -> ReferenceDataException.employeeNotFound(userId)
        );
    }

    public EmployeeAccessScopeDto getAccessScope(UUID employeeId, UUID actorEmployeeId) {
        return call(
                () -> client.getAccessScope(employeeId, actorEmployeeId),
                ACCESS_SCOPE_FAILED,
                () -> ReferenceDataException.employeeNotFound(employeeId)
        );
    }

    private ReferenceLookupItemDto requireReference(
            Map<UUID, ReferenceLookupItemDto> resolved,
            UUID id,
            Supplier<RuntimeException> missing
    ) {
        ReferenceLookupItemDto item = resolved.get(id);

        if (item == null) {
            throw missing.get();
        }

        return item;
    }

    private Map<UUID, ReferenceLookupItemDto> lookupReferences(
            Collection<UUID> ids,
            Function<ReferenceLookupRequestDto, ReferenceLookupResponseDto> lookup
    ) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }

        return call(() -> indexReferences(lookup.apply(
                new ReferenceLookupRequestDto(List.copyOf(new LinkedHashSet<>(ids)))
        )), EMPLOYEE_LOOKUP_FAILED, null);
    }

    private Map<UUID, ReferenceLookupItemDto> indexReferences(ReferenceLookupResponseDto response) {
        Map<UUID, ReferenceLookupItemDto> resolved = new HashMap<>();

        if (response != null && response.items() != null) {
            for (ReferenceLookupItemDto item : response.items()) {
                resolved.put(item.id(), item);
            }
        }

        return resolved;
    }

    private <T> T call(Supplier<T> action, String message, Supplier<RuntimeException> notFound) {
        try {
            return action.get();
        } catch (RuntimeException ex) {
            throw translate(ex, message, notFound);
        }
    }

    private RuntimeException translate(
            RuntimeException error,
            String message,
            Supplier<RuntimeException> notFound
    ) {
        if (notFound != null && findCause(error, FeignException.NotFound.class) != null) {
            return notFound.get();
        }

        if (findCause(error, FeignException.class) != null || isUnavailable(error)) {
            return unavailable(message, error);
        }

        return error;
    }

    private boolean isUnavailable(Throwable error) {
        return findCause(error, TimeoutException.class) != null
                || findCause(error, CallNotPermittedException.class) != null;
    }

    private <T extends Throwable> T findCause(Throwable error, Class<T> type) {
        Throwable current = error;
        int depth = 0;

        while (current != null && depth < 8) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }

            current = current.getCause();
            depth++;
        }

        return null;
    }

    private Map<UUID, EmployeeLookupItemDto> toEmployeeMap(EmployeeLookupResponseDto response) {
        Map<UUID, EmployeeLookupItemDto> employees = new HashMap<>();

        if (response == null || response.employees() == null) {
            return employees;
        }

        for (EmployeeLookupItemDto employee : response.employees()) {
            employees.put(employee.id(), employee);
        }

        return employees;
    }

    private IntegrationUnavailableException unavailable(String message, Throwable cause) {
        log.warn("Employee service call failed: {}", cause.getMessage());
        return new IntegrationUnavailableException(message, cause);
    }
}
