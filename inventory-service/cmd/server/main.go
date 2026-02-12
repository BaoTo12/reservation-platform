package main

import (
	"context"
	"database/sql"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	_ "github.com/lib/pq"
	"github.com/redis/go-redis/v9"
	"google.golang.org/grpc"
	"google.golang.org/grpc/reflection"

	"inventory-service/internal/config"
	"inventory-service/internal/handler"
	"inventory-service/internal/kafka"
	"inventory-service/internal/pb"
	"inventory-service/internal/repository"
	"inventory-service/internal/resync"
	"inventory-service/internal/service"
)

func main() {
	log.Println("🚀 Starting Inventory Service...")

	cfg := config.Load()

	// --- Redis ---
	rdb := redis.NewClient(&redis.Options{Addr: cfg.RedisAddr})
	ctx := context.Background()
	if err := rdb.Ping(ctx).Err(); err != nil {
		log.Fatalf("❌ Failed to connect to Redis: %v", err)
	}
	log.Println("✅ Connected to Redis")

	// --- PostgreSQL ---
	db, err := sql.Open("postgres", cfg.DSN())
	if err != nil {
		log.Fatalf("❌ Failed to connect to PostgreSQL: %v", err)
	}
	if err = db.Ping(); err != nil {
		log.Fatalf("❌ Failed to ping PostgreSQL: %v", err)
	}
	log.Println("✅ Connected to PostgreSQL")

	// --- Dependencies ---
	auditRepo := repository.NewAuditRepository(db)
	inventorySvc := service.NewInventoryService(rdb, auditRepo)
	grpcHandler := handler.NewGRPCHandler(inventorySvc, db.Ping)

	// --- Resync Redis from PostgreSQL on startup ---
	resyncRunner := resync.NewRunner(db, rdb, auditRepo)
	if err := resyncRunner.Run(ctx); err != nil {
		log.Printf("⚠️ Inventory resync failed: %v", err)
	}

	// --- Kafka consumer (saga.compensation) ---
	kafkaConsumer := kafka.NewConsumer(inventorySvc)
	go kafkaConsumer.Start(strings.Split(cfg.KafkaBrokers, ","))

	// --- gRPC server ---
	grpcPort := cfg.ServerPort
	lis, err := net.Listen("tcp", ":"+grpcPort)
	if err != nil {
		log.Fatalf("❌ Failed to listen on port %s: %v", grpcPort, err)
	}

	grpcServer := grpc.NewServer()
	pb.RegisterInventoryServiceServer(grpcServer, grpcHandler)
	reflection.Register(grpcServer) // Enable gRPC reflection for debugging

	go func() {
		log.Printf("📡 gRPC server listening on port %s", grpcPort)
		if err := grpcServer.Serve(lis); err != nil {
			log.Fatalf("❌ gRPC server error: %v", err)
		}
	}()

	// --- HTTP health check server ---
	httpPort := "8091"
	httpMux := http.NewServeMux()
	httpMux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		redisOK := rdb.Ping(r.Context()).Err() == nil
		dbOK := db.Ping() == nil
		if redisOK && dbOK {
			fmt.Fprintf(w, `{"service":"inventory-service","status":"UP","redis":"UP","postgres":"UP"}`)
		} else {
			w.WriteHeader(http.StatusServiceUnavailable)
			fmt.Fprintf(w, `{"service":"inventory-service","status":"DOWN","redis":"%v","postgres":"%v"}`, redisOK, dbOK)
		}
	})

	httpServer := &http.Server{Addr: ":" + httpPort, Handler: httpMux}
	go func() {
		log.Printf("🏥 HTTP health check on port %s", httpPort)
		if err := httpServer.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Printf("⚠️ HTTP server error: %v", err)
		}
	}()

	// --- Graceful shutdown ---
	sigChan := make(chan os.Signal, 1)
	signal.Notify(sigChan, syscall.SIGINT, syscall.SIGTERM)
	<-sigChan

	log.Println("🛑 Shutting down Inventory Service...")
	grpcServer.GracefulStop()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	httpServer.Shutdown(shutdownCtx)
	db.Close()
	rdb.Close()
	log.Println("👋 Inventory Service stopped")
}
