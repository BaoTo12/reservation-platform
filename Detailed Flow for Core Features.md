🎯 1. Ticket Reservation Flow (予約フロー)Flow 1.1: Successful Reservation (Happy Path)
```java
┌─────────────────────────────────────────────────────────────────────┐
│ ACTOR: User                                                         │
│ GOAL: Reserve 2 tickets for Blackpink concert                      │
│ PRECONDITION: Event has 500 available tickets                      │
└─────────────────────────────────────────────────────────────────────┘

STEP 1: User Initiates Reservation
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Action:
  - Clicks "Reserve Ticket" button on event detail page
  - Browser generates idempotency_key (UUID v4)
  
Client Request:
  POST /api/reservations
  {
    "event_id": 1,
    "user_email": "bao@example.com",
    "quantity": 2,
    "idempotency_key": "550e8400-e29b-41d4-a716-446655440000"
  }

↓

STEP 2: API Gateway Receives Request
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
NGINX/Gateway Actions:
  2.1. Check rate limit in Redis
       Key: ratelimit:192.168.1.1:202502121030
       Action: INCR key
       If count > 100: Return 429 Too Many Requests
       
  2.2. Generate trace_id for request tracking
       trace_id: "trace-abc123"
       
  2.3. Add headers:
       X-Trace-ID: trace-abc123
       X-Forwarded-For: 192.168.1.1
       
  2.4. Route to Booking Service (port 8082)

↓

STEP 3: Booking Service - Request Validation
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Booking Service Actions:
  3.1. Validate request body schema
       - event_id: integer, required
       - user_email: valid email format
       - quantity: integer, 1-10 range
       - idempotency_key: UUID format
       
       If validation fails: Return 400 Bad Request
       
  3.2. Check event exists in PostgreSQL
       Query: SELECT * FROM events WHERE id = 1
       
       If not found: Return 404 Not Found
       
  3.3. Check event status
       - If event_date < NOW(): Return 400 "Event already started"
       - If event cancelled: Return 400 "Event cancelled"
       
  3.4. Check price calculation
       total_price = event.price_cents × quantity
       Store for later: total_price = 1,500,000 × 2 = 3,000,000 VND

↓

STEP 4: Idempotency Check
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Booking Service Actions:
  4.1. Check Redis for existing reservation
       Key: reservation:lock:550e8400-e29b-41d4-a716-446655440000
       Command: GET reservation:lock:{idempotency_key}
       
  4.2. If key exists:
       - Retrieve reservation_id from value
       - Query PostgreSQL: SELECT * FROM reservations WHERE id = {reservation_id}
       - Return existing reservation (HTTP 200)
       - STOP FLOW (idempotent behavior)
       
  4.3. If key doesn't exist:
       - Continue to Step 5

↓

STEP 5: Inventory Reservation (CRITICAL - Atomic Operation)
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Booking Service → Inventory Service Communication:
  5.1. Booking Service calls Inventory Service
       Request: POST http://inventory-service:8081/internal/inventory/reserve
       Body: {
         "event_id": 1,
         "quantity": 2,
         "request_id": "trace-abc123"  // For logging correlation
       }

Inventory Service Actions:
  5.2. Execute atomic decrement in Redis
       Key: event:1:available_tickets
       Command: DECRBY event:1:available_tickets 2
       
       Current value: 500
       After DECRBY: 498
       
  5.3. Check result value
       If result < 0:
         - Tickets oversold (shouldn't happen but safety check)
         - Execute immediate rollback: INCRBY event:1:available_tickets 2
         - Return response: { "success": false, "error": "sold_out" }
         - Booking Service receives this and returns 409 Conflict
         - STOP FLOW
         
       If result >= 0:
         - Reservation successful
         - Log: "Reserved 2 tickets for event 1, remaining: 498"
         - Return response: { "success": true, "remaining": 498 }

↓

STEP 6: Create Reservation Record
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Booking Service Actions:
  6.1. Generate reservation UUID
       reservation_id = UUID.randomUUID()
       Example: "a1b2c3d4-e5f6-7890-abcd-ef1234567890"
       
  6.2. Calculate expiration time
       expires_at = NOW() + 15 minutes
       
  6.3. Begin PostgreSQL transaction
       BEGIN;
       
  6.4. Insert reservation record
       INSERT INTO reservations (
         id, event_id, user_email, quantity,
         total_price_cents, status, idempotency_key,
         expires_at, user_ip_address, created_at
       ) VALUES (
         'a1b2c3d4-...',
         1,
         'bao@example.com',
         2,
         3000000,
         'PENDING',
         '550e8400-...',
         '2025-02-12T10:45:00Z',
         '192.168.1.1',
         NOW()
       );
       
  6.5. Create saga orchestration record
       INSERT INTO saga_orchestration (
         saga_id, reservation_id, current_step, created_at
       ) VALUES (
         UUID.randomUUID(),
         'a1b2c3d4-...',
         'INVENTORY_RESERVED',
         NOW()
       );
       
  6.6. Set idempotency lock in Redis
       Command: SET reservation:lock:550e8400-... 'a1b2c3d4-...' EX 900
       TTL: 15 minutes (900 seconds)
       
  6.7. Add to active reservations (for expiration tracking)
       Command: ZADD event:1:active_reservations 1707741000 'a1b2c3d4-...'
       Score: Unix timestamp of expires_at
       
  6.8. Commit PostgreSQL transaction
       COMMIT;

↓

STEP 7: Publish Event to Kafka
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Booking Service Actions:
  7.1. Construct Kafka message
       Topic: reservation.requested
       Key: event_id (for partition routing)
       Value: {
         "reservation_id": "a1b2c3d4-...",
         "saga_id": "s1s2s3s4-...",
         "event_id": 1,
         "user_email": "bao@example.com",
         "quantity": 2,
         "total_price_cents": 3000000,
         "idempotency_key": "550e8400-...",
         "timestamp": "2025-02-12T10:30:00Z",
         "trace_id": "trace-abc123"
       }
       
  7.2. Publish to Kafka with acknowledgment
       Producer config: acks=all (wait for all replicas)
       
  7.3. Wait for Kafka confirmation (async, non-blocking)
       If Kafka publish fails:
         - Log error
         - Retry up to 3 times
         - If still fails: System continues (payment will be initiated by webhook)

↓

STEP 8: Return Response to User
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Booking Service Actions:
  8.1. Generate Stripe checkout URL
       payment_url = "https://checkout.stripe.com/pay/cs_test_abc123..."
       
  8.2. Construct response
       {
         "reservation_id": "a1b2c3d4-...",
         "status": "PENDING",
         "event": {
           "id": 1,
           "name": "Blackpink Concert 2025",
           "date": "2025-05-01T19:00:00Z",
           "venue": "My Dinh Stadium"
         },
         "quantity": 2,
         "total_price_cents": 3000000,
         "currency": "VND",
         "expires_at": "2025-02-12T10:45:00Z",
         "payment_url": "https://checkout.stripe.com/...",
         "created_at": "2025-02-12T10:30:00Z"
       }
       
  8.3. Return HTTP 201 Created
  
  8.4. Log success
       "Reservation a1b2c3d4 created for event 1, trace_id: trace-abc123"

↓

STEP 9: User Redirected to Payment
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Action:
  - Browser redirects to payment_url
  - User enters card details on Stripe checkout page
  - (Payment processing happens in separate flow - see Flow 2)

┌─────────────────────────────────────────────────────────────────────┐
│ END OF SUCCESSFUL RESERVATION FLOW                                  │
│ RESULT: Tickets reserved, inventory decremented, payment pending    │
│ NEXT STEP: User completes payment (see Payment Flow)                │
└─────────────────────────────────────────────────────────────────────┘
```


