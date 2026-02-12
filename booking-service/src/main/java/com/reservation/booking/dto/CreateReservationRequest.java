package com.reservation.booking.dto;

import jakarta.validation.constraints.*;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CreateReservationRequest {

    @NotNull(message = "event_id is required")
    private Integer eventId;

    @NotBlank(message = "user_email is required")
    @Email(message = "invalid email format")
    private String userEmail;

    @NotNull(message = "quantity is required")
    @Min(value = 1, message = "minimum 1 ticket")
    @Max(value = 10, message = "maximum 10 tickets per reservation")
    private Integer quantity;

    private String idempotencyKey;
    private String userIpAddress;
    private String userAgent;
}
