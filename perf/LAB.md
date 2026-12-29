# Load-test lab

## Setup: 3 windows
| Window | Command / URL | Shows |
|---|---|---|
| **Terminal A** (tunnels) | `./infra/k8s/port-forward.sh` (keep open) | Needed for Grafana |
| **Terminal B** (load) | `./perf/run.sh <scenario> <vus> <duration>` | k6 summary at the end |
| **Terminal C** (live CPU) | `watch -n 2 kubectl -n c10 top pods` (or loop it, see below) | CPU/memory per pod, live |
| **Browser** | http://localhost:3001/d/url-shortener | Every organ, live |

No `watch` on macOS? Use: `while true; do clear; kubectl -n c10 top pods; sleep 2; done`

Safety: everything runs inside minikube (max 4 CPU / 5 GB of your Mac), `run.sh` refuses more than 50 VUs,
and k6 aborts by itself if more than 10% of requests fail. Ctrl+C in Terminal B stops watching; to stop the
test itself: `kubectl -n c10 delete job k6`.

Scenarios: `cache-hits` (Redis only), `db-reads` (Postgres SELECT per request), `writes` (INSERT per request),
`mixed` (80% hits, 10% reads, 10% writes).

---

## Experiment 1: baseline, cache hits
**Run:** `./perf/run.sh cache-hits 20 1m`

**Watch:** ⚖️ requests by pod · 🔥 CPU · 🧑‍✈️ Tomcat threads · 🚚 Hikari · Terminal C

**Expect:** about 15K req/s total, balanced across 3 pods · CPU about 1.0 per pod (its limit) · Tomcat busy far below 200 · Hikari active 0

**Think:** which organ hit 100%? Would more Tomcat threads or Hikari connections help? Why is p99 so much bigger than p50?

**Play:** run it again with `5` VUs, then `40`. Does throughput grow? Does latency?

---

## Experiment 2: DB reads (Hikari wakes up)
**Run:** `./perf/run.sh db-reads 20 1m`

**Watch:** 🚚 Hikari active / pending · ⏳ Hikari wait time · ⏱️ latency · Terminal C (postgres CPU)

**Expect:** fewer req/s than experiment 1 · Hikari active > 0 · Postgres CPU rises

**Think:** where is the time going now? Compare `avg time held` with `avg wait`.

---

## Experiment 3: starve the pool (1 connection per pod)
**Change:** `kubectl -n c10 set env deploy/url-shortener SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=1`
(rolling restart, about 30 s. Terminal A's url-shortener tunnel breaks; Grafana keeps working)

**Run:** `./perf/run.sh db-reads 20 1m`

**Watch:** 🚚 **PENDING** · ⏳ **wait time** · ⏱️ p95/p99 · 🧑‍✈️ Tomcat busy

**Expect:** pending > 0 (threads queueing for the single radio channel) · wait time jumps · Tomcat busy rises (threads stuck waiting)

**Think:** CPU is now LOW but the app is slow. Why? (Chunk 3: waiting in Hikari vs waiting on the socket)

**Reset:** `kubectl apply -f infra/k8s/40-url-shortener.yaml`

---

## Experiment 4: writes
**Run:** `./perf/run.sh writes 20 1m`

**Watch:** ⏳ avg time held · ⏱️ latency · Terminal C (postgres)

**Think:** why are INSERTs slower than SELECTs? (commit = flush to disk; IDENTITY = one round trip per insert)

**Check afterwards:** `kubectl -n c10 exec deploy/postgres -- psql -U c10 -d urlshortener -c "select count(*) from short_url;"`

---

## Experiment 5: 1 pod vs 3 pods
**Change:** `kubectl -n c10 scale deploy/url-shortener --replicas=1`

**Run:** `./perf/run.sh cache-hits 20 1m` and compare with experiment 1

**Think:** did throughput drop to about 1/3? Is it exactly 1/3? What is now at 100%?

**Reset:** `kubectl -n c10 scale deploy/url-shortener --replicas=3`

---

## Experiment 6: virtual threads
**Change:** `kubectl -n c10 set env deploy/url-shortener SPRING_THREADS_VIRTUAL_ENABLED=true`

**Run:** experiments 1 and 3 again (for 3, also set the pool to 1)

**Watch:** 🧑‍✈️ Tomcat threads panel (what happens to it?) · 🧵 JVM threads · 🚚 pending

**Think:** did virtual threads help when CPU was the limit? When the pool was the limit? (Level 2, Q10)

**Reset:** `kubectl apply -f infra/k8s/40-url-shortener.yaml`
