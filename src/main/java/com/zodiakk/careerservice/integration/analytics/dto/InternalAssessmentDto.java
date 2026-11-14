package com.zodiakk.careerservice.integration.analytics.dto;

import java.util.List;
import java.util.UUID;

public record InternalAssessmentDto(
        UUID id,
        UUID employeeId,
        List<Recommendation> recommendations
) {
    public record Recommendation(UUID id, String status, String content) {
    }
}