Flow 1.2: Reservation Failure - Sold Out (競合失敗)

```java
┌─────────────────────────────────────────────────────────────────────┐
│ SCENARIO: 10,000 users trying to buy last 500 tickets              │
│ FOCUS: Race condition prevention                                   │
└─────────────────────────────────────────────────────────────────────┘

STEP 1-4: Same as Happy Path
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
(Request validation, idempotency check passes)

↓

STEP 5: Inventory Reservation Attempt (RACE CONDITION SCENARIO)
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

Current State:
  - Redis: event:1:available_tickets = 1 (only 1 ticket left)
  - 1000 users simultaneously send request for 2 tickets each

Concurrent Execution (Atomic in Redis):
  User A Request: DECRBY event:1:available_tickets 2
    Redis processes: 1 - 2 = -1
    Returns: -1
    
  User B Request: DECRBY event:1:available_tickets 2
    Redis queues this (single-threaded event loop)
    Waits for User A command to complete
    Then processes: -1 - 2 = -3
    Returns: -3
    
  ... (remaining 998 users all get negative values)

Inventory Service Processing (User A):
  5.1. Receive DECRBY result: -1
  
  5.2. Detect overselling condition (result < 0)
  
  5.3. IMMEDIATE ROLLBACK (compensating transaction)
       Command: INCRBY event:1:available_tickets 2
       Result: -1 + 2 = 1 (restored)
       
  5.4. Return error to Booking Service
       {
         "success": false,
         "error": "sold_out",
         "available": 0,  // Don't expose negative numbers to user
         "request_id": "trace-abc123"
       }

↓

STEP 6: Booking Service Handles Sold Out
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
  6.1. Receive error from Inventory Service
  
  6.2. Do NOT create reservation record in PostgreSQL
  
  6.3. Do NOT set Redis idempotency lock
  
  6.4. Log event
       "Reservation failed for event 1: sold_out, trace_id: trace-abc123"
       
  6.5. Return HTTP 409 Conflict to user
       {
         "error": "sold_out",
         "message": "Sorry, this event is sold out",
         "available_tickets": 0,
         "event_id": 1
       }

↓

STEP 7: User Sees Error
━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Experience:
  - Browser receives 409 response
  - Display message: "Sorry, this event is sold out"
  - Show button: "Notify me if tickets become available"

┌─────────────────────────────────────────────────────────────────────┐
│ KEY INSIGHT: Redis DECRBY is atomic                                 │
│ Even with 10,000 concurrent requests, only 500 succeed              │
│ No database locks needed - Redis event loop handles serialization   │
└─────────────────────────────────────────────────────────────────────┘
```


