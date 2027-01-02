# Performance Tests 🧪

All tests run **k6 inside minikube** via `./perf/run.sh <scenario> <users> <duration>`.
3 app pods, 1 CPU limit each, Hikari pool 5, logs at WARN, unless a section says otherwise.

## 📊 Comparison
| # | Experiment | Pods | Pool | Users | req/s | p50 | p95 | p99 | Peak app CPU | Bottleneck |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | Cache hits | 3 | 5 | 20 | 10,759 | 0.34 ms | 1.34 ms | 52.7 ms | 93–100% | CPU limit (433 throttles) + SerialGC pauses |
| 1b | Cache hits, fewer users | 3 | 5 | 5 | 14,028 | 0.20 ms | 0.32 ms | 0.64 ms | 82–85% | Not saturated: less throttling & GC → more throughput |
| 2 | DB reads | 3 | 5 | 20 | 6,874 | 0.64 ms | 3.1 ms | 69.3 ms | 88–91% | Still app CPU: each miss costs ~1.6× CPU; pool idle (pending 0) |
| 3 | DB reads, pool = 1 | 3 | 1 | 20 | 5,671 | 0.88 ms | 4.61 ms | 63.4 ms | 85–87% | Pool queue: PENDING up to 10, avg wait 1.9 ms |
| 4 | Writes | 3 | 5 | 20 | 5,996 | 0.95 ms | 3.94 ms | 65.9 ms | 90–100% | App CPU again; COMMIT holds connections ~3× longer (pool hit 5/5) |
| 5 | Cache hits, 1 pod | 1 | 5 | 20 | 5,482 | 0.50 ms | 31.7 ms | 50.0 ms | 100% flat | One 1-CPU pod: 52% throttled, GC ~100 ms/s, queue before Tomcat |
| 6 | HPA autoscaling | 1 → 4 | 5 | 20 | 7,167 | 0.41 ms | 3.83 ms | 68.5 ms | 100% per new pod | Slow scale-up (~3 min), cold pods drag all users, 4th pod adds nothing |
| 7 | 💥 Meltdown (not re-run) | 4 | 5 | 20 | 632 | 2.5 ms | 72 ms | 94 ms | n/a | Node overload from a log flood |

## 📖 How to read the numbers
- **req/s** = throughput (dosas per second)
- **p50 / p95 / p99** = line up 100 requests by duration: #50 is normal, #99 is the unlucky one
- **nr_throttled** = how many 100 ms windows the pod used up its CPU quota and had to pause

---

## 🔁 Reproduce these tests on your laptop
Everything runs **inside minikube**, so the load is capped and your laptop stays safe. k6 also runs as a pod, so you
don't need to install it.

### 1️⃣ What you need
| Tool | Version we used | Check |
|---|---|---|
| Docker Desktop | allow **≥ 5 CPUs / 8 GB** in Settings → Resources | `docker info \| grep -E "CPUs\|Memory"` |
| minikube | any recent | `minikube version` |
| kubectl | any recent | `kubectl version --client` |
| Java | 21 (the Maven wrapper `./mvnw` is in the repo) | `java -version` |
| openssl | for the JWT signing keys | `openssl version` |

### 2️⃣ One-time setup (~10 min)
```bash
git clone https://github.com/abinesheswaran/challenger-10.git && cd challenger-10

minikube start --driver=docker --cpus=4 --memory=7g       # 5g is too small with Tempo/Loki/Alloy
minikube addons enable metrics-server                     # needed for kubectl top + HPA

./auth-server/keys/generate-keys.sh                       # private.pem / public.pem (git-ignored)
kubectl apply -f infra/k8s/00-namespace.yaml
kubectl -n c10 create secret generic auth-keys \
  --from-file=auth-server/keys/private.pem --from-file=auth-server/keys/public.pem
kubectl -n c10 create configmap grafana-dashboards --from-file=infra/grafana/dashboards/

(cd url-shortener && ./mvnw -q package -DskipTests) && docker build -t url-shortener:dev url-shortener
(cd auth-server   && ./mvnw -q package -DskipTests) && docker build -t auth-server:dev auth-server
minikube image load --overwrite=true url-shortener:dev
minikube image load --overwrite=true auth-server:dev

kubectl apply -f infra/k8s/
kubectl -n c10 delete -f infra/k8s/60-hpa.yaml            # HPA off for experiments 1–5 (we want a fixed 3 pods)
kubectl -n c10 get pods -w                                # wait until everything is Running 1/1 (Ctrl+C)
```

### 3️⃣ Open 4 terminals + Grafana
| Window | Command | Keep open? |
|---|---|---|
| A | `./infra/k8s/port-forward.sh` | ✅ yes, closing it closes the "doors" (the app keeps running) |
| B | the k6 command of the experiment | runs ~1.5 min |
| C | `while true; do clear; kubectl -n c10 top pods; sleep 2; done` | ✅ |
| D | `kubectl -n c10 exec deploy/url-shortener -- cat /sys/fs/cgroup/cpu.stat` | run before **and** after the test |
| Browser | http://localhost:3001/d/url-shortener (no login needed) | set time range to "Last 15 minutes" |

Quick check that the app works: `curl -i http://localhost:8090/actuator/health` → `{"status":"UP"}`.

### 4️⃣ The recipe for each experiment
Always do the same 5 steps, so runs are comparable:
1. **Setup** (table below) and wait for `rollout status`
2. **Warm-up** (no screenshots): the same scenario with `5 20s`. New pods are cold JVMs and would spoil p99
3. **Window D** `cpu.stat` (before)
4. **Window B** the test. Take the Window C screenshot ~30 s in
5. **Window D** `cpu.stat` (after), then screenshot the Grafana panels and the k6 summary

| # | Setup | Warm-up | Test | Reset afterwards |
|---|---|---|---|---|
| 1 | (default: 3 pods, pool 5) | `./perf/run.sh cache-hits 5 20s` | `./perf/run.sh cache-hits 20 1m` | nothing |
| 1b | same | already warm | `./perf/run.sh cache-hits 5 1m` | nothing |
| 2 | same | `./perf/run.sh db-reads 5 20s` | `./perf/run.sh db-reads 20 1m` | nothing |
| 3 | `kubectl -n c10 set env deploy/url-shortener SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=1` | `./perf/run.sh db-reads 5 20s` | `./perf/run.sh db-reads 20 1m` | `kubectl apply -f infra/k8s/40-url-shortener.yaml` |
| 4 | (pool back to 5) | `./perf/run.sh writes 5 20s` | `./perf/run.sh writes 20 1m` | nothing |
| 5 | `kubectl -n c10 scale deploy/url-shortener --replicas=1` | `./perf/run.sh cache-hits 5 20s` | `./perf/run.sh cache-hits 20 1m` | keep 1 pod for exp 6 |
| 6 | `kubectl apply -f infra/k8s/60-hpa.yaml`, wait until `kubectl -n c10 get hpa` shows a % (not `<unknown>`) | **none**, cold pods are the point | `./perf/run.sh cache-hits 20 3m` + C: `kubectl -n c10 get hpa url-shortener -w` + D: `kubectl -n c10 get pods -l app=url-shortener -w` | HPA scales back to 1 by itself (~1–2 min) |

After any `set env`, `apply` or `scale`, wait with `kubectl -n c10 rollout status deploy/url-shortener`.
Scenarios in `perf/k6/url-shortener.js`: `cache-hits` (GET a known code → 302), `db-reads` (GET an unknown code →
404), `writes` (POST /shorten with a JWT), `mixed`.

### 5️⃣ Safety rules 🔒
- **App logs must stay at WARN** during load tests. INFO logs once took the whole cluster down (experiment 7). Check:
  `kubectl -n c10 get deploy url-shortener -o yaml | grep -A1 LOGGING_LEVEL`
- `run.sh` refuses more than **50 users**, and k6 **aborts by itself** if more than 10% of requests fail
- **Stop a test:** `kubectl -n c10 delete job k6`
- **Watch the laptop:** `docker stats minikube --no-stream`. If memory is near the limit, stop and fix it first
- **Your numbers will differ** (CPU model, Docker settings). Compare **ratios** (1 pod vs 3, pool 1 vs 5), not
  absolute req/s

### 6️⃣ If something goes wrong
| Symptom | Fix |
|---|---|
| `kubectl`: connection refused / TLS handshake timeout | `minikube status` → `minikube start`. Still stuck? `docker stats minikube` (out of memory?) |
| Pods `CrashLoopBackOff` with `UnknownHostException` | the node was overloaded (DNS died). Wait, check `kubectl -n kube-system get pods`, then `kubectl -n c10 rollout restart deploy/url-shortener` |
| `ErrImageNeverPull` | the image isn't in minikube: run `minikube image load` again |
| Grafana shows no data | is window A still running? Is the time range right? |
| `kubectl top`: metrics not available | `minikube addons enable metrics-server`, wait 1 min |
| k6 summary not shown | `kubectl -n c10 logs job/k6` (kept 10 min after the test) |

### 7️⃣ Clean up
```bash
minikube stop        # pause everything, keeps data (start again with: minikube start)
minikube delete      # remove the cluster completely (frees ~7 GB)
```

