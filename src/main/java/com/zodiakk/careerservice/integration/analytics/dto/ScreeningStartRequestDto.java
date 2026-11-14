package com.zodiakk.careerservice.integration.analytics.dto;

import java.util.List;
import java.util.UUID;

public record ScreeningStartRequestDto(
        UUID reserveId,
        UUID targetPositionId,
        UUID targetGradeId,
        UUID requirementId,
        CandidateSelection candidateSelection
) {
    public record CandidateSelection(
            String type,
            List<UUID> employeeIds,
            Boolean activeOnly,
            UUID positionId,
            UUID gradeId,
            UUID departmentId
    ) {
    }
}
