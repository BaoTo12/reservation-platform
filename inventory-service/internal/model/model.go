package model

// InventoryRequest is the JSON body for reserve/release endpoints
type InventoryRequest struct {
	EventID   int    `json:"event_id"`
	Quantity  int    `json:"quantity"`
	RequestID string `json:"request_id,omitempty"`
}

// InventoryResponse is returned from reserve/release endpoints
type InventoryResponse struct {
	Success   bool   `json:"success"`
	Remaining int64  `json:"remaining"`
	Error     string `json:"error,omitempty"`
	RequestID string `json:"request_id,omitempty"`
}

// CompensationMessage is the Kafka message schema for saga.compensation
type CompensationMessage struct {
	SagaID           string `json:"saga_id"`
	ReservationID    string `json:"reservation_id"`
	CompensationType string `json:"compensation_type"`
	EventID          int    `json:"event_id"`
	Quantity         int    `json:"quantity"`
	Reason           string `json:"reason"`
	Timestamp        string `json:"timestamp"`
}
