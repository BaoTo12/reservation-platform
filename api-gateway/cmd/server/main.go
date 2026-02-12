package main

import (
	"context"
	"fmt"
	"log"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/google/uuid"
	"github.com/redis/go-redis/v9"
)

func main() {
	log.Println("🚀 Starting API Gateway...")

	port := envOr("SERVER_PORT", "8080")
	bookingURL := envOr("BOOKING_SERVICE_URL", "http://booking-service:8082")
	redisAddr := envOr("REDIS_ADDR", "redis:6379")
	rateLimitPerSec, _ := strconv.Atoi(envOr("RATE_LIMIT_PER_SECOND", "100"))

	// Redis client for rate limiting
	rdb := redis.NewClient(&redis.Options{Addr: redisAddr})
	ctx := context.Background()
	for i := 0; i < 30; i++ {
		if err := rdb.Ping(ctx).Err(); err == nil {
			break
		}
		log.Printf("⏳ Waiting for Redis (attempt %d/30)...", i+1)
		time.Sleep(2 * time.Second)
	}
	log.Println("✅ Connected to Redis")

	// Reverse proxy target
	target, err := url.Parse(bookingURL)
	if err != nil {
		log.Fatalf("❌ Invalid BOOKING_SERVICE_URL: %v", err)
	}
	proxy := httputil.NewSingleHostReverseProxy(target)

	mux := http.NewServeMux()

	// Health check
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		fmt.Fprintf(w, `{"service":"api-gateway","status":"UP"}`)
	})

	// Proxy all /api/* requests to Booking Service
	mux.HandleFunc("/api/", func(w http.ResponseWriter, r *http.Request) {
		// 1. Extract client IP
		clientIP := r.Header.Get("X-Forwarded-For")
		if clientIP == "" {
			clientIP = strings.Split(r.RemoteAddr, ":")[0]
		}

		// 2. Rate limiting (sliding window via Redis INCR + EXPIRE)
		rateLimitKey := fmt.Sprintf("ratelimit:%s:%d", clientIP, time.Now().Unix())
		count, err := rdb.Incr(r.Context(), rateLimitKey).Result()
		if err != nil {
			log.Printf("⚠️ Rate limit Redis error: %v", err)
		} else {
			if count == 1 {
				rdb.Expire(r.Context(), rateLimitKey, 2*time.Second)
			}
			if count > int64(rateLimitPerSec) {
				w.Header().Set("Content-Type", "application/json")
				w.Header().Set("Retry-After", "1")
				w.WriteHeader(http.StatusTooManyRequests)
				fmt.Fprintf(w, `{"error":"rate_limit_exceeded","limit":%d,"retry_after":"1s"}`, rateLimitPerSec)
				log.Printf("🚫 Rate limit exceeded for IP %s (%d/%d)", clientIP, count, rateLimitPerSec)
				return
			}
		}

		// 3. Inject trace ID
		traceID := r.Header.Get("X-Trace-ID")
		if traceID == "" {
			traceID = uuid.New().String()
		}
		r.Header.Set("X-Trace-ID", traceID)
		r.Header.Set("X-Request-ID", uuid.New().String())
		r.Header.Set("X-Forwarded-For", clientIP)

		w.Header().Set("X-Trace-ID", traceID)

		log.Printf("→ %s %s [IP=%s, trace=%s]", r.Method, r.URL.Path, clientIP, traceID[:8])

		// 4. Forward to Booking Service
		proxy.ServeHTTP(w, r)
	})

	server := &http.Server{Addr: ":" + port, Handler: mux}

	go func() {
		log.Printf("📡 API Gateway listening on port %s → %s", port, bookingURL)
		if err := server.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Fatalf("❌ Server error: %v", err)
		}
	}()

	// Graceful shutdown
	sigChan := make(chan os.Signal, 1)
	signal.Notify(sigChan, syscall.SIGINT, syscall.SIGTERM)
	<-sigChan

	log.Println("🛑 Shutting down API Gateway...")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	server.Shutdown(shutdownCtx)
	rdb.Close()
	log.Println("👋 API Gateway stopped")
}

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
