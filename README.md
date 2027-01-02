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
Re-run on 2027-01-02 on a 4 CPU / 7 GB minikube. Full write-up with every Grafana panel, and how to reproduce it:
**[docs/perf-tests.md](docs/perf-tests.md)**

| # | Experiment | Users | req/s | p50 | p95 | p99 | What we learned |
|---|---|---|---|---|---|---|---|
| 1 | Cache hits (Redis) | 20 | 10,759 | 0.34 ms | 1.34 ms | 52.7 ms | 1-CPU limit → throttling + GC pauses make p99 ≫ p50 |
| 1b | Cache hits | 5 | 14,028 | 0.20 ms | 0.32 ms | 0.64 ms | Fewer users → **more** throughput: past saturation, users only queue |
| 2 | DB reads (404, SELECT) | 20 | 6,874 | 0.64 ms | 3.1 ms | 69.3 ms | A miss costs ~1.6× the CPU of a hit; pool fine (pending 0) |
| 3 | DB reads, Hikari pool = 1 | 20 | 5,671 | 0.88 ms | 4.61 ms | 63.4 ms | Pool queue: up to 10 pending, avg wait 20 µs → 1.9 ms |
| 4 | Writes (POST, INSERT) | 20 | 5,996 | 0.95 ms | 3.94 ms | 65.9 ms | COMMIT holds a connection ~3× longer; auth-server idle (JWT checked locally) |
| 5 | Cache hits, **1 pod** | 20 | 5,482 | 0.50 ms | 31.7 ms | 50.0 ms | 3 pods ≈ 2× of 1 pod (shared 4-CPU node); queue before Tomcat is invisible to Spring |
| 6 | **HPA** 1 → 4 pods, 3 min | 20 | 7,167 | 0.41 ms | 3.83 ms | 68.5 ms | ~3 min to reach 4 pods; cold pods drag all users; 4th pod adds nothing |
| 7 | 💥 k6 with INFO logs (not re-run) | 20 | 632 | 2.5 ms | 72 ms | 94 ms | Log flood overloaded the node → DNS down → pods crash-looped |

> 🐞 Earlier, one DB-reads run gave only 147–323 req/s. **k6 itself was the bottleneck** (200K unique URL metrics).
> Fixed with a `name` tag in the script. Always check the load generator.

---

## Quick start (Kubernetes)
```bash
minikube start --driver=docker --cpus=4 --memory=7g   # 5g is too small once Tempo/Loki/Alloy run
minikube addons enable metrics-server
./auth-server/keys/generate-keys.sh                     # creates private.pem / public.pem (git-ignored)
kubectl apply -f infra/k8s/00-namespace.yaml
kubectl -n c10 create secret generic auth-keys \
  --from-file=auth-server/keys/private.pem --from-file=auth-server/keys/public.pem
kubectl -n c10 create configmap grafana-dashboards --from-file=infra/grafana/dashboards/ \
  --dry-run=client -o yaml | kubectl apply -f -

(cd url-shortener && ./mvnw -q package -DskipTests) && docker build -t url-shortener:dev url-shortener
(cd auth-server   && ./mvnw -q package -DskipTests) && docker build -t auth-server:dev auth-server
minikube image load --overwrite=true url-shortener:dev
minikube image load --overwrite=true auth-server:dev
kubectl apply -f infra/k8s/                              # includes the HPA (60-hpa.yaml)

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
