package com.reservation.payment.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reservation.payment.entity.Payment;
import com.reservation.payment.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Consumes reservation.requested events from Booking Service.
 * Processes payment and publishes payment.result.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationRequestedConsumer {

    private final PaymentService paymentService;
    private final PaymentResultProducer paymentResultProducer;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "reservation.requested", groupId = "payment-service-group")
    public void consume(String message) {
        try {
            JsonNode json = objectMapper.readTree(message);
            UUID reservationId = UUID.fromString(json.get("reservation_id").asText());
            int totalPriceCents = json.get("total_price_cents").asInt();
            String userEmail = json.get("user_email").asText();

            log.info("📨 Received reservation.requested: reservation={}, amount={} cents",
                    reservationId, totalPriceCents);

            // Process the payment
            Payment payment = paymentService.processPayment(
                    reservationId, totalPriceCents, userEmail, reservationId.toString());

            // Publish payment result
            paymentResultProducer.publishPaymentResult(
                    reservationId, payment.getId(), payment.getStatus(),
                    payment.getProviderTransactionId(), payment.getFailureReason());

        } catch (Exception e) {
            log.error("❌ Failed to process reservation.requested: {}", e.getMessage(), e);
        }
    }
}
