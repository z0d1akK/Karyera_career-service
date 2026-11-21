package com.zodiakk.careerservice.security.access;

import com.zodiakk.careerservice.common.constants.SecurityConstants;
import com.zodiakk.careerservice.integration.employee.dto.EmployeeAccessScopeDto;
import com.zodiakk.careerservice.integration.employee.service.EmployeeDirectoryService;
import com.zodiakk.careerservice.security.util.SecurityUtils;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component("careerAccess")
@RequiredArgsConstructor
public class CareerAccessService {

    private final EmployeeDirectoryService employeeDirectory;

    public UUID currentUserId() {
        return SecurityUtils.getCurrentUserId();
    }

    public UUID currentEmployeeId() {
        return employeeDirectory.findByUserId(currentUserId()).id();
    }

    public boolean isHr() {
        return SecurityUtils.hasRole(SecurityConstants.HR_AUTHORITY);
    }

    public boolean isAdmin() {
        return SecurityUtils.hasRole(SecurityConstants.ADMIN_AUTHORITY);
    }

    public boolean isHrOrAdmin() {
        return isHr() || isAdmin();
    }

    public boolean isManagerOrAbove() {
        return SecurityUtils.hasAnyRole(
                SecurityConstants.MANAGER_AUTHORITY,
                SecurityConstants.HR_AUTHORITY,
                SecurityConstants.ADMIN_AUTHORITY
        );
    }

    public void requireHrOnly() {
        if (!isHr()) {
            throw new AccessDeniedException("Недостаточно прав для управления карьерными справочниками");
        }
    }

    public void requireHrOrAdmin() {
        if (!isHrOrAdmin()) {
            throw new AccessDeniedException("Недостаточно прав для кадрового резерва");
        }
    }

    public void requireManagerOrAbove() {
        if (!isManagerOrAbove()) {
            throw new AccessDeniedException("Недостаточно прав для просмотра данных сотрудника");
        }
    }

    public void requireSelfOrManager(UUID employeeId) {
        if (isHrOrAdmin()) {
            return;
        }

        UUID actorEmployeeId = currentEmployeeId();

        if (actorEmployeeId.equals(employeeId)) {
            return;
        }

        EmployeeAccessScopeDto scope = employeeDirectory.getAccessScope(employeeId, actorEmployeeId);

        if (!scope.managerOfEmployee()) {
            throw new AccessDeniedException("Нет доступа к данным выбранного сотрудника");
        }
    }

    public void requireSelfOrAdmin(UUID employeeId) {
        if (isHr()) {
            return;
        }

        if (!currentEmployeeId().equals(employeeId)) {
            throw new AccessDeniedException("Действие доступно только самому сотруднику");
        }
    }

    public boolean isManagerOrHr(UUID employeeId) {
        if (isHrOrAdmin()) {
            return true;
        }

        return isManagerOf(employeeId);
    }

    public void requireManagerOrHr(UUID employeeId) {
        if (isHrOrAdmin()) {
            return;
        }

        UUID actorEmployeeId = currentEmployeeId();

        EmployeeAccessScopeDto scope = employeeDirectory.getAccessScope(employeeId, actorEmployeeId);

        if (!scope.managerOfEmployee()) {
            throw new AccessDeniedException("Действие доступно руководителю сотрудника или HR");
        }
    }

    public boolean isManagerOf(UUID employeeId) {
        UUID actorEmployeeId = currentEmployeeId();

        if (actorEmployeeId.equals(employeeId)) {
            return false;
        }

        return employeeDirectory.getAccessScope(employeeId, actorEmployeeId).managerOfEmployee();
    }
}