---

## 1. Cache hits (baseline)
**Question:** how fast can we go when every answer comes from Redis?

**Command:** `./perf/run.sh cache-hits 20 1m`

**Path:** `GET /{code}` → Redis HIT → 302. No Postgres.

**Run on:** 2027-01-02, 14:56–14:58, on the healthy 7 GB cluster. Tracing (10%), Tempo, Loki and Alloy were running.

> ℹ️ **First attempt:** we ran this test an hour earlier on the old 5 GB cluster, which was almost out of memory
> (4.7 of 5 GB) and froze right after. The numbers were practically the same (10,867 req/s, p99 54.3 ms), so memory
> pressure was **not** slowing us down. Only two screenshots are kept from that run (marked *first run*), because
> this run doesn't have them.

### ⚡ Summary
| req/s (k6 avg) | req/s (Grafana peak) | p50 | p95 | p99 | max | Errors | Bottleneck |
|---|---|---|---|---|---|---|---|
| 10,759 | 14.2K | 0.34 ms | 1.34 ms | 52.7 ms | 576 ms | 0% | CPU limit → throttling, plus GC pauses |

---

### 🖥️ Window B: the k6 summary
![k6 summary](images/perf/01-k6.png)

**Where to look**
- `http_reqs` → **921,013 requests, 10,759/s**. Throughput
- `http_req_duration` → `p(50)`, `p(95)`, `p(99)`, `max`. Latency as the **client** felt it
- `http_req_failed` → **0.00%**. No errors
- `checks_succeeded` → 100%: every answer was the expected 302
- `vus_max 20` → 20 virtual users

**What it means**
- Half the requests took under **0.34 ms**, 95% under **1.34 ms**, but the unlucky 1% took **53 ms**
- A p99 that's **155× the p50** is the fingerprint of **pauses** (throttling and GC, see below), not slow code
- ⚠️ The k6 average (10.8K/s) **includes the 15 s ramp-up and 10 s ramp-down**, so it's lower than the peak in Grafana (14.2K/s)

---

### 🖥️ Window C: `kubectl top pods` *(first run)*
![kubectl top](images/perf/01-first-run-top.png)

**Where to look:** the `CPU(cores)` column. `1000m` = 1 full core = our limit

**What we saw**
- `url-shortener` pods: **317–335m**. Lower than the Grafana CPU panel (~100%), because `top` is an **average over the
  last ~15–60 s** and this was taken near the end of the test. Grafana is the better source for peaks
- `k6`: **718m**. The load generator is close to **its own 1-CPU limit**. If it reaches it, k6 becomes the bottleneck
- `redis` 65m, `tempo` 63m (receiving traces), `postgres` 7m (idle: no DB work in this test ✅)
- Memory: ~474–535Mi per app pod (limit 768Mi)

---

### 🖥️ Window D: CPU throttling counters (`cpu.stat`, before → after)
![cpu.stat before](images/perf/01-cpu-stat-before.png)
![cpu.stat after](images/perf/01-cpu-stat-after.png)

| Counter | Before | After | Change | Meaning |
|---|---|---|---|---|
| `usage_usec` | 15.8 s | 83.4 s | **+67.7 s** | CPU time used by the pod |
| `nr_periods` | 6,211 | 7,222 | +1,011 | 100 ms windows where the pod wanted CPU (~101 s) |
| `nr_throttled` | 50 | 483 | **+433** | windows where the quota ran out → **forced pause** |
| `throttled_usec` | 0.4 s | 48.8 s | **+48.4 s** | paused time, **added up over every CPU** the pod was using |

**What it means**
- **433 of 1,011 windows (43%) ended in a freeze.** Nearly every other 100 ms, the pod used up its 1-core quota
  early and had to wait for the next window
- Each freeze lasts until the next window starts, so **up to ~75 ms**
- ⚠️ Don't just divide 48.4 s by 433: `throttled_usec` counts the pause **on each CPU** the pod's threads were queued
  on (up to 4 here), so one 25 ms freeze on 4 CPUs is recorded as 100 ms
- Freezes of tens of ms match our **p99 of 53 ms**. Requests that arrive during a freeze wait for the next window 🎯
- `usage_usec` +67.7 s over ~100 s = **~0.7 cores on average** (including the ramps). At the plateau it's the full 1 core

ℹ️ `kubectl exec deploy/...` picks one pod; the other two behave the same. This pod was ~5 minutes old, so the
counters are almost purely this test.

---

### 📊 Grafana panel 1: Requests per second (by URL, status)
![RPS by URL](images/perf/01-rps-by-url.png)

**Where to look:** the green line `GET /{code} 302`, and the **Max** column in the legend

**What we saw:** a ramp, a plateau at **~14.2K req/s**, then a ramp-down. `POST /shorten 200` stays at 0
(the 50 setup writes are too few to show up).

**What it means:** every request was a successful redirect. The shape matches k6's plan: 15 s up, 1 min steady, 10 s down.

---

### 📊 Grafana panel 2: Latency p50 / p95 / p99
![Latency](images/perf/01-latency.png)

**Where to look:** three lines. Green p50, yellow p95, blue p99

**What we saw**
- p50 ≈ 0.5 ms and p95 ≈ 1 ms, flat. ⚠️ These two are **not real**: at this point the smallest histogram bucket was
  1 ms, so anything faster shows up as 0.5 / 0.95 / 0.99 ms (the "histogram trap", explained in 1b, fixed from
  experiment 2 on). Trust k6 for sub-millisecond numbers
- p99 starts at **53.6 ms** and drops to **~1 ms** by the end

**What it means**
- The start is the worst because the pods had **just restarted**: a cold JVM (the JIT compiler is still optimising),
  a growing heap (more GC), and the ramp-up burst all at once. The first run showed the **same pattern** (57 ms → 1 ms),
  so it's real, not bad luck
- This is **server-side** time (inside Spring). k6 measures from outside (network + app)
- **Lesson:** always **warm up** before measuring, or the first minute lies to you

---

### 📊 Grafana panel 3: Tomcat threads (escorts)
![Tomcat threads](images/perf/01-tomcat-threads.png)

**Where to look**
- `max` → the ceiling, **200**
- `current (hired)` → threads that exist
- `busy` → threads working on a request **right now**

**What we saw:** max 200 · hired went **10 → 18–21** · busy peaked at **19** on one pod for a moment (the ramp-up
burst on a cold pod), then stayed at **1–6**.

**What it means**
- 20 users → Tomcat hired ~20 threads (one per connection), nowhere near 200
- Only a few were **busy** at any instant. The rest were waiting for the next request to arrive over the network
- After the test, the hired threads stay around for reuse (cheaper than creating new ones)
- **Threads were not the bottleneck.** More threads wouldn't help: the burners (CPU) were full, not the cooks

---

### 📊 Grafana panel 4: CPU usage
![CPU](images/perf/01-cpu.png)

**Where to look:** `app process` lines. **100% = 1 core = the pod's limit** (the JVM sees only 1 CPU inside the container)

**What we saw:** all three pods jumped to **93–100%** during the test and dropped to ~1% after.

**What it means:** **this is the bottleneck.** The pods used their full quota → throttling (Window D) → the p99 pauses.
To go faster: a higher CPU limit, more pods, or less work per request.

---

### 📊 Grafana panel 5: Hikari connections (radio channels)
![Hikari connections](images/perf/01-hikari-connections.png)

**Where to look:** `active` (in use), `idle` (ready), `PENDING` (threads waiting for one)

**What we saw:** idle **5**, active **0**, pending **0** for the whole test.

**What it means:** **Postgres was never touched.** Every answer came from Redis. This is the cache working ✅

---

### 📊 Grafana panel 6: Hikari, time to get a connection
![Hikari wait](images/perf/01-hikari-wait.png)

**Where to look:** `avg wait`, `max wait`, `avg time held`

**What we saw:** one pod shows **avg time held 77 ms** right at the start, then flat lines, then 0.

**What it means**
- That's k6's **`setup()`**, which creates 50 short URLs (50 INSERTs) before the test, on a **brand-new pod**. The
  first INSERTs on a cold JVM are slow (connection warm-up, Hibernate preparing its first statements, JIT). In 1b,
  on a warm pod, the same setup took 3.3 ms
- "max" metrics keep their value for a **~2-minute rolling window**. That's why a single early event shows up as a
  **flat line** that lasts 2 minutes and then disappears

---

### 📊 Grafana panel 7: JVM heap memory
![Heap](images/perf/01-heap.png)

**Where to look**
- `used` → memory holding objects right now
- `committed` → memory the JVM has reserved from the OS

**What we saw**
- Before the test: a gentle **sawtooth** of ~40 → 56 MiB. Objects pile up, GC cleans, it drops, and it repeats 🪚
- During the test: used up to **~114 MiB**; committed grew **66 → 122–128 MiB** and stayed there
- After: "used" keeps climbing slowly. Almost nothing is allocated now, so GC has no reason to run yet

**What it means**
- Every request creates short-lived objects (strings, headers, the response). The sawtooth is **normal and healthy**
- Under load the JVM asks the OS for more heap and **keeps it** (giving it back is expensive)
- No memory leak: after GC, used drops back down each time

