# Challenger-10 🚀

A holiday project to learn **Spring Boot internals end to end** by building a URL shortener,
then running, observing, load testing and breaking it on Kubernetes.

📖 **The full story, from startup to traces:** [docs/spring-boot-journey.md](docs/spring-boot-journey.md)
🧪 **Every load test with screenshots:** [docs/perf-tests.md](docs/perf-tests.md)

---

## What's inside
```
Postman / k6 ──► url-shortener (Spring Boot, Tomcat) ──► Redis (cache)
                     │   ▲                            └─► Postgres (data)
                     │   └── JWKS public key ◄── auth-server (issues JWTs)
                     │
                     ├─ metrics ─► Prometheus ─┐
                     ├─ traces ──► Tempo ──────┼─► Grafana
                     └─ logs ──► Alloy ► Loki ─┘
```

| Folder | What |
|---|---|
| `url-shortener/` | The app: controller → service → repository, security, cache, tracing |
| `auth-server/` | Dummy OAuth server: signs JWTs with our RSA key, serves JWKS |
| `infra/docker-compose.yml` | Local Postgres, Redis, Prometheus, Grafana |
| `infra/k8s/` | Everything on minikube (namespace `c10`) |
| `perf/` | k6 load tests + the interactive lab ([perf/LAB.md](perf/LAB.md)) |
| `postman/` | Collection + environments |
| `docs/` | Learning notes (PDF source) + screenshots |

**Stack:** Java 21 · Spring Boot 4.2 · Spring Security (resource server) · JPA/Hibernate · HikariCP ·
PostgreSQL 17 · Redis 7 · Micrometer · OpenTelemetry · Prometheus · Grafana · Tempo · Loki · Alloy ·
Docker · minikube · k6

---

## Endpoints
| Method | Path | Auth | Result |
|---|---|---|---|
| POST | `/shorten` `{"url": "https://..."}` | `SCOPE_url:write` | 200 `{code, shortUrl}` |
| GET | `/{code}` | public | 302 → long URL, or 404 |
| DELETE | `/{code}` | `SCOPE_url:write` | 204, or 404 |
| POST | auth-server `/token` `{"username": "..."}` | none | JWT (1 h) |
| GET | auth-server `/.well-known/jwks.json` | none | public key |

---

