# Performance Tests 🧪

All tests run **k6 inside minikube** via `./perf/run.sh <scenario> <users> <duration>`.
3 app pods, 1 CPU limit each, Hikari pool 5, logs at WARN, unless a section says otherwise.

## 📊 Comparison (fill in as we go)
| # | Experiment | Pods | Pool | Users | req/s | p50 | p95 | p99 | Peak app CPU | Bottleneck |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | Cache hits | 3 | 5 | 20 | 10,867 | 0.34 ms | 1.35 ms | 54.3 ms | ~100% | CPU limit (517 throttles) + SerialGC pauses |
| 1a | Cache hits, re-run (7 GB) | 3 | 5 | 20 | 10,759 | 0.34 ms | 1.34 ms | 52.7 ms | 93–100% | Same as 1: memory was not the cause |
| 1b | Cache hits, fewer users | 3 | 5 | 5 | 14,028 | 0.20 ms | 0.32 ms | 0.64 ms | 82–85% | Not saturated: less throttling & GC → more throughput |
| 2 | DB reads | 3 | 5 | 20 | | | | | | |
| 3 | DB reads, pool = 1 | 3 | 1 | 20 | | | | | | |
| 4 | Writes | 3 | 5 | 20 | | | | | | |
| 5 | Cache hits, 1 pod | 1 | 5 | 20 | | | | | | |
| 6 | HPA autoscaling | 1 → 4 | 5 | 20 | | | | | | |
| 7 | 💥 Meltdown (not re-run) | 4 | 5 | 20 | 632 | 2.5 ms | 72 ms | 94 ms | n/a | Node overload from a log flood |

## 🪟 Setup used for every test
| Window | Command | Shows |
|---|---|---|
| A | `./infra/k8s/port-forward.sh` | Doors to Grafana / Prometheus |
| B | `./perf/run.sh ...` | k6 summary |
| C | `while true; do clear; kubectl -n c10 top pods; sleep 2; done` | Live CPU / memory per pod |
| D | `kubectl -n c10 exec deploy/url-shortener -- cat /sys/fs/cgroup/cpu.stat` | CPU throttling counters (before / after) |
| Browser | http://localhost:3001/d/url-shortener | All panels |

## 📖 How to read the numbers
- **req/s** = throughput (dosas per second)
- **p50 / p95 / p99** = line up 100 requests by duration: #50 is normal, #99 is the unlucky one
- **nr_throttled** = how many 100 ms windows the pod used up its CPU quota and had to pause

---

## 1. Cache hits (baseline)
**Question:** how fast can we go when every answer comes from Redis?

**Command:** `./perf/run.sh cache-hits 20 1m`

**Path:** `GET /{code}` → Redis HIT → 302. No Postgres.

**Run on:** 2027-01-02, 13:31–13:33. Tracing (10%), Tempo, Loki and Alloy were running.

### ⚡ Summary
| req/s (k6 avg) | req/s (Grafana peak) | p50 | p95 | p99 | max | Errors | Bottleneck |
|---|---|---|---|---|---|---|---|
| 10,867 | 14.2K | 0.34 ms | 1.35 ms | 54.3 ms | 901 ms | 0% | CPU limit → throttling, plus GC pauses |

---

### 🖥️ Window B: the k6 summary
![k6 summary](images/perf/01-k6.png)

**Where to look**
- `http_reqs` → **929,177 requests, 10,867/s**. Throughput
- `http_req_duration` → `p(50)`, `p(95)`, `p(99)`, `max`. Latency as the **client** felt it
- `http_req_failed` → **0.00%**. No errors
- `checks_succeeded` → 100%: every answer was the expected 302
- `vus_max 20` → 20 virtual users

**What it means**
- Half the requests took under **0.34 ms**, 95% under **1.35 ms**, but the unlucky 1% took **54 ms**
- A p99 that's **160× the p50** is the fingerprint of **pauses** (throttling and GC, see below), not slow code
- ⚠️ The k6 average (10.9K/s) **includes the 15 s ramp-up and 10 s ramp-down**, so it's lower than the peak in Grafana (14.2K/s)

