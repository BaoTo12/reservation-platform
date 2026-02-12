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

    provider VARCHAR(50) NOT NULL,
    provider_transaction_id VARCHAR(255) UNIQUE,

    amount_cents INT NOT NULL,
    currency VARCHAR(3) DEFAULT 'VND',

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (
        status IN ('PENDING', 'SUCCESS', 'FAILED', 'REFUNDED')
    ),

    failure_reason TEXT,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_payments_reservation ON payments(reservation_id);
CREATE INDEX idx_payments_provider_txn ON payments(provider_transaction_id);
CREATE INDEX idx_payments_status ON payments(status);
