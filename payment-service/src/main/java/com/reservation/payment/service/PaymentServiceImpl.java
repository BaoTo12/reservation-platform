package com.reservation.payment.service;

import com.reservation.payment.entity.Payment;
import com.reservation.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

/**
 * Mock payment processor.
 * Simulates real payment gateway with configurable success rate and processing
 * delay.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements PaymentService {

    private final PaymentRepository paymentRepository;
    private final Random random = new Random();

    @Value("${payment.success-rate:80}")
    private int successRate;

    @Value("${payment.processing-delay-ms:500}")
    private int processingDelayMs;

    @Override
    @Transactional
    public Payment processPayment(UUID reservationId, int amountCents, String userEmail, String idempotencyKey) {
        // 1. Idempotency check
        if (idempotencyKey != null) {
            var existing = paymentRepository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                log.info("🔄 Idempotent replay for payment key: {}", idempotencyKey);
                return existing.get();
            }
        }

        // 2. Check if payment already exists for this reservation
        var existingPayment = paymentRepository.findByReservationId(reservationId);
        if (existingPayment.isPresent()) {
            log.info("🔄 Payment already exists for reservation {}: {}", reservationId,
                    existingPayment.get().getStatus());
            return existingPayment.get();
        }

        // 3. Create payment record
        String providerTxId = "MOCK_" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        Payment payment = Payment.builder()
                .reservationId(reservationId)
                .amountCents(amountCents)
                .status("PROCESSING")
                .providerTransactionId(providerTxId)
                .idempotencyKey(idempotencyKey)
                .build();

        payment = paymentRepository.save(payment);
        log.info("💳 Processing payment {} for reservation {} (amount={} cents)", payment.getId(), reservationId,
                amountCents);

        // 4. Simulate payment processing delay
        try {
            Thread.sleep(processingDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // 5. Mock payment decision (configurable success rate)
        boolean success = random.nextInt(100) < successRate;

        if (success) {
            payment.setStatus("SUCCESS");
            payment.setCompletedAt(LocalDateTime.now());
            log.info("✅ Payment {} SUCCEEDED (provider_tx={})", payment.getId(), providerTxId);
        } else {
            payment.setStatus("FAILED");
            payment.setFailureReason("mock_payment_declined");
            payment.setCompletedAt(LocalDateTime.now());
            log.info("❌ Payment {} FAILED (mock decline)", payment.getId());
        }

        payment.setUpdatedAt(LocalDateTime.now());
        return paymentRepository.save(payment);
    }

    @Override
    public Optional<Payment> getPaymentByReservationId(UUID reservationId) {
        return paymentRepository.findByReservationId(reservationId);
    }

    @Override
    public Optional<Payment> getPayment(UUID paymentId) {
        return paymentRepository.findById(paymentId);
    }
}
