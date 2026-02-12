-- =============================================
-- Booking Service - V1: Initial Schema
-- Flyway migration
-- Uses IF NOT EXISTS because Docker init may create tables first
-- =============================================

-- Events Table
CREATE TABLE IF NOT EXISTS events (
    id SERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    event_date TIMESTAMP NOT NULL,
    venue VARCHAR(255),
    venue_address TEXT,
    total_tickets INT NOT NULL CHECK (total_tickets > 0),
    price_cents INT NOT NULL CHECK (price_cents > 0),
    currency VARCHAR(3) DEFAULT 'VND',
    status VARCHAR(20) DEFAULT 'ON_SALE' CHECK (
        status IN ('ON_SALE', 'SOLD_OUT', 'UPCOMING', 'CANCELLED')
    ),
    terms_and_conditions TEXT,
    refund_policy TEXT,
    age_restriction VARCHAR(50),
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_events_date ON events(event_date);
CREATE INDEX IF NOT EXISTS idx_events_status ON events(status);

-- Reservations Table
CREATE TABLE IF NOT EXISTS reservations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id INT NOT NULL REFERENCES events(id),
    user_email VARCHAR(255) NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0 AND quantity <= 10),
    total_price_cents INT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (
        status IN ('PENDING', 'CONFIRMED', 'FAILED', 'CANCELLED', 'EXPIRED')
    ),
    idempotency_key VARCHAR(64) UNIQUE,
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW(),
    expires_at TIMESTAMP,
    user_ip_address VARCHAR(45),
    user_agent TEXT
);

CREATE INDEX IF NOT EXISTS idx_reservations_email ON reservations(user_email);
CREATE INDEX IF NOT EXISTS idx_reservations_status ON reservations(status);
CREATE INDEX IF NOT EXISTS idx_reservations_expires ON reservations(expires_at) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_reservations_event ON reservations(event_id);
CREATE INDEX IF NOT EXISTS idx_reservations_idempotency ON reservations(idempotency_key);

-- Saga Orchestration Table
CREATE TABLE IF NOT EXISTS saga_orchestration (
    saga_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reservation_id UUID NOT NULL REFERENCES reservations(id),
    current_step VARCHAR(50) NOT NULL CHECK (
        current_step IN (
            'STARTED', 'INVENTORY_RESERVED', 'PAYMENT_INITIATED',
            'PAYMENT_COMPLETED', 'PAYMENT_FAILED', 'ROLLING_BACK',
            'ROLLBACK_COMPLETED', 'EXPIRED', 'COMPLETED'
        )
    ),
    rollback_reason TEXT,
    compensations_executed JSONB DEFAULT '[]'::jsonb,
    retry_count INT DEFAULT 0,
    max_retries INT DEFAULT 3,
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW(),
    completed_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_saga_reservation ON saga_orchestration(reservation_id);
CREATE INDEX IF NOT EXISTS idx_saga_step ON saga_orchestration(current_step);

-- Event Log (Kafka audit trail)
CREATE TABLE IF NOT EXISTS event_log (
    id BIGSERIAL PRIMARY KEY,
    kafka_topic VARCHAR(100) NOT NULL,
    kafka_partition INT,
    kafka_offset BIGINT,
    event_type VARCHAR(100) NOT NULL,
    aggregate_id UUID,
    payload JSONB NOT NULL,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_event_log_aggregate ON event_log(aggregate_id);
CREATE INDEX IF NOT EXISTS idx_event_log_type ON event_log(event_type);