---

### 📊 Grafana panel 8: JVM threads (all kinds)
![JVM threads](images/perf/01-jvm-threads.png)

**Where to look:** `live` (total), and the states: `runnable`, `timed-waiting`, `waiting`, `blocked`

**What we saw**
- Live threads **28 → 38–43**. Tomcat's extra workers, plus Lettuce (Redis), Hikari and the OpenTelemetry exporter
- `runnable` up to 13 · `timed-waiting` ~30 · `waiting` 3–12 · **`blocked` 0**

**What it means**
- `timed-waiting` = idle threads sleeping with a timeout (pool threads waiting for work). Normal
- **`blocked` = 0** means no thread was stuck waiting for a lock. No contention in our code ✅
- The thread count is small. This app is **CPU-bound, not thread-bound**

---

### 📊 Grafana panel 9: GC pause time per second *(first run)*
![GC](images/perf/01-first-run-gc.png)

**Where to look:** the height of each line = milliseconds **per second** that the JVM was **frozen** cleaning memory

**What we saw:** `Allocation Failure` pauses up to **~90 ms per second** on all three pods during the test.

**What it means**
- 90 ms/s = the app was paused **~9% of the time** for garbage collection 🧹
- "Allocation Failure" = the young generation filled up, so a **minor GC** ran (normal under load, just frequent)
- 🔍 We checked: with only **1 CPU**, the JVM picked **SerialGC** by itself (`UseSerialGC = true {ergonomic}`,
  collectors `Copy` + `MarkSweepCompact`). Serial = one thread cleans while **everything stops**
- So p99 has **two** causes: CPU throttling **and** stop-the-world GC pauses
- Possible fixes: bigger young generation, 2 CPUs (the JVM then picks G1), or fewer allocations per request

---

### 📊 Grafana panel 10: Requests per second by pod (load balancing)
![RPS by pod](images/perf/01-rps-by-pod.png)

**Where to look:** one line per pod, and the **Max** column

**What we saw:** **4.69K, 4.64K, 4.91K** req/s. Three almost identical lines.

**What it means:** the Kubernetes Service spread the traffic **evenly** across the 3 pods ⚖️
(about 14.2K total = the peak in panel 1).

---

### 🧠 What experiment 1 teaches
1. **The bottleneck is CPU.** Pods at 100% of their 1-core limit; threads (a few busy of 200) and DB connections (0 of 5) were idle
2. **p99 ≫ p50 comes from pauses**, not slow code: **433 throttling freezes** plus **SerialGC** stops
3. **The cache works:** zero DB connections used
4. **Load balancing works:** ~4.7K req/s per pod
5. **Warm up first:** the first minute after a restart has the worst p99 (seen in both runs)
6. **Repeat a test before trusting it:** two runs within 1% of each other = a reliable baseline

### 🤔 Compared with earlier runs
On 2026-12-29/31, the same test gave **~15K req/s** (k6 avg). Now it's **10.8K**. What changed since then:
- **Tracing** is on: every request now creates observations/spans (10% are exported to Tempo)
- **Tempo, Loki and Alloy** now run on the same node
- k6 itself was at **718m of its 1 CPU**

Memory is ruled out (the first run and this one match), so the likely cause is the **cost of observability**.
We can measure it exactly with an extra run with tracing switched off (optional experiment 1c).

---

## 1b. Cache hits with 5 users
**Question:** do 4× fewer users give 4× less throughput?

**Command:** `./perf/run.sh cache-hits 5 1m` · **Run on:** 2027-01-02, 15:05–15:07, 7 GB cluster

### ⚡ Side by side with 20 users (experiment 1)
| | 20 users (exp 1) | **5 users (1b)** |
|---|---|---|
| req/s (k6 avg) | 10,759 | **14,028** 😮 |
| Grafana peak | 14.2K | **16.1K** |
| p50 (k6) | 0.34 ms | **0.20 ms** |
| p95 (k6) | 1.34 ms | **0.32 ms** |
| p99 (k6) | 52.7 ms | **0.64 ms** (82× better) |
| max | 576 ms | 387 ms |
| Peak CPU | 93–100% | **82–85%** |
| New throttles | +433 of 1,011 windows (43%) | **+200 of 1,033 (19%)** |
| Throttled time (summed over CPUs) | +48.4 s | **+2.3 s** (21× less) |
| GC pause per second | n/a (~90 ms/s in exp 1) | **~48 ms/s** |
| Per pod | ~4.7K | **~5.4K** |

**Prediction check:** you'd expect ¼ of the users to give ¼ of the throughput (~2.7K/s).
Instead it went **up by 30%**, and p99 became **82× better**. 🤯

---

### 🖥️ k6 summary
![k6 1b](images/perf/01b-k6.png)
1,201,291 requests · **14,028/s** · 0% failed · p50 **204 µs**, p95 **322 µs**, p99 **640 µs**, max 387 ms.

### 🖥️ CPU throttling counters (before → after)
![cpu.stat before](images/perf/01b-cpu-stat-before.png)
![cpu.stat after](images/perf/01b-cpu-stat-after.png)

| Counter | Before | After | Change |
|---|---|---|---|
| `nr_periods` | 8,653 | 9,686 | +1,033 |
| `nr_throttled` | 483 | 683 | **+200** |
| `throttled_usec` | 48.8 s | 51.0 s | **+2.3 s** |

**What it means:** still throttled in 1 of 5 windows, but the freezes are **tiny**. With only ~2 requests per pod
in flight, the quota runs out **right at the end** of a window, so the pause is a few ms instead of tens of ms.
Compare experiment 1: 48 s of freezing; now 2 s.

### 📊 Requests per second (by URL, status)
![RPS by URL 1b](images/perf/01b-rps-by-url.png)
Plateau at **~16K req/s**, higher than the 14.2K with 20 users.

### 📊 Latency p50 / p95 / p99: ⚠️ the histogram trap
![Latency 1b](images/perf/01b-latency.png)

Grafana shows p50 **502 µs**, p95 **954 µs**, p99 **994 µs**, three perfectly flat lines. But k6 says
**204 / 322 / 640 µs**. Who is right? **k6.**

