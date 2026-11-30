package com.zodiakk.careerservice.career.service;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import com.zodiakk.careerservice.career.dto.request.action.PositionRequirementUpsertRequestDto;
import com.zodiakk.careerservice.career.dto.request.action.RequiredSkillItemDto;
import com.zodiakk.careerservice.career.dto.request.filter.PositionRequirementFilterDto;
import com.zodiakk.careerservice.career.dto.response.PositionRequirementResponseDto;
import com.zodiakk.careerservice.career.entity.PositionRequirement;
import com.zodiakk.careerservice.career.entity.RequiredSkill;
import com.zodiakk.careerservice.career.mapper.PositionRequirementMapper;
import com.zodiakk.careerservice.career.mapper.RequiredSkillMapper;
import com.zodiakk.careerservice.career.repository.PositionRequirementRepository;
import com.zodiakk.careerservice.career.repository.RequiredSkillRepository;
import com.zodiakk.careerservice.career.repository.specification.positionRequirement.PositionRequirementPageableFactory;
import com.zodiakk.careerservice.career.repository.specification.positionRequirement.PositionRequirementSpecification;
import com.zodiakk.careerservice.common.cache.CacheNames;
import com.zodiakk.careerservice.common.constants.KafkaEventConstants;
import com.zodiakk.careerservice.common.dto.PageRequestDto;
import com.zodiakk.careerservice.common.enums.RequirementStatus;
import com.zodiakk.careerservice.common.exception.domain.DuplicateResourceException;
import com.zodiakk.careerservice.common.exception.domain.ImmutableResourceException;
import com.zodiakk.careerservice.common.exception.domain.InvalidStateTransitionException;
import com.zodiakk.careerservice.common.exception.domain.PositionRequirementNotFoundException;
import com.zodiakk.careerservice.integration.employee.dto.ReferenceLookupItemDto;
import com.zodiakk.careerservice.integration.employee.service.EmployeeDirectoryService;
import com.zodiakk.careerservice.outbox.service.OutboxEventService;
import com.zodiakk.careerservice.security.access.CareerAccessService;
import com.zodiakk.careerservice.security.util.SecurityUtils;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PositionRequirementService {

    private final PositionRequirementRepository requirementRepository;

    private final RequiredSkillRepository requiredSkillRepository;

    private final PositionRequirementMapper requirementMapper;

    private final RequiredSkillMapper requiredSkillMapper;

    private final EmployeeDirectoryService employeeDirectory;

    private PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    private final OutboxEventService outboxEventService;

    private final CareerAccessService accessService;

    public Page<PositionRequirementResponseDto> list(
            PositionRequirementFilterDto filter,
            PageRequestDto pageRequest
    ) {
        if (!accessService.isHr()) {
            if (filter == null) {
                filter = new PositionRequirementFilterDto();
            }
            filter.setStatus(RequirementStatus.PUBLISHED);
        }
        Page<PositionRequirement> page = requirementRepository.findAll(
                PositionRequirementSpecification.filter(filter),
                PositionRequirementPageableFactory.create(pageRequest)
        );

        List<UUID> ids = page.getContent().stream().map(PositionRequirement::getId).toList();
        Map<UUID, List<RequiredSkill>> skillsByRequirement = ids.isEmpty()
                ? Map.of()
                : requiredSkillRepository.findAllByRequirementIdIn(ids).stream()
                        .collect(Collectors.groupingBy(RequiredSkill::getRequirementId));

        return page.map(requirement -> {
            PositionRequirementResponseDto response = requirementMapper.toResponseDto(requirement);
            response.setSkills(
                    skillsByRequirement.getOrDefault(requirement.getId(), List.of()).stream()
                            .map(requiredSkillMapper::toResponseDto)
                            .toList()
            );
            return response;
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @CacheEvict(cacheNames = CacheNames.REQUIREMENTS, allEntries = true)
    public PositionRequirementResponseDto create(PositionRequirementUpsertRequestDto dto) {
        accessService.requireHrOnly();

        employeeDirectory.requirePosition(dto.getPositionId());
        employeeDirectory.requireGrade(dto.getGradeId());
        if (dto.getSkills() != null) {
            Set<UUID> unique = new HashSet<>();
            for (RequiredSkillItemDto skill : dto.getSkills()) {
                if (unique.add(skill.getSkillId())) {
                    employeeDirectory.requireSkill(skill.getSkillId());
                }
            }
        }

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            int revision = requirementRepository
                    .findTopByPositionIdAndGradeIdOrderByRevisionDesc(dto.getPositionId(), dto.getGradeId())
                    .map(existing -> existing.getRevision() + 1)
                    .orElse(1);

            PositionRequirement requirement = PositionRequirement.builder()
                    .positionId(dto.getPositionId())
                    .gradeId(dto.getGradeId())
                    .revision(revision)
                    .status(RequirementStatus.DRAFT)
                    .description(dto.getDescription())
                    .minExperienceMonths(dto.getMinExperienceMonths())
                    .build();

            PositionRequirement saved = requirementRepository.save(requirement);
            replaceSkills(saved.getId(), dto.getSkills());

            return toResponse(saved);
        });
    }

    @Cacheable(cacheNames = CacheNames.REQUIREMENTS, key = "#requirementId + ':' + @careerAccess.isHr()")
    public PositionRequirementResponseDto get(UUID requirementId) {
        PositionRequirement requirement = findRequirement(requirementId);
        if (!accessService.isHr() && requirement.getStatus() != RequirementStatus.PUBLISHED) {
            throw PositionRequirementNotFoundException.requirement(requirementId);
        }
        return toResponse(requirement);
    }

    @Cacheable(cacheNames = CacheNames.REQUIREMENTS, key = "'internal:' + #requirementId")
    public PositionRequirementResponseDto getForInternal(UUID requirementId) {
        return toResponse(findRequirement(requirementId));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @CacheEvict(cacheNames = CacheNames.REQUIREMENTS, allEntries = true)
    public PositionRequirementResponseDto update(UUID requirementId, PositionRequirementUpsertRequestDto dto) {
        accessService.requireHrOnly();

        PositionRequirement requirement = findRequirement(requirementId);

        if (requirement.getStatus() != RequirementStatus.DRAFT) {
            throw ImmutableResourceException.publishedRequirement();
        }

        requireExpectedVersion(dto == null ? null : dto.getExpectedVersion(), requirement.getVersion());

        if (!requirement.getPositionId().equals(dto.getPositionId())
                || !requirement.getGradeId().equals(dto.getGradeId())) {
            throw new InvalidStateTransitionException(
                    "Позиция и грейд версии требований не могут быть изменены"
            );
        }

        employeeDirectory.requirePosition(dto.getPositionId());
        employeeDirectory.requireGrade(dto.getGradeId());
        if (dto.getSkills() != null) {
            Set<UUID> unique = new HashSet<>();
            for (RequiredSkillItemDto skill : dto.getSkills()) {
                if (unique.add(skill.getSkillId())) {
                    employeeDirectory.requireSkill(skill.getSkillId());
                }
            }
        }

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            requirement.setDescription(dto.getDescription());
            requirement.setMinExperienceMonths(dto.getMinExperienceMonths());

            PositionRequirement saved = requirementRepository.saveAndFlush(requirement);
            replaceSkills(saved.getId(), dto.getSkills());

            return toResponse(saved);
        });
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.REQUIREMENTS, allEntries = true)
    public PositionRequirementResponseDto publish(UUID requirementId, Long expectedVersion) {
        accessService.requireHrOnly();

        PositionRequirement requirement = findRequirementForUpdate(requirementId);
        requireExpectedVersion(expectedVersion, requirement.getVersion());

        if (requirement.getStatus() != RequirementStatus.DRAFT) {
            throw new InvalidStateTransitionException(
                    "Требования к должности",
                    requirement.getStatus().name(),
                    RequirementStatus.PUBLISHED.name()
            );
        }

        List<RequiredSkill> skills = requiredSkillRepository.findAllByRequirementId(requirementId);

        if (skills.isEmpty()) {
            throw new InvalidStateTransitionException(
                    "Требования к должности без навыков не могут быть опубликованы"
            );
        }

        requirementRepository.findFirstByPositionIdAndGradeIdAndStatusOrderByRevisionDesc(
                        requirement.getPositionId(),
                        requirement.getGradeId(),
                        RequirementStatus.PUBLISHED
                )
                .ifPresent(previous -> {
                    previous.setStatus(RequirementStatus.SUPERSEDED);
                    requirementRepository.saveAndFlush(previous);
                });

        requirement.setStatus(RequirementStatus.PUBLISHED);
        requirement.setPublishedAt(OffsetDateTime.now());
        requirement.setPublishedBy(SecurityUtils.getCurrentUserId());

        requirementRepository.saveAndFlush(requirement);

        outboxEventService.saveEvent(
                requirement.getId(),
                KafkaEventConstants.AGGREGATE_TYPE_POSITION_REQUIREMENT,
                KafkaEventConstants.POSITION_REQUIREMENT_PUBLISHED,
                KafkaEventConstants.EVENT_VERSION_V1,
                Map.of(
                        "requirementId", requirement.getId(),
                        "positionId", requirement.getPositionId(),
                        "gradeId", requirement.getGradeId(),
                        "revision", requirement.getRevision()
                )
        );

        return toResponse(requirement);
    }

    @Cacheable(cacheNames = CacheNames.REQUIREMENTS, key = "'current:' + #positionId + ':' + #gradeId")
    public PositionRequirementResponseDto current(UUID positionId, UUID gradeId) {
        return requirementRepository
                .findFirstByPositionIdAndGradeIdAndStatusOrderByRevisionDesc(
                        positionId,
                        gradeId,
                        RequirementStatus.PUBLISHED
                )
                .map(this::toResponse)
                .orElseThrow(() -> PositionRequirementNotFoundException.of(missingCurrentRequirement(positionId, gradeId)));
    }

    private String missingCurrentRequirement(UUID positionId, UUID gradeId) {
        String positionName = catalogName(() -> employeeDirectory.findPositions(List.of(positionId)).get(positionId));
        String gradeName = catalogName(() -> employeeDirectory.findGrades(List.of(gradeId)).get(gradeId));
        if (positionName == null || gradeName == null) {
            return "Опубликованные требования для выбранной должности и грейда не найдены";
        }
        return "Опубликованные требования для должности «" + positionName + "» и грейда «" + gradeName + "» не найдены";
    }

    private String catalogName(Supplier<ReferenceLookupItemDto> lookup) {
        try {
            ReferenceLookupItemDto item = lookup.get();
            if (item != null && item.name() != null && !item.name().isBlank()) {
                return item.name();
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    public List<PositionRequirementResponseDto> history(UUID positionId, UUID gradeId) {
        return requirementRepository
                .findAllByPositionIdAndGradeIdOrderByRevisionDesc(positionId, gradeId)
                .stream()
                .filter(requirement -> accessService.isHr() || requirement.getStatus() == RequirementStatus.PUBLISHED)
                .map(this::toResponse)
                .toList();
    }

    public PositionRequirementResponseDto toResponse(PositionRequirement requirement) {
        PositionRequirementResponseDto response = requirementMapper.toResponseDto(requirement);

        response.setSkills(
                requiredSkillRepository.findAllByRequirementId(requirement.getId())
                        .stream()
                        .map(requiredSkillMapper::toResponseDto)
                        .toList()
        );

        return response;
    }

    private void replaceSkills(UUID requirementId, List<RequiredSkillItemDto> skills) {
        requiredSkillRepository.deleteAllByRequirementId(requirementId);

        if (skills == null || skills.isEmpty()) {
            return;
        }

        Set<UUID> uniqueSkills = new HashSet<>();

        for (RequiredSkillItemDto skill : skills) {
            if (!uniqueSkills.add(skill.getSkillId())) {
                throw DuplicateResourceException.requiredSkill();
            }

            RequiredSkill entity = RequiredSkill.builder()
                    .requirementId(requirementId)
                    .skillId(skill.getSkillId())
                    .requiredLevel(skill.getRequiredLevel())
                    .weight(skill.getWeight())
                    .mandatory(skill.getMandatory())
                    .description(skill.getDescription())
                    .build();

            requiredSkillRepository.save(entity);
        }
    }

    private void requireExpectedVersion(Long expectedVersion, Long actualVersion) {
        if (expectedVersion == null) {
            throw new IllegalArgumentException("expectedVersion is required");
        }
        if (!expectedVersion.equals(actualVersion)) {
            throw new OptimisticLockingFailureException("Ожидаемая версия не совпадает с текущей");
        }
    }

    private PositionRequirement findRequirement(UUID requirementId) {
        return requirementRepository.findById(requirementId)
                .or(() -> requirementRepository.findByIdForUpdate(requirementId))
                .orElseThrow(() -> PositionRequirementNotFoundException.requirement(requirementId));
    }

    private PositionRequirement findRequirementForUpdate(UUID requirementId) {
        return requirementRepository.findByIdForUpdate(requirementId)
                .orElseThrow(() -> PositionRequirementNotFoundException.requirement(requirementId));
    }
}
