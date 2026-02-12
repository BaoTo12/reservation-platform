package com.reservation.booking.dto;

import lombok.*;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EventResponse {
    private Integer id;
    private String name;
    private String description;
    private LocalDateTime eventDate;
    private String venue;
    private String venueAddress;
    private Integer totalTickets;
    private Long availableTickets;
    private Integer priceCents;
    private String currency;
    private String status;
}
