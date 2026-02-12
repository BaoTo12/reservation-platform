package handler

import (
	"context"
	"fmt"
	"log"

	"inventory-service/internal/pb"
	"inventory-service/internal/service"

	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// GRPCHandler implements the InventoryServiceServer gRPC interface
type GRPCHandler struct {
	pb.UnimplementedInventoryServiceServer
	svc    *service.InventoryService
	dbPing func() error
}

// NewGRPCHandler creates a new gRPC handler
func NewGRPCHandler(svc *service.InventoryService, dbPing func() error) *GRPCHandler {
	return &GRPCHandler{svc: svc, dbPing: dbPing}
}

// Reserve handles atomic ticket reservation via gRPC
func (h *GRPCHandler) Reserve(ctx context.Context, req *pb.ReserveRequest) (*pb.ReserveResponse, error) {
	log.Printf("📥 gRPC Reserve: event=%d, qty=%d, request_id=%s", req.EventId, req.Quantity, req.RequestId)

	// Check maintenance mode
	if h.svc.IsMaintenanceMode(ctx) {
		return &pb.ReserveResponse{
			Success: false,
			Error:   "service_maintenance",
		}, status.Error(codes.Unavailable, "service in maintenance mode")
	}

	// Validate
	if req.EventId <= 0 || req.Quantity <= 0 || req.Quantity > 10 {
		return &pb.ReserveResponse{
			Success: false,
			Error:   "invalid_parameters",
		}, status.Error(codes.InvalidArgument, "invalid event_id or quantity")
	}

	remaining, err := h.svc.Reserve(ctx, int(req.EventId), int(req.Quantity), req.RequestId)
	if err != nil {
		if err.Error() == "sold_out" {
			return &pb.ReserveResponse{
				Success:   false,
				Remaining: 0,
				Error:     "sold_out",
			}, nil // Not a gRPC error — business logic result
		}
		return nil, status.Errorf(codes.Internal, "reserve failed: %v", err)
	}

	return &pb.ReserveResponse{
		Success:   true,
		Remaining: remaining,
	}, nil
}

// Release handles atomic ticket release via gRPC
func (h *GRPCHandler) Release(ctx context.Context, req *pb.ReleaseRequest) (*pb.ReleaseResponse, error) {
	log.Printf("📥 gRPC Release: event=%d, qty=%d, request_id=%s", req.EventId, req.Quantity, req.RequestId)

	if req.EventId <= 0 || req.Quantity <= 0 {
		return &pb.ReleaseResponse{
			Success: false,
			Error:   "invalid_parameters",
		}, status.Error(codes.InvalidArgument, "invalid event_id or quantity")
	}

	remaining, err := h.svc.Release(ctx, int(req.EventId), int(req.Quantity), req.RequestId)
	if err != nil {
		return nil, status.Errorf(codes.Internal, "release failed: %v", err)
	}

	return &pb.ReleaseResponse{
		Success:   true,
		Remaining: remaining,
	}, nil
}

// GetAvailability returns current available tickets for an event
func (h *GRPCHandler) GetAvailability(ctx context.Context, req *pb.GetAvailabilityRequest) (*pb.GetAvailabilityResponse, error) {
	if req.EventId <= 0 {
		return nil, status.Error(codes.InvalidArgument, "invalid event_id")
	}

	available, err := h.svc.GetAvailability(ctx, int(req.EventId))
	if err != nil {
		return nil, status.Errorf(codes.Internal, "failed to get availability: %v", err)
	}

	return &pb.GetAvailabilityResponse{
		EventId:          req.EventId,
		AvailableTickets: available,
	}, nil
}

// HealthCheck returns service health status
func (h *GRPCHandler) HealthCheck(ctx context.Context, _ *pb.HealthCheckRequest) (*pb.HealthCheckResponse, error) {
	resp := &pb.HealthCheckResponse{
		Service:         "inventory-service",
		Status:          "UP",
		MaintenanceMode: h.svc.IsMaintenanceMode(ctx),
	}

	if err := h.svc.CheckRedis(ctx); err != nil {
		resp.Status = "DOWN"
		resp.Redis = "DOWN"
	} else {
		resp.Redis = "UP"
	}

	if err := h.dbPing(); err != nil {
		resp.Postgres = fmt.Sprintf("DOWN: %v", err)
	} else {
		resp.Postgres = "UP"
	}

	return resp, nil
}
