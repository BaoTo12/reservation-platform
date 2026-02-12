-- ============================================
-- Booking Service Schema
-- Owns: events, reservations, saga_orchestration, event_log
-- ============================================

CREATE SCHEMA IF NOT EXISTS booking;

SET search_path TO booking;

-- ============================================
-- Events Table
-- ============================================
CREATE TABLE events (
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

CREATE INDEX idx_events_date ON events(event_date);
CREATE INDEX idx_events_upcoming ON events(event_date) WHERE event_date > NOW();
CREATE INDEX idx_events_status ON events(status);

-- ============================================
-- Reservations Table
-- ============================================
CREATE TABLE reservations (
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

CREATE INDEX idx_reservations_email ON reservations(user_email);
CREATE INDEX idx_reservations_status ON reservations(status);
CREATE INDEX idx_reservations_expires ON reservations(expires_at) WHERE status = 'PENDING';
CREATE INDEX idx_reservations_event ON reservations(event_id);
CREATE INDEX idx_reservations_idempotency ON reservations(idempotency_key);

-- ============================================
-- Saga Orchestration Table
-- ============================================
CREATE TABLE saga_orchestration (
    saga_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reservation_id UUID NOT NULL REFERENCES reservations(id),

    current_step VARCHAR(50) NOT NULL CHECK (
        current_step IN (
            'STARTED',
            'INVENTORY_RESERVED',
            'PAYMENT_INITIATED',
            'PAYMENT_COMPLETED',
            'PAYMENT_FAILED',
            'ROLLING_BACK',
            'ROLLBACK_COMPLETED',
            'EXPIRED',
            'COMPLETED'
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

CREATE INDEX idx_saga_reservation ON saga_orchestration(reservation_id);
CREATE INDEX idx_saga_step ON saga_orchestration(current_step);

-- ============================================
-- Event Log (Kafka event audit trail)
-- ============================================
CREATE TABLE event_log (
    id BIGSERIAL PRIMARY KEY,
    kafka_topic VARCHAR(100) NOT NULL,
    kafka_partition INT,
    kafka_offset BIGINT,
    event_type VARCHAR(100) NOT NULL,
    aggregate_id UUID,
    payload JSONB NOT NULL,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_event_log_aggregate ON event_log(aggregate_id);
CREATE INDEX idx_event_log_type ON event_log(event_type);

-- ============================================
-- Seed Data: Sample Events
-- ============================================
INSERT INTO events (name, description, event_date, venue, venue_address, total_tickets, price_cents, currency, status, terms_and_conditions, refund_policy) VALUES
(
    'Blackpink Concert 2026',
    'BLACKPINK WORLD TOUR [BORN PINK] in Ho Chi Minh City. Experience the electrifying performance of the world''s biggest K-pop girl group. Featuring hits like "Pink Venom", "Shut Down", and "How You Like That".',
    '2026-05-01 19:00:00',
    'My Dinh National Stadium',
    'Le Duc Tho Street, My Dinh, Nam Tu Liem, Hanoi, Vietnam',
    500,
    1500000,
    'VND',
    'ON_SALE',
    'No refunds after purchase. Tickets are non-transferable. Valid government-issued ID required at entry.',
    'Full refund available if event is cancelled by organizer. No refunds for change of mind.'
),
(
    'Son Tung M-TP: Sky Tour 2026',
    'Son Tung M-TP returns with Sky Tour 2026! The biggest Vietnamese pop star performs his greatest hits including "Hay Trao Cho Anh", "Chay Ngay Di", and brand new unreleased tracks.',
    '2026-06-15 20:00:00',
    'Phu Tho Indoor Stadium',
    '1 Lu Gia Street, Ward 15, District 11, Ho Chi Minh City, Vietnam',
    1000,
    800000,
    'VND',
    'ON_SALE',
    'Gates open 2 hours before show. No outside food or beverages. No professional cameras.',
    'Refund requests must be submitted 7 days before the event.'
),
(
    'Vietnam Tech Conference 2026',
    'The largest technology conference in Southeast Asia. Featuring keynotes from industry leaders, hands-on workshops on AI/ML, Cloud Computing, and DevOps, and networking opportunities with 5000+ developers.',
    '2026-08-20 08:00:00',
    'Saigon Exhibition and Convention Center',
    '799 Nguyen Van Linh, Tan Phu, District 7, Ho Chi Minh City, Vietnam',
    5000,
    500000,
    'VND',
    'ON_SALE',
    'Conference pass includes all keynotes, workshops, and lunch. Separate registration needed for hands-on labs.',
    'Full refund up to 14 days before event. 50% refund up to 7 days before event.'
);
