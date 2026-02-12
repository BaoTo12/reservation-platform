package com.reservation.booking.scheduler;

import com.reservation.booking.entity.Reservation;
import com.reservation.booking.entity.SagaOrchestration;
import com.reservation.booking.kafka.KafkaProducerService;
import com.reservation.booking.repository.ReservationRepository;
import com.reservation.booking.repository.SagaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Background job that scans for expired PENDING reservations
 * and triggers saga rollback (inventory release + notification).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationExpirationJob {

    private final ReservationRepository reservationRepository;
    private final SagaRepository sagaRepository;
    private final KafkaProducerService kafkaProducer;

    @Scheduled(fixedDelayString = "${reservation.expiration-check-seconds:30}000")
    @Transactional
    public void expireReservations() {
        List<Reservation> expired = reservationRepository
                .findByStatusAndExpiresAtBefore("PENDING", LocalDateTime.now());

        if (expired.isEmpty())
            return;

        log.info("⏰ Found {} expired reservations", expired.size());

        for (Reservation reservation : expired) {
            try {
                // Update reservation status
                reservation.setStatus("EXPIRED");
                reservation.setUpdatedAt(LocalDateTime.now());
                reservationRepository.save(reservation);

                // Update saga
                var sagaOpt = sagaRepository.findByReservationId(reservation.getId());
                if (sagaOpt.isPresent()) {
                    SagaOrchestration saga = sagaOpt.get();
                    saga.setCurrentStep("ROLLING_BACK");
                    saga.setRollbackReason("reservation_expired");
                    saga.setUpdatedAt(LocalDateTime.now());
                    sagaRepository.save(saga);

                    // Trigger inventory rollback
                    kafkaProducer.publishSagaCompensation(
                            saga.getSagaId(), reservation.getId(),
                            reservation.getEventId(), reservation.getQuantity(),
                            "reservation_expired");

                    saga.setCurrentStep("EXPIRED");
                    saga.setCompletedAt(LocalDateTime.now());
                    saga.setUpdatedAt(LocalDateTime.now());
                    sagaRepository.save(saga);
                }

                // Notify user
                kafkaProducer.publishNotification("RESERVATION_EXPIRED",
                        reservation.getId(), reservation.getUserEmail(),
                        "Event #" + reservation.getEventId(), reservation.getQuantity());

                log.info("⏰ Expired reservation {} → inventory rollback triggered", reservation.getId());

            } catch (Exception e) {
                log.error("❌ Failed to expire reservation {}: {}", reservation.getId(), e.getMessage(), e);
            }
        }
    }
}
