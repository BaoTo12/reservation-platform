package com.reservation.booking.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Component
public class KafkaProducerService {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public KafkaProducerService(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * Publish reservation.requested event for Payment Service
     */
    public void publishReservationRequested(UUID reservationId, int eventId, String userEmail,
            int quantity, int totalPriceCents) {
        var payload = Map.of(
                "reservation_id", reservationId.toString(),
                "event_id", eventId,
                "user_email", userEmail,
                "quantity", quantity,
                "total_price_cents", totalPriceCents,
                "timestamp", Instant.now().toString());
        publish("reservation.requested", reservationId.toString(), payload);
        log.info("📤 Published reservation.requested for reservation {}", reservationId);
    }

    /**
     * Publish saga.compensation event for Inventory Service rollback
     */
    public void publishSagaCompensation(UUID sagaId, UUID reservationId, int eventId,
            int quantity, String reason) {
        var payload = Map.of(
                "saga_id", sagaId.toString(),
                "reservation_id", reservationId.toString(),
                "compensation_type", "INVENTORY_ROLLBACK",
                "event_id", eventId,
                "quantity", quantity,
                "reason", reason,
                "timestamp", Instant.now().toString());
        publish("saga.compensation", reservationId.toString(), payload);
        log.info("📤 Published saga.compensation (INVENTORY_ROLLBACK) for reservation {}", reservationId);
    }

    /**
     * Publish notification event
     */
    public void publishNotification(String type, UUID reservationId, String userEmail,
            String eventName, int quantity) {
        var payload = Map.of(
                "type", type,
                "reservation_id", reservationId.toString(),
                "user_email", userEmail,
                "event_name", eventName,
                "quantity", quantity,
                "timestamp", Instant.now().toString());
        publish("notification.send", reservationId.toString(), payload);
        log.info("📤 Published notification.send ({}) for {}", type, reservationId);
    }

    private void publish(String topic, String key, Map<String, Object> payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            kafkaTemplate.send(topic, key, json)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.error("❌ Failed to publish to {}: {}", topic, ex.getMessage());
                        }
                    });
        } catch (Exception e) {
            log.error("❌ Failed to serialize message for {}: {}", topic, e.getMessage());
        }
    }
}
