package com.reservation.booking.repository;

import com.reservation.booking.entity.Reservation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ReservationRepository extends JpaRepository<Reservation, UUID> {
    Optional<Reservation> findByIdempotencyKey(String idempotencyKey);

    List<Reservation> findByStatusAndExpiresAtBefore(String status, LocalDateTime expiresAt);

    List<Reservation> findByUserEmail(String userEmail);

    List<Reservation> findByEventIdAndStatus(Integer eventId, String status);
}
