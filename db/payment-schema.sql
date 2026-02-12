-- ============================================
-- Payment Service Schema
-- Owns: payments
-- ============================================

CREATE SCHEMA IF NOT EXISTS payment;

SET search_path TO payment;

-- ============================================
-- Payments Table
-- ============================================
CREATE TABLE payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reservation_id UUID NOT NULL,
    amount_cents INT NOT NULL,
    currency VARCHAR(3) DEFAULT 'VND',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (
        status IN ('PENDING', 'PROCESSING', 'SUCCESS', 'FAILED', 'REFUNDED')
    ),
    provider_transaction_id VARCHAR(255) UNIQUE,
    payment_method VARCHAR(30) DEFAULT 'MOCK_CARD',
    failure_reason TEXT,
    idempotency_key VARCHAR(64) UNIQUE,
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW(),
    completed_at TIMESTAMP
);

CREATE INDEX idx_payments_reservation ON payments(reservation_id);
CREATE INDEX idx_payments_provider_txn ON payments(provider_transaction_id);
CREATE INDEX idx_payments_status ON payments(status);
CREATE INDEX idx_payments_idempotency ON payments(idempotency_key);
