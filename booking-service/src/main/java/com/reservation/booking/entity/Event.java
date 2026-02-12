package com.reservation.booking.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "events", schema = "booking")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "event_date", nullable = false)
    private LocalDateTime eventDate;

    private String venue;

    @Column(name = "venue_address")
    private String venueAddress;

    @Column(name = "total_tickets", nullable = false)
    private Integer totalTickets;

    @Column(name = "price_cents", nullable = false)
    private Integer priceCents;

    @Column(length = 3)
    @Builder.Default
    private String currency = "VND";

    @Column(length = 20)
    @Builder.Default
    private String status = "ON_SALE";

    @Column(name = "terms_and_conditions")
    private String termsAndConditions;

    @Column(name = "refund_policy")
    private String refundPolicy;

    @Column(name = "age_restriction")
    private String ageRestriction;

    @Column(name = "created_at")
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at")
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