Flow 1.3: Idempotency - Duplicate Request (重複リクエスト)


```java
┌─────────────────────────────────────────────────────────────────────┐
│ SCENARIO: User double-clicks "Reserve" button                       │
│ GOAL: Prevent duplicate charge and inventory deduction             │
└─────────────────────────────────────────────────────────────────────┘

TIMELINE:
  T+0ms:  First click (Request A) sent
  T+200ms: Second click (Request B) sent (user impatient)
  T+300ms: Request A reaches Step 4 (idempotency check)
  T+350ms: Request B reaches Step 4 (idempotency check)

Request A Flow:
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
STEP 1-3: Validation passes

STEP 4: Idempotency Check (T+300ms)
  4.1. Check Redis: GET reservation:lock:550e8400-...
       Result: (nil) - key doesn't exist yet
       
  4.2. Continue to inventory reservation

STEP 5: Inventory Reserved (T+320ms)
  Redis: DECRBY event:1:available_tickets 2
  Result: 498

STEP 6: Create Reservation (T+340ms)
  6.1. Insert into PostgreSQL
       reservation_id: a1b2c3d4-...
       
  6.2. Set Redis lock (T+345ms)
       SET reservation:lock:550e8400-... 'a1b2c3d4-...' EX 900
       ✅ Lock acquired

STEP 7: Return response to user (T+360ms)

Request B Flow (50ms behind):
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
STEP 1-3: Validation passes

STEP 4: Idempotency Check (T+350ms)
  4.1. Check Redis: GET reservation:lock:550e8400-...
       Result: 'a1b2c3d4-...' ✅ Key exists!
       
  4.2. Retrieve existing reservation from PostgreSQL
       Query: SELECT * FROM reservations WHERE id = 'a1b2c3d4-...'
       
  4.3. Return existing reservation (HTTP 200, not 201)
       {
         "reservation_id": "a1b2c3d4-...",
         "status": "PENDING",
         "message": "Reservation already exists",
         ...same response as Request A...
       }
       
  4.4. STOP - do NOT call Inventory Service
  4.5. STOP - do NOT create new database record
  4.6. STOP - do NOT decrement inventory again

User Experience:
  - Both requests return same reservation_id
  - Only 2 tickets deducted (not 4)
  - Only 1 payment session created

┌─────────────────────────────────────────────────────────────────────┐
│ KEY INSIGHT: Redis lock prevents duplicate inventory deduction      │
│ Even if requests arrive milliseconds apart, idempotency is guaranteed│
└─────────────────────────────────────────────────────────────────────┘
```

🎯 2. Payment Processing Flow (支払いフロー)
Flow 2.1: Successful Payment (Happy Path)

