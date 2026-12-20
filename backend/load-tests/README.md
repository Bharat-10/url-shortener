# Load tests

Benchmarks for the redirect endpoint (`GET /{code}`) using [k6](https://k6.io).

## Folder layout

- `scripts/`: the k6 test (`redirect-test.js`) and a PowerShell runner that also reports MySQL reads, clicks saved, and Redis hits/misses

## How to run

1. Start MySQL, Redis and Kafka: `docker compose up -d` (from the repo root)
2. Start the backend (from `backend/`), choosing the mode with environment variables:
   - `APP_CACHE_ENABLED` = `true` (default) / `false`: Redis cache-aside on the redirect path
   - `APP_ANALYTICS_ASYNC` = `true` (default) / `false`: publish clicks to Kafka, or write them to MySQL inside the request
3. From this folder (Windows PowerShell):
   `powershell -ExecutionPolicy Bypass -File .\scripts\run-load-test.ps1 -Code <shortCode>`

The script runs `scripts/redirect-test.js` (50 concurrent virtual users for 30 s, `redirects: 0` so only our 302 response is timed)
and reports MySQL `Com_select` delta, clicks persisted during the run, and Redis keyspace hits/misses.
Each configuration was run twice and the second (warm JVM) run recorded.

## Results

Local machine: Windows 11, Docker Desktop (MySQL 8.4, Redis 7.4, Kafka 3.9), Java 25, Spring Boot 4.1. 50 VUs, 30 s, 0 failed requests in every run.

### Redis cache-aside (clicks via Kafka in both runs)

| | Cache off | Cache on | Change |
|---|---|---|---|
| Throughput | 4,087 req/s | 9,227 req/s | 2.3x |
| p95 latency | 16.36 ms | 7.82 ms | -52% |
| p99 latency | 23.07 ms | 11.34 ms | -51% |
| MySQL reads per redirect | ~1.0 | ~0.006 | ~-99% |
| Redis hit rate | n/a | 99.98% | |

### Kafka click analytics (cache on in both runs, Kafka topic reset before the runs)

| | Click written to MySQL in the request | Click published to Kafka | Change |
|---|---|---|---|
| Throughput | 670 req/s | 9,707 req/s | 14.5x |
| p95 latency | 90.44 ms | 7.29 ms | -92% |
| p99 latency | 126.92 ms | 10.17 ms | -92% |
| Clicks persisted during the run | 20,157 (all) | 1,318 (rest queued in Kafka) | |

### Known limitation

The click consumer persists roughly 40-50 events/s here (one `SELECT` + one `INSERT` per event), so under sustained
peak load consumer lag grows and click counts become eventually consistent. Next steps: batch listener with
`saveAll`, JDBC batch inserts, and putting the URL id in the event to drop the per-event lookup.
