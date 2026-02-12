package com.reservation.booking.repository;

import com.reservation.booking.entity.SagaOrchestration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SagaRepository extends JpaRepository<SagaOrchestration, UUID> {
    Optional<SagaOrchestration> findByReservationId(UUID reservationId);
}
