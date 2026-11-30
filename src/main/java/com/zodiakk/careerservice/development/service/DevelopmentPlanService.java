package com.zodiakk.careerservice.development.service;

import java.time.LocalDate;
import java.util.ArrayList;
import org.springframework.transaction.PlatformTransactionManager;

import com.zodiakk.careerservice.career.repository.EmployeeCareerGoalRepository;
import com.zodiakk.careerservice.common.constants.KafkaEventConstants;
import com.zodiakk.careerservice.common.dto.PageRequestDto;
import com.zodiakk.careerservice.common.enums.DevelopmentActivityStatus;
import com.zodiakk.careerservice.common.enums.DevelopmentActivityType;
import com.zodiakk.careerservice.common.enums.DevelopmentPlanStatus;
import com.zodiakk.careerservice.common.enums.EvidenceVerificationStatus;
import com.zodiakk.careerservice.common.enums.PlanReviewDecision;
import com.zodiakk.careerservice.common.exception.domain.DevelopmentPlanNotFoundException;
import com.zodiakk.careerservice.common.exception.domain.EmptyDevelopmentPlanException;
import com.zodiakk.careerservice.common.exception.domain.InvalidStateTransitionException;
import com.zodiakk.careerservice.development.dto.request.action.ActivityEvidenceCreateRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentActivityCreateRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentActivitySubmitRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentActivityVerificationRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentPlanActivityItemDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentPlanCompletionRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentPlanCreateRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentPlanReviewRequestDto;
import com.zodiakk.careerservice.development.dto.request.action.DevelopmentPlanSubmitRequestDto;
import com.zodiakk.careerservice.development.dto.request.filter.DevelopmentPlanFilterDto;
import com.zodiakk.careerservice.development.dto.request.update.DevelopmentActivityUpdateRequestDto;
import com.zodiakk.careerservice.development.dto.request.update.DevelopmentPlanUpdateRequestDto;
import com.zodiakk.careerservice.development.dto.response.ActivityEvidenceResponseDto;
import com.zodiakk.careerservice.development.dto.response.DevelopmentActivityResponseDto;
import com.zodiakk.careerservice.development.dto.response.DevelopmentPlanResponseDto;
import com.zodiakk.careerservice.development.dto.response.DevelopmentProgressResponseDto;
import com.zodiakk.careerservice.development.dto.response.PlanReviewResponseDto;
import com.zodiakk.careerservice.development.entity.ActivityEvidence;
import com.zodiakk.careerservice.development.entity.DevelopmentActivity;
import com.zodiakk.careerservice.development.entity.DevelopmentPlan;
import com.zodiakk.careerservice.development.entity.PlanReview;
import com.zodiakk.careerservice.development.mapper.ActivityEvidenceMapper;
import com.zodiakk.careerservice.development.mapper.DevelopmentActivityMapper;
import com.zodiakk.careerservice.development.mapper.DevelopmentPlanMapper;
import com.zodiakk.careerservice.development.mapper.PlanReviewMapper;
import com.zodiakk.careerservice.development.repository.ActivityEvidenceRepository;
import com.zodiakk.careerservice.development.repository.DevelopmentActivityRepository;
import com.zodiakk.careerservice.development.repository.DevelopmentPlanRepository;
import com.zodiakk.careerservice.development.repository.PlanReviewRepository;
import com.zodiakk.careerservice.development.repository.specification.developmentPlan.DevelopmentPlanPageableFactory;
import com.zodiakk.careerservice.development.repository.specification.developmentPlan.DevelopmentPlanSpecification;
import com.zodiakk.careerservice.integration.employee.dto.EmployeeLookupItemDto;
import com.zodiakk.careerservice.integration.employee.service.EmployeeDirectoryService;
import com.zodiakk.careerservice.integration.project.dto.MemberEligibilityDto;
import com.zodiakk.careerservice.integration.project.dto.TaskCompletionEvidenceDto;
import com.zodiakk.careerservice.integration.project.service.ProjectDirectoryService;
import com.zodiakk.careerservice.outbox.service.OutboxEventService;
import com.zodiakk.careerservice.security.access.CareerAccessService;
import com.zodiakk.careerservice.integration.analytics.client.AnalyticsAssessmentClient;
import com.zodiakk.careerservice.integration.analytics.dto.InternalAssessmentDto;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DevelopmentPlanService {

    private static final String TASK_EVIDENCE_TYPE = "PROJECT_TASK";
    private static final String TASK_EVIDENCE_ALIAS = "TASK";
    private static final String PROJECT_EVIDENCE_TYPE = "PROJECT";

    private final DevelopmentPlanRepository planRepository;

    private final DevelopmentActivityRepository activityRepository;

    private final ActivityEvidenceRepository evidenceRepository;

    private final PlanReviewRepository reviewRepository;

    private final EmployeeCareerGoalRepository careerGoalRepository;

    private final DevelopmentPlanMapper planMapper;

    private final DevelopmentActivityMapper activityMapper;

    private final ActivityEvidenceMapper evidenceMapper;

    private final PlanReviewMapper reviewMapper;

    private final EmployeeDirectoryService employeeDirectory;

    private final ProjectDirectoryService projectDirectory;

    private final OutboxEventService outboxEventService;

    private final CareerAccessService accessService;

    private final AnalyticsAssessmentClient analyticsAssessmentClient;

    private final ObjectMapper objectMapper;

    private DevelopmentPlanService self = this;

    private PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    @Autowired
    @Lazy
    void setSelf(DevelopmentPlanService self) {
        this.self = self;
    }

    public Page<DevelopmentPlanResponseDto> listByEmployee(
            UUID employeeId,
            DevelopmentPlanFilterDto filter,
            PageRequestDto pageRequest
    ) {
        accessService.requireSelfOrManager(employeeId);

        DevelopmentPlanFilterDto effectiveFilter =
                filter == null ? new DevelopmentPlanFilterDto() : filter;
        effectiveFilter.setEmployeeId(employeeId);

        Page<DevelopmentPlan> page = planRepository.findAll(
                DevelopmentPlanSpecification.filter(effectiveFilter),
                DevelopmentPlanPageableFactory.create(pageRequest)
        );

        Map<UUID, List<DevelopmentActivity>> activitiesByPlan = loadActivitiesByPlan(page.getContent());
        Map<UUID, List<ActivityEvidence>> evidenceByActivity = loadEvidenceByActivity(
                activitiesByPlan.values().stream().flatMap(List::stream).toList()
        );

        return page.map(plan -> toResponse(
                plan,
                activitiesByPlan.getOrDefault(plan.getId(), List.of()),
                evidenceByActivity
        ));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto create(DevelopmentPlanCreateRequestDto dto) {
        accessService.requireManagerOrHr(dto.getEmployeeId());

        EmployeeLookupItemDto employee = employeeDirectory.requireEmployee(dto.getEmployeeId());

        if (!employee.active()) {
            throw new InvalidStateTransitionException("Неактивному сотруднику нельзя создать план развития");
        }

        if (dto.getCareerGoalId() != null) {
            validateCareerGoal(dto.getCareerGoalId(), dto.getEmployeeId());
        }

        validateDates(dto.getStartDate(), dto.getTargetDate());

        if (dto.getActivities() != null) {
            for (DevelopmentPlanActivityItemDto item : dto.getActivities()) {
                if (item.getSkillId() != null) {
                    employeeDirectory.requireSkill(item.getSkillId());
                }
            }
        }

        UUID assignedBy = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentPlan plan = DevelopmentPlan.builder()
                    .employeeId(dto.getEmployeeId())
                    .careerGoalId(dto.getCareerGoalId())
                    .title(dto.getTitle())
                    .description(dto.getDescription())
                    .status(DevelopmentPlanStatus.DRAFT)
                    .startDate(dto.getStartDate())
                    .targetDate(dto.getTargetDate())
                    .build();

            DevelopmentPlan saved = planRepository.save(plan);

            if (dto.getActivities() != null) {
                for (DevelopmentPlanActivityItemDto item : dto.getActivities()) {
                    createActivity(
                            saved,
                            item.getTitle(),
                            item.getDescription(),
                            item.getActivityType(),
                            item.getSkillId(),
                            item.getDueDate(),
                            assignedBy
                    );
                }
            }

            return toResponse(saved);
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto fromAssessment(UUID assessmentId) {
        InternalAssessmentDto assessment = analyticsAssessmentClient.get(assessmentId);
        if (assessment == null || assessment.employeeId() == null) {
            throw new InvalidStateTransitionException("Оценка не найдена");
        }
        accessService.requireManagerOrHr(assessment.employeeId());

        InternalAssessmentDto.Recommendation latest = selectCurrentRecommendation(assessment.recommendations());
        if (latest == null || latest.content() == null || latest.content().isBlank()) {
            throw new InvalidStateTransitionException("Нет AI-рекомендаций для черновика ИПР");
        }

        JsonNode root = objectMapper.readTree(latest.content());
        JsonNode items = root.path("development").path("recommendations");
        if (!items.isArray() || items.isEmpty()) {
            throw new InvalidStateTransitionException("Нет AI-рекомендаций для черновика ИПР");
        }

        DevelopmentPlanCreateRequestDto dto = DevelopmentPlanCreateRequestDto.builder()
                .employeeId(assessment.employeeId())
                .title("ИПР по результатам оценки")
                .description("Черновик сформирован из AI-рекомендаций. Согласование остаётся ручным.")
                .startDate(LocalDate.now())
                .targetDate(LocalDate.now().plusMonths(6))
                .activities(new ArrayList<>())
                .build();

        for (JsonNode item : items) {
            dto.getActivities().add(DevelopmentPlanActivityItemDto.builder()
                    .skillId(uuidOrNull(item.path("skillId").asString(null)))
                    .title(blankTo(item.path("title").asString(null), "Мероприятие развития"))
                    .description(item.path("description").asString(null))
                    .activityType(mapType(item.path("type").asString(null)))
                    .dueDate(LocalDate.now().plusMonths(3))
                    .build());
        }

        return self.create(dto);
    }

    static InternalAssessmentDto.Recommendation selectCurrentRecommendation(
            List<InternalAssessmentDto.Recommendation> recommendations
    ) {
        if (recommendations == null || recommendations.isEmpty()) {
            return null;
        }
        for (InternalAssessmentDto.Recommendation item : recommendations) {
            if (item == null || item.content() == null || item.content().isBlank()) {
                continue;
            }
            String status = item.status() == null ? "" : item.status().trim().toUpperCase();
            if ("COMPLETED".equals(status) || "FALLBACK".equals(status)) {
                return item;
            }
        }
        for (InternalAssessmentDto.Recommendation item : recommendations) {
            if (item == null || item.content() == null || item.content().isBlank()) {
                continue;
            }
            String status = item.status() == null ? "" : item.status().trim().toUpperCase();
            if ("RUNNING".equals(status)) {
                return item;
            }
        }
        return recommendations.stream()
                .filter(item -> item != null && item.content() != null && !item.content().isBlank())
                .findFirst()
                .orElse(null);
    }

    public List<DevelopmentPlanResponseDto> listInternal(UUID employeeId) {
        return planRepository.findAllByEmployeeId(employeeId).stream().map(this::toResponse).toList();
    }

    private UUID uuidOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return UUID.fromString(value);
    }

    private String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private DevelopmentActivityType mapType(String type) {
        if (type == null) {
            return DevelopmentActivityType.SELF_STUDY;
        }
        return switch (type.trim().toUpperCase()) {
            case "TRAINING", "COURSE" -> DevelopmentActivityType.TRAINING;
            case "CERTIFICATION" -> DevelopmentActivityType.CERTIFICATION;
            case "PROJECT_PRACTICE", "PROJECT_EXPERIENCE", "PROJECT" -> DevelopmentActivityType.PROJECT_PRACTICE;
            case "MENTORING" -> DevelopmentActivityType.MENTORING;
            case "PRACTICAL_TASK" -> DevelopmentActivityType.PRACTICAL_TASK;
            default -> DevelopmentActivityType.SELF_STUDY;
        };
    }

    public DevelopmentPlanResponseDto get(UUID planId) {
        DevelopmentPlan plan = findPlan(planId);
        accessService.requireSelfOrManager(plan.getEmployeeId());

        return toResponse(plan);
    }

    @Transactional
    public DevelopmentPlanResponseDto update(UUID planId, DevelopmentPlanUpdateRequestDto dto) {
        DevelopmentPlan plan = findPlanForUpdate(planId);
        accessService.requireManagerOrHr(plan.getEmployeeId());

        requireVersion(plan.getVersion(), dto.getExpectedVersion());

        assertEditable(plan);

        if (dto.getCareerGoalId() != null) {
            validateCareerGoal(dto.getCareerGoalId(), plan.getEmployeeId());
        }

        if (dto.getStartDate() != null || dto.getTargetDate() != null) {
            validateDates(
                    dto.getStartDate() != null ? dto.getStartDate() : plan.getStartDate(),
                    dto.getTargetDate() != null ? dto.getTargetDate() : plan.getTargetDate()
            );
        }

        DevelopmentPlanStatus previousStatus = plan.getStatus();

        planMapper.updateEntity(dto, plan);
        plan.setStatus(previousStatus);

        return toResponse(planRepository.saveAndFlush(plan));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto submit(UUID planId, DevelopmentPlanSubmitRequestDto dto) {
        DevelopmentPlan preview = findPlan(planId);
        accessService.requireSelfOrManager(preview.getEmployeeId());

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentPlan plan = findPlanForUpdate(planId);

            requireVersion(plan.getVersion(), dto.getExpectedVersion());

            requirePlanTransition(plan, DevelopmentPlanStatus.SUBMITTED);

            plan.setStatus(DevelopmentPlanStatus.SUBMITTED);

            return toResponse(planRepository.saveAndFlush(plan));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto approve(UUID planId, DevelopmentPlanReviewRequestDto dto) {
        DevelopmentPlan preview = findPlan(planId);
        accessService.requireManagerOrHr(preview.getEmployeeId());
        UUID approver = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> approveLocked(planId, dto, approver));
    }

    private DevelopmentPlanResponseDto approveLocked(UUID planId, DevelopmentPlanReviewRequestDto dto, UUID approver) {
        DevelopmentPlan plan = findPlanForUpdate(planId);

        requireVersion(plan.getVersion(), dto.getExpectedVersion());

        requirePlanTransition(plan, DevelopmentPlanStatus.ACTIVE);

        if (activityRepository.countByPlanId(planId) == 0) {
            throw new EmptyDevelopmentPlanException(planId);
        }

        OffsetDateTime now = OffsetDateTime.now();

        plan.setStatus(DevelopmentPlanStatus.ACTIVE);
        plan.setApprovedBy(approver);
        plan.setApprovedAt(now);

        startPlannedActivities(planId);

        saveReview(planId, PlanReviewDecision.APPROVED, dto.getComment(), now, approver);

        DevelopmentPlan saved = planRepository.saveAndFlush(plan);

        outboxEventService.saveEvent(
                planId,
                KafkaEventConstants.AGGREGATE_TYPE_DEVELOPMENT_PLAN,
                KafkaEventConstants.DEVELOPMENT_PLAN_APPROVED,
                KafkaEventConstants.EVENT_VERSION_V1,
                Map.of(
                        "planId", planId,
                        "employeeId", saved.getEmployeeId(),
                        "approvedAt", now
                )
        );

        return toResponse(saved);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto requestChanges(UUID planId, DevelopmentPlanReviewRequestDto dto) {
        DevelopmentPlan preview = findPlan(planId);
        accessService.requireManagerOrHr(preview.getEmployeeId());
        UUID reviewer = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
        DevelopmentPlan plan = findPlanForUpdate(planId);

        requireVersion(plan.getVersion(), dto.getExpectedVersion());

        requirePlanTransition(plan, DevelopmentPlanStatus.CHANGES_REQUESTED);

        plan.setStatus(DevelopmentPlanStatus.CHANGES_REQUESTED);

        saveReview(planId, PlanReviewDecision.CHANGES_REQUESTED, dto.getComment(), OffsetDateTime.now(), reviewer);

        return toResponse(planRepository.saveAndFlush(plan));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto complete(UUID planId, DevelopmentPlanCompletionRequestDto dto) {
        DevelopmentPlan preview = findPlan(planId);
        accessService.requireManagerOrHr(preview.getEmployeeId());
        UUID reviewer = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
        DevelopmentPlan plan = findPlanForUpdate(planId);

        requireVersion(plan.getVersion(), dto.getExpectedVersion());

        requirePlanTransition(plan, DevelopmentPlanStatus.COMPLETED);

        List<DevelopmentActivity> activities = activityRepository.findAllByPlanIdOrderByDueDateAsc(planId);

        boolean hasPending = activities.stream()
                .filter(activity -> activity.getStatus() != DevelopmentActivityStatus.CANCELLED)
                .anyMatch(activity -> activity.getStatus() != DevelopmentActivityStatus.COMPLETED);

        if (hasPending) {
            throw new InvalidStateTransitionException(
                    "План развития нельзя завершить, пока не подтверждены все мероприятия"
            );
        }

        plan.setStatus(DevelopmentPlanStatus.COMPLETED);

        saveReview(planId, PlanReviewDecision.COMPLETION_CONFIRMED, dto.getComment(), OffsetDateTime.now(), reviewer);

        return toResponse(planRepository.saveAndFlush(plan));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentPlanResponseDto cancel(UUID planId, DevelopmentPlanCompletionRequestDto dto) {
        DevelopmentPlan preview = findPlan(planId);
        accessService.requireSelfOrManager(preview.getEmployeeId());

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentPlan plan = findPlanForUpdate(planId);

            requireVersion(plan.getVersion(), dto.getExpectedVersion());

            requirePlanTransition(plan, DevelopmentPlanStatus.CANCELLED);

            plan.setStatus(DevelopmentPlanStatus.CANCELLED);

            return toResponse(planRepository.saveAndFlush(plan));
        });
    }

    public List<PlanReviewResponseDto> reviews(UUID planId) {
        DevelopmentPlan plan = findPlan(planId);
        accessService.requireSelfOrManager(plan.getEmployeeId());

        return reviewRepository.findAllByPlanIdOrderByReviewedAtDesc(planId)
                .stream()
                .map(reviewMapper::toResponseDto)
                .toList();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentActivityResponseDto addActivity(UUID planId, DevelopmentActivityCreateRequestDto dto) {
        DevelopmentPlan plan = findPlan(planId);
        accessService.requireSelfOrManager(plan.getEmployeeId());

        assertActivitiesAddable(plan);
        if (dto.getSkillId() != null) {
            employeeDirectory.requireSkill(dto.getSkillId());
        }

        UUID assignedBy = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentPlan locked = findPlanForUpdate(planId);
            assertActivitiesAddable(locked);
            DevelopmentActivity activity = createActivity(
                    locked,
                    dto.getTitle(),
                    dto.getDescription(),
                    dto.getActivityType(),
                    dto.getSkillId(),
                    dto.getDueDate(),
                    assignedBy
            );

            return toResponse(activity);
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentActivityResponseDto updateActivity(UUID activityId, DevelopmentActivityUpdateRequestDto dto) {
        DevelopmentActivity activity = findActivity(activityId);
        DevelopmentPlan plan = findPlan(activity.getPlanId());
        accessService.requireSelfOrManager(plan.getEmployeeId());
        requireVersion(activity.getVersion(), dto.getExpectedVersion());

        assertActivitiesEditable(plan);

        if (plan.getStatus() == DevelopmentPlanStatus.ACTIVE && !accessService.isManagerOrHr(plan.getEmployeeId())) {
            throw new InvalidStateTransitionException(
                    "В активном плане сотрудник сдаёт мероприятие и добавляет подтверждения, но не меняет его"
            );
        }

        if (activity.getStatus() == DevelopmentActivityStatus.COMPLETED
                || activity.getStatus() == DevelopmentActivityStatus.CANCELLED) {
            throw new InvalidStateTransitionException(
                    "Мероприятие",
                    activity.getStatus().name(),
                    "изменение"
            );
        }

        if (dto.getSkillId() != null) {
            employeeDirectory.requireSkill(dto.getSkillId());
        }

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentActivityStatus previousStatus = activity.getStatus();

            activityMapper.updateEntity(dto, activity);
            activity.setStatus(previousStatus);

            return toResponse(activityRepository.saveAndFlush(activity));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentActivityResponseDto submitActivity(
            UUID activityId,
            DevelopmentActivitySubmitRequestDto dto
    ) {
        DevelopmentActivity preview = findActivity(activityId);
        DevelopmentPlan planPreview = findPlan(preview.getPlanId());
        accessService.requireSelfOrManager(planPreview.getEmployeeId());

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentActivity activity = findActivityForUpdate(activityId);
            DevelopmentPlan plan = findPlan(activity.getPlanId());

            requireVersion(activity.getVersion(), dto.getExpectedVersion());

            if (plan.getStatus() != DevelopmentPlanStatus.ACTIVE) {
                throw new InvalidStateTransitionException(
                        "Заявить о выполнении мероприятия можно только в активном плане развития"
                );
            }

            requireActivityTransition(activity, DevelopmentActivityStatus.SUBMITTED);

            activity.setStatus(DevelopmentActivityStatus.SUBMITTED);

            return toResponse(activityRepository.saveAndFlush(activity));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentActivityResponseDto verifyActivity(
            UUID activityId,
            DevelopmentActivityVerificationRequestDto dto
    ) {
        DevelopmentActivity preview = findActivity(activityId);
        DevelopmentPlan planPreview = findPlan(preview.getPlanId());
        accessService.requireManagerOrHr(planPreview.getEmployeeId());
        UUID verifier = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
        DevelopmentActivity activity = findActivityForUpdate(activityId);
        DevelopmentPlan plan = findPlan(activity.getPlanId());
        if (plan.getStatus() != DevelopmentPlanStatus.ACTIVE) {
            throw new InvalidStateTransitionException(
                    "Подтвердить мероприятие можно только в активном плане развития"
            );
        }

        requireVersion(activity.getVersion(), dto.getExpectedVersion());

        requireActivityTransition(activity, DevelopmentActivityStatus.COMPLETED);

        OffsetDateTime now = OffsetDateTime.now();

        activity.setStatus(DevelopmentActivityStatus.COMPLETED);
        activity.setCompletedAt(now);

        verifyEvidence(activityId, EvidenceVerificationStatus.VERIFIED, now, verifier);

        DevelopmentActivity saved = activityRepository.saveAndFlush(activity);

        outboxEventService.saveEvent(
                activityId,
                KafkaEventConstants.AGGREGATE_TYPE_DEVELOPMENT_ACTIVITY,
                KafkaEventConstants.DEVELOPMENT_ACTIVITY_COMPLETED,
                KafkaEventConstants.EVENT_VERSION_V1,
                Map.of(
                        "activityId", activityId,
                        "planId", plan.getId(),
                        "employeeId", plan.getEmployeeId(),
                        "skillId", activity.getSkillId() == null ? "" : activity.getSkillId().toString(),
                        "completedAt", now
                )
        );

        return toResponse(saved);
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DevelopmentActivityResponseDto rejectActivity(
            UUID activityId,
            DevelopmentActivityVerificationRequestDto dto
    ) {
        DevelopmentActivity preview = findActivity(activityId);
        DevelopmentPlan planPreview = findPlan(preview.getPlanId());
        accessService.requireManagerOrHr(planPreview.getEmployeeId());
        UUID verifier = accessService.currentEmployeeId();

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
        DevelopmentActivity activity = findActivityForUpdate(activityId);
        DevelopmentPlan plan = findPlan(activity.getPlanId());
        if (plan.getStatus() != DevelopmentPlanStatus.ACTIVE) {
            throw new InvalidStateTransitionException(
                    "Отклонить мероприятие можно только в активном плане развития"
            );
        }

        requireVersion(activity.getVersion(), dto.getExpectedVersion());

        requireActivityTransition(activity, DevelopmentActivityStatus.REJECTED);

        activity.setStatus(DevelopmentActivityStatus.REJECTED);

        verifyEvidence(activityId, EvidenceVerificationStatus.REJECTED, OffsetDateTime.now(), verifier);

        return toResponse(activityRepository.saveAndFlush(activity));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityEvidenceResponseDto addEvidence(UUID activityId, ActivityEvidenceCreateRequestDto dto) {
        DevelopmentActivity activity = findActivity(activityId);
        DevelopmentPlan plan = findPlan(activity.getPlanId());
        accessService.requireSelfOrManager(plan.getEmployeeId());

        if (activity.getStatus() == DevelopmentActivityStatus.COMPLETED
                || activity.getStatus() == DevelopmentActivityStatus.CANCELLED) {
            throw new InvalidStateTransitionException(
                    "Нельзя добавить подтверждение к завершённому или отменённому мероприятию"
            );
        }

        validatePracticalEvidence(dto, plan.getEmployeeId());

        return com.zodiakk.careerservice.common.tx.WriteTransactions.execute(transactionManager, () -> {
            DevelopmentActivity locked = findActivityForUpdate(activityId);
            if (locked.getStatus() == DevelopmentActivityStatus.COMPLETED
                    || locked.getStatus() == DevelopmentActivityStatus.CANCELLED) {
                throw new InvalidStateTransitionException(
                        "Нельзя добавить подтверждение к завершённому или отменённому мероприятию"
                );
            }

            ActivityEvidence evidence = ActivityEvidence.builder()
                    .activityId(activityId)
                    .evidenceType(dto.getEvidenceType())
                    .externalEntityId(dto.getExternalEntityId())
                    .externalUrl(dto.getExternalUrl())
                    .description(dto.getDescription())
                    .verificationStatus(EvidenceVerificationStatus.PENDING)
                    .build();

            return evidenceMapper.toResponseDto(evidenceRepository.save(evidence));
        });
    }

    public DevelopmentProgressResponseDto progress(UUID employeeId) {
        accessService.requireSelfOrManager(employeeId);

        List<DevelopmentPlan> plans = planRepository.findAllByEmployeeId(employeeId);

        long activePlans = plans.stream()
                .filter(plan -> plan.getStatus() == DevelopmentPlanStatus.ACTIVE)
                .count();

        long totalActivities = 0;
        long completedActivities = 0;

        for (DevelopmentPlan plan : plans) {
            for (DevelopmentActivity activity : activityRepository.findAllByPlanIdOrderByDueDateAsc(plan.getId())) {
                if (activity.getStatus() == DevelopmentActivityStatus.CANCELLED) {
                    continue;
                }

                totalActivities++;

                if (activity.getStatus() == DevelopmentActivityStatus.COMPLETED) {
                    completedActivities++;
                }
            }
        }

        return DevelopmentProgressResponseDto.builder()
                .employeeId(employeeId)
                .totalPlans((long) plans.size())
                .activePlans(activePlans)
                .totalActivities(totalActivities)
                .completedActivities(completedActivities)
                .progressPercent(percent(completedActivities, totalActivities))
                .plans(plans.stream().map(this::toResponse).toList())
                .build();
    }

    private DevelopmentActivity createActivity(
            DevelopmentPlan plan,
            String title,
            String description,
            com.zodiakk.careerservice.common.enums.DevelopmentActivityType type,
            UUID skillId,
            LocalDate dueDate,
            UUID assignedBy
    ) {
        DevelopmentActivity activity = DevelopmentActivity.builder()
                .planId(plan.getId())
                .skillId(skillId)
                .title(title)
                .description(description)
                .activityType(type)
                .status(DevelopmentActivityStatus.PLANNED)
                .dueDate(dueDate)
                .assignedBy(assignedBy)
                .build();

        return activityRepository.save(activity);
    }

    private void validatePracticalEvidence(ActivityEvidenceCreateRequestDto dto, UUID employeeId) {
        if (dto.getExternalEntityId() == null) {
            return;
        }

        String type = dto.getEvidenceType() == null ? "" : dto.getEvidenceType().toUpperCase();

        if (TASK_EVIDENCE_TYPE.equals(type) || TASK_EVIDENCE_ALIAS.equals(type)) {
            TaskCompletionEvidenceDto evidence = projectDirectory.getTaskCompletionEvidence(
                    dto.getExternalEntityId(),
                    employeeId
            );

            if (!evidence.taskCompleted() || !evidence.employeeParticipated()) {
                throw new InvalidStateTransitionException(
                        "Задача не завершена или сотрудник не связан с её выполнением"
                );
            }

            return;
        }

        if (PROJECT_EVIDENCE_TYPE.equals(type)) {
            MemberEligibilityDto eligibility = projectDirectory.getMemberEligibility(
                    dto.getExternalEntityId(),
                    employeeId
            );

            if (!eligibility.eligible()) {
                throw new InvalidStateTransitionException(
                        "Сотрудник не является действующим участником проекта"
                );
            }
        }
    }

    private void verifyEvidence(UUID activityId, EvidenceVerificationStatus status, OffsetDateTime now, UUID verifier) {
        List<ActivityEvidence> evidence = evidenceRepository.findAllByActivityId(activityId);

        for (ActivityEvidence item : evidence) {
            item.setVerificationStatus(status);
            item.setVerifiedBy(verifier);
            item.setVerifiedAt(now);
        }

        evidenceRepository.saveAll(evidence);
    }

    private void saveReview(UUID planId, PlanReviewDecision decision, String comment, OffsetDateTime now, UUID reviewerEmployeeId) {
        PlanReview review = PlanReview.builder()
                .planId(planId)
                .reviewerEmployeeId(reviewerEmployeeId)
                .decision(decision)
                .comment(comment)
                .reviewedAt(now)
                .build();

        reviewRepository.save(review);
    }

    public DevelopmentPlanResponseDto toResponse(DevelopmentPlan plan) {
        List<DevelopmentActivity> activities =
                activityRepository.findAllByPlanIdOrderByDueDateAsc(plan.getId());
        Map<UUID, List<ActivityEvidence>> evidenceByActivity = loadEvidenceByActivity(activities);
        return toResponse(plan, activities, evidenceByActivity);
    }

    private DevelopmentPlanResponseDto toResponse(
            DevelopmentPlan plan,
            List<DevelopmentActivity> activities,
            Map<UUID, List<ActivityEvidence>> evidenceByActivity
    ) {
        DevelopmentPlanResponseDto response = planMapper.toResponseDto(plan);

        long total = activities.stream()
                .filter(activity -> activity.getStatus() != DevelopmentActivityStatus.CANCELLED)
                .count();

        long completed = activities.stream()
                .filter(activity -> activity.getStatus() == DevelopmentActivityStatus.COMPLETED)
                .count();

        response.setTotalActivities(total);
        response.setCompletedActivities(completed);
        response.setProgressPercent(percent(completed, total));
        response.setActivities(activities.stream()
                .map(activity -> toResponse(activity, evidenceByActivity.getOrDefault(activity.getId(), List.of())))
                .toList());

        return response;
    }

    private DevelopmentActivityResponseDto toResponse(DevelopmentActivity activity) {
        return toResponse(
                activity,
                evidenceRepository.findAllByActivityId(activity.getId())
        );
    }

    private DevelopmentActivityResponseDto toResponse(
            DevelopmentActivity activity,
            List<ActivityEvidence> evidence
    ) {
        DevelopmentActivityResponseDto response = activityMapper.toResponseDto(activity);
        response.setEvidence(evidence.stream().map(evidenceMapper::toResponseDto).toList());
        return response;
    }

    private Map<UUID, List<DevelopmentActivity>> loadActivitiesByPlan(List<DevelopmentPlan> plans) {
        List<UUID> planIds = plans.stream().map(DevelopmentPlan::getId).toList();
        if (planIds.isEmpty()) {
            return Map.of();
        }
        return activityRepository.findAllByPlanIdInOrderByDueDateAsc(planIds).stream()
                .collect(Collectors.groupingBy(DevelopmentActivity::getPlanId));
    }

    private Map<UUID, List<ActivityEvidence>> loadEvidenceByActivity(List<DevelopmentActivity> activities) {
        List<UUID> activityIds = activities.stream().map(DevelopmentActivity::getId).toList();
        if (activityIds.isEmpty()) {
            return Map.of();
        }
        return evidenceRepository.findAllByActivityIdIn(activityIds).stream()
                .collect(Collectors.groupingBy(ActivityEvidence::getActivityId));
    }

    private int percent(long completed, long total) {
        if (total <= 0) {
            return 0;
        }

        return (int) Math.min(100L, completed * 100L / total);
    }

    private void validateCareerGoal(UUID careerGoalId, UUID employeeId) {
        careerGoalRepository.findById(careerGoalId)
                .filter(goal -> goal.getEmployeeId().equals(employeeId))
                .orElseThrow(() -> new InvalidStateTransitionException(
                        "Карьерная цель не найдена или принадлежит другому сотруднику"
                ));
    }

    private void validateDates(LocalDate start, LocalDate target) {
        if (start != null && target != null && target.isBefore(start)) {
            throw new InvalidStateTransitionException(
                    "Целевая дата плана развития не может быть раньше даты начала"
            );
        }
    }

    private void assertEditable(DevelopmentPlan plan) {
        if (plan.getStatus() != DevelopmentPlanStatus.DRAFT
                && plan.getStatus() != DevelopmentPlanStatus.CHANGES_REQUESTED) {
            throw new InvalidStateTransitionException(
                    "План развития",
                    plan.getStatus().name(),
                    "изменение"
            );
        }
    }

    private void startPlannedActivities(UUID planId) {
        List<DevelopmentActivity> activities = activityRepository.findAllByPlanIdOrderByDueDateAsc(planId);
        List<DevelopmentActivity> started = activities.stream()
                .filter(activity -> activity.getStatus() == DevelopmentActivityStatus.PLANNED)
                .toList();

        if (started.isEmpty()) {
            return;
        }

        started.forEach(activity -> activity.setStatus(DevelopmentActivityStatus.IN_PROGRESS));
        activityRepository.saveAll(started);
    }

    private static final Map<DevelopmentPlanStatus, Set<DevelopmentPlanStatus>> PLAN_TRANSITIONS = Map.of(
            DevelopmentPlanStatus.DRAFT, EnumSet.of(DevelopmentPlanStatus.SUBMITTED, DevelopmentPlanStatus.CANCELLED),
            DevelopmentPlanStatus.CHANGES_REQUESTED, EnumSet.of(DevelopmentPlanStatus.SUBMITTED, DevelopmentPlanStatus.CANCELLED),
            DevelopmentPlanStatus.SUBMITTED, EnumSet.of(DevelopmentPlanStatus.ACTIVE, DevelopmentPlanStatus.CHANGES_REQUESTED, DevelopmentPlanStatus.CANCELLED),
            DevelopmentPlanStatus.ACTIVE, EnumSet.of(DevelopmentPlanStatus.COMPLETED, DevelopmentPlanStatus.CANCELLED)
    );

    private static final Map<DevelopmentActivityStatus, Set<DevelopmentActivityStatus>> ACTIVITY_TRANSITIONS = Map.of(
            DevelopmentActivityStatus.PLANNED, EnumSet.of(DevelopmentActivityStatus.SUBMITTED),
            DevelopmentActivityStatus.IN_PROGRESS, EnumSet.of(DevelopmentActivityStatus.SUBMITTED),
            DevelopmentActivityStatus.REJECTED, EnumSet.of(DevelopmentActivityStatus.SUBMITTED),
            DevelopmentActivityStatus.SUBMITTED, EnumSet.of(DevelopmentActivityStatus.COMPLETED, DevelopmentActivityStatus.REJECTED)
    );

    private void requirePlanTransition(DevelopmentPlan plan, DevelopmentPlanStatus target) {
        if (!PLAN_TRANSITIONS.getOrDefault(plan.getStatus(), Set.of()).contains(target)) {
            throw new InvalidStateTransitionException(
                    "План развития",
                    plan.getStatus().name(),
                    target.name()
            );
        }
    }

    private void requireActivityTransition(DevelopmentActivity activity, DevelopmentActivityStatus target) {
        if (!ACTIVITY_TRANSITIONS.getOrDefault(activity.getStatus(), Set.of()).contains(target)) {
            throw new InvalidStateTransitionException(
                    "Мероприятие",
                    activity.getStatus().name(),
                    target.name()
            );
        }
    }

    private void assertActivitiesAddable(DevelopmentPlan plan) {
        if (plan.getStatus() != DevelopmentPlanStatus.DRAFT
                && plan.getStatus() != DevelopmentPlanStatus.CHANGES_REQUESTED) {
            throw new InvalidStateTransitionException(
                    "План развития",
                    plan.getStatus().name(),
                    "добавление мероприятий"
            );
        }
    }

    private void assertActivitiesEditable(DevelopmentPlan plan) {
        if (plan.getStatus() == DevelopmentPlanStatus.COMPLETED
                || plan.getStatus() == DevelopmentPlanStatus.CANCELLED
                || plan.getStatus() == DevelopmentPlanStatus.SUBMITTED) {
            throw new InvalidStateTransitionException(
                    "План развития",
                    plan.getStatus().name(),
                    "изменение мероприятий"
            );
        }
    }

    private void requireVersion(Long actualVersion, Long expectedVersion) {
        if (expectedVersion == null || !expectedVersion.equals(actualVersion)) {
            throw new OptimisticLockingFailureException(
                    "Ожидаемая версия не совпадает с текущей"
            );
        }
    }

    private DevelopmentPlan findPlan(UUID planId) {
        Optional<DevelopmentPlan> byId = planRepository.findById(planId);
        if (byId != null && byId.isPresent()) {
            return byId.get();
        }
        Optional<DevelopmentPlan> locked = planRepository.findByIdForUpdate(planId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        throw DevelopmentPlanNotFoundException.plan(planId);
    }

    private DevelopmentActivity findActivity(UUID activityId) {
        Optional<DevelopmentActivity> byId = activityRepository.findById(activityId);
        if (byId != null && byId.isPresent()) {
            return byId.get();
        }
        Optional<DevelopmentActivity> locked = activityRepository.findByIdForUpdate(activityId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        throw DevelopmentPlanNotFoundException.activity(activityId);
    }

    private DevelopmentPlan findPlanForUpdate(UUID planId) {
        return planRepository.findByIdForUpdate(planId)
                .orElseThrow(() -> DevelopmentPlanNotFoundException.plan(planId));
    }

    private DevelopmentActivity findActivityForUpdate(UUID activityId) {
        return activityRepository.findByIdForUpdate(activityId)
                .orElseThrow(() -> DevelopmentPlanNotFoundException.activity(activityId));
    }
}
