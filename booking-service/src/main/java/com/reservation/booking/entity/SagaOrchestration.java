package com.reservation.booking.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "saga_orchestration", schema = "booking")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SagaOrchestration {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "saga_id")
    private UUID sagaId;

    @Column(name = "reservation_id", nullable = false)
    private UUID reservationId;

    @Column(name = "current_step", nullable = false, length = 50)
    @Builder.Default
    private String currentStep = "STARTED";

    @Column(name = "rollback_reason")
    private String rollbackReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "compensations_executed", columnDefinition = "jsonb")
    @Builder.Default
    private String compensationsExecuted = "[]";

    @Column(name = "retry_count")
    @Builder.Default
    private Integer retryCount = 0;

    @Column(name = "max_retries")
    @Builder.Default
    private Integer maxRetries = 3;

    @Column(name = "created_at")
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at")
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Column(name = "completed_at")
    private LocalDateTime completedAt;
}