---

### 🖥️ Window C: `kubectl top pods`
![kubectl top](images/perf/01-top.png)

**Where to look:** the `CPU(cores)` column. `1000m` = 1 full core = our limit

**What we saw**
- `url-shortener` pods: **317–335m**. Lower than the Grafana CPU panel (~100%), because `top` is an **average over the
  last ~15–60 s** and this was taken near the end of the test. Grafana is the better source for peaks
- `k6`: **718m**. The load generator is close to **its own 1-CPU limit**. If it reaches it, k6 becomes the bottleneck
- `redis` 65m, `tempo` 63m (receiving traces), `postgres` 7m (idle: no DB work in this test ✅)
- Memory: ~474–535Mi per app pod (limit 768Mi)

---

### 🖥️ Window D: CPU throttling counters (`cpu.stat`, before → after)
![cpu.stat](images/perf/01-cpu-stat.png)

| Counter | Before | After | Change | Meaning |
|---|---|---|---|---|
| `usage_usec` | 44.6 s | 179.5 s | **+135 s** | CPU time used by the pod |
| `nr_periods` | 29,322 | 33,796 | +4,474 | 100 ms windows where the pod wanted CPU |
| `nr_throttled` | 72 | 589 | **+517** | windows where the quota ran out → **forced pause** |
| `throttled_usec` | 5.9 s | 26.4 s | **+20.6 s** | paused time, **added up over every CPU** the pod was using |

**What it means**
- The pod was frozen **517 times**. Each freeze lasts until the next 100 ms window starts, so **up to ~75 ms**
- ⚠️ Don't divide 20.6 s by 517: `throttled_usec` counts the pause **on each CPU** the pod's threads were queued on
  (up to 4 here), so one 20 ms freeze on 4 CPUs is recorded as 80 ms. 20.6 s ÷ 517 = 40 ms is an upper bound per
  freeze; the real wall-clock pause is somewhere between ~10 and 40 ms
- Pauses of tens of ms match our **p99 of 54 ms**. Requests that arrive during a freeze wait for the next window 🎯
- This is the **gas quota** from the kitchen analogy: 100 ms of CPU per 100 ms window, used up early, then everyone waits

ℹ️ `kubectl exec deploy/...` picks one pod; the other two behave the same.

---

### 📊 Grafana panel 1: Requests per second (by URL, status)
![RPS by URL](images/perf/01-rps-by-url.png)

**Where to look:** the green line `GET /{code} 302`, and the **Max** column in the legend

**What we saw:** a ramp (13:31:45), a plateau at **~14K req/s**, then a ramp-down. `POST /shorten 200` stays at 0
(the 50 setup writes are too few to show up).

**What it means:** every request was a successful redirect. The shape matches k6's plan: 15 s up, 1 min steady, 10 s down.

---

### 📊 Grafana panel 2: Latency p50 / p95 / p99
![Latency](images/perf/01-latency.png)

**Where to look:** three lines. Green p50, yellow p95, blue p99

**What we saw**
- p50 ≈ **0.5 ms** and p95 ≈ **1 ms**, flat the whole time. ⚠️ These two are **not real** (see the
  "histogram trap" in experiment 1b): the smallest bucket is 1 ms, so anything faster shows up as 0.5 / 0.95 / 0.99 ms.
  Trust k6 for sub-millisecond numbers
- p99 starts at **57 ms** and drops to **~1 ms** by the end

**What it means**
- The start is the worst because the pods had **just restarted**: a cold JVM (the JIT compiler is still optimising),
  a growing heap (more GC), and the ramp-up burst all at once
- This is **server-side** time (inside Spring). k6 measures from outside (network + app), so for slow requests k6 is
  a bit higher. For fast ones, the Grafana number is rounded up by the bucket trap
