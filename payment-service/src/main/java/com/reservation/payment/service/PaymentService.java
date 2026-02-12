package com.reservation.payment.service;

import com.reservation.payment.entity.Payment;
import java.util.Optional;
import java.util.UUID;

/**
 * Service interface for payment processing operations.
 */
public interface PaymentService {

    /**
     * Process a payment for a reservation.
     * Uses mock payment provider (configurable success rate).
     */
    Payment processPayment(UUID reservationId, int amountCents, String userEmail, String idempotencyKey);

    /**
     * Get payment by reservation ID.
     */
    Optional<Payment> getPaymentByReservationId(UUID reservationId);

    /**
     * Get payment by ID.
     */
    Optional<Payment> getPayment(UUID paymentId);
}
