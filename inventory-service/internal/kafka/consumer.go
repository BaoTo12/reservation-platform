package kafka

import (
	"context"
	"encoding/json"
	"log"
	"time"

	"github.com/IBM/sarama"

	"inventory-service/internal/model"
	"inventory-service/internal/service"
)

// Consumer handles Kafka message consumption for saga compensation
type Consumer struct {
	svc *service.InventoryService
}

// NewConsumer creates a new Kafka consumer
func NewConsumer(svc *service.InventoryService) *Consumer {
	return &Consumer{svc: svc}
}

// Start connects to Kafka and begins consuming saga.compensation messages
func (c *Consumer) Start(brokers []string) {
	config := sarama.NewConfig()
	config.Consumer.Group.Rebalance.GroupStrategies = []sarama.BalanceStrategy{
		sarama.NewBalanceStrategyRoundRobin(),
	}
	config.Consumer.Offsets.Initial = sarama.OffsetOldest
	config.Consumer.Return.Errors = true

	// Retry connecting to Kafka
	var consumerGroup sarama.ConsumerGroup
	var err error
	for i := 0; i < 30; i++ {
		consumerGroup, err = sarama.NewConsumerGroup(brokers, "inventory-service-group", config)
		if err == nil {
			break
		}
		log.Printf("⏳ Waiting for Kafka (attempt %d/30): %v", i+1, err)
		time.Sleep(2 * time.Second)
	}
	if err != nil {
		log.Fatalf("❌ Failed to connect to Kafka: %v", err)
	}
	defer consumerGroup.Close()
	log.Println("✅ Connected to Kafka consumer group: inventory-service-group")

	handler := &compensationHandler{svc: c.svc}
	for {
		if err := consumerGroup.Consume(context.Background(), []string{"saga.compensation"}, handler); err != nil {
			log.Printf("❌ Kafka consumer error: %v", err)
			time.Sleep(1 * time.Second)
		}
	}
}

type compensationHandler struct {
	svc *service.InventoryService
}

func (h *compensationHandler) Setup(_ sarama.ConsumerGroupSession) error   { return nil }
func (h *compensationHandler) Cleanup(_ sarama.ConsumerGroupSession) error { return nil }

func (h *compensationHandler) ConsumeClaim(session sarama.ConsumerGroupSession, claim sarama.ConsumerGroupClaim) error {
	for msg := range claim.Messages() {
		var compensation model.CompensationMessage
		if err := json.Unmarshal(msg.Value, &compensation); err != nil {
			log.Printf("⚠️ Failed to parse compensation message: %v", err)
			session.MarkMessage(msg, "")
			continue
		}

		log.Printf("📨 Received compensation: type=%s, event=%d, qty=%d, reservation=%s",
			compensation.CompensationType, compensation.EventID, compensation.Quantity, compensation.ReservationID)

		if compensation.CompensationType == "INVENTORY_ROLLBACK" {
			if err := h.svc.RollbackWithRetry(session.Context(), compensation.EventID, compensation.Quantity, compensation.ReservationID, compensation.Reason); err != nil {
				log.Printf("❌ Rollback failed: %v", err)
			}
		} else {
			log.Printf("ℹ️ Ignoring compensation type: %s", compensation.CompensationType)
		}

		session.MarkMessage(msg, "")
	}
	return nil
}