- **Lesson:** always **warm up** before measuring, or the first minute lies to you

---

### 📊 Grafana panel 3: Tomcat threads (escorts)
![Tomcat threads](images/perf/01-tomcat-threads.png)

**Where to look**
- `max` → the ceiling, **200**
- `current (hired)` → threads that exist
- `busy` → threads working on a request **right now**

**What we saw:** max 200 · hired went **10 → 20–21** · busy peaked at **7–12**.

**What it means**
- 20 users → Tomcat hired ~20 threads (one per connection), nowhere near 200
- Only 7–12 were **busy** at any instant. The rest were waiting for the next request to arrive over the network
- After the test, the hired threads stay around for reuse (cheaper than creating new ones)
- **Threads were not the bottleneck.** More threads wouldn't help: the burners (CPU) were full, not the cooks

---

### 📊 Grafana panel 4: CPU usage
![CPU](images/perf/01-cpu.png)

**Where to look:** `app process` lines. **100% = 1 core = the pod's limit** (the JVM sees only 1 CPU inside the container)

**What we saw:** all three pods jumped to **95–100%** during the test and dropped to ~1–2% after.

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

**What we saw:** small values right at the start (max wait 2.79 ms, held up to 8.88 ms), then flat lines, then 0.

**What it means**
- Those values come from k6's **`setup()`**, which creates 50 short URLs (50 INSERTs) before the test. Not from the cache hits
- "max" metrics keep their value for a **~2-minute rolling window**. That's why a single early event shows up as a
  **flat line** that lasts 2 minutes and then disappears

---

### 📊 Grafana panel 7: JVM heap memory
![Heap](images/perf/01-heap.png)

**Where to look**
- `used` → memory holding objects right now
- `committed` → memory the JVM has reserved from the OS

**What we saw**
- Before the test: a **sawtooth** of 40 → 56 MiB. Objects pile up, GC cleans, it drops, and it repeats 🪚
- During the test: used up to **~108 MiB**; committed grew **66 → 119–130 MiB**
- After: committed stays high, and the sawtooth continues more slowly

**What it means**
- Every request creates short-lived objects (strings, headers, the response). The sawtooth is **normal and healthy**
- Under load the JVM asks the OS for more heap and **keeps it** (giving it back is expensive)
- No memory leak: after GC, used drops back down each time

---

### 📊 Grafana panel 8: JVM threads (all kinds)
![JVM threads](images/perf/01-jvm-threads.png)

**Where to look:** `live` (total), and the states: `runnable`, `timed-waiting`, `waiting`, `blocked`

**What we saw**
- Live threads **28 → 40–44**. Tomcat's +10 workers, plus Lettuce (Redis), Hikari and the OpenTelemetry exporter
- `runnable` 8–10 · `timed-waiting` ~29 · `waiting` 3–12 · **`blocked` 0**

**What it means**
- `timed-waiting` = idle threads sleeping with a timeout (pool threads waiting for work). Normal
- **`blocked` = 0** means no thread was stuck waiting for a lock. No contention in our code ✅
- The thread count is small. This app is **CPU-bound, not thread-bound**

---

### 📊 Grafana panel 9: GC pause time per second
![GC](images/perf/01-gc.png)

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

**What we saw:** **4.80K, 4.88K, 4.64K** req/s. Three almost identical lines.

**What it means:** the Kubernetes Service spread the traffic **evenly** across the 3 pods ⚖️
(about 14.3K total = the peak in panel 1).

---

### 🧠 What experiment 1 teaches
1. **The bottleneck is CPU.** Pods at 100% of their 1-core limit; threads (7–12 busy of 200) and DB connections (0 of 5) were idle
2. **p99 ≫ p50 comes from pauses**, not slow code: **517 throttling freezes** (tens of ms each) plus **SerialGC** stops
3. **The cache works:** zero DB connections used
4. **Load balancing works:** ~4.8K req/s per pod
5. **Warm up first:** the first minute after a restart has the worst p99

