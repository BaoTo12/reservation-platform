package com.reservation.booking.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reservation.booking.entity.Reservation;
import com.reservation.booking.entity.SagaOrchestration;
import com.reservation.booking.repository.ReservationRepository;
import com.reservation.booking.repository.SagaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Consumes payment.result messages from Payment Service.
 * Updates reservation and saga state based on payment outcome.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentResultConsumer {

    private final ReservationRepository reservationRepository;
    private final SagaRepository sagaRepository;
    private final KafkaProducerService kafkaProducer;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "payment.result", groupId = "booking-service-group")
    @Transactional
    public void consume(String message) {
        try {
            JsonNode json = objectMapper.readTree(message);
            String reservationIdStr = json.get("reservation_id").asText();
            String paymentStatus = json.get("status").asText();
            UUID reservationId = UUID.fromString(reservationIdStr);

            log.info("📨 Received payment.result: reservation={}, status={}", reservationId, paymentStatus);

            var reservationOpt = reservationRepository.findById(reservationId);
            if (reservationOpt.isEmpty()) {
                log.warn("⚠️ Reservation {} not found, ignoring payment result", reservationId);
                return;
            }

            Reservation reservation = reservationOpt.get();
            var sagaOpt = sagaRepository.findByReservationId(reservationId);

            if ("SUCCESS".equals(paymentStatus)) {
                handlePaymentSuccess(reservation, sagaOpt.orElse(null));
            } else {
                String reason = json.has("failure_reason") ? json.get("failure_reason").asText() : "payment_failed";
                handlePaymentFailure(reservation, sagaOpt.orElse(null), reason);
            }

        } catch (Exception e) {
            log.error("❌ Failed to process payment.result: {}", e.getMessage(), e);
        }
    }

    private void handlePaymentSuccess(Reservation reservation, SagaOrchestration saga) {
        // Only process if reservation is still PENDING
        if (!"PENDING".equals(reservation.getStatus())) {
            log.warn("⚠️ Reservation {} is {}, not PENDING. Skipping.", reservation.getId(), reservation.getStatus());
            return;
        }

        reservation.setStatus("CONFIRMED");
        reservation.setUpdatedAt(LocalDateTime.now());
        reservationRepository.save(reservation);

        if (saga != null) {
            saga.setCurrentStep("COMPLETED");
            saga.setUpdatedAt(LocalDateTime.now());
            saga.setCompletedAt(LocalDateTime.now());
            sagaRepository.save(saga);
        }

        log.info("✅ Reservation {} CONFIRMED", reservation.getId());

        // Publish notification
        kafkaProducer.publishNotification("RESERVATION_CONFIRMED", reservation.getId(),
                reservation.getUserEmail(), "Event #" + reservation.getEventId(), reservation.getQuantity());
    }

    private void handlePaymentFailure(Reservation reservation, SagaOrchestration saga, String reason) {
        if (!"PENDING".equals(reservation.getStatus())) {
            log.warn("⚠️ Reservation {} is {}, not PENDING. Skipping.", reservation.getId(), reservation.getStatus());
            return;
        }

        reservation.setStatus("FAILED");
        reservation.setUpdatedAt(LocalDateTime.now());
        reservationRepository.save(reservation);

        if (saga != null) {
            saga.setCurrentStep("ROLLING_BACK");
            saga.setRollbackReason(reason);
            saga.setUpdatedAt(LocalDateTime.now());
            sagaRepository.save(saga);

            // Trigger inventory rollback via saga.compensation
            kafkaProducer.publishSagaCompensation(
                    saga.getSagaId(), reservation.getId(),
                    reservation.getEventId(), reservation.getQuantity(), reason);

            saga.setCurrentStep("ROLLBACK_COMPLETED");
            saga.setCompletedAt(LocalDateTime.now());
            saga.setUpdatedAt(LocalDateTime.now());
            sagaRepository.save(saga);
        }

        log.info("❌ Reservation {} FAILED, inventory rollback triggered (reason: {})", reservation.getId(), reason);

        kafkaProducer.publishNotification("PAYMENT_FAILED", reservation.getId(),
                reservation.getUserEmail(), "Event #" + reservation.getEventId(), reservation.getQuantity());
    }
}