## 🧪 Load tests we ran (k6 inside minikube, 3 app pods unless noted)
| # | Experiment | Users | req/s | p50 | p99 | What we learned |
|---|---|---|---|---|---|---|
| 1 | Cache hits (Redis) | 20 | 15,260 | 0.31 ms | 32 ms | CPU hit the 1-core limit → throttling makes p99 ≫ p50 |
| 1b | Cache hits | 5 | 16,661 | 0.18 ms | 0.55 ms | Same throughput with fewer users → **saturation**; extra users only queue (Little's Law) |
| 2 | DB reads (404, SELECT) | 20 | 10,136 | 0.40 ms | 48 ms | Indexed Postgres lookups are fast; 3–5 of 5 Hikari connections busy |
| 2x | DB reads **before the k6 fix** | 20 | 147–323 | 0.3 ms | 10–94 ms, max 15 s | **k6 was the bottleneck** (200K unique URL metrics). Always check the load generator |
| 3 | DB reads, Hikari pool = 1 | 20 | n/a | n/a | n/a | Up to 16 threads pending, 20 Tomcat threads busy *waiting*, max wait 103 ms |
| 4 | Writes (POST, INSERT) | 20 | 4,666 | 1.06 ms | 79 ms | Tracing showed the cost is the **commit to disk**, not JWT (55 µs) |
| 5 | Cache hits, **1 pod** | 20 | 6,018 | 0.47 ms | 78 ms | 3 pods ≈ 2.5× of 1 pod (shared node, k6 on the same machine) |
| 6 | **HPA** 1 → 4 pods, 3 min | 20 | 6,760 | 0.45 ms | 62 ms, max 70 s | ~90 s to get all 4 pods serving → autoscaling is the fire brigade, not the extinguisher |
| 7 | 💥 k6 with INFO logs | 20 | 632 | 2.5 ms | 94 ms, max 2 min | Log flood overloaded the node → DNS down → pods crash-looped (cascading failure) |

📸 *Screenshots: `docs/images/`*

---

## Quick start (Kubernetes)
```bash
minikube start --driver=docker --cpus=4 --memory=7g   # 5g is too small once Tempo/Loki/Alloy run
minikube addons enable metrics-server
kubectl apply -f infra/k8s/00-namespace.yaml
kubectl -n c10 create secret generic auth-keys \
  --from-file=auth-server/keys/private.pem --from-file=auth-server/keys/public.pem
kubectl -n c10 create configmap grafana-dashboards --from-file=infra/grafana/dashboards/ \
  --dry-run=client -o yaml | kubectl apply -f -

(cd url-shortener && ./mvnw -q package -DskipTests) && docker build -t url-shortener:dev url-shortener
(cd auth-server   && ./mvnw -q package -DskipTests) && docker build -t auth-server:dev auth-server
minikube image load --overwrite=true url-shortener:dev
minikube image load --overwrite=true auth-server:dev
kubectl apply -f infra/k8s/

./infra/k8s/port-forward.sh        # keep this terminal open
```
| What | URL |
|---|---|
| url-shortener | http://localhost:8090 |
| auth-server | http://localhost:9600 |
| Prometheus | http://localhost:9091 |
| Grafana | http://localhost:3001/d/url-shortener (Explore → Tempo / Loki) |

Local (no k8s): `docker compose -f infra/docker-compose.yml up -d`, then run both apps from the IDE
(url-shortener 8080, auth-server 9500).

---

## 🧰 Important commands

### Cluster health
```bash
minikube status                                   # after a Docker restart: minikube start
kubectl -n c10 get pods                           # all Running 1/1?
kubectl -n c10 top pods                           # live CPU / memory
while true; do clear; kubectl -n c10 top pods; sleep 2; done   # macOS "watch"
kubectl -n c10 get events --sort-by=.lastTimestamp | tail -20  # what went wrong
kubectl -n c10 logs <pod> --previous              # logs of the crashed container
kubectl -n kube-system get pods                   # DNS, API server, metrics-server
```

### Deploy a new app version
```bash
(cd url-shortener && ./mvnw -q package -DskipTests) && docker build -t url-shortener:dev url-shortener
minikube image load --overwrite=true url-shortener:dev
kubectl -n c10 rollout restart deploy/url-shortener
kubectl -n c10 rollout status deploy/url-shortener
```

### Load tests (safe: max 50 users, runs inside minikube)
```bash
./perf/run.sh cache-hits 20 1m     # scenarios: cache-hits | db-reads | writes | mixed
kubectl -n c10 delete job k6       # stop a running test
```
⚠️ Keep app logs at WARN during load tests:
`kubectl -n c10 set env deploy/url-shortener LOGGING_LEVEL_COM_CHALLENGER_URLSHORTENER=WARN`

### Experiments
```bash
kubectl -n c10 set env deploy/url-shortener SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=1   # squeeze the pool
kubectl -n c10 set env deploy/url-shortener SPRING_THREADS_VIRTUAL_ENABLED=true           # virtual threads
kubectl -n c10 scale deploy/url-shortener --replicas=1                                     # 1 pod
kubectl -n c10 get hpa url-shortener -w                                                    # watch autoscaling
kubectl apply -f infra/k8s/40-url-shortener.yaml                                           # reset
```

### See CPU throttling inside a pod
```bash
kubectl -n c10 exec deploy/url-shortener -- cat /sys/fs/cgroup/cpu.max /sys/fs/cgroup/cpu.stat
# cpu.max "100000 100000" = 100 ms quota per 100 ms window; watch nr_throttled grow during a test
```

### PromQL (Prometheus / Grafana)
```
sum(rate(http_server_requests_seconds_count{uri!~"/actuator.*"}[1m]))                # req/s
histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket[1m]))) # p99
tomcat_threads_busy_threads                                                           # busy Tomcat threads
hikaricp_connections_active   /   hikaricp_connections_pending                        # DB pool
process_cpu_usage                                                                     # CPU per pod
```

### TraceQL (Tempo)
```
{ name = "http get /{code}" }           all redirects
{ duration > 1ms }                      slow spans
{ name = "query" }                      requests that reached Postgres
{ span.status = "404" }                 404s
```

### LogQL (Loki)
```
{app="url-shortener"}
{app="url-shortener"} |= "Incident desk"
{app="url-shortener"} |= "<traceId>"     logs of one request
{app="auth-server"}
```
