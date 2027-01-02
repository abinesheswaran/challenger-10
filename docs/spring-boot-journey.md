# The Spring Boot Journey 🛫
### From `main()` to traces, in simple words

> Built as a URL shortener over a 10-day holiday (Dec 2026 – Jan 2027).
> The analogies used throughout: **the Spring Airport** ✈️ (request flow) and **the Kitchen** 🍳 (CPU & threads).

---

## Contents
1. [What we built](#1-what-we-built)
2. [How Spring Boot starts](#2-how-spring-boot-starts)
3. [Beans, DI and proxies](#3-beans-di-and-proxies)
4. [The Spring Airport: one request's journey](#4-the-spring-airport-one-requests-journey)
5. [Threads: Tomcat, Netty, virtual threads](#5-threads-tomcat-netty-virtual-threads)
6. [Security: JWT and JWKS](#6-security-jwt-and-jwks)
7. [Validation and errors](#7-validation-and-errors)
8. [Database: JPA, Hibernate, HikariCP](#8-database-jpa-hibernate-hikaricp)
9. [Redis cache](#9-redis-cache)
10. [Observability: metrics, traces, logs](#10-observability-metrics-traces-logs)
11. [Kubernetes](#11-kubernetes)
12. [CPU, cores, threads and throttling (the kitchen)](#12-cpu-cores-threads-and-throttling-the-kitchen)
13. [Performance: throughput vs latency](#13-performance-throughput-vs-latency)
14. [Load test results](#14-load-test-results)
15. [Autoscaling and cascading failure](#15-autoscaling-and-cascading-failure)
16. [Debugging stories](#16-debugging-stories)
17. [Numbers worth remembering](#17-numbers-worth-remembering)

---

## 1. What we built
A URL shortener: `POST /shorten` gives a 6-character code, `GET /{code}` redirects (302).

```
Postman / k6 ──► url-shortener ──► Redis   (fast answers)
                    │  ▲       └─► Postgres (the truth)
                    │  └── public key (JWKS) ◄── auth-server (issues JWTs)
                    ├─ metrics ─► Prometheus ─┐
                    ├─ traces ──► Tempo ──────┼─► Grafana
                    └─ logs ──► Alloy ► Loki ─┘
```
Everything runs locally (docker-compose) and on **minikube** (namespace `c10`).

📸 *Screenshot: Grafana dashboard overview*

---

## 2. How Spring Boot starts
1. `mvn spring-boot:run` / `java -jar app.jar` → the **JVM** looks for `main()`
2. `main()` calls `SpringApplication.run(App.class, args)` → Spring takes over
3. **Environment** is prepared → `application.properties`, environment variables, profiles
   - Env vars override properties: `SPRING_DATASOURCE_URL` → `spring.datasource.url` (that's how k8s configures us)
4. The **ApplicationContext** is created → the airport's restricted zone where all objects (beans) live
5. **Component scan** → finds `@Component`, `@Service`, `@Repository`, `@Controller`, `@Configuration`
6. **Auto-configuration** → looks at the **classpath** (the jars Maven downloaded):
   - Postgres driver + JPA → `DataSource`, **HikariCP**, **Hibernate**
   - `spring-boot-starter-webmvc` → **embedded Tomcat**, `DispatcherServlet`, Jackson
   - Redis starter → Lettuce client; Actuator → health and metrics; OpenTelemetry → tracing
7. **Beans are created** (singletons), dependencies injected through constructors
8. **Tomcat starts** inside the same JVM → listens on **8080** → ready ✅

💡 Tomcat is just a library in our JVM, not a separate server.

📸 *Screenshot: startup logs with `🏗️ [Spring startup]`*

---

## 3. Beans, DI and proxies
- **Bean** = an object Spring creates and manages. **One instance** (singleton) shared by all requests
  → beans must be **stateless** (no per-request data in fields)
- **Dependency Injection** = Spring hands each bean what it needs via the constructor
  ```java
  public UrlService(ShortUrlRepository repository, CodeGenerator codeGenerator, UrlCache urlCache)
  ```
- **Proxy** = a wrapper Spring puts around a bean to add behaviour (transactions, security, exception translation)
  - Our repository was injected as `$Proxy196` (JDK proxy)
  - ⚠️ **Self-invocation trap**: calling a `@Transactional` method from inside the same class skips the proxy → no transaction
  - ⚠️ `@Transactional` on a **private** method does nothing
- `extends JpaRepository` = **what** the repository is (an interface Spring implements for us);
  constructor injection = **how** the service gets it

---

## 4. The Spring Airport: one request's journey
| Spring | Airport | Our log banner |
|---|---|---|
| Tomcat | 🚪 Entry gate: accepts the connection, assigns a staff member (thread) | `PASSENGER #N START` |
| Servlet filters | 🧾 Entrance checks (logging, CORS) | `TomcatDoorFilter` |
| Spring Security | 🛂 Passport check (one filter inside the chain) | `🛂` |
| DispatcherServlet | 🏢 Hall manager: everyone arrives here after security | |
| HandlerMapping | 🧭 Guide: which gate (controller method)? | |
| Interceptors | 📋 Departure board | `DepartureBoardInterceptor` |
| HandlerAdapter | 👩‍✈️ Flight attendant: unpacks JSON (Jackson), validates (`@Valid`), calls the method | `GateStaffAdvice` |
| Controller | ✈️ The plane | `✈️ [Plane]` |
| Service | 👨‍✈️ The pilot: business logic | `👨‍✈️ [Pilot]` |
| Repository | 📦 Cargo hold: talks to the DB | |
| Redis | 🧠 Memory | `🧠 [Memory] HIT / MISS` |
| Exception handler | 🚨 Incident desk | `🚨 [Incident desk]` |

**Full path:**
```
client ─TCP─► Tomcat acceptor → poller → worker thread (http-nio-8080-exec-N)
  → filters → Spring Security (BearerTokenAuthenticationFilter → AuthorizationFilter)
  → DispatcherServlet → HandlerMapping → interceptors → HandlerAdapter (JSON → object, @Valid)
  → UrlController → UrlService → UrlCache (Redis) → ShortUrlRepository → Hikari → Postgres
  ← response (302 / 200 / 404) ← same thread returns to the pool
```
- The same thread carries the request from start to end (**thread-per-request**)
- `DispatcherServlet` initialises **lazily**, on the first request

📸 *Screenshot: a full PASSENGER START → END log block*

---

## 5. Threads: Tomcat, Netty, virtual threads
- **Tomcat (Spring MVC)**: one thread per request. Starts with **10**, grows to **200**. When all are busy,
  **100** more connections wait in the accept queue
- A thread waiting for the DB **does nothing** but still occupies memory (~1 MB stack)
- **ThreadLocal** = each thread's private pocket. Spring keeps the security context and the current
  transaction there (that's why the same thread matters)
- **Virtual threads** (Java 21, `spring.threads.virtual.enabled=true`): thousands of cheap threads;
  when one waits for I/O, the JVM parks it and the carrier thread does other work
- **Netty (WebFlux)**: a few event-loop threads, never block, everything async
  - Our **Redis client (Lettuce)** already runs on Netty: one shared connection, many requests at once
- **Context switching** = the OS swapping threads on a core. Cheap, but not free; thousands of busy
  threads on 4 cores waste time swapping

---

## 6. Security: JWT and JWKS
```
1. Client → auth-server  POST /token {username}
2. auth-server signs a JWT with its PRIVATE key (RS256): iss, sub, exp, scope "url:read url:write"
3. Client → url-shortener  Authorization: Bearer <JWT>
4. url-shortener (first time only) → GET auth-server/.well-known/jwks.json → caches the PUBLIC key
5. Verifies signature + issuer + expiry → builds authorities SCOPE_url:read, SCOPE_url:write
6. AuthorizationFilter: POST /shorten needs SCOPE_url:write
```
- 🔑 Private key = the **RBI printing press** (only the auth server has it);
  public key = the **note-checking machine** (anyone can verify, nobody can print)
- The JWKS is fetched **lazily** (on the first request with a token), not at startup, so no logs until then
- **401** = "who are you?" (missing/invalid/expired token); **403** = "I know you, but not allowed"
- ⚠️ Sending an **expired token** gives 401 even on a `permitAll()` endpoint. Don't send a token if you don't need one
- Stateless sessions, CSRF off (no cookies → no CSRF risk)
- Real world: Authorization Code + PKCE for browsers, a BFF to keep tokens out of JS,
  client credentials for service-to-service

---

## 7. Validation and errors
- `@Valid` on the request body → `MethodArgumentNotValidException` → **400**
- `@Size` on a path variable (method validation) → `HandlerMethodValidationException` → **400**
- Domain errors are thrown by the **service** (`UrlNotFoundException`) → `@RestControllerAdvice` → **404**
- Everything unexpected → **500** "Something went wrong" (the stack trace goes to the log, never to the client)
- Responses use **ProblemDetail** (RFC 9457): `{"title":"Not Found","status":404,"detail":"..."}`

---

## 8. Database: JPA, Hibernate, HikariCP
### Hibernate's notebook 📒 (persistence context)
- When a transaction begins, Hibernate gives us a **pen and paper**
- Every entity we load is noted; we change plain Java objects, **no `save()` needed**
- At commit, Hibernate compares **before vs after** (*dirty checking*) → writes the SQL → commits
- **No `@Transactional`** → every repository call gets its own tiny transaction; the notebook is thrown
  away, so later changes are not saved
- Entity states: new → **managed** (in the notebook) → detached (notebook gone) → removed
- `IDENTITY` ids force an **immediate INSERT** (the DB must give us the id)
- **First-level cache** = this notebook (per transaction). **Second-level** = optional, shared across the app.
  Our Redis is a separate **application cache**

### Traps
- **N+1**: 1 query for the list + 1 per row. Fix: fetch join / DTO projection
- **LazyInitializationException**: touching a lazy field after the notebook is closed.
  We set `spring.jpa.open-in-view=false` so this shows up early instead of holding connections for the whole request
- **Lost update**: two transactions overwrite each other. Fix: `@Version` (optimistic), `SELECT ... FOR UPDATE`
  (pessimistic), or atomic SQL `UPDATE ... SET clicks = clicks + 1`
- **Unique constraint + retry**: our `shorten()` retries up to 3 times on a code collision
  (`DataIntegrityViolationException`). It is deliberately **not** `@Transactional`, so each try is a fresh transaction

### HikariCP 🏦 (the bank counters)
- A fixed pool of ready connections (**10** by default, **5** in our k8s)
- A transaction **holds a connection for its whole life** → keep transactions short, never call another API inside one
- A thread with no free connection **waits** (up to **30 s**, then an error)
- Budget: `pods × pool size < Postgres max_connections (100)`. Past that: PgBouncer, read replicas, caching, async (Kafka)

📸 *Screenshot: Grafana Hikari panel during the pool=1 experiment*

---

## 9. Redis cache
**Cache-aside** in `UrlService.resolve()`:
```
GET /{code} → Redis GET url:{code}
   HIT  → redirect (about 4 ms end to end locally)
   MISS → Postgres SELECT → Redis SET with TTL 1h → redirect (about 280 ms cold)
DELETE /{code} → delete in DB → evict from Redis
```
- Redis down? `UrlCache` catches the error, logs a warning, **falls back to the DB**, and the app keeps working
- Short timeout (**500 ms**) so a sick Redis can't freeze our threads
- Misses (unknown codes) are **not cached** → every 404 reaches Postgres (used in the DB-reads experiment)

---

## 10. Observability: metrics, traces, logs
| Pillar | Tool | Airport | Answers |
|---|---|---|---|
| 📊 Metrics | Actuator → Micrometer → **Prometheus** | Departure board: counts and timings | **What** is wrong? |
| 🧵 Traces | OpenTelemetry → **Tempo** | One passenger's journey, step by step | **Where** did the time go? |
| 📜 Logs | stdout → **Alloy** → **Loki** | The staff diary | **Why** did it happen? |
| 🖥️ All three | **Grafana** | The control room | |

### Metrics
- `/actuator/prometheus` exposes everything; Prometheus **pulls** (scrapes) every few seconds
- In k8s, Prometheus **discovers pods** via annotations (`prometheus.io/scrape: "true"`)
- **Percentiles**: line up 100 requests by duration. **p50** = the normal one, **p99** = the unlucky one.
  Averages hide pain; p99 shows it

### Traces
- `spring-boot-starter-opentelemetry` + `datasource-micrometer` (for JDBC spans)
- Every request gets a **traceId**; each step is a **span**:
```
http get /{code}                 2.6 ms
├─ security filterchain before   0.34 ms
├─ secured request               2.0 ms
│  ├─ get          (Redis)       0.23 ms
│  ├─ connection   (Hikari)      0.59 ms
│  └─ query        (Postgres)    0.21 ms
└─ security filterchain after    0.09 ms
```
- **Sampling**: 100% locally, **10%** in k8s (tracing everything at 15K req/s would flood the system)
- `/actuator` requests are **not traced** (`TracingConfig`), otherwise health probes drown the real traffic

### Logs
- Log pattern includes the traceId: `10:52:31.807 [http-nio-8080-exec-1] [0b39ee23...] 🚨 [Incident desk] ... -> 404`
- Alloy reads pod logs via the Kubernetes API and pushes them to Loki with labels `app`, `pod`, `namespace`
- Grafana links them: **log → trace** (click the traceId) and **trace → logs** ("Logs for this span")

📸 *Screenshot: a Tempo trace waterfall* · 📸 *Screenshot: Loki logs with the traceId link*

---

## 11. Kubernetes
- **Deployment** = the photocopier: keeps N identical **pods** running (self-healing, rolling updates)
- **Service** = a stable name + load balancer (`postgres:5432`, `url-shortener:8080`). It has no CPU; it's just routing
- **Secret / ConfigMap** = passwords and files (keys, configs, dashboards) mounted into pods
- **PVC** = a disk that survives pod restarts (Postgres data)
- **Probes**
  - readiness = "can I take traffic?" (if not, removed from the Service)
  - liveness = "am I stuck?" (if not alive, restarted)
  - startup = "give me time to boot"
- **Resources**: `requests` = reserved (used for scheduling), `limits` = the hard cap (CPU → throttled, memory → killed)
- **port-forward** = a door from the laptop into the cluster. It always talks to **one pod**, and closing the terminal
  closes the door, not the app
- Load balancing works per **connection**, not per request (keep-alive connections stick to a pod)

📸 *Screenshot: `kubectl get pods` + the "requests by pod" panel*

---

## 12. CPU, cores, threads and throttling (the kitchen)
| Kitchen | Computer |
|---|---|
| 🔥 Burner | CPU core |
| 👨‍🍳 Cook | Thread (a Tomcat worker) |
| 🧑‍🍳 Head cook | OS scheduler |
| 🫓 Dish | One request |
| 🏠 Kitchen team | Pod (its own cooks and gas quota) |
| ⛽ Gas quota | k8s CPU limit |

- Only a cook **at a burner** is cooking. Cooks waiting for the DB **step away** so others can cook
- The head cook gives **short turns** (a few ms) and taps the shoulder → the next cook (preemption)
- **CPU limit `1`** → Linux rule `cpu.max = 100000 100000` → **100 ms of cooking per 100 ms window** for the whole pod
  - With 4 busy cores, the quota is gone in **25 ms** → the pod **freezes for 75 ms**, even with free burners
  - That's **CPU throttling** → it's why p99 (32 ms) ≫ p50 (0.3 ms)
- **Who decides what**: *we* choose the amount (YAML) → *kubelet* writes the cgroup rule → the *Linux kernel* enforces it
- Proof from our pod: `nr_throttled 2148` windows, `throttled_usec` ≈ 171 s
- Many teams set CPU **requests but no CPU limit** (to avoid throttling), but always set **memory limits**

---

## 13. Performance: throughput vs latency
- **Throughput** = dosas per second the kitchen makes (decided by the **burners**)
- **Latency** = how long one customer waits (decided by the **queue length**)

Example: 1 dosa = 1 s, 4 burners
- 4 customers → each waits 1 s, **4 dosas/s**
- 20 customers at once → still **4 dosas/s**, but the last one waits **5 s** → latency spikes, throughput flat
- 20 customers ordering once every 20 s on average → fine… until they all arrive **together** (a burst)

**Little's Law**: `users in the system = throughput × time per request`
- 20 users = 15,260/s × 1.3 ms ✅ · 5 users = 16,661/s × 0.3 ms ✅

**Saturation** = throughput stays flat while latency rises. The fix is more capacity (CPU / pods),
not more threads.

📸 *Screenshot: latency p50/p95/p99 panel, 5 vs 20 users*

---

## 14. Load test results
k6 runs **inside minikube** (`./perf/run.sh`, max 50 users, auto-abort above 10% errors). 3 app pods unless noted.

| # | Experiment | Users | req/s | p50 | p99 | Lesson |
|---|---|---|---|---|---|---|
| 1 | Cache hits | 20 | 15,260 | 0.31 ms | 32 ms | CPU at the limit → throttling |
| 1b | Cache hits | 5 | 16,661 | 0.18 ms | 0.55 ms | Saturation: fewer users, same throughput, much lower latency |
| 2 | DB reads | 20 | 10,136 | 0.40 ms | 48 ms | Indexed SELECTs are fast; pool 3–5 of 5 busy |
| 2x | DB reads (k6 bug) | 20 | 147–323 | 0.3 ms | max 15 s | The load generator was the bottleneck |
| 3 | Pool = 1 | 20 | n/a | n/a | n/a | 16 threads pending; threads wait, connections are the limit |
| 4 | Writes | 20 | 4,666 | 1.06 ms | 79 ms | Commit (disk) dominates, JWT is only 55 µs |
| 5 | 1 pod | 20 | 6,018 | 0.47 ms | 78 ms | 3 pods ≈ 2.5× one pod |
| 6 | HPA 1 → 4 | 20 | 6,760 | 0.45 ms | 62 ms (max 70 s) | ~90 s until the new pods help |
| 7 | INFO logs + k6 | 20 | 632 | 2.5 ms | 94 ms (max 2 min) | Log flood → node overload → DNS down → crash loop |

📸 *Screenshot: k6 summary* · 📸 *Screenshot: HPA scaling in Grafana*

---

## 15. Autoscaling and cascading failure
**HPA** = the restaurant manager: `pods needed = current pods × (current CPU ÷ target CPU)`
- Ours: 1–4 pods, target **80% of the CPU request** (200m), scale down after 60 s of calm
- What we saw: 1 pod overloaded → HPA asks for 4 after ~30 s → all serving after ~90 s → p99 back to 2 ms

**The Chernobyl question ☢️**: what really melts down?
```
spike → pod slow → liveness probe times out → k8s restarts it
→ remaining pods get more traffic → also slow → restarted → 💥 zero capacity
```
We lived a version of it (experiment 7): a log flood overloaded the node → CoreDNS restarted → pods
couldn't resolve `postgres` → `UnknownHostException` → crash loop.

**Control rods 🧯**
1. Headroom: `minReplicas ≥ 2–3`, target 60–70% CPU
2. Scale **before** known peaks (IRCTC Tatkal at 10:00 → scale at 9:45)
3. Probes done right: liveness cheap and lenient (never check the DB), readiness to shed traffic, startupProbe for boot
4. Load shedding: a fast 503 beats everyone waiting; rate limits, timeouts, circuit breakers, bulkheads
5. Start faster: AOT, CDS, GraalVM native, CRaC
6. Absorb spikes before the app: CDN, cache
7. Alert on p99, throttling, Hikari pending, restarts
8. Rehearse: spike tests and chaos engineering

**Autoscaling is the fire brigade 🚒. It arrives after the fire starts. Keep extinguishers in the room.**

---

## 16. Debugging stories
| Symptom | Cause | Lesson |
|---|---|---|
| auth-server won't start on 9000 | A system/VPN service owns 9000 | Moved to 9500; check `lsof -i :PORT` |
| 401 on a `permitAll` endpoint | An **expired** token was being sent | Invalid token → 401 even on public endpoints |
| k6 shows 15 s requests, server says < 1 s | k6 created 200K metric series (one per random URL) | Tag dynamic URLs with one `name`; check the load generator first |
| "Writes are slow because of JWT" | Trace showed JWT = 55 µs, commit ≈ 3 ms | Metrics suggest, traces prove |
| Pods crash-looping with `UnknownHostException: postgres` | Node overloaded by a log flood → DNS restarted | Logs are load too; keep WARN during load tests |
| Pods crash once at first deploy | Postgres not ready yet | k8s retries (self-healing); readiness probes gate traffic |
| Traces full of `/actuator/health` | Probes and scrapes are traced too | Filter with an `ObservationPredicate` |

---

## 17. Numbers worth remembering
| Thing | Default | Ours |
|---|---|---|
| Tomcat threads | 10 → 200 | same |
| Tomcat accept queue | 100 | same |
| Tomcat max connections | 8,192 | same |
| Hikari pool | 10 | 5 in k8s |
| Hikari connection timeout | 30 s | same |
| Postgres `max_connections` | 100 | same |
| JWT lifetime | n/a | 1 h |
| Redis timeout | 60 s | 500 ms |
| Cache TTL | n/a | 1 h |
| k8s CPU window | 100 ms | limit 1 CPU, request 250m |
| Trace sampling | 10% | 100% local, 10% k8s |
| Tempo retention | n/a | 2 h |
| Loki retention | n/a | 24 h |
