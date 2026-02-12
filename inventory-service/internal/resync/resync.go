package resync

import (
	"context"
	"database/sql"
	"fmt"
	"log"
	"time"

	"github.com/redis/go-redis/v9"

	"inventory-service/internal/repository"
)

// Runner handles Redis inventory resync from PostgreSQL
type Runner struct {
	db    *sql.DB
	redis *redis.Client
	audit *repository.AuditRepository
}

// NewRunner creates a new resync runner
func NewRunner(db *sql.DB, rdb *redis.Client, audit *repository.AuditRepository) *Runner {
	return &Runner{db: db, redis: rdb, audit: audit}
}

// Run rebuilds Redis inventory counters from PostgreSQL (source of truth)
// Called on service startup and after Redis failover
func (r *Runner) Run(ctx context.Context) error {
	log.Println("🔄 Starting inventory resync from PostgreSQL → Redis...")

	// Set maintenance lock (block new reservations during resync)
	if err := r.redis.Set(ctx, "inventory:maintenance:lock", "resyncing", 5*time.Minute).Err(); err != nil {
		return fmt.Errorf("failed to set maintenance lock: %w", err)
	}
	defer func() {
		r.redis.Del(ctx, "inventory:maintenance:lock")
		log.Println("🔓 Maintenance lock released")
	}()

	// Query booking schema for current inventory state
	rows, err := r.db.QueryContext(ctx, `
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
		FROM booking.events e
		LEFT JOIN booking.reservations r ON e.id = r.event_id
		WHERE e.event_date > NOW()
		GROUP BY e.id, e.total_tickets, e.name
	`)
	if err != nil {
		return fmt.Errorf("failed to query events: %w", err)
	}
	defer rows.Close()

	count := 0
	for rows.Next() {
		var eventID, totalTickets, soldTickets int
		var name string
		if err := rows.Scan(&eventID, &totalTickets, &name, &soldTickets); err != nil {
			log.Printf("⚠️ Failed to scan row: %v", err)
			continue
		}

		available := totalTickets - soldTickets
		if available < 0 {
			available = 0
		}

		key := fmt.Sprintf("event:%d:available_tickets", eventID)
		if err := r.redis.Set(ctx, key, available, 0).Err(); err != nil {
			log.Printf("⚠️ Failed to set Redis key %s: %v", key, err)
			continue
		}

		log.Printf("  📦 Event %d (%s): total=%d, sold=%d, available=%d", eventID, name, totalTickets, soldTickets, available)
		r.audit.LogOperation(ctx, eventID, "RESYNC", 0, 0, available, "", "startup_resync")
		count++
	}

	log.Printf("✅ Inventory resync completed: %d events restored", count)
	return nil
}
