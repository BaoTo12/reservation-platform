-- ============================================
-- Inventory Service Schema
-- Owns: inventory_audit
-- ============================================

CREATE SCHEMA IF NOT EXISTS inventory;

SET search_path TO inventory;

CREATE TABLE inventory_audit (
    id BIGSERIAL PRIMARY KEY,
    event_id INT NOT NULL,
    operation VARCHAR(20) NOT NULL CHECK (
        operation IN ('RESERVE', 'RELEASE', 'RESYNC', 'ROLLBACK')
    ),
    quantity INT NOT NULL,
    available_before INT,
    available_after INT,
    reservation_id UUID,
    reason TEXT,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_inventory_audit_event ON inventory_audit(event_id);
CREATE INDEX idx_inventory_audit_reservation ON inventory_audit(reservation_id);
CREATE INDEX idx_inventory_audit_created ON inventory_audit(created_at);
