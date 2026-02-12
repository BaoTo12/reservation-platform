package service

import (
	"context"
	"fmt"
	"log"
	"time"

	"github.com/redis/go-redis/v9"

	"inventory-service/internal/repository"
)

// InventoryService encapsulates inventory business logic
type InventoryService struct {
	redis *redis.Client
	audit *repository.AuditRepository
}

// NewInventoryService creates a new inventory service
func NewInventoryService(rdb *redis.Client, audit *repository.AuditRepository) *InventoryService {
	return &InventoryService{redis: rdb, audit: audit}
}

// Reserve atomically decrements available tickets. Returns (remaining, error).
// If insufficient tickets, rolls back immediately and returns error.
func (s *InventoryService) Reserve(ctx context.Context, eventID, quantity int, requestID string) (int64, error) {
	key := fmt.Sprintf("event:%d:available_tickets", eventID)

	beforeVal, _ := s.redis.Get(ctx, key).Int64()

	result, err := s.redis.DecrBy(ctx, key, int64(quantity)).Result()
	if err != nil {
		return 0, fmt.Errorf("redis DECRBY failed: %w", err)
	}

	// Oversold — rollback immediately
	if result < 0 {
		s.redis.IncrBy(ctx, key, int64(quantity))
		log.Printf("⚠️ Sold out: event %d, attempted %d, available was %d", eventID, quantity, beforeVal)
		s.audit.LogOperation(ctx, eventID, "RESERVE", quantity, int(beforeVal), int(beforeVal), requestID, "sold_out_rollback")
		return 0, fmt.Errorf("sold_out")
	}

	log.Printf("✅ Reserved %d tickets for event %d, remaining: %d", quantity, eventID, result)
	s.audit.LogOperation(ctx, eventID, "RESERVE", quantity, int(beforeVal), int(result), requestID, "success")
	return result, nil
}

// Release atomically increments available tickets (rollback/cancellation)
func (s *InventoryService) Release(ctx context.Context, eventID, quantity int, requestID string) (int64, error) {
	key := fmt.Sprintf("event:%d:available_tickets", eventID)

	beforeVal, _ := s.redis.Get(ctx, key).Int64()

	result, err := s.redis.IncrBy(ctx, key, int64(quantity)).Result()
	if err != nil {
		return 0, fmt.Errorf("redis INCRBY failed: %w", err)
	}

	log.Printf("✅ Released %d tickets for event %d, remaining: %d", quantity, eventID, result)
	s.audit.LogOperation(ctx, eventID, "RELEASE", quantity, int(beforeVal), int(result), requestID, "success")
	return result, nil
}

// RollbackWithRetry restores inventory with retry logic for saga compensation
func (s *InventoryService) RollbackWithRetry(ctx context.Context, eventID, quantity int, reservationID, reason string) error {
	key := fmt.Sprintf("event:%d:available_tickets", eventID)

	beforeVal, _ := s.redis.Get(ctx, key).Int64()

	var result int64
	var err error
	for attempt := 1; attempt <= 3; attempt++ {
		result, err = s.redis.IncrBy(ctx, key, int64(quantity)).Result()
		if err == nil {
			break
		}
		log.Printf("⚠️ Rollback attempt %d/3 failed for reservation %s: %v", attempt, reservationID, err)
		time.Sleep(time.Duration(attempt*500) * time.Millisecond)
	}

	if err != nil {
		log.Printf("❌ CRITICAL: Rollback failed after 3 attempts for reservation %s, event %d, qty %d",
			reservationID, eventID, quantity)
		s.audit.LogOperation(ctx, eventID, "ROLLBACK", quantity, int(beforeVal), int(beforeVal), reservationID, "failed: "+err.Error())
		return fmt.Errorf("rollback failed after 3 attempts: %w", err)
	}

	log.Printf("✅ Inventory rollback: +%d tickets for event %d (reservation: %s, reason: %s), remaining: %d",
		quantity, eventID, reservationID, reason, result)
	s.audit.LogOperation(ctx, eventID, "ROLLBACK", quantity, int(beforeVal), int(result), reservationID, reason)
	return nil
}

// IsMaintenanceMode checks if the service is in maintenance mode
func (s *InventoryService) IsMaintenanceMode(ctx context.Context) bool {
	val, err := s.redis.Get(ctx, "inventory:maintenance:lock").Result()
	return err == nil && val != ""
}

// GetAvailability returns current available tickets for an event from Redis
func (s *InventoryService) GetAvailability(ctx context.Context, eventID int) (int64, error) {
	key := fmt.Sprintf("event:%d:available_tickets", eventID)
	val, err := s.redis.Get(ctx, key).Int64()
	if err != nil {
		return 0, fmt.Errorf("failed to get availability: %w", err)
	}
	return val, nil
}

// CheckRedis pings Redis to verify connectivity
func (s *InventoryService) CheckRedis(ctx context.Context) error {
	return s.redis.Ping(ctx).Err()
}