```java
┌─────────────────────────────────────────────────────────────────────┐
│ PRECONDITION: User has PENDING reservation a1b2c3d4-...            │
│ ACTOR: User completes payment on Stripe checkout page              │
└─────────────────────────────────────────────────────────────────────┘

STEP 1: User Submits Payment
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Action:
  - Enters card details on Stripe checkout page
  - Clicks "Pay 3,000,000 VND"
  
Stripe Processing:
  - Validates card
  - Attempts charge
  - Creates charge object: ch_1ABC2DEF3GHI...

↓

STEP 2: Stripe Redirects User Back
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Stripe Action:
  - Redirects to: https://yourapp.com/payment/success?session_id=cs_test_...
  
User sees:
  - "Processing payment..." loading screen

↓

STEP 3: Payment Service Receives Kafka Event
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
(This happens in parallel with user redirect)

Kafka Consumer (Payment Service):
  3.1. Consume message from topic: reservation.requested
       {
         "reservation_id": "a1b2c3d4-...",
         "total_price_cents": 3000000,
         "user_email": "bao@example.com",
         ...
       }
       
  3.2. Query Stripe API for payment status
       GET https://api.stripe.com/v1/checkout/sessions/{session_id}
       
  3.3. Receive response from Stripe
       {
         "id": "cs_test_abc123",
         "payment_status": "paid",
         "amount_total": 3000000,
         "payment_intent": "pi_xyz789"
       }

↓

STEP 4: Payment Service Records Payment
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Payment Service Actions:
  4.1. Begin PostgreSQL transaction
       BEGIN;
       
  4.2. Insert payment record
       INSERT INTO payments (
         id, reservation_id, provider, provider_transaction_id,
         amount_cents, currency, status, created_at
       ) VALUES (
         UUID.randomUUID(),
         'a1b2c3d4-...',
         'stripe',
         'ch_1ABC2DEF3GHI...',
         3000000,
         'VND',
         'SUCCESS',
         NOW()
       );
       
  4.3. Commit transaction
       COMMIT;

↓

STEP 5: Payment Service Publishes Success Event
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Payment Service Actions:
  5.1. Construct Kafka message
       Topic: payment.result
       Key: reservation_id (for partition routing)
       Value: {
         "reservation_id": "a1b2c3d4-...",
         "payment_id": "pay-uuid-...",
         "status": "SUCCESS",
         "provider": "stripe",
         "provider_transaction_id": "ch_1ABC2DEF3GHI...",
         "amount_cents": 3000000,
         "timestamp": "2025-02-12T10:32:00Z"
       }
       
  5.2. Publish to Kafka with acks=all
  
  5.3. Log success
       "Payment successful for reservation a1b2c3d4, trace_id: trace-abc123"

↓

STEP 6: Booking Service Consumes Payment Success
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Kafka Consumer (Booking Service):
  6.1. Consume message from topic: payment.result
  
  6.2. Begin PostgreSQL transaction
       BEGIN;
       
  6.3. Update reservation status
       UPDATE reservations
       SET status = 'CONFIRMED',
           updated_at = NOW()
       WHERE id = 'a1b2c3d4-...';
       
  6.4. Update saga orchestration
       UPDATE saga_orchestration
       SET current_step = 'COMPLETED',
           completed_at = NOW()
       WHERE reservation_id = 'a1b2c3d4-...';
       
  6.5. Remove from active reservations tracking
       Redis: ZREM event:1:active_reservations 'a1b2c3d4-...'
       
  6.6. Commit transaction
       COMMIT;
       
  6.7. Publish notification event
       Topic: notification.send
       Payload: {
         "type": "RESERVATION_CONFIRMED",
         "reservation_id": "a1b2c3d4-...",
         "user_email": "bao@example.com"
       }

↓

STEP 7: Notification Service Sends Confirmation Email
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Kafka Consumer (Notification Service):
  7.1. Consume message from notification.send topic
  
  7.2. Generate QR code for ticket
       QR Data: "RESERVATION:a1b2c3d4-...:EVENT:1"
       
  7.3. Construct email
       To: bao@example.com
       Subject: "Your Blackpink Concert Tickets are Confirmed!"
       Body:
         - Event details
         - QR code image
         - Total amount paid
         - Terms and conditions
         
  7.4. Send via AWS SES (or email provider)
       If send fails:
         - Retry 3 times with exponential backoff
         - If still fails: Log error, alert administrator
         - (Don't block confirmation - email delivery is not critical)
         
  7.5. Log email sent
       "Confirmation email sent to bao@example.com for reservation a1b2c3d4"

↓

STEP 8: User Sees Confirmation
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Experience:
  - Redirect completes: "Payment successful!"
  - Shows confirmation page with:
    - Reservation ID
    - QR code
    - Event details
    - Download ticket button
  - Receives email within 30 seconds

┌─────────────────────────────────────────────────────────────────────┐
│ END OF SUCCESSFUL PAYMENT FLOW                                      │
│ RESULT: Reservation confirmed, payment recorded, email sent         │
│ INVENTORY: Remains decremented (tickets permanently sold)            │
└─────────────────────────────────────────────────────────────────────┘
```