### 🤔 Compared with earlier runs
On 2026-12-29/31, the same test gave **~15K req/s** (k6 avg). Today it's **10.9K**. What changed since then:
- **Tracing** is on: every request now creates observations/spans (10% are exported to Tempo)
- **Tempo, Loki and Alloy** now run on the same node
- k6 itself was at **718m of its 1 CPU**

So part of the drop is the **cost of observability**. We can measure it exactly with an extra run with tracing
switched off (optional experiment 1c).

---

## 1a. Cache hits, re-run on a healthy cluster
**Why a re-run?** Right after experiment 1, minikube froze: it was capped at **5 GB** and had reached **4.7 GB**
(Tempo, Loki and Alloy had been added). We recreated it with **7 GB** (same 4 CPUs) and ran the same test again,
to check whether memory pressure had been slowing us down.

**Command:** `./perf/run.sh cache-hits 20 1m` · **Run on:** 2027-01-02, 14:56–14:58, minikube at ~4.1 of 7 GB

### ⚡ Side by side
| | Exp 1 (5 GB, nearly full) | Exp 1a (7 GB, healthy) |
|---|---|---|
| req/s (k6 avg) | 10,867 | **10,759** |
| Grafana peak | 14.2K | 14.2K |
| p50 / p95 / p99 | 0.34 / 1.35 / 54.3 ms | 0.34 / 1.34 / 52.7 ms |
| max | 901 ms | 576 ms |
| Per pod | 4.80K / 4.88K / 4.64K | 4.69K / 4.64K / 4.91K |
| Peak CPU | 95–100% | 93–100% |
| New throttles | +517 | +433 |

**Verdict:** practically **identical**. Memory pressure was **not** why we're at ~10.8K instead of ~15K.
Only the worst request got better (901 → 576 ms). The remaining suspect is the observability added to the app
(experiment 1c will test it).

### 🖥️ k6 summary
![k6 1a](images/perf/01a-k6.png)
921,013 requests · **10,759/s** · 0% failed · p99 **52.7 ms**.

### 🖥️ CPU throttling counters (before → after)
![cpu.stat before](images/perf/01a-cpu-stat-before.png)
![cpu.stat after](images/perf/01a-cpu-stat-after.png)

| Counter | Before | After | Change |
|---|---|---|---|
| `nr_periods` | 6,211 | 7,222 | +1,011 windows (~101 s of activity) |
| `nr_throttled` | 50 | 483 | **+433 freezes** |
| `throttled_usec` | 0.4 s | 48.8 s | +48.4 s (summed over the CPUs) |

**What it means:** **433 of 1,011 windows (43%) ended in a freeze.** Nearly every other 100 ms, the pod used up
its 1-core quota early and had to wait. This pod was only ~5 minutes old (fresh cluster), so these counters are
almost purely this test.

### 📊 Requests per second (by URL, status)
![RPS by URL 1a](images/perf/01a-rps-by-url.png)
Same shape as experiment 1: ramp → **14.2K plateau** → ramp-down. Only `GET /{code} 302`.

### 📊 Latency p50 / p95 / p99
![Latency 1a](images/perf/01a-latency.png)
p50 ~0.5 ms, p95 ~1 ms (bucket artifacts, see 1b). **p99 again starts high (53.6 ms) and falls to ~1 ms.** The pods were freshly started,
so this is the **cold-JVM warm-up** again. Two runs showing the same pattern means it's real, not bad luck.

### 📊 Tomcat threads
![Tomcat 1a](images/perf/01a-tomcat-threads.png)
Hired 10 → **18–21**, busy peak **19** on one pod for a moment at the start (the ramp-up burst on a cold pod),
then 1–6. Max stays 200. Threads are still not the bottleneck.

### 📊 CPU usage
![CPU 1a](images/perf/01a-cpu.png)
**93–100%** on all three pods. Same bottleneck: the 1-core limit.

