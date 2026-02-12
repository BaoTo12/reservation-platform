package com.reservation.booking.service;

import com.reservation.booking.dto.*;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Service interface for reservation and event operations.
 */
public interface ReservationService {

    /**
     * Create a new reservation with idempotency support.
     * Flow: validate → idempotency check → reserve inventory (gRPC) → save DB → saga → Kafka
     */
    ReservationResponse createReservation(CreateReservationRequest request);

    /**
     * Get reservation by ID.
     */
    Optional<ReservationResponse> getReservation(UUID id);

    /**
     * Get all upcoming events with real-time availability.
     */
    List<EventResponse> getEvents();

    /**
     * Get single event by ID with real-time availability.
     */
    Optional<EventResponse> getEvent(int eventId);
}
