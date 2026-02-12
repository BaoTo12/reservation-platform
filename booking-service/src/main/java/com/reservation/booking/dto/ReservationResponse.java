package com.reservation.booking.dto;

import lombok.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReservationResponse {
    private UUID id;
    private Integer eventId;
    private String eventName;
    private String userEmail;
    private Integer quantity;
    private Integer totalPriceCents;
    private String currency;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime expiresAt;
    private Long availableTickets;
}
