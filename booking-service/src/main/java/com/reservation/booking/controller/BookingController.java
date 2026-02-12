package com.reservation.booking.controller;

import com.reservation.booking.dto.*;
import com.reservation.booking.service.ReservationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequiredArgsConstructor
public class BookingController {

    private final ReservationService reservationService;

    // ==========================================
    // Event endpoints
    // ==========================================

    @GetMapping("/api/events")
    public ResponseEntity<List<EventResponse>> getEvents() {
        return ResponseEntity.ok(reservationService.getEvents());
    }

    @GetMapping("/api/events/{id}")
    public ResponseEntity<EventResponse> getEvent(@PathVariable int id) {
        return reservationService.getEvent(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // ==========================================
    // Reservation endpoints
    // ==========================================

    @PostMapping("/api/reservations")
    public ResponseEntity<?> createReservation(
            @Valid @RequestBody CreateReservationRequest request,
            @RequestHeader(value = "X-Request-ID", required = false) String requestId,
            @RequestHeader(value = "X-Forwarded-For", required = false) String forwardedFor,
            @RequestHeader(value = "User-Agent", required = false) String userAgent) {

        // Set metadata from headers
        if (request.getIdempotencyKey() == null && requestId != null) {
            request.setIdempotencyKey(requestId);
        }
        if (request.getUserIpAddress() == null && forwardedFor != null) {
            request.setUserIpAddress(forwardedFor);
        }
        if (request.getUserAgent() == null && userAgent != null) {
            request.setUserAgent(userAgent);
        }

        try {
            ReservationResponse response = reservationService.createReservation(request);
            log.info("📋 Reservation created: {} for event {}", response.getId(), response.getEventId());
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (RuntimeException e) {
            log.warn("⚠️ Reservation failed: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/api/reservations/{id}")
    public ResponseEntity<ReservationResponse> getReservation(@PathVariable UUID id) {
        return reservationService.getReservation(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // ==========================================
    // Health check
    // ==========================================

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of(
                "service", "booking-service",
                "status", "UP"));
    }
}
