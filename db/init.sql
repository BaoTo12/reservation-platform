-- ============================================
-- Database Initialization Script
-- Creates separate schemas for each service
-- ============================================

-- Booking Service schema (owns events, reservations, saga, event_log)
\i /docker-entrypoint-initdb.d/booking-schema.sql

-- Payment Service schema (owns payments)
\i /docker-entrypoint-initdb.d/payment-schema.sql

-- Inventory Service schema (owns inventory_audit)
\i /docker-entrypoint-initdb.d/inventory-schema.sql

-- Notification Service: stateless, no database needed
