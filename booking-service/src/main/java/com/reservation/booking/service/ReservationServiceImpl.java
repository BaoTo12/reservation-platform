package com.reservation.booking.service;

import com.reservation.booking.dto.*;
import com.reservation.booking.entity.*;
import com.reservation.booking.grpc.InventoryGrpcClient;
import com.reservation.booking.kafka.KafkaProducerService;
import com.reservation.booking.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationServiceImpl implements ReservationService {

    private final ReservationRepository reservationRepository;
    private final EventRepository eventRepository;
    private final SagaRepository sagaRepository;
    private final InventoryGrpcClient inventoryClient;
    private final KafkaProducerService kafkaProducer;
    private final StringRedisTemplate redisTemplate;

    @Value("${reservation.expiration-minutes:15}")
    private int expirationMinutes;

    @Value("${reservation.max-tickets-per-reservation:10}")
    private int maxTicketsPerReservation;

    /**
     * Create a new reservation with idempotency support.
     * Flow: validate → idempotency check → reserve inventory (gRPC) → save to DB →
     * create saga → publish to Kafka
     */
    @Override
    @Transactional
    public ReservationResponse createReservation(CreateReservationRequest request) {
        // 1. Idempotency check
        if (request.getIdempotencyKey() != null) {
            // Redis-based idempotency lock
            String lockKey = "reservation:lock:" + request.getIdempotencyKey();
            Boolean acquired = redisTemplate.opsForValue()
                    .setIfAbsent(lockKey, "locked", Duration.ofMinutes(30));

            if (Boolean.FALSE.equals(acquired)) {
                // Check if reservation already exists
                var existing = reservationRepository.findByIdempotencyKey(request.getIdempotencyKey());
                if (existing.isPresent()) {
                    log.info("🔄 Idempotent replay for key: {}", request.getIdempotencyKey());
                    return toResponse(existing.get());
                }
                throw new RuntimeException("Duplicate request in progress");
            }
        }

        // 2. Validate event
        Event event = eventRepository.findById(request.getEventId())
                .orElseThrow(() -> new RuntimeException("Event not found: " + request.getEventId()));

        if (!"ON_SALE".equals(event.getStatus())) {
            throw new RuntimeException("Event is not available for purchase");
        }

        if (request.getQuantity() > maxTicketsPerReservation) {
            throw new RuntimeException("Maximum " + maxTicketsPerReservation + " tickets per reservation");
        }

        // 3. Reserve inventory via gRPC
        String requestId = UUID.randomUUID().toString();
        var reserveResult = inventoryClient.reserve(event.getId(), request.getQuantity(), requestId);

        if (!reserveResult.success()) {
            throw new RuntimeException("Tickets sold out: " + reserveResult.error());
        }

        // 4. Create reservation
        int totalPrice = event.getPriceCents() * request.getQuantity();
        Reservation reservation = Reservation.builder()
                .eventId(event.getId())
                .userEmail(request.getUserEmail())
                .quantity(request.getQuantity())
                .totalPriceCents(totalPrice)
                .status("PENDING")
                .idempotencyKey(request.getIdempotencyKey())
                .expiresAt(LocalDateTime.now().plusMinutes(expirationMinutes))
                .userIpAddress(request.getUserIpAddress())
                .userAgent(request.getUserAgent())
                .build();

        reservation = reservationRepository.save(reservation);
        log.info("✅ Reservation {} created (event={}, qty={}, expires={})",
                reservation.getId(), event.getId(), request.getQuantity(), reservation.getExpiresAt());

        // 5. Create saga
        SagaOrchestration saga = SagaOrchestration.builder()
                .reservationId(reservation.getId())
                .currentStep("INVENTORY_RESERVED")
                .build();
        sagaRepository.save(saga);

        // 6. Publish to Kafka for Payment Service
        kafkaProducer.publishReservationRequested(
                reservation.getId(), event.getId(), request.getUserEmail(),
                request.getQuantity(), totalPrice);

        // Update saga step
        saga.setCurrentStep("PAYMENT_INITIATED");
        saga.setUpdatedAt(LocalDateTime.now());
        sagaRepository.save(saga);

        ReservationResponse response = toResponse(reservation);
        response.setEventName(event.getName());
        response.setCurrency(event.getCurrency());
        response.setAvailableTickets(reserveResult.remaining());
        return response;
    }

    /**
     * Get reservation by ID
     */
    @Override
    public Optional<ReservationResponse> getReservation(UUID id) {
        return reservationRepository.findById(id).map(this::toResponse);
    }

    /**
     * Get all events with real-time availability from Redis via gRPC
     */
    @Override
    public List<EventResponse> getEvents() {
        return eventRepository.findByEventDateAfterOrderByEventDateAsc(LocalDateTime.now())
                .stream()
                .map(event -> {
                    long available = inventoryClient.getAvailability(event.getId());
                    return EventResponse.builder()
                            .id(event.getId())
                            .name(event.getName())
                            .description(event.getDescription())
                            .eventDate(event.getEventDate())
                            .venue(event.getVenue())
                            .venueAddress(event.getVenueAddress())
                            .totalTickets(event.getTotalTickets())
                            .availableTickets(available >= 0 ? available : (long) event.getTotalTickets())
                            .priceCents(event.getPriceCents())
                            .currency(event.getCurrency())
                            .status(event.getStatus())
                            .build();
                })
                .toList();
    }

    /**
     * Get single event with real-time availability
     */
    @Override
    public Optional<EventResponse> getEvent(int eventId) {
        return eventRepository.findById(eventId).map(event -> {
            long available = inventoryClient.getAvailability(event.getId());
            return EventResponse.builder()
                    .id(event.getId())
                    .name(event.getName())
                    .description(event.getDescription())
                    .eventDate(event.getEventDate())
                    .venue(event.getVenue())
                    .venueAddress(event.getVenueAddress())
                    .totalTickets(event.getTotalTickets())
                    .availableTickets(available >= 0 ? available : (long) event.getTotalTickets())
                    .priceCents(event.getPriceCents())
                    .currency(event.getCurrency())
                    .status(event.getStatus())
                    .build();
        });
    }

    private ReservationResponse toResponse(Reservation r) {
        return ReservationResponse.builder()
                .id(r.getId())
                .eventId(r.getEventId())
                .userEmail(r.getUserEmail())
                .quantity(r.getQuantity())
                .totalPriceCents(r.getTotalPriceCents())
                .status(r.getStatus())
                .createdAt(r.getCreatedAt())
                .expiresAt(r.getExpiresAt())
                .build();
    }
}
