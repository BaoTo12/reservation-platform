-- ============================================
-- Database Initialization Script
-- Creates separate schemas for each service
-- ============================================

-- Booking Service schema
\i /docker-entrypoint-initdb.d/booking-schema.sql

-- Payment Service schema
\i /docker-entrypoint-initdb.d/payment-schema.sql