**Why Grafana is wrong here**
- Prometheus stores latency as a **histogram**: counters for buckets like "≤ 1 ms", "≤ 1.05 ms", "≤ 1.4 ms" …
- We checked the real buckets: the **smallest is ≤ 1 ms** (Micrometer's default minimum)
- When **every** request is under 1 ms, they all land in that single bucket, and Grafana can only assume they're
  spread evenly from 0 to 1 ms → p50 = 0.5 ms, p95 = 0.95 ms, p99 = 0.99 ms, **whatever the real values are**
- 🪣 Like a weighing scale that only shows "under 1 kg": a 200 g and a 600 g packet both read "under 1 kg"

**Fix (applied after 1b):** `management.metrics.distribution.minimum-expected-value.http.server.requests=50us` adds
smaller buckets.

**Lesson:** a dashboard is only as precise as its buckets. If the numbers look suspiciously round, check the buckets.

### 📊 Tomcat threads
![Tomcat 1b](images/perf/01b-tomcat-threads.png)
Busy **3–4** max per pod. Hired stays 18–21 (kept from the earlier 20-user runs). 5 users = ~2 busy threads per pod.

### 📊 CPU usage
![CPU 1b](images/perf/01b-cpu.png)
**82–85%**, below the 100% line for the first time, and yet **more** throughput than at 100%.
The CPU is doing more useful work and less waiting, switching and cleaning.

### 📊 Hikari: time to get a connection
![Hikari wait 1b](images/perf/01b-hikari-wait.png)
Only the k6 `setup()` INSERTs at the start (avg held 3.3 ms on one pod, much faster than the 77 ms on the cold pod in
experiment 1: the JVM is warm now). Flat lines are the 2-minute "max" window, then 0.

### 📊 Hikari connections
![Hikari connections 1b](images/perf/01b-hikari-connections.png)
Idle 5, active 0, pending 0. No DB work ✅

### 📊 JVM heap memory
![Heap 1b](images/perf/01b-heap.png)
A clear **sawtooth** during the test (used 56–122 MiB), and committed ~125–133 MiB. Healthy: GC cleans it each time.

### 📊 JVM threads
![JVM threads 1b](images/perf/01b-jvm-threads.png)
Live 38–44, runnable 8–10, **blocked 0**. Same as before; fewer users barely change the thread count.

### 📊 GC pause time per second
![GC 1b](images/perf/01b-gc.png)
**~48–50 ms per second** (about 5% of the time), versus **~90 ms/s** with 20 users in experiment 1, while doing
**more** requests. With fewer requests in flight, fewer objects are still alive when GC runs, so each young-generation
cleanup has less to copy.

### 📊 Requests per second by pod
![RPS by pod 1b](images/perf/01b-rps-by-pod.png)
**5.36K / 5.52K / 5.35K.** Even balance, and ~700 more per pod than with 20 users.

### 🧠 What 1b teaches
1. **More users ≠ more throughput.** Past saturation, extra users only add **queueing** and **overhead**
2. **The overhead is real and measurable:** with 20 users we lost throughput to
   - 🧊 **throttling freezes** (48 s vs 2 s): more threads burn the quota faster, then everything waits
   - 🧹 **GC work** (~90 vs ~48 ms/s): more in-flight requests = more live objects to copy
   - 🔄 **context switching** between many runnable threads on few cores
3. **Latency collapses when you stop overloading:** p99 52.7 ms → 0.64 ms
4. **Little's Law checks out:** 5 users ÷ 14,028/s ≈ **0.36 ms** per round trip (k6 avg 0.28 ms + its own time)
5. **Check your measuring tool:** Grafana's sub-millisecond percentiles were bucket artifacts

🍳 **Kitchen version:** 20 customers crowding 4 burners don't get more dosas. The cooks bump into each other, the gas
runs out early (throttling), and the cleaner has more plates to wash (GC). 5 customers get **more** dosas, **faster**.

---

## 2. DB reads
**Question:** what happens when every request goes to Postgres?

**Command:** `./perf/run.sh db-reads 20 1m` · **Run on:** 2027-01-02, 15:28–15:30, 7 GB cluster, after a 20 s warm-up

**Path:** `GET /{random unknown code}` → Redis MISS → Postgres SELECT → 404.

🆕 From this experiment on, Grafana latency has **50 µs buckets**, so sub-millisecond percentiles are real now (see the
histogram trap in 1b).

### ⚡ Side by side with cache hits (experiment 1)
| | Cache hits (exp 1) | **DB reads (exp 2)** |
|---|---|---|
| req/s (k6 avg) | 10,759 | **6,874** (−36%) |
| Grafana peak | 14.2K | **7.03K** |
| p50 (k6) | 0.34 ms | **0.64 ms** |
| p95 (k6) | 1.34 ms | **3.1 ms** |
| p99 (k6) | 52.7 ms | **69.3 ms** |
| max | 576 ms | **120 ms** |
| Peak CPU | 93–100% | **88–91%** |
| CPU used by the pod (`usage_usec`) | +67.7 s | **+67.7 s** (same!) |
| CPU per request (one pod) | ~220 µs | **~350 µs** (1.6×) |
| New throttles | +433 of 1,011 (43%) | **+243 of 1,019 (24%)** |
| Throttled time | +48.4 s | **+12.2 s** |
| Hikari active (peak) | 0 | **1 / 4 / 1** |
| GC pause per second | ~90 ms/s (first run) | **~47–62 ms/s** |

**Prediction check**
1. Lower than 10.8K? ✅ Yes, 6.9K
2. Active connections at the peak? Only **1–4 of 5**, mostly 0 or 1. The pool was **never** the problem

---

### 🖥️ k6 summary
![k6 exp 2](images/perf/02-k6.png)

**Where to look**
- `checks_succeeded` **100%**, `db-read 404` ✅. Every request really got a 404 (the code doesn't exist), which is
  the expected answer, not an error
- `http_req_failed` **0%**. k6 treats 404 as OK here because the script says so
- `http_reqs` → **586,658 requests, 6,874/s**
- `http_req_duration` → p50 **642 µs**, p95 **3.1 ms**, p99 **69.3 ms**, max 120 ms
- `data_received` 247 MB. 404 bodies are bigger than the empty 302s from exp 1

### 🖥️ CPU throttling counters (before → after)
![cpu.stat before](images/perf/02-cpu-stat-before.png)
![cpu.stat after](images/perf/02-cpu-stat-after.png)

| Counter | Before | After | Change |
|---|---|---|---|
| `usage_usec` | 41.1 s | 108.8 s | **+67.7 s** |
| `user_usec` | 35.5 s | 85.7 s | +50.2 s |
| `system_usec` | 5.6 s | 23.1 s | **+17.5 s** |
| `nr_periods` | 3,320 | 4,339 | +1,019 |
| `nr_throttled` | 252 | 495 | **+243** |
| `throttled_usec` | 13.8 s | 26.0 s | **+12.2 s** |

**What it means**
- "Before" is not zero: the **warm-up run** already used CPU. That's fine, we only look at the change
- **Same CPU as exp 1 (+67.7 s), but 36% fewer requests** → each request now costs **~1.6× more CPU**
  (Hibernate builds the query, JDBC talks to Postgres, Spring builds a 404 error body)
- `system_usec` is **26%** of the CPU time. That's the kernel doing **network calls**: each request now makes two
  trips (Redis, then Postgres) instead of one
- **Fewer freezes** (24% of windows vs 43%) because threads spend part of each request **waiting for Postgres**,
  not burning CPU. The quota runs out later in each window

### 📊 Requests per second (by URL, status)
![RPS by URL exp 2](images/perf/02-rps-by-url.png)
- Only the green line: **`GET /{code}` 404**. Peak **7.03K req/s**, flat plateau 15:29–15:30
- `POST /shorten` is 0. This scenario doesn't need any setup data

### 📊 Latency p50 / p95 / p99 (server side, accurate now)
![Latency exp 2](images/perf/02-latency.png)
- p50 **~490 µs**, p95 **~1.43 ms**, p99 **~65 ms** at the plateau
- The lines are **not** flat 0.5 / 0.95 / 0.99 any more. The 50 µs buckets fixed the trap ✅
- **Server p95 1.43 ms vs k6 p95 3.1 ms:** the ~1.7 ms difference is time **outside** the controller. The request
  waits in the network or in the Tomcat queue, or the pod is frozen by throttling before Spring starts its timer
- p99 ~65 ms ≈ one throttle freeze plus a GC pause. Same story as exp 1

### 📊 Tomcat threads
![Tomcat exp 2](images/perf/02-tomcat-threads.png)
- **Busy** peaks at **9 / 6 / 11** per pod (exp 1: 19). Hired 18–20, max 200
- Threads are busy for longer (waiting on Postgres), but there are fewer requests per second, so it evens out

### 📊 CPU usage
![CPU exp 2](images/perf/02-cpu.png)
- Peaks **87.6% / 91.4% / 91%**, just under the 100% line
- "app process" and "whole machine" lines overlap: the JVM is the only thing in the container
- Still **close to the limit**, so CPU is **still the bottleneck**, not Postgres

### 📊 Hikari: time to get a connection
![Hikari wait exp 2](images/perf/02-hikari-wait.png)

**Where to look: the legend, not the big shapes**
- **avg wait: 12–28 µs max.** Getting a connection is practically instant 🟢
- **max wait: 69–82 ms.** One unlucky borrow per pod, most likely a thread that got **frozen by throttling** while
  borrowing. The line stays flat for ~2 minutes after the test because Micrometer keeps a **max** for a rolling
  2-minute window. It's one event, not a constant
- **avg time held: ~0.3 ms max.** One SELECT keeps a connection for about **300 µs**

### 📊 Hikari connections (radio channels)
![Hikari connections exp 2](images/perf/02-hikari-connections.png)
- **active**: max **1 / 4 / 1**, **idle** stays near 5, **PENDING 0** (nobody waited in line)
- 🧮 **Little's Law:** ~2,300 req/s per pod × 0.3 ms held ≈ **0.7 connections busy on average**. 5 is plenty
- 📡 Radio channels: 5 channels, but calls are so short that usually only one is talking at a time

### 📊 JVM heap memory
![Heap exp 2](images/perf/02-heap.png)
- **Used** jumps between ~65 and ~105 MiB during the test (the **sawtooth**: GC cleans, it fills again)
- **Committed** 127–132 MiB, flat. After the test, "used" slowly climbs: background work (metrics, tracing) makes
  small garbage until the next GC

### 📊 JVM threads
![JVM threads exp 2](images/perf/02-jvm-threads.png)
- **Live** 41–44, **blocked 0** ✅
- **runnable** max 14, **timed-waiting** 29, **waiting** max 12. Threads waiting for Postgres replies show up as
  runnable (in a socket read) or waiting, never blocked

### 📊 GC pause time per second
![GC exp 2](images/perf/02-gc.png)
- "Allocation Failure" = the young generation is full → a quick **Copy** collection (SerialGC)
- **47.5 / 62.2 / 55.4 ms per second** at the peak (5–6% of the time), similar to 1b
- Fewer requests than exp 1, but each creates more objects (JDBC result, Hibernate, 404 body)

### 📊 Requests per second by pod
![RPS by pod exp 2](images/perf/02-rps-by-pod.png)
**2.41K / 2.49K / 2.39K.** Even balance again ✅

> ⚠️ No Terminal C (`kubectl top`) screenshot this time, so we don't have the **postgres** CPU. With ~7K simple
> SELECTs/s on an indexed column it's normally small, and Hikari's PENDING 0 says Postgres kept up.

### 🧠 What experiment 2 teaches
1. **A cache miss costs ~1.6× the CPU of a hit,** so throughput drops by about a third (10.8K → 6.9K)
2. **The bottleneck is still the app's 1 CPU,** not Postgres and not the pool: pending 0, active ≤ 4 of 5, CPU ~90%
3. **Little's Law sizes the pool:** rate × hold time = 2,300/s × 0.3 ms ≈ 0.7 → a pool of 5 is plenty
4. **Waiting on I/O reduces throttling:** threads that wait don't burn quota (24% vs 43% of windows)
5. **Client latency ≠ server latency:** k6 p95 3.1 ms vs Grafana 1.43 ms. The gap is queueing + freezes outside
   Spring's timer

🍳 **Kitchen version:** before, every dosa was already on the counter (Redis). Now for each order the cook checks the
counter, finds nothing, walks to the store room (Postgres) and comes back with "sorry, not on the menu" (404).
The store room is never crowded (pool fine); the cook just does more walking per order, so fewer orders per hour.

---

## 3. DB reads with a pool of 1
**Question:** what if only one DB connection exists per pod?

**Command:**
```
kubectl -n c10 set env deploy/url-shortener SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=1
kubectl -n c10 rollout status deploy/url-shortener
./perf/run.sh db-reads 5 20s     # warm-up
./perf/run.sh db-reads 20 1m
```
**Run on:** 2027-01-02, 15:41–15:43, 7 GB cluster, fresh pods after a 20 s warm-up

**Path:** same as exp 2. `GET /{random unknown code}` → Redis MISS → Postgres SELECT → 404. The only change is **1
connection per pod instead of 5**.

### ⚡ Side by side with pool = 5 (experiment 2)
| | Pool 5 (exp 2) | **Pool 1 (exp 3)** |
|---|---|---|
| req/s (k6 avg) | 6,874 | **5,671** (−17%) |
| Grafana peak | 7.03K | **6.03K** |
| p50 (k6) | 0.64 ms | **0.88 ms** |
| p95 (k6) | 3.1 ms | **4.61 ms** |
| p99 (k6) | 69.3 ms | 63.4 ms (same, throttling dominates) |
| max | 120 ms | 94 ms |
| Peak CPU | 88–91% | **85–87%** |
| CPU per request (one pod) | ~350 µs | **~420 µs** |
| New throttles | +243 of 1,019 (24%) | **+146 of 961 (15%)** |
| Hikari **PENDING** (peak) | 0 | **8 / 6 / 10** 🚨 |
| Hikari **avg wait** (peak) | 12–28 µs | **1.5–1.9 ms** (~70× longer) |
| Hikari active / idle | ≤ 4 / ~5 | **1 / 1** |
| GC pause per second | 47–62 ms/s | 36–41 ms/s |

**Prediction check**
1. Big drop or small? **Small: −17%.** Little's Law said only ~0.7 connections were busy on average, so one
   connection is *almost* enough
2. PENDING above 0? ✅ **Yes, up to 10 threads** standing in line for the single connection

---

### 🖥️ k6 summary
![k6 exp 3](images/perf/03-k6.png)
- **482,910 requests, 5,671/s**, 0% failed, all 404 ✅
- p50 **879 µs**, p95 **4.61 ms**, p99 **63.4 ms**, max 94 ms
- Every percentile up to p95 got worse. p99 barely changed, because it's still set by **throttling freezes**

### 🖥️ CPU throttling counters (before → after)
![cpu.stat before](images/perf/03-cpu-stat-before.png)
![cpu.stat after](images/perf/03-cpu-stat-after.png)

| Counter | Before | After | Change |
|---|---|---|---|
| `usage_usec` | 35.0 s | 103.0 s | **+68.0 s** |
| `user_usec` | 29.5 s | 76.1 s | +46.6 s |
| `system_usec` | 5.6 s | 27.0 s | **+21.4 s** |
| `nr_periods` | 1,043 | 2,004 | +961 |
| `nr_throttled` | 215 | 361 | **+146** |
| `throttled_usec` | 7.5 s | 8.6 s | **+1.1 s** |

**What it means**
- "Before" is small because the pods were **new** (restarted by `set env`). It has startup + warm-up only
- **Same CPU again (~68 s) but 17% fewer requests** → ~420 µs per request vs ~350 µs
- Where did the extra CPU go? **`system_usec` went up** (21.4 s vs 17.5 s, now 31% of CPU). Threads waiting for the
  connection are **parked and woken** by the kernel over and over. Waiting in line is not free
- **Far less throttling** (15% of windows, 1.1 s vs 12.2 s): threads spend time **standing in line**, not using CPU,
  so the quota lasts longer. Less throttling, but **not** more throughput. The queue is the new limit

### 📊 Requests per second (by URL, status)
![RPS by URL exp 3](images/perf/03-rps-by-url.png)
- `GET /{code}` 404 peaks at **6.03K** (exp 2: 7.03K), and the plateau is **bumpier**: 5.3K–6K
- `POST /shorten` **2 req/s**: that's k6 `setup()`, which creates 50 short codes before every scenario. Ignore it

### 📊 Latency p50 / p95 / p99 (server side)
![Latency exp 3](images/perf/03-latency.png)
- p50 up to **872 µs** (exp 2: ~490 µs), p95 up to **4.28 ms** (exp 2: 1.43 ms, **3×**), p99 ~64 ms (same)
- This time the **server** p95 grew too. The waiting happens **inside** the request, in Hikari's line, so Spring's
  timer sees it

### 📊 Tomcat threads
![Tomcat exp 3](images/perf/03-tomcat-threads.png)
- **Busy** peaks at **13 / 8 / 14** (exp 2: 9 / 6 / 11)
- More threads busy for the same number of users: many of them are **just waiting** for the connection

### 📊 CPU usage
![CPU exp 3](images/perf/03-cpu.png)
- **85–87%** peak (exp 2: 88–91%). Slightly lower: the CPU has a bit of spare time because work is stuck in the line

### 📊 Hikari: time to get a connection ⭐ the key panel
![Hikari wait exp 3](images/perf/03-hikari-wait.png)

**Where to look: the legend**
- **avg wait: up to 1.5–1.9 ms.** In exp 2 it was 12–28 **µs**. Borrowing a connection went from instant to
  "wait your turn" 🚨
- **max wait: 75–93 ms.** The unlucky one who stood behind a **frozen** holder (throttling or GC)
- **avg time held: ~160–180 µs.** The SELECT itself is still quick
- ⚠️ The flat 62–76 ms lines **before 15:40:30** are from the **warm-up run**. Micrometer keeps the max for
  2 minutes, then drops it (the dip at 15:40:45)

### 📊 Hikari connections (radio channels) ⭐
![Hikari connections exp 3](images/perf/03-hikari-connections.png)
- **active** max 1, **idle** max 1. There is only one connection, so it's either in use or free
- **PENDING** peaks at **8 / 6 / 10**: up to 10 threads waiting in line for one connection
- 🧮 **Little's Law:** ~1,900 req/s × ~0.17 ms held ≈ **0.33 busy on average**. So why a line?
  - Requests don't arrive evenly, they come in **bursts**
  - When the holder is **frozen** (a throttle or GC pause), the connection is stuck and everyone piles up behind it
  - With 5 connections, a frozen holder blocks only 1 of 5. With 1, it blocks **everyone**
- 📡 Radio channels: one channel for the whole team. Each call is short, but if one person keeps the button pressed
  while they pause, everyone else waits

### 📊 JVM heap memory
![Heap exp 3](images/perf/03-heap.png)
- Used **67–99 MiB**, sawtooth ✅. Committed **108–109 MiB** (exp 2: ~130), because fresh pods haven't grown yet

### 📊 JVM threads
![JVM threads exp 3](images/perf/03-jvm-threads.png)
- Live 41–43, **blocked 0**. Even with 10 threads in line, **blocked** stays 0!
  - Hikari makes waiting threads **park** (they show as `waiting` / `timed-waiting`)
  - `blocked` only counts threads stuck on a Java `synchronized` lock
- `timed-waiting` up to 32, `waiting` up to 12. The line is hiding here
- 💡 Lesson: "blocked 0" does **not** mean "nobody is waiting". Check the pool's PENDING

### 📊 GC pause time per second
![GC exp 3](images/perf/03-gc.png)
- **36–41 ms/s** (exp 2: 47–62). Fewer requests per second → less garbage → less GC

### 📊 Requests per second by pod
![RPS by pod exp 3](images/perf/03-rps-by-pod.png)
**2.12K / 2.02K / 1.89K.** Balanced, ~400 less per pod than exp 2.

> ⚠️ No Terminal C (`kubectl top`) screenshot again, so there's no Postgres CPU. With one connection per pod, Postgres
> gets at most 3 queries at a time. It was the least busy it has been.

### 🧠 What experiment 3 teaches
1. **A too-small pool makes a queue:** PENDING 0 → 10, avg wait 20 µs → 1.9 ms, throughput −17%
2. **The damage was small only because queries are tiny (~0.2 ms).** With a 10 ms query, one connection could give
   at most ~100 req/s per pod
3. **Average use ≠ enough.** Little's Law said 0.33 on average, but bursts and pauses need **headroom**
4. **Waiting in line still costs CPU** (more `system_usec` from parking/waking threads)
5. **Less throttling isn't always good news.** Here it only meant threads were idle in the line
6. **Where to look for pool problems:** Hikari **PENDING** and **avg wait**. Not CPU, and not "blocked threads"

🍳 **Kitchen version:** 4 burners, but only **one ladle** for the batter. Each scoop takes a second, so it mostly
works. Then a cook holding the ladle answers the phone (a freeze), and 10 cooks stand around waiting. The fix isn't
faster cooks, it's **a few more ladles**. But not 200: Postgres has to wash every one of them.

---

## 4. Writes
**Question:** how expensive is an INSERT compared to a SELECT?

**Command:**
```
kubectl apply -f infra/k8s/40-url-shortener.yaml      # pool back to 5
kubectl -n c10 rollout status deploy/url-shortener
./perf/run.sh writes 5 20s                             # warm-up
./perf/run.sh writes 20 1m
```
**Run on:** 2027-01-02, 15:53–15:55, 7 GB cluster, fresh pods after a 20 s warm-up

**Path:** `POST /shorten` with a JWT → signature check → validation → generate code → INSERT + COMMIT → 200 JSON.

### ⚡ Side by side with DB reads (experiment 2)
| | DB reads (exp 2) | **Writes (exp 4)** |
|---|---|---|
| req/s (k6 avg) | 6,874 | **5,996** (−13%) |
| Grafana peak | 7.03K | **6.13K** |
| p50 (k6) | 0.64 ms | **0.95 ms** |
| p95 (k6) | 3.1 ms | **3.94 ms** |
| p99 (k6) | 69.3 ms | 65.9 ms (same, throttling) |
| max | 120 ms | 85 ms |
| Peak CPU | 88–91% | **90–100%** |
| CPU per request (one pod) | ~350 µs | **~380 µs** |
| New throttles | +243 of 1,019 (24%) | **+267 of 1,048 (25%)** |
| Throttled time | +12.2 s | **+39.3 s** (3×) |
| Hikari **avg time held** (peak) | ~0.3 ms | **0.75–1.1 ms** (~3×) |
| Hikari active / PENDING (peak) | ≤ 4 / 0 | **5 / 5** (pool full at moments) |
| Postgres CPU (`kubectl top`) | not captured | **~0.5 core** |

**Prediction check**
1. Slower than reads? ✅ Yes, but only **13%** slower. Much closer than you'd guess
2. Connection held longer? ✅ **~3× longer** (0.75–1.1 ms vs 0.3 ms). COMMIT has to wait for Postgres to write the
   change to its log on disk

---

### 🖥️ Window C: `kubectl top pods` (before, then during) 🆕
![top before](images/perf/04-top-before.png)
![top during](images/perf/04-top-during.png)

**Where to look: the CPU column** (`m` = millicores, 1000m = 1 core)

| Pod | Before | During | Meaning |
|---|---|---|---|
| url-shortener ×3 | 7m each | **512m / 546m / 637m** | the app doing the work |
| **postgres** | 6m | **495m** | ~half a core for ~6K INSERTs/s |
| k6 | not running | **545m** | the load generator itself |
| redis | 4m | 3m | writes don't touch Redis |
| **auth-server** | 2m | **1m** 🤯 | JWT is checked **locally** with the cached public key (JWKS) |
| grafana, prometheus, loki, alloy | 3–10m | 3–9m | observability is cheap |

- Total ≈ **2.8 of minikube's 4 cores**. Safe, the laptop is fine 👍
- Why only ~550m for the app when Grafana shows 90–100%? `kubectl top` **averages over a longer window** and includes
  the ramp, so it looks lower
- **auth-server at 1m** proves the resource-server design: the auth server is only needed once, to hand out the token
  and the public key, not on every request

### 🖥️ k6 summary
![k6 exp 4](images/perf/04-k6.png)
- `write 200` ✅ 100%. **509,920 requests, 5,996/s**, 0% failed
- p50 **952 µs**, p95 **3.94 ms**, p99 **65.9 ms**, max 85 ms
- `data_sent` **393 MB** (more than received, for the first time). Every request carries a **JWT** (~700 bytes) plus a
  JSON body
- 💾 Side effect: Postgres now has **~510K more rows**

### 🖥️ CPU throttling counters (before → after)
![cpu.stat before](images/perf/04-cpu-stat-before.png)
![cpu.stat after](images/perf/04-cpu-stat-after.png)

| Counter | Before | After | Change |
|---|---|---|---|
| `usage_usec` | 35.6 s | 100.5 s | **+64.9 s** |
| `user_usec` | 32.4 s | 82.2 s | +49.7 s |
| `system_usec` | 3.2 s | 18.3 s | +15.2 s |
| `nr_periods` | 930 | 1,978 | +1,048 |
| `nr_throttled` | 240 | 507 | **+267** |
| `throttled_usec` | 12.7 s | 52.0 s | **+39.3 s** |

**What it means**
- ~**380 µs CPU per request**, just a bit more than a DB read (~350 µs). Reading JSON, checking the JWT signature and
  building the entity costs about as much as the 404 error path did
- `system_usec` is **23%** (reads: 26%). Slightly less network chatter per unit of work
- **Throttled time 3× higher** than reads (39 s vs 12 s). Writes keep the CPU **busier** (90–100%), so more threads
  are runnable when the quota runs out, and the pause is counted on more CPUs at once

### 📊 Requests per second (by URL, status)
![RPS by URL exp 4](images/perf/04-rps-by-url.png)
- Only **`POST /shorten` 200**. Peak **6.13K**, a nice flat plateau ~6K

### 📊 Latency p50 / p95 / p99 (server side)
![Latency exp 4](images/perf/04-latency.png)
- p50 up to **944 µs**, p95 up to **3.70 ms**, p99 ~**62 ms**
- Server p95 (3.70) ≈ k6 p95 (3.94). Most of the time is now **inside** the app: waiting for COMMIT and for a
  connection

### 📊 Tomcat threads
![Tomcat exp 4](images/perf/04-tomcat-threads.png)
- Busy peaks **14 / 9 / 8**, hired 20–21, max 200. Same picture as reads

### 📊 CPU usage
![CPU exp 4](images/perf/04-cpu.png)
- Peaks **97.4% / 100% / 90.2%**, back at the limit 🔥 and bumpy
- The dips (60–70%) are moments when threads are waiting on Postgres COMMITs

### 📊 Hikari: time to get a connection ⭐
![Hikari wait exp 4](images/perf/04-hikari-wait.png)
- **avg time held: 0.75–1.1 ms** peak. ~3× a SELECT. This is the **cost of a COMMIT**
- **avg wait: 0.57–1.9 ms** peak. Sometimes threads had to wait for a free connection (exp 2: ~20 µs)
- **max wait: 79–82 ms.** The usual "holder got frozen" case
- The flat lines **before 15:53:30** are from the **warm-up** (2-minute max window)

### 📊 Hikari connections (radio channels) ⭐
![Hikari connections exp 4](images/perf/04-hikari-connections.png)
- **active** reached **5 of 5** on every pod at moments, and **idle** dropped to **0**
- **PENDING** peaks **5 / 3 / 0**. Short queues, then gone
- 🧮 **Little's Law:** ~2,000 req/s × ~0.5–0.7 ms held ≈ **1–1.4 connections busy on average**. 5 is still fine,
  but with less headroom than reads. A few extra freezes and the queue grows
- 💡 A pool of 1 here would have hurt far more than in exp 3

### 📊 JVM heap memory
![Heap exp 4](images/perf/04-heap.png)
- Used **48–96 MiB**, sawtooth ✅. Committed **104 MiB** (fresh pods)

### 📊 JVM threads
![JVM threads exp 4](images/perf/04-jvm-threads.png)
- Live 42–43, **blocked 0**, runnable up to **16**, timed-waiting 33, waiting 12. Healthy

### 📊 GC pause time per second
![GC exp 4](images/perf/04-gc.png)
- **34 / 42 / 56 ms/s** peak, similar to reads
- New line: **CodeCache GC Threshold** (0 s). The JIT's compiled-code area got full and was cleaned. Harmless, it
  happens after warm-up on fresh pods

### 📊 Requests per second by pod
![RPS by pod exp 4](images/perf/04-rps-by-pod.png)
**2.03K / 2.04K / 2.18K.** Balanced ✅

### 🧠 What experiment 4 teaches
1. **Writes are only ~13% slower than reads here**
   - Postgres COMMIT is fast on this setup (the "disk" is the Docker VM on an SSD)
   - The app's 1 CPU is still the main limit, not Postgres (~0.5 core)
2. **COMMIT makes connections busy ~3× longer** (0.3 → ~1 ms), so the pool fills up faster: active 5/5,
   PENDING 5
3. **Stateless JWT works:** auth-server used **1m** CPU while handling 6K authenticated requests/s
4. **`kubectl top` is a slow average.** For peaks, use Grafana
5. **On real hardware**, with disk fsync or replication, COMMIT can cost 5–10 ms. Then the pool size and Postgres
   matter much more than here

🍳 **Kitchen version:** a DB read is checking the register ("not on the menu"). A write is writing a new dish **into**
the register and getting the manager to sign it (COMMIT). Signing takes ~3× longer, so the 5 pens (connections) are
busier. Sometimes all 5 are in use and a cook waits, but the cooks (CPU) are still the slowest part.

---

## 5. One pod vs three
**Question:** do 3 pods give 3× the throughput of 1?

**Command:**
```
kubectl -n c10 scale deploy/url-shortener --replicas=1
./perf/run.sh cache-hits 5 20s     # warm-up
./perf/run.sh cache-hits 20 1m
```
**Run on:** 2027-01-02, 16:09–16:10, 7 GB cluster. The surviving pod (`…5cj6g`) had already run experiment 4.

**Path:** same as exp 1. `GET /{code}` → Redis HIT → 302. But now **one pod gets all 20 users**.

### ⚡ Side by side with 3 pods (experiment 1)
| | 3 pods (exp 1) | **1 pod (exp 5)** |
|---|---|---|
| req/s (k6 avg) | 10,759 | **5,482** (51%, not 33%!) |
| Grafana peak (total) | 14.2K | **5.92K** |
| Per pod (Grafana peak) | ~4.7K | **5.92K** 😮 more per pod |
| p50 (k6) | 0.34 ms | 0.50 ms |
| p95 (k6) | 1.34 ms | **31.7 ms** (24× worse) 🚨 |
| p99 (k6) | 52.7 ms | 50.0 ms (same) |
| max | 576 ms | 95 ms |
| Peak CPU | 93–100% | **100%, flat** |
| Throttled windows | 43% | **52%** (highest so far) |
| Tomcat busy (peak) | 19 per pod | **18**, hired grew 20 → 26 |
| GC pause per second | ~90 ms/s (first run) | **87–107 ms/s** |

**Prediction check**
1. A third (~3.6K)? ❌ **Half (5.5K).** One pod did **more** work than each of the 3 pods did
2. p99? About the **same** (~50 ms). But **p95 exploded** from 1.3 ms to 32 ms

---

### 🖥️ Window C: `kubectl top pods` (before, then during)
![top before](images/perf/05-top-before.png)
![top during](images/perf/05-top-during.png)
- Only **one** url-shortener left: 5m → **502m** (slow average, Grafana shows 100%)
- **k6 351m**, **redis 28m** (up from 4m: ~5.5K GETs/s), postgres 6m (idle, cache hits never reach it)
- Total ≈ **0.9 of 4 cores**. The node has lots of spare CPU, but the app can't use it: it's capped at **1 CPU**

### 🖥️ k6 summary
![k6 exp 5](images/perf/05-k6.png)
- `cache-hit 302` ✅ 100%. **466,240 requests, 5,482/s**, 0% failed
- p50 **495 µs** (fine), p95 **31.7 ms** (bad), p99 **50 ms**, max 95 ms
- 🧮 **Little's Law:** 20 users ÷ 5,482/s = **3.6 ms** per round trip. k6 avg says 3.08 ms ✅

### 🖥️ CPU throttling counters (before → after)
![cpu.stat before](images/perf/05-cpu-stat-before.png)
![cpu.stat after](images/perf/05-cpu-stat-after.png)

| Counter | Before | After | Change |
|---|---|---|---|
| `usage_usec` | 144.5 s | 229.6 s | **+85.0 s** |
| `system_usec` | 30.5 s | 55.2 s | +24.6 s |
| `nr_periods` | 4,844 | 6,432 | +1,588 |
| `nr_throttled` | 895 | 1,725 | **+830** |
| `throttled_usec` | 65.3 s | 141.5 s | **+76.2 s** |

**What it means**
- ⚠️ +1,588 windows = ~159 s, longer than one run. The "before" was taken **before the warm-up**, so these
  numbers include it. Fine for comparing shares, not totals
- **52% of windows throttled**, the highest of all experiments. One core, all the work, always hitting the wall
- "Before" is high (144 s) because this pod already did experiment 4

### 📊 Requests per second (by URL, status)
![RPS by URL exp 5](images/perf/05-rps-by-url.png)
- `GET /{code}` 302 peaks at **5.92K**, then **slides down** to ~4.9K during the plateau
- The slide matches GC going up (see below): more time cleaning, less serving
- `POST /shorten` 2 req/s = k6 `setup()` (50 codes)

### 📊 Latency p50 / p95 / p99 (server side) ⭐
![Latency exp 5](images/perf/05-latency.png)
- Server: p50 ≤ **307 µs**, p95 ≤ **3.41 ms**, p99 ≤ **48 ms**
- **But k6 p95 = 31.7 ms!** The server says 3.4 ms. Where did **~28 ms** go?
  - The request is **waiting before Spring's timer starts**: in the kernel's socket queue and Tomcat's accept queue
  - While the single pod is **throttled** (52% of windows), nobody is accepting new requests, so they pile up at the door
- 💡 **Lesson:** server-side latency can hide queueing. Always compare with the **client's** view (k6)

### 📊 Tomcat threads
![Tomcat exp 5](images/perf/05-tomcat-threads.png)
- **Busy** peaks at **18** (nearly all 20 users in flight at once)
- **Hired** grew **20 → 26**. Tomcat hired more escorts because requests were piling up. It stays at 26 after the test
  (idle threads are kept for a while)

### 📊 CPU usage
![CPU exp 5](images/perf/05-cpu.png)
- A **flat 100%** plateau. The most saturated pod of all the experiments
- 3 pods in exp 1 had spiky 93–100%. Here there is zero spare time

### 📊 Hikari: time to get a connection
![Hikari wait exp 5](images/perf/05-hikari-wait.png)
- Only the **setup() INSERTs** show up: avg wait 22 µs, held 130 µs, max 424 µs. Then nothing, since cache hits
  don't use the DB
- The flat yellow line is the 2-minute "max" window again

### 📊 Hikari connections
![Hikari connections exp 5](images/perf/05-hikari-connections.png)
- Idle **5**, active **0**, pending **0**. The pool is asleep ✅

### 📊 JVM heap memory
![Heap exp 5](images/perf/05-heap.png)
- Used **66–112 MiB**, with **deep, fast sawtooth** dips. Committed 121 MiB
- One JVM now creates all the garbage for 5.5K req/s, so it fills up and gets cleaned faster

### 📊 JVM threads
![JVM threads exp 5](images/perf/05-jvm-threads.png)
- Live up to **49** (more Tomcat threads), runnable up to **15**, timed-waiting 38, **blocked 0**

### 📊 GC pause time per second ⭐
![GC exp 5](images/perf/05-gc.png)
- **87–107 ms per second** = the JVM is paused **~9–11%** of the time
- The highest GC of all runs. One pod = ~1.3× the garbage per second of each exp-1 pod
- SerialGC pauses **everything**, so requests wait. That's part of the p95 blow-up

### 📊 Requests per second by pod
![RPS by pod exp 5](images/perf/05-rps-by-pod.png)
- One line = the same as the total: **5.92K** peak. No load balancing to see

### 🧠 What experiment 5 teaches
1. **3 pods ≠ 3× throughput.** 1 pod = 5.5K, 3 pods = 10.8K → only **~2×**
   - With 3 pods, they **share minikube's 4 CPUs** with k6 and Redis, so each pod got less real CPU (4.7K vs 5.9K)
   - With 1 pod, it has a whole core to itself, with no neighbours fighting over the machine
   - **Scaling out only helps if the machine underneath has room**
2. **Saturation hurts p95 first.** p50 was fine (0.5 ms), p95 went 1.3 → 32 ms. Queues grow where you can't see
   them
3. **Client vs server latency:** server p95 3.4 ms, client p95 31.7 ms. The queue before Tomcat is **invisible** to
   Spring's metrics
4. **GC grows with load per pod.** ~100 ms/s of stop-the-world pauses on one busy pod
5. **Tomcat adapts** (hired 20 → 26), but more threads can't help when the CPU is at 100%

🍳 **Kitchen version:** three small kitchens in one building share the same gas line (minikube's 4 CPUs). Close two
of them and the last kitchen gets **full gas pressure**, so each burner cooks faster. But now all 20 customers queue
at **one door**. Most still get served quickly, but the unlucky ones wait ~30 ms at the entrance, where the kitchen's
own clock (Spring's timer) never sees them.

---

## 6. Autoscaling (HPA)
**Question:** how fast does Kubernetes add pods, and what do users feel meanwhile?

**Command:**
```
kubectl apply -f infra/k8s/60-hpa.yaml            # min 1, max 4, target 80% CPU
kubectl -n c10 get hpa url-shortener -w           # window C
kubectl -n c10 get pods -l app=url-shortener -w   # window D
./perf/run.sh cache-hits 20 3m                    # window B, no warm-up on purpose
```
**Run on:** 2027-01-02, 16:18–16:22, 7 GB cluster, starting from 1 warm pod (`…5cj6g`)

### ⚡ Summary
| req/s (k6 avg) | Grafana peak | p50 | p95 | p99 | max | Errors | Pods |
|---|---|---|---|---|---|---|---|
| 7,167 | 11.3K (with 3 pods) | 0.41 ms | 3.83 ms | 68.5 ms | **704 ms** | 0% | 1 → 4 |

**Timeline** (load starts ~16:18:00)
| Time | Pods serving | What happened |
|---|---|---|
| +0 s | 1 | One pod takes all 20 users → 5.7K req/s, CPU 100% |
| ~+45 s | 2 | HPA sees **126%** → adds pod #2 (`n6b8l`) |
| ~+2 min | 3 | HPA sees **201%** → adds pod #3 (`x5m9h`) |
| ~+3 min | 4 | HPA sees **218%** → adds pod #4 (`jp4ln`), ~45 s before k6 ends |
| after k6 | 4 → 1 | CPU drops to 2%. After the 60 s scale-down window, HPA removes pods back to **1** (checked at +10 min: only `5cj6g` left, the oldest pod is kept) |

**Prediction check**
1. How long until 4 pods serve? **~3 minutes.** HPA added **one pod at a time**, about once a minute
2. Reach 10.8K? ✅ Peak **11.3K with 3 pods**. But 4 pods did **not** beat 3 (~10K)
3. p99 while cold pods join? 📈 **Spikes to 55–88 ms at each join**, and max **704 ms**

---

### 🖥️ Window C: HPA watch
![HPA watch](images/perf/06-hpa-watch.png)

**Where to look**
- **TARGETS** `cpu: 126%/80%`: average CPU of the pods **as a % of their request** (250m), not of the 1-CPU limit
  - 80% target = **200m** per pod. One pod at full speed (1000m) = **400%**. That's why HPA kept asking for more
- **REPLICAS** 1 → 2 → 3 → 4, one step each ~60 s (15 s after a new reading)
- **Why one at a time?** The math says `ceil(2 × 201 / 80) = 6` → capped at 4, yet it only added 1. HPA is
  careful with **pods that just started**: their CPU isn't trusted yet, so it counts them as using little. Each new
  pod "waters down" the average for a while
- Metrics arrive every ~15–60 s from metrics-server, so HPA always reacts **late**

### 🖥️ Window D: pods watch
![Pods watch](images/perf/06-pods-watch.png)
- Each new pod: `Pending` → `ContainerCreating` → `Running 0/1` → **`Running 1/1` after 7–17 s**
- `1/1` means the **readiness probe** passed, and only then does the Service send it traffic
- 7–17 s is fast because the image is already on the node (`imagePullPolicy: Never`). In a real cluster, pulling
  the image adds more time

### 🖥️ k6 summary
![k6 exp 6](images/perf/06-k6.png)
- **1,469,677 requests, 7,167/s** over 3 min 25 s, 0% failed
- p50 **406 µs**, p95 **3.83 ms**, p99 **68.5 ms**, **max 704 ms** 😬. That max is a request that hit a
  **cold** pod
- Average 7.2K is far below the 11K peak, because **most of the test ran with 1–2 pods**

### 📊 Requests per second (by URL, status) ⭐
![RPS by URL exp 6](images/perf/06-rps-by-url.png)
**A zig-zag, not a staircase!**
- Peaks: 5.7K (1 pod) → 10.2K (2 pods) → **11.3K** (3 pods) → 10K (4 pods)
- **Dips every time a pod joins:** 2.1K at 16:19:00, 4.7K at 16:20:00, 4.4K at 16:21:15
- Adding a pod makes things **worse for ~30 s** before it gets better. Why? See Tomcat and CPU 👇

### 📊 Tomcat threads ⭐ the proof
![Tomcat exp 6](images/perf/06-tomcat-threads.png)
- Look at the legend: new pods `n6b8l` and `x5m9h` show **busy 21**, and `jp4ln` **busy 18**
- There are only **20 users**. So right after joining, **almost every user was stuck on the new pod at once**
- The new pod is **cold** (JIT not compiled yet, caches empty), so each request there takes ms instead of µs
- k6 users **wait for their answer** before sending the next one, so the slow pod drags everyone down, while the
  warm pods sit idle

### 📊 CPU usage
![CPU exp 6](images/perf/06-cpu.png)
- Each new pod jumps to **~100%** as it starts (Spring startup + JIT compiling)
- At the same time the warm pod **drops** (e.g. `5cj6g` to 15% at 16:18:45). It has nothing to do, because the users
  are stuck on the cold pod
- Also, JVM startup steals CPU from the **shared 4 minikube cores**

### 📊 Latency p50 / p95 / p99 (server side)
![Latency exp 6](images/perf/06-latency.png)
- p99 **peaks at 88 ms, 55 ms and 83 ms**, once per join. p95 spikes to **26 ms** at the first join
- Between joins p99 falls back to 5–30 ms, and p50 stays ~0.2–0.3 ms the whole time

### 📊 Hikari: time to get a connection
![Hikari wait exp 6](images/perf/06-hikari-wait.png)
- Only the `setup()` INSERTs on the old pod (max 277 µs). The new pods never used the DB ✅

### 📊 Hikari connections
![Hikari connections exp 6](images/perf/06-hikari-connections.png)
- Each new pod opens its **5 idle connections at startup**: 4 pods × 5 = **20 connections** to Postgres
- 💡 With autoscaling, **max pods × pool size** must stay below Postgres `max_connections` (default 100)

### 📊 JVM heap memory
![Heap exp 6](images/perf/06-heap.png)
- A new line appears for each pod as it joins. Used 40–120 MiB, committed 103–130 MiB. All healthy

### 📊 JVM threads
![JVM threads exp 6](images/perf/06-jvm-threads.png)
- Live 43–49 per pod, **blocked 0**. New pods add their own set of ~43 threads

### 📊 GC pause time per second
![GC exp 6](images/perf/06-gc.png)
- The first pod alone: **85 ms/s** (like exp 5). As pods join, each one's GC drops to **35–65 ms/s**, then ~10–35
- Spreading the load spreads the garbage

### 📊 Requests per second by pod ⭐
![RPS by pod exp 6](images/perf/06-rps-by-pod.png)
- `5cj6g` alone: **5.68K**
- 2 pods: **~5.1K each**, almost perfect doubling
- 3 pods: **~3.5–3.9K each** (11K total)
- 4 pods: **~2.5K each** (10K total). The 4th pod added **nothing**
- Per-pod throughput **falls** as pods are added: they share minikube's **4 CPUs** with k6, Redis and each other

### 🧠 What experiment 6 teaches
1. **Autoscaling is slow.** ~3 min from 1 to 4 pods: metrics delay + 1 pod per step + readiness. Scale **before**
   the rush if you can (e.g. a higher `minReplicas`)
2. **Adding a pod first makes things worse.** A cold JVM is slow, and with closed-loop users a slow pod drags
   everyone down. Fixes: JVM warm-up, a readiness probe that waits for warm-up, slow-start load balancing
3. **HPA % is relative to the request, not the limit.** Request 250m + target 80% = scale at 200m
4. **Scaling stops helping when the node is full:** 2 pods ≈ 2×, 3 pods ≈ 2.2×, 4 pods ≈ 1.8×. Four pods can't
   get 4 CPUs on a 4-CPU node that also runs k6
5. **Every new pod brings its pool:** max pods × pool size = DB connections (20 here)
6. **Watch the max, not just p99:** 704 ms hit someone who landed on a just-born pod

🍳 **Kitchen version:** the manager sees a long queue and calls in a new cook. It takes him a while to arrive, and on
his first day he's slow. Customers get sent to his counter and wait while the experienced cooks stand idle. After a
few minutes he's up to speed. But there are only 4 burners, so a 4th cook doesn't make more dosas.

---

## 7. 💥 Meltdown: load test with INFO logs (not re-run, on purpose)
**What happened (2027-01-02):** k6 ran `cache-hits 20 3m` while app logs were at INFO.
```
thousands of log lines/sec → Alloy → Loki, plus 4 app pods
→ node load average 26 → CoreDNS, API server and metrics-server restarted
→ app pods: UnknownHostException: postgres → crashed at startup → restart loop
```
| req/s | p50 | p95 | p99 | max |
|---|---|---|---|---|
| 632 | 2.5 ms | 72 ms | 94 ms | 2 min 4 s |

**Lesson:** logs are load too. A cascading failure starts in one place (logging) and ends somewhere
unrelated (DNS → database connection). Keep logs at WARN under load, and watch the node, not just the app.

---

## 🏁 What all the experiments teach together
| Lesson | Seen in |
|---|---|
| Our bottleneck was almost always the **app's 1-CPU limit** (throttling + GC), not Postgres or Redis | 1, 2, 4, 5 |
| **More users ≠ more throughput.** Past saturation you only add queueing | 1 vs 1b |
| A cache miss costs ~1.6× a hit. A write ~1.1× a miss, but holds the DB connection ~3× longer | 1, 2, 4 |
| Size the pool with **Little's Law + headroom**. Watch Hikari PENDING and avg wait | 2, 3, 4 |
| **Client latency ≠ server latency.** Queues before Tomcat are invisible to Spring | 2, 5 |
| 3 pods ≠ 3× throughput when they **share a node** | 5, 6 |
| Autoscaling is **slow**, and cold pods hurt first | 6 |
| Logs are load too. Overload spreads in surprising ways | 7 |
| Check the **measuring tools**: histogram buckets, k6 metric cardinality, `kubectl top` averages | 1b, 5 |
