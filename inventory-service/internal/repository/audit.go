package repository

import (
	"context"
	"database/sql"
	"log"
)

// AuditRepository handles inventory audit logging to PostgreSQL
type AuditRepository struct {
	db *sql.DB
}

// NewAuditRepository creates a new audit repository
func NewAuditRepository(db *sql.DB) *AuditRepository {
	return &AuditRepository{db: db}
}

// LogOperation records an inventory operation for audit/reconciliation
func (r *AuditRepository) LogOperation(ctx context.Context, eventID int, operation string, quantity int, availBefore, availAfter int, reservationID, reason string) {
	_, err := r.db.ExecContext(ctx,
		`INSERT INTO inventory.inventory_audit 
			(event_id, operation, quantity, available_before, available_after, reservation_id, reason)
		 VALUES ($1, $2, $3, $4, $5, NULLIF($6, '')::uuid, $7)`,
		eventID, operation, quantity, availBefore, availAfter, reservationID, reason)
	if err != nil {
		log.Printf("⚠️ Failed to log audit: %v", err)
	}
}
