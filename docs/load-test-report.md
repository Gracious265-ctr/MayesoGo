# Phase 9.3 Load Test Report

**Date**: 2026-12-19
**Test target**: Local Gunicorn server (4 sync workers, PostgreSQL 18.6)
**Load test script**: `backend/scripts/load_test.py`

## 1. Test Setup

- **Server**: Gunicorn `config.wsgi:application` with `--workers 4 --bind 127.0.0.1:8000 --timeout 120`
- **Database**: `mayesogo_loadtest_db` (isolated, separate from production `mayesogo_db`)
- **Students**: 300 seeded students (`LOAD001`–`LOAD300`) with password from `.env`
- **Exam**: Published exam with 12 questions (MCQ + TF), venue geofence
- **Throttle behavior**: Login throttle is **10/min per client IP**; upload throttle is **60/min per authenticated student**
- **Source IP strategy**: Each simulated student binds a unique `127.0.x.y` loopback address (300 distinct IPs from `127.0.1.1` through `127.0.2.50`), preserving the throttle code path while avoiding a single-IP bottleneck

## 2. Results

| Metric | Value |
|--------|-------|
| **Total requests** | 600 (300 logins + 300 uploads) |
| **Total wall time** | 212.838 seconds |
| **Within 60s target?** | **No** — 212.8s > 60s |
| **Overall RPS** | 2.82 req/s |
| **Upload RPS** | 27.93 req/s |
| **Successful logins** | 300 / 300 |
| **Successful uploads** | 300 / 300 |
| **Errors** | 0 |
| **Login p95 latency** | 192.5 s |
| **Upload p95 latency** | 10.1 s |
| **All latency p95 (combined)** | 182.2 s |

### Database CPU (over wall clock)

| Component | CPU seconds | Avg cores used | Avg % one core | Avg % of host | Peak % one core |
|-----------|-------------|----------------|----------------|---------------|-----------------|
| **PostgreSQL** | 3.19 | 0.015 | 1.5% | 0.4% | 166.9% |
| **Gunicorn** | 651.59 | 3.061 | 306.1% | 76.5% | 463.5% |

#### Phase breakdown

| Phase | Wall seconds | PostgreSQL CPU | Gunicorn CPU |
|-------|--------------|----------------|--------------|
| **Login phase** | 202.03 | 0.5 s | 640.55 s |
| **Upload phase** | 10.74 | 2.69 s | 11.04 s |

### Error summary

- **0 errors** across all 600 requests
- All 300 students logged in successfully
- All 300 session uploads were accepted with `status: RECEIVED` and `session_status: SUBMITTED`

## 3. Analysis

### Why the total time exceeds 60s

The 60-second target is not reachable on this host because login is **CPU-bound on password hashing**, not throttle-bound:

- Each login verifies a password with PBKDF2-SHA256 at Django's default **1,500,000 iterations**. Measured on this machine: **~0.93–1.5 s of CPU per hash** single-threaded, and **~2.1–2.3 CPU-seconds per hash** when four hashes contend for the 4 hardware threads of the 2-core/2-thread-per-core i5-5300U (SMT contention roughly doubles the effective CPU cost).
- The CPU samples confirm this: during the 202 s login phase Gunicorn burned **640.55 CPU-seconds (~3.17 of 4 host cores, ~79% of the machine)** while PostgreSQL used only 0.5 s and the network was loopback. The workers were busy hashing, not waiting on the throttle.
- 300 logins × ~2.1 CPU-seconds ≈ 630 CPU-seconds, matching the measured 640 s. Even at a perfect 4 cores of hashing parallelism the floor is ~160 s; 60 s would require ~11 cores' worth of PBKDF2 throughput, or lowering the iteration count (a security trade-off, not recommended).

The throttle was deliberately neutralized as a confounder: with **300 distinct loopback source IPs** each student's single login falls under the 10/min per-IP limit, so zero 429s occurred (confirmed: 0 errors, 300/300 logins). Without distinct IPs, the throttle alone would cap logins at 10/min per worker and stretch this to tens of minutes.

The upload phase is **not hashing-bound** (JWT verification only, and the 60/min per-student throttle is never reached), so 300 uploads complete in ~11 seconds at ~28 req/s.

### What the metrics tell us

- **0 errors**: The system is stable under load; no request failures due to validation, permissions, or database constraints.
- **Upload latency is acceptable** (p95 10.1 s with all 300 uploads fired at once; the phase itself lasts 10.7 s, so most of that is queueing behind 4 sync workers, not per-request cost: ~143 ms of worker time per upload).
- **Login latency is high** (p95 192.5 s): a queueing effect of 300 CPU-expensive PBKDF2 verifications through 4 sync workers. Individual logins get ~1.3 s of worker time on average; the rest is time spent waiting in the queue.
- **Database CPU is minimal**: PostgreSQL consumed only 3.19 CPU-seconds total across all 600 requests (0.4% of the host on average). The database is nowhere near the bottleneck.
- **Gunicorn worker utilization**: 4 sync workers saturated ~3.2 of 4 host cores during login (hashing) and ~1 core during uploads. The host, not the worker count, is the limiting resource.