Flow 2.2: Payment Failure - Saga Rollback (失敗とロールバック)

```java
┌─────────────────────────────────────────────────────────────────────┐
│ SCENARIO: User's card is declined                                   │
│ GOAL: Restore inventory, update reservation status, notify user     │
│ PATTERN: Saga compensating transaction                              │
└─────────────────────────────────────────────────────────────────────┘

STEP 1: User Submits Payment
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Action:
  - Enters card details
  - Clicks "Pay"

Stripe Processing:
  - Validates card
  - Attempts charge
  - **FAILS: insufficient_funds**

↓

STEP 2: Stripe Returns Error
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Stripe Response:
  {
    "error": {
      "code": "card_declined",
      "decline_code": "insufficient_funds",
      "message": "Your card has insufficient funds."
    }
  }
  
Stripe redirects user to:
  https://yourapp.com/payment/failed?session_id=cs_test_...

↓

STEP 3: Payment Service Detects Failure
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Payment Service Actions:
  3.1. Query Stripe API for session status
       GET https://api.stripe.com/v1/checkout/sessions/{session_id}
       Response: { "payment_status": "unpaid" }
       
  3.2. Begin PostgreSQL transaction
       BEGIN;
       
  3.3. Insert payment record (status: FAILED)
       INSERT INTO payments (
         id, reservation_id, provider,
         amount_cents, status, failure_reason, created_at
       ) VALUES (
         UUID.randomUUID(),
         'a1b2c3d4-...',
         'stripe',
         3000000,
         'FAILED',
         'card_declined: insufficient_funds',
         NOW()
       );
       
  3.4. Commit transaction
       COMMIT;

↓

STEP 4: Payment Service Publishes Failure Event
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Payment Service Actions:
  4.1. Construct Kafka message
       Topic: payment.result
       Key: reservation_id
       Value: {
         "reservation_id": "a1b2c3d4-...",
         "status": "FAILED",
         "failure_reason": "card_declined: insufficient_funds",
         "amount_cents": 3000000,
         "timestamp": "2025-02-12T10:32:00Z"
       }
       
  4.2. Publish to Kafka
  
  4.3. Log failure
       "Payment failed for reservation a1b2c3d4: card_declined"

↓

STEP 5: Booking Service Initiates Saga Rollback
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Kafka Consumer (Booking Service):
  5.1. Consume payment.result message (status: FAILED)
  
  5.2. Begin PostgreSQL transaction
       BEGIN;
       
  5.3. Update reservation status
       UPDATE reservations
       SET status = 'FAILED',
           updated_at = NOW()
       WHERE id = 'a1b2c3d4-...';
       
  5.4. Update saga orchestration
       UPDATE saga_orchestration
       SET current_step = 'ROLLING_BACK',
           rollback_reason = 'payment_failed: card_declined',
           updated_at = NOW()
       WHERE reservation_id = 'a1b2c3d4-...';
       
  5.5. Commit transaction
       COMMIT;
       
  5.6. Publish compensation event to Kafka
       Topic: saga.compensation
       Key: saga_id
       Value: {
         "saga_id": "s1s2s3s4-...",
         "reservation_id": "a1b2c3d4-...",
         "compensation_type": "INVENTORY_ROLLBACK",
         "event_id": 1,
         "quantity": 2,
         "reason": "payment_failed",
         "timestamp": "2025-02-12T10:32:05Z"
       }

↓

STEP 6: Inventory Service Executes Compensation
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Kafka Consumer (Inventory Service):
  6.1. Consume saga.compensation message
  
  6.2. Execute atomic inventory restoration
       Redis Command: INCRBY event:1:available_tickets 2
       
       Before: 498
       After: 500
       
  6.3. Verify result
       If INCR succeeds:
         - Log: "Inventory restored for reservation a1b2c3d4: +2 tickets"
       
       If INCR fails (Redis down):
         - Retry 3 times with exponential backoff
         - If still fails: Publish alert to monitoring system
         
  6.4. Publish rollback confirmation
       Topic: saga.compensation.completed
       Value: {
         "saga_id": "s1s2s3s4-...",
         "compensation_type": "INVENTORY_ROLLBACK",
         "status": "SUCCESS",
         "restored_quantity": 2,
         "timestamp": "2025-02-12T10:32:06Z"
       }

↓

STEP 7: Booking Service Completes Saga
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Kafka Consumer (Booking Service):
  7.1. Consume saga.compensation.completed message
  
  7.2. Update saga orchestration
       UPDATE saga_orchestration
       SET current_step = 'ROLLBACK_COMPLETED',
           compensations_executed = JSONB_SET(
             compensations_executed,
             '{inventory_rollback}',
             '{"executed_at": "2025-02-12T10:32:06Z", "status": "SUCCESS"}'
           ),
           completed_at = NOW()
       WHERE saga_id = 's1s2s3s4-...';
       
  7.3. Remove from active reservations
       Redis: ZREM event:1:active_reservations 'a1b2c3d4-...'
       
  7.4. Publish notification event
       Topic: notification.send
       Value: {
         "type": "PAYMENT_FAILED",
         "reservation_id": "a1b2c3d4-...",
         "user_email": "bao@example.com",
         "failure_reason": "card_declined: insufficient_funds"
       }

↓

STEP 8: Notification Service Sends Failure Email
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Notification Service Actions:
  8.1. Construct email
       To: bao@example.com
       Subject: "Payment Failed - Blackpink Concert"
       Body:
         - "Your payment could not be processed"
         - Reason: "Insufficient funds"
         - "Your reservation has been cancelled"
         - "Tickets have been released back to inventory"
         - Link to try again
         
  8.2. Send email (best-effort, no retry)
  
  8.3. Log email sent

↓

STEP 9: User Sees Failure Page
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
User Experience:
  - Redirect to failure page
  - Message: "Payment failed: Insufficient funds"
  - Button: "Try again with different card"
  - Tickets are now available for others to purchase

┌─────────────────────────────────────────────────────────────────────┐
│ KEY INSIGHT: Saga Pattern Implementation                             │
│ 1. Forward transaction: Reserve inventory → Process payment         │
│ 2. Compensating transaction: Restore inventory ← Payment failed     │
│ 3. Each step logged in saga_orchestration table                     │
│ 4. Idempotent: Can replay compensation without side effects         │
└─────────────────────────────────────────────────────────────────────┘

CRITICAL TIMING:
  - Payment failure detected: T+0ms
  - Saga rollback initiated: T+50ms
  - Inventory restored: T+100ms
  - Total rollback time: ~100ms

FAILURE SCENARIOS HANDLED:
  ✅ Redis down during rollback → Retry mechanism
  ✅ Kafka message lost → Idempotent replay
  ✅ Partial compensation → Tracked in compensations_executed JSONB
  ✅ Multiple rollback attempts → Redis INCR is idempotent if we track state
```

