package com.zodiakk.careerservice.integration.analytics.client;

import com.zodiakk.careerservice.integration.config.IntegrationFeignConfig;
import com.zodiakk.careerservice.integration.analytics.dto.InternalAssessmentDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@FeignClient(
        name = "analytic-service-assessments",
        url = "${services.analytics.url}",
        configuration = IntegrationFeignConfig.class
)
public interface AnalyticsAssessmentClient {

    @GetMapping("/internal/v1/analytics/assessments/{id}")
    InternalAssessmentDto get(@PathVariable UUID id);
}