### Caching consideration

No `CACHES` setting is defined in `config/settings.py`, so DRF throttle counters use the **default per-process LocMemCache** (in-memory, process-local). With 4 workers, each worker independently counts login attempts, so the effective login throttle is ~40/min across the server (10 per worker) rather than 10/min, and counters reset on worker restart. This did not affect the measurements above (each student logged in once), but for production-grade throttle consistency configure a shared cache (PostgreSQL or Redis).

## 4. Recommendations

### 4.1 Gunicorn workers

- **4 workers** is adequate for the observed workload. During uploads the workers were only ~1 core busy; during login they were already saturating the 4-thread host with PBKDF2 hashing.
- The login phase is **CPU-bound**, not worker-bound: adding workers cannot create hashing throughput the CPU does not have. On a larger server, `2 × cores + 1` workers would still be the right starting point; on this 4-thread laptop 4 is already at that mark.
- Recommendation: Keep **4 workers** here. If login throughput must improve in production, size the deployment by hashing capacity (CPU cores) first, and consider serving login separately from upload traffic.

### 4.2 Database connection pooling (`CONN_MAX_AGE`)

- `CONN_MAX_AGE=60` is already set in `config/settings.py`. During the test, PostgreSQL used only 3.19 CPU-seconds total, so connection reuse is not a bottleneck.
- Recommendation: Keep `CONN_MAX_AGE=60`; a small pool (e.g., `pgbouncer` or `CONN_MAX_AGE=300`) is only worth adding when request volume grows.

### 4.3 Indexes

- The test had 0 errors and all queries completed successfully. No missing indexes were detected.
- Existing indexes from prior migrations (exam questions, session constraints, user lookups by `student_id`) are sufficient for this workload.
- Recommendation: No new indexes needed for Phase 9.3. Monitor query plans if upload payload size or answer/event count increases.

### 4.4 Throttle configuration for load testing

- The per-IP login throttle (10/min) is intentional production behavior. For load testing that exercises 300+ concurrent students:
  - **Use distinct source IPs** (as this test does) to avoid a single-IP bottleneck while still exercising the throttle code path.
  - **Or** temporarily raise the throttle rate in a dedicated load-test settings file (e.g., `LOADTEST_LOGIN_THROTTLE_RATE=60/min`) to measure pure server capacity.
  - **Or** configure a shared cache (Redis) for consistent cross-worker throttle enforcement.

### 4.5 Additional considerations

- **Caching**: Add `CACHES` configuration with a shared backend (PostgreSQL `LOCAL` or Redis) for production-grade throttle consistency.
- **Connection limits**: PostgreSQL default `max_connections=100` is sufficient for 300 students when using connection pooling (`CONN_MAX_AGE`) and short-lived connections per student.
- **Payload size**: The upload payload (~2–3 KB per session) is well within the 2 MiB `MAX_SESSION_BYTES` limit.
- **Monitoring**: The `ProcessCpuMonitor` in the script successfully sampled `/proc` CPU jiffies for PostgreSQL and Gunicorn processes without requiring `psutil`. This pattern can be reused for future performance testing.

## 5. Conclusion

The Phase 9.3 load test demonstrates that:

- The system handles **300 students logging in and uploading one full session each** with **zero errors**.
- **Upload performance** is strong: 300 uploads in ~11 s at ~28 req/s (p95 ~10 s of queueing under a simultaneous burst).
- **Login performance** is CPU-bound on PBKDF2 password hashing (1.5M iterations): 300 logins need ~640 CPU-seconds on this host, so all 300 logins complete in ~202 s on 4 threads. The database is not a factor (3.19 CPU-seconds total).
- **Gunicorn 4 workers** + **PostgreSQL with `CONN_MAX_AGE=60`** is sufficient for the observed workload.
- No new database indexes are required for the current feature set.

The 60-second total target is not achievable on this 2-core/4-thread laptop because password hashing alone needs ~640 CPU-seconds at Django's default iteration count. Meeting it would require ~11 cores of hashing throughput, a lower PBKDF2 iteration count (weakens password security; not recommended), or an off-host hashing service. On production hardware with more cores, login time scales roughly inversely with available CPU.

---
*Report generated by `backend/scripts/load_test.py` using only the Python standard library. No third-party load-testing libraries were required.*