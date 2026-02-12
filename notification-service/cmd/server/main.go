package main

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/IBM/sarama"
)

func main() {
	log.Println("🚀 Starting Notification Service...")

	port := envOr("SERVER_PORT", "8084")
	brokers := strings.Split(envOr("KAFKA_BROKERS", "kafka:9092"), ",")

	// Start Kafka consumer in background
	go startKafkaConsumer(brokers)

	// HTTP health check
	mux := http.NewServeMux()
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		fmt.Fprintf(w, `{"service":"notification-service","status":"UP"}`)
	})

	server := &http.Server{Addr: ":" + port, Handler: mux}
	go func() {
		log.Printf("🏥 HTTP health check on port %s", port)
		if err := server.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Printf("⚠️ HTTP server error: %v", err)
		}
	}()

	// Graceful shutdown
	sigChan := make(chan os.Signal, 1)
	signal.Notify(sigChan, syscall.SIGINT, syscall.SIGTERM)
	<-sigChan

	log.Println("🛑 Shutting down Notification Service...")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	server.Shutdown(shutdownCtx)
	log.Println("👋 Notification Service stopped")
}

func startKafkaConsumer(brokers []string) {
	config := sarama.NewConfig()
	config.Consumer.Group.Rebalance.GroupStrategies = []sarama.BalanceStrategy{
		sarama.NewBalanceStrategyRoundRobin(),
	}
	config.Consumer.Offsets.Initial = sarama.OffsetOldest
	config.Consumer.Return.Errors = true

	var consumerGroup sarama.ConsumerGroup
	var err error
	for i := 0; i < 30; i++ {
		consumerGroup, err = sarama.NewConsumerGroup(brokers, "notification-service-group", config)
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
	log.Println("✅ Connected to Kafka consumer group: notification-service-group")

	handler := &notificationHandler{}
	topics := []string{"notification.send", "payment.result"}
	for {
		if err := consumerGroup.Consume(context.Background(), topics, handler); err != nil {
			log.Printf("❌ Kafka consumer error: %v", err)
			time.Sleep(1 * time.Second)
		}
	}
}

// notificationHandler implements sarama.ConsumerGroupHandler
type notificationHandler struct{}

func (h *notificationHandler) Setup(_ sarama.ConsumerGroupSession) error   { return nil }
func (h *notificationHandler) Cleanup(_ sarama.ConsumerGroupSession) error { return nil }

func (h *notificationHandler) ConsumeClaim(session sarama.ConsumerGroupSession, claim sarama.ConsumerGroupClaim) error {
	for msg := range claim.Messages() {
		var notification map[string]interface{}
		if err := json.Unmarshal(msg.Value, &notification); err != nil {
			log.Printf("⚠️ Failed to parse notification: %v", err)
			session.MarkMessage(msg, "")
			continue
		}

		topic := msg.Topic
		notifType, _ := notification["type"].(string)
		email, _ := notification["user_email"].(string)
		reservationID, _ := notification["reservation_id"].(string)

		switch topic {
		case "notification.send":
			h.handleNotification(notifType, email, reservationID, notification)
		case "payment.result":
			status, _ := notification["status"].(string)
			h.handlePaymentResult(status, reservationID, notification)
		}

		session.MarkMessage(msg, "")
	}
	return nil
}

func (h *notificationHandler) handleNotification(notifType, email, reservationID string, data map[string]interface{}) {
	eventName, _ := data["event_name"].(string)
	quantity, _ := data["quantity"].(float64)
	shortID := shortUUID(reservationID)

	switch notifType {
	case "RESERVATION_CONFIRMED":
		log.Printf("📧 → [EMAIL] To: %s | Subject: Booking Confirmed! | Body: Your reservation %s for %s (%d tickets) has been confirmed. Enjoy the event!",
			email, shortID, eventName, int(quantity))

	case "PAYMENT_FAILED":
		log.Printf("📧 → [EMAIL] To: %s | Subject: Payment Failed | Body: Unfortunately, payment for your reservation %s for %s failed. Your tickets have been released.",
			email, shortID, eventName)

	case "RESERVATION_EXPIRED":
		log.Printf("📧 → [EMAIL] To: %s | Subject: Reservation Expired | Body: Your reservation %s for %s has expired as payment was not completed in time.",
			email, shortID, eventName)

	default:
		log.Printf("📧 → [EMAIL] To: %s | Type: %s | Reservation: %s", email, notifType, shortID)
	}
}

func (h *notificationHandler) handlePaymentResult(status, reservationID string, data map[string]interface{}) {
	paymentID, _ := data["payment_id"].(string)
	log.Printf("💰 Payment %s for reservation %s: %s", paymentID, shortUUID(reservationID), status)
}

func shortUUID(id string) string {
	if len(id) >= 8 {
		return id[:8]
	}
	return id
}

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