🎯 3. Reservation Expiration Flow (有効期限切れフロー)Flow 3.1: Automatic Expiration Handling

```java
┌─────────────────────────────────────────────────────────────────────┐
│ SCENARIO: User reserved tickets but didn't complete payment         │
│ TRIGGER: Background job runs every 30 seconds                       │
│ GOAL: Automatically cancel expired reservations and restore inventory│
└─────────────────────────────────────────────────────────────────────┘

BACKGROUND JOB EXECUTION (Runs in Booking Service)
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

STEP 1: Job Triggers (Every 30 Seconds)
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Scheduler (Cron/Timer):
  - Trigger time: T = 10:35:00
  - Last run: T - 30 seconds
  
Job Actions:
  1.1. Log start
       "Starting expiration check job at 2025-02-12T10:35:00Z"

↓

STEP 2: Query Expired Reservations
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
PostgreSQL Query:
  SELECT id, event_id, quantity, user_email
  FROM reservations
  WHERE status = 'PENDING'
    AND expires_at < NOW()
  LIMIT 1000;  -- Process in batches to avoid overwhelming system
  
Result Example:
  [
    {
      "id": "expired-1-...",
      "event_id": 1,
      "quantity": 2,
      "user_email": "user1@example.com"
    },
    {
      "id": "expired-2-...",
      "event_id": 1,
      "quantity": 3,
      "user_email": "user2@example.com"
    },
    ... (50 total expired reservations found)
  ]

↓

STEP 3: Process Each Expired Reservation
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
For Each Reservation (Parallel Processing):

  3.1. Begin PostgreSQL transaction
       BEGIN;
       
  3.2. Update reservation status (Optimistic Locking)
       UPDATE reservations
       SET status = 'EXPIRED',
           updated_at = NOW()
       WHERE id = 'expired-1-...'
         AND status = 'PENDING';  -- Only update if still PENDING
       
       If affected_rows = 0:
         - Reservation already processed (race condition with payment)
         - ROLLBACK and skip to next reservation
         
       If affected_rows = 1:
         - Continue to 3.3
         
  3.3. Update saga orchestration
       UPDATE saga_orchestration
       SET current_step = 'EXPIRED',
           rollback_reason = 'reservation_timeout',
           updated_at = NOW()
       WHERE reservation_id = 'expired-1-...';
       
  3.4. Commit transaction
       COMMIT;
       
  3.5. Publish compensation event to Kafka
       Topic: saga.compensation
       Value: {
         "saga_id": "saga-uuid-...",
         "reservation_id": "expired-1-...",
         "compensation_type": "INVENTORY_ROLLBACK",
         "event_id": 1,
         "quantity": 2,
         "reason": "reservation_expired",
         "timestamp": "2025-02-12T10:35:01Z"
       }
       
  3.6. Remove from Redis sorted set
       Command: ZREM event:1:active_reservations 'expired-1-...'
       
  3.7. Delete idempotency lock
       Command: DEL reservation:lock:{idempotency_key}
       (Allow user to reserve again if they want)

↓

STEP 4: Inventory Service Restores Tickets
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Kafka Consumer (Inventory Service):
  4.1. Consume saga.compensation messages (batch of 50)
  
  4.2. For each message, restore inventory
       Redis: INCRBY event:1:available_tickets 2
       
  4.3. Log each restoration
       "Restored 2 tickets for event 1 (expired reservation expired-1-...)"
       
  4.4. Publish confirmation (optional)

↓

STEP 5: Notification Service Sends Expiration Email
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
(Optional - Nice to Have Feature)

Notification Service Actions:
  5.1. Construct email
       To: user1@example.com
       Subject: "Your Reservation Has Expired"
       Body:
         - "Your reservation for Blackpink Concert has expired"
         - "Payment was not completed within 15 minutes"
         - "Tickets have been released"
         - Link to purchase again
         
  5.2. Send email (best-effort, no retry)

↓

STEP 6: Job Completes and Logs Summary
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Job Actions:
  6.1. Log summary
       "Expiration job completed:
        - Processed: 50 reservations
        - Successfully expired: 50
        - Errors: 0
        - Total tickets restored: 125
        - Duration: 850ms"
        
  6.2. Emit metrics
       - expiration_job.processed_count: 50
       - expiration_job.duration_ms: 850
       - expiration_job.errors: 0

┌─────────────────────────────────────────────────────────────────────┐
│ KEY INSIGHTS:                                                        │
│ 1. Job runs frequently (30s) but processes in batches (1000)        │
│ 2. Optimistic locking prevents race conditions with payment         │
│ 3. Idempotent: Can safely run multiple instances of this job       │
│ 4. Graceful degradation: If email fails, expiration still happens   │
└─────────────────────────────────────────────────────────────────────┘

EDGE CASE: Payment Completes During Expiration
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

Timeline:
  T+0ms:   Expiration job starts, finds reservation R1 (status: PENDING)
  T+50ms:  Job updates R1 to EXPIRED in transaction
  T+45ms:  (In parallel) Payment Service completes payment for R1
  T+45ms:  Payment Service tries: UPDATE reservations SET status = 'CONFIRMED'
                                   WHERE id = R1 AND status = 'PENDING'
  
Result:
  - Payment Service update affects 0 rows (status already changed to EXPIRED)
  - Payment Service detects conflict
  - Payment Service initiates refund via Stripe
  - Inventory already restored by expiration job
  
This is handled by the WHERE status = 'PENDING' clause (optimistic locking)
```

