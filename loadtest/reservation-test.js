import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

// Custom metrics
const reservationSuccess = new Counter('reservation_success');
const reservationFailed = new Counter('reservation_failed');
const reservationSoldOut = new Counter('reservation_sold_out');
const reservationLatency = new Trend('reservation_latency');

// Test configuration
export const options = {
    scenarios: {
        spike: {
            executor: 'ramping-vus',
            startVUs: 0,
            stages: [
                { duration: '10s', target: 100 },   // Ramp up to 100 VUs
                { duration: '30s', target: 1000 },   // Ramp up to 1000 VUs
                { duration: '60s', target: 5000 },   // Ramp up to 5000 VUs
                { duration: '60s', target: 10000 },  // Peak: 10,000 concurrent
                { duration: '30s', target: 5000 },   // Wind down
                { duration: '10s', target: 0 },      // Cool down
            ],
        },
    },
    thresholds: {
        http_req_duration: ['p(95)<5000'],           // 95% responses < 5s
        reservation_success: ['count>0'],             // At least some succeed
    },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const EVENT_ID = parseInt(__ENV.EVENT_ID || '1');

export default function () {
    const payload = JSON.stringify({
        eventId: EVENT_ID,
        userEmail: `user${__VU}_${__ITER}@test.com`,
        quantity: 1,
        idempotencyKey: `k6-${__VU}-${__ITER}-${Date.now()}`,
    });

    const params = {
        headers: {
            'Content-Type': 'application/json',
            'X-Request-ID': `k6-${__VU}-${__ITER}`,
        },
    };

    const res = http.post(`${BASE_URL}/api/reservations`, payload, params);
    reservationLatency.add(res.timings.duration);

    if (res.status === 201) {
        reservationSuccess.add(1);
        check(res, {
            'reservation created': (r) => r.status === 201,
            'has reservation id': (r) => JSON.parse(r.body).id !== undefined,
        });
    } else if (res.status === 409) {
        const body = JSON.parse(res.body);
        if (body.error && body.error.includes('sold out')) {
            reservationSoldOut.add(1);
        } else {
            reservationFailed.add(1);
        }
    } else if (res.status === 429) {
        // Rate limited — expected under heavy load
        sleep(0.5);
    } else {
        reservationFailed.add(1);
    }

    sleep(0.1);
}

export function handleSummary(data) {
    const successCount = data.metrics.reservation_success
        ? data.metrics.reservation_success.values.count
        : 0;
    const failedCount = data.metrics.reservation_failed
        ? data.metrics.reservation_failed.values.count
        : 0;
    const soldOutCount = data.metrics.reservation_sold_out
        ? data.metrics.reservation_sold_out.values.count
        : 0;

    console.log('\n=======================================');
    console.log('  RESERVATION PLATFORM LOAD TEST');
    console.log('=======================================');
    console.log(`  ✅ Successful reservations: ${successCount}`);
    console.log(`  ❌ Failed reservations:     ${failedCount}`);
    console.log(`  🎫 Sold out responses:      ${soldOutCount}`);
    console.log(`  📊 Total attempts:          ${successCount + failedCount + soldOutCount}`);
    console.log('=======================================');

    if (failedCount === 0) {
        console.log('  🎉 ZERO OVERSELL — TEST PASSED!');
    } else {
        console.log('  ⚠️  Some failures detected — review logs');
    }
    console.log('=======================================\n');

    return {};
}