### 📊 Hikari: time to get a connection
![Hikari wait 1a](images/perf/01a-hikari-wait.png)
One pod shows **avg time held 77 ms** at 14:56:45. That's k6's `setup()` creating 50 URLs on a **brand-new pod**:
the first INSERTs on a cold JVM are slow (connection warm-up, Hibernate preparing its first statements, JIT).
Then nothing, because cache hits don't use the DB.

### 📊 Hikari connections
![Hikari connections 1a](images/perf/01a-hikari-connections.png)
Idle 5, active 0, pending 0. No DB work ✅

### 📊 JVM heap memory
![Heap 1a](images/perf/01a-heap.png)
Used rose to **80–114 MiB** during the test; committed grew **66 → 122–128 MiB** and stayed there. After the test,
"used" keeps climbing slowly: almost nothing is allocated now, so GC has no reason to run yet (the next sawtooth
drop comes later).

### 📊 JVM threads
![JVM threads 1a](images/perf/01a-jvm-threads.png)
Live **28 → 38–43**, runnable up to 13, **blocked 0**. Same picture as experiment 1.

### 📊 Requests per second by pod
![RPS by pod 1a](images/perf/01a-rps-by-pod.png)
**4.69K / 4.64K / 4.91K.** Even load balancing.

### 🧠 What 1a teaches
1. **Repeat a test before trusting it.** Two runs within 1% of each other = a reliable baseline
2. **Memory pressure wasn't our slowdown** (10,867 vs 10,759). Checking was still right: a nearly full node can
   freeze everything (it did, minutes later)
3. **Cold starts hurt p99** in both runs. In production, warm up new pods before sending them full traffic

---

## 1b. Cache hits with 5 users
**Question:** do 4× fewer users give 4× less throughput?

**Command:** `./perf/run.sh cache-hits 5 1m` · **Run on:** 2027-01-02, 15:05–15:07, 7 GB cluster

### ⚡ Side by side with 20 users (1a)
| | 20 users (1a) | **5 users (1b)** |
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
Compare 1a: 48 s of freezing; now 2 s.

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

**Fix (for later):** `management.metrics.distribution.minimum-expected-value.http.server.requests=50us` adds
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
1a: the JVM is warm now). Flat lines are the 2-minute "max" window, then 0.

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

**Command:** `./perf/run.sh db-reads 20 1m`

**Path:** `GET /{random unknown code}` → Redis MISS → Postgres SELECT → 404.

### Screenshots
_coming_

### Results
_coming_

### What it means
_coming_

---

## 3. DB reads with a pool of 1
**Question:** what if only one DB connection exists per pod?

**Setup:** `kubectl -n c10 set env deploy/url-shortener SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=1`

**Command:** `./perf/run.sh db-reads 20 1m`

### Screenshots
_coming_

### Results
_coming_

### What it means
_coming_

---

## 4. Writes
**Question:** how expensive is an INSERT compared to a SELECT?

**Command:** `./perf/run.sh writes 20 1m`

**Path:** `POST /shorten` with a JWT → validation → INSERT + COMMIT.

### Screenshots
_coming_

### Results
_coming_

### What it means
_coming_

---

## 5. One pod vs three
**Question:** do 3 pods give 3× the throughput of 1?

**Setup:** `kubectl -n c10 scale deploy/url-shortener --replicas=1`

**Command:** `./perf/run.sh cache-hits 20 1m`

### Screenshots
_coming_

### Results
_coming_

### What it means
_coming_

---

## 6. Autoscaling (HPA)
**Question:** how fast does Kubernetes add pods, and what do users feel meanwhile?

**Setup:** `kubectl apply -f infra/k8s/60-hpa.yaml` (wait until REPLICAS = 1)

**Command:** `./perf/run.sh cache-hits 20 3m` · Window D: `kubectl -n c10 get hpa url-shortener -w`

### Screenshots
_coming_

### Results
_coming_

### What it means
_coming_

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
