package com.zodiakk.careerservice.development.service;

import com.zodiakk.careerservice.integration.analytics.dto.InternalAssessmentDto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DevelopmentPlanSelectCurrentRecommendationTest {

    @Test
    void prefersCompletedOverNewerFailed() {
        InternalAssessmentDto.Recommendation failed = rec("FAILED", "");
        InternalAssessmentDto.Recommendation completed = rec("COMPLETED", "{\"development\":{}}");
        InternalAssessmentDto.Recommendation selected = DevelopmentPlanService.selectCurrentRecommendation(
                List.of(failed, completed)
        );
        assertThat(selected).isSameAs(completed);
    }

    @Test
    void prefersFallbackWhenNoCompleted() {
        InternalAssessmentDto.Recommendation running = rec("RUNNING", "{}");
        InternalAssessmentDto.Recommendation fallback = rec("FALLBACK", "{\"ok\":true}");
        assertThat(DevelopmentPlanService.selectCurrentRecommendation(List.of(running, fallback)))
                .isSameAs(fallback);
    }

    @Test
    void skipsBlankCompleted() {
        InternalAssessmentDto.Recommendation blank = rec("COMPLETED", "  ");
        InternalAssessmentDto.Recommendation fallback = rec("FALLBACK", "text");
        assertThat(DevelopmentPlanService.selectCurrentRecommendation(List.of(blank, fallback)))
                .isSameAs(fallback);
    }

    private static InternalAssessmentDto.Recommendation rec(String status, String content) {
        return new InternalAssessmentDto.Recommendation(UUID.randomUUID(), status, content);
    }
}
