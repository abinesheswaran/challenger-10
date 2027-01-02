# Kubernetes (minikube)

## First time
```bash
minikube start --driver=docker --cpus=4 --memory=7g
kubectl apply -f infra/k8s/00-namespace.yaml
kubectl -n c10 create secret generic auth-keys \
  --from-file=auth-server/keys/private.pem --from-file=auth-server/keys/public.pem
```

## Build images and deploy
```bash
(cd url-shortener && ./mvnw -q package -DskipTests) && docker build -t url-shortener:dev url-shortener
(cd auth-server   && ./mvnw -q package -DskipTests) && docker build -t auth-server:dev auth-server
minikube image load --overwrite=true url-shortener:dev
minikube image load --overwrite=true auth-server:dev
kubectl apply -f infra/k8s/
kubectl -n c10 rollout restart deploy/url-shortener   # pick up a new image
```

## Look around
```bash
kubectl -n c10 get pods -o wide
kubectl -n c10 logs -f deploy/url-shortener           # logs of one pod
kubectl -n c10 scale deploy/url-shortener --replicas=2
```

## Monitoring (Prometheus + Grafana inside the cluster)
```bash
kubectl -n c10 create configmap grafana-dashboards --from-file=infra/grafana/dashboards/ \
  --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -f infra/k8s/
```

## What each file is
| File | What |
|---|---|
| `00-namespace.yaml` | namespace `c10` |
| `10-postgres.yaml` / `20-redis.yaml` | data stores |
| `30-auth-server.yaml` / `40-url-shortener.yaml` | the two apps |
| `50-monitoring.yaml` | Prometheus + Grafana (datasources: Prometheus, Tempo, Loki) |
| `51-tempo.yaml` | traces (OTLP on 4318, kept 2 h) |
| `52-loki.yaml` / `53-alloy.yaml` | logs: Alloy tails app pods → Loki (kept 24 h) |
| `60-hpa.yaml` | autoscaling 1–4 pods at 80% of the CPU request |

## Reach the cluster from your Mac (Postman, browser)
```bash
./infra/k8s/port-forward.sh     # keep the terminal open
```
| What | URL |
|---|---|
| url-shortener | http://localhost:8090 |
| auth-server | http://localhost:9600 |
| Prometheus | http://localhost:9091/targets |
| Grafana | http://localhost:3001/d/url-shortener |

port-forward always talks to ONE pod. To see load balancing, send traffic from inside the cluster.