🎯 4. Redis Failover Recovery Flow (Redis障害回復フロー)Flow 4.1: Redis Crash and Inventory Resynchronization

```java
┌─────────────────────────────────────────────────────────────────────┐
│ DISASTER SCENARIO: Redis crashes and loses all data                 │
│ GOAL: Restore inventory counts from PostgreSQL without overselling  │
└─────────────────────────────────────────────────────────────────────┘

STEP 1: Redis Crashes
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Event:
  - Redis server crashes (OOM, hardware failure, etc.)
  - All in-memory data lost
  - Inventory Service detects connection failure

Inventory Service Actions:
  1.1. Detect Redis connection error
       Error: "Connection refused" or "Connection timeout"
       
  1.2. Mark service as unhealthy
       Health check endpoint returns: { "status": "DOWN" }
       
  1.3. Load balancer stops sending traffic to this instance
       (If using multiple Inventory Service instances, others handle traffic)
       
  1.4. Alert sent to monitoring system
       "CRITICAL: Redis connection lost in Inventory Service"

↓

STEP 2: Operations Team Restarts Redis
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Manual Actions:
  2.1. Investigate Redis logs
  2.2. Fix underlying issue (increase memory, fix config, etc.)
  2.3. Restart Redis server
       Command: systemctl restart redis
       
Redis Startup:
  2.4. Redis loads data from persistence files
       If AOF enabled: Replay append-only file (may recover some data)
       If RDB enabled: Load last snapshot
       
  2.5. Redis becomes available
       Listening on port 6379

↓

STEP 3: Inventory Service Detects Redis is Back
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Inventory Service (Health Check Loop):
  3.1. Attempt Redis connection every 5 seconds
       Command: PING
       
  3.2. Connection succeeds
       Response: PONG
       
  3.3. Log recovery
       "Redis connection restored"

↓

STEP 4: Inventory Service Triggers Resync Process
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Inventory Service Actions:
  4.1. Set "maintenance mode" flag
       Redis: SET inventory:maintenance:lock "resyncing" EX 300
       Purpose: Block new reservations during resync (5 min timeout)
       
  4.2. Query PostgreSQL for current inventory state
       SQL:
       SELECT 
         e.id AS event_id,
         e.total_tickets,
         e.name,
         COALESCE(SUM(
           CASE 
             WHEN r.status IN ('PENDING', 'CONFIRMED') THEN r.quantity
             ELSE 0
           END
         ), 0) AS sold_tickets
       FROM events e
       LEFT JOIN reservations r ON e.id = r.event_id
       WHERE e.event_date > NOW()  -- Only upcoming events
       GROUP BY e.id, e.total_tickets, e.name;
       
  4.3. Calculate available tickets for each event
       available = total_tickets - sold_tickets
       
       Example Results:
       [
         { event_id: 1, total: 50000, sold: 12550, available: 37450 },
         { event_id: 2, total: 10000, sold: 10000, available: 0 },
         { event_id: 3, total: 5000, sold: 1200, available: 3800 },
         ...
       ]

↓

STEP 5: Restore Inventory Counts to Redis
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Inventory Service Actions:
  5.1. For each event, set Redis key
       Commands:
       SET event:1:available_tickets 37450
       SET event:2:available_tickets 0
       SET event:3:available_tickets 3800
       ...
       
  5.2. Verify each SET command succeeds
       If any fails:
         - Retry 3 times
         - If still fails: Abort resync, alert administrator
         
  5.3. Restore event metadata (optional, for performance)
       Commands:
       HSET event:1:metadata name "Blackpink Concert"
       HSET event:1:metadata price_cents "1500000"
       ...
       
  5.4. Log completion
       "Inventory resync completed: 150 events restored"

↓

STEP 6: Exit Maintenance Mode
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
Inventory Service Actions:
  6.1. Delete maintenance lock
       Redis: DEL inventory:maintenance:lock
       
  6.2. Update health check status
       Health endpoint returns: { "status": "UP" }
       
  6.3. Load balancer resumes sending traffic
       
  6.4. Log service restored
       "Inventory Service fully operational after Redis failover"
       
  6.5. Alert monitoring system
       "RESOLVED: Redis connection restored, inventory resynced"

↓

STEP 7: Resume Normal Operations
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
System Status:
  ✅ Redis operational with accurate inventory counts
  ✅ Inventory Service accepting reservation requests
  ✅ No data loss (PostgreSQL was source of truth)
  ✅ Downtime: ~2-5 minutes (depending on number of events)

┌─────────────────────────────────────────────────────────────────────┐
│ KEY INSIGHTS:                                                        │
│ 1. PostgreSQL is source of truth, Redis is cache                    │
│ 2. Maintenance lock prevents overselling during resync              │
│ 3. Resync query uses LEFT JOIN to handle events with 0 reservations │
│ 4. Only upcoming events are synced (optimization)                   │
│ 5. Process is automated - no manual SQL needed                      │
└─────────────────────────────────────────────────────────────────────┘

EDGE CASE: Reservation Attempt During Resync
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

User Request Arrives During Step 5:
  Request: Reserve 2 tickets for event 1
  
Inventory Service Actions:
  1. Check for maintenance lock
     Command: GET inventory:maintenance:lock
     Result: "resyncing"
     
  2. Return error immediately (fail-fast)
     HTTP 503 Service Unavailable
     Body: {
       "error": "service_maintenance",
       "message": "Inventory system is resyncing, please try again in 1 minute",
       "retry_after": 60
     }
     
  3. Do NOT attempt DECR (could use incorrect/stale data)

User Experience:
  - See error message: "System is updating, please wait..."
  - Automatic retry after 60 seconds (client-side)
  - Better UX than silently corrupting data
```