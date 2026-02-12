package com.reservation.payment.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Publishes payment.result events to Kafka for Booking Service consumption.
 */
@Slf4j
@Component
public class PaymentResultProducer {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public PaymentResultProducer(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public void publishPaymentResult(UUID reservationId, UUID paymentId, String status,
            String providerTransactionId, String failureReason) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("reservation_id", reservationId.toString());
        payload.put("payment_id", paymentId.toString());
        payload.put("status", status);
        payload.put("provider_transaction_id", providerTransactionId);
        payload.put("timestamp", Instant.now().toString());
        if (failureReason != null) {
            payload.put("failure_reason", failureReason);
        }

        try {
            String json = objectMapper.writeValueAsString(payload);
            kafkaTemplate.send("payment.result", reservationId.toString(), json)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.error("❌ Failed to publish payment.result: {}", ex.getMessage());
                        } else {
                            log.info("📤 Published payment.result: reservation={}, status={}", reservationId, status);
                        }
                    });
        } catch (Exception e) {
            log.error("❌ Failed to serialize payment.result: {}", e.getMessage());
        }
    }
}
