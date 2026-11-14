package com.zodiakk.careerservice.integration.consumer;

import com.zodiakk.careerservice.common.constants.KafkaEventConstants;
import com.zodiakk.careerservice.integration.dto.IntegrationEventEnvelope;
import com.zodiakk.careerservice.integration.repository.ProcessedEventRepository;
import com.zodiakk.careerservice.talent.entity.TalentReserve;
import com.zodiakk.careerservice.talent.repository.TalentReserveRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalyticsEventConsumer {

    private final ObjectMapper objectMapper;

    private final ProcessedEventRepository processedEventRepository;

    private final TalentReserveRepository talentReserveRepository;

    @KafkaListener(
            topics = "${app.kafka.topics.analytics-events}",
            groupId = "${spring.kafka.consumer.group-id}"
    )
    @Transactional
    public void consume(String message) {
        IntegrationEventEnvelope envelope =
                objectMapper.readValue(message, IntegrationEventEnvelope.class);

        if (envelope.eventVersion() != KafkaEventConstants.EVENT_VERSION_V1) {
            throw new IllegalArgumentException(
                    "Unsupported analytics event version: " + envelope.eventVersion()
            );
        }

        if (!KafkaEventConstants.CAREER_ASSESSMENT_COMPLETED.equals(envelope.eventType())
                && !KafkaEventConstants.TALENT_RESERVE_SCREENING_COMPLETED.equals(
                        envelope.eventType())
                && !KafkaEventConstants.TALENT_RESERVE_SCREENING_FAILED.equals(
                        envelope.eventType())) {
            throw new IllegalArgumentException(
                    "Unsupported analytics event type: " + envelope.eventType()
            );
        }

        if (processedEventRepository.registerIfAbsent(envelope.eventId()) == 0) {
            log.debug("Analytics event already processed: eventId={}", envelope.eventId());
            return;
        }

        if (KafkaEventConstants.TALENT_RESERVE_SCREENING_COMPLETED.equals(envelope.eventType())
                || KafkaEventConstants.TALENT_RESERVE_SCREENING_FAILED.equals(envelope.eventType())) {
            projectScreening(envelope.payload(), envelope.eventType());
        }

        log.info(
                "Processed analytics event: eventId={}, type={}, aggregateId={}",
                envelope.eventId(),
                envelope.eventType(),
                envelope.aggregateId()
        );
    }

    private void projectScreening(JsonNode payload, String eventType) {
        if (payload == null || payload.path("reserveId").isMissingNode()) {
            return;
        }
        UUID reserveId = UUID.fromString(payload.path("reserveId").asString());
        TalentReserve reserve = talentReserveRepository.findById(reserveId).orElse(null);
        if (reserve == null) {
            return;
        }
        if (!payload.path("jobId").isMissingNode() && !payload.path("jobId").isNull()) {
            reserve.setLastScreeningJobId(UUID.fromString(payload.path("jobId").asString()));
        }
        reserve.setLastScreeningStatus(
                KafkaEventConstants.TALENT_RESERVE_SCREENING_FAILED.equals(eventType)
                        ? "FAILED"
                        : payload.path("status").asString("COMPLETED")
        );
        if (!payload.path("candidateCount").isMissingNode()) {
            reserve.setLastScreeningCandidateCount(payload.path("candidateCount").asInt());
        }
        if (!payload.path("evaluatedCount").isMissingNode()) {
            reserve.setLastScreeningEvaluatedCount(payload.path("evaluatedCount").asInt());
        }
        if (!payload.path("failedCount").isMissingNode()) {
            reserve.setLastScreeningFailedCount(payload.path("failedCount").asInt());
        }
        talentReserveRepository.save(reserve);
    }
}
