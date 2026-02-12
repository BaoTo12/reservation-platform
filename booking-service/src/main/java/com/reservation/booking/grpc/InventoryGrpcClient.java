package com.reservation.booking.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * gRPC client for communicating with the Inventory Service.
 * Handles Reserve, Release, and GetAvailability operations.
 */
@Slf4j
@Component
public class InventoryGrpcClient {

    @Value("${inventory.grpc.host:inventory-service}")
    private String host;

    @Value("${inventory.grpc.port:8081}")
    private int port;

    private ManagedChannel channel;

    @PostConstruct
    public void init() {
        channel = ManagedChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .keepAliveTime(30, TimeUnit.SECONDS)
                .build();
        log.info("✅ gRPC channel created for Inventory Service at {}:{}", host, port);
    }

    @PreDestroy
    public void shutdown() {
        if (channel != null) {
            channel.shutdown();
            log.info("🛑 gRPC channel shutdown");
        }
    }

    /**
     * Reserve tickets via gRPC. Returns remaining tickets or -1 on failure.
     */
    public ReserveResult reserve(int eventId, int quantity, String requestId) {
        try {
            // Build the request manually since we don't have generated stubs
            var stub = new InventoryServiceStub(channel);
            return stub.reserve(eventId, quantity, requestId);
        } catch (StatusRuntimeException e) {
            log.error("❌ gRPC Reserve failed: {}", e.getStatus(), e);
            return new ReserveResult(false, -1, "grpc_error: " + e.getStatus().getDescription());
        }
    }

    /**
     * Release tickets via gRPC. Returns remaining tickets or -1 on failure.
     */
    public ReleaseResult release(int eventId, int quantity, String requestId) {
        try {
            var stub = new InventoryServiceStub(channel);
            return stub.release(eventId, quantity, requestId);
        } catch (StatusRuntimeException e) {
            log.error("❌ gRPC Release failed: {}", e.getStatus(), e);
            return new ReleaseResult(false, -1, "grpc_error: " + e.getStatus().getDescription());
        }
    }

    /**
     * Get current available tickets from Inventory Service.
     */
    public long getAvailability(int eventId) {
        try {
            var stub = new InventoryServiceStub(channel);
            return stub.getAvailability(eventId);
        } catch (StatusRuntimeException e) {
            log.error("❌ gRPC GetAvailability failed: {}", e.getStatus(), e);
            return -1;
        }
    }

    public record ReserveResult(boolean success, long remaining, String error) {
    }

    public record ReleaseResult(boolean success, long remaining, String error) {
    }
}
