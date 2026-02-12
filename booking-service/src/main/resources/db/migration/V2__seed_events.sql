-- =============================================
-- Booking Service - V2: Seed Data
-- Flyway migration
-- Uses ON CONFLICT DO NOTHING in case Docker init already seeded
-- =============================================

INSERT INTO events (name, description, event_date, venue, venue_address, total_tickets, price_cents, currency, status, terms_and_conditions, refund_policy) VALUES
(
    'Blackpink Concert 2026',
    'BLACKPINK WORLD TOUR [BORN PINK] in Ho Chi Minh City. Experience the electrifying performance of the world''s biggest K-pop girl group.',
    '2026-05-01 19:00:00',
    'My Dinh National Stadium',
    'Le Duc Tho Street, My Dinh, Nam Tu Liem, Hanoi, Vietnam',
    500, 1500000, 'VND', 'ON_SALE',
    'No refunds after purchase. Tickets are non-transferable.',
    'Full refund available if event is cancelled by organizer.'
),
(
    'Son Tung M-TP: Sky Tour 2026',
    'Son Tung M-TP returns with Sky Tour 2026! The biggest Vietnamese pop star performs his greatest hits.',
    '2026-06-15 20:00:00',
    'Phu Tho Indoor Stadium',
    '1 Lu Gia Street, Ward 15, District 11, Ho Chi Minh City, Vietnam',
    1000, 800000, 'VND', 'ON_SALE',
    'Gates open 2 hours before show. No outside food or beverages.',
    'Refund requests must be submitted 7 days before the event.'
),
(
    'Vietnam Tech Conference 2026',
    'The largest technology conference in Southeast Asia. AI/ML, Cloud Computing, DevOps workshops and 5000+ developers.',
    '2026-08-20 08:00:00',
    'Saigon Exhibition and Convention Center',
    '799 Nguyen Van Linh, Tan Phu, District 7, Ho Chi Minh City, Vietnam',
    5000, 500000, 'VND', 'ON_SALE',
    'Conference pass includes all keynotes, workshops, and lunch.',
    'Full refund up to 14 days before event. 50% refund up to 7 days before event.'
)
ON CONFLICT DO NOTHING;
