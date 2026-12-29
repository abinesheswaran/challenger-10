#!/usr/bin/env bash
# Runs a k6 load test INSIDE minikube (capped at its 4 CPUs) and prints the summary.
# Usage: perf/run.sh <cache-hits|db-reads|writes|mixed> [vus=20] [duration=1m]
set -euo pipefail
SCENARIO=${1:?scenario}; VUS=${2:-20}; DURATION=${3:-1m}
if (( VUS > 50 )); then echo "Safety cap: max 50 VUs"; exit 1; fi
cd "$(dirname "$0")"

kubectl -n c10 create configmap k6-script --from-file=k6/url-shortener.js --dry-run=client -o yaml | kubectl apply -f - >/dev/null
kubectl -n c10 delete job k6 --ignore-not-found >/dev/null

kubectl apply -f - >/dev/null <<YAML
apiVersion: batch/v1
kind: Job
metadata:
  name: k6
  namespace: c10
spec:
  backoffLimit: 0
  ttlSecondsAfterFinished: 600
  template:
    spec:
      restartPolicy: Never
      containers:
        - name: k6
          image: grafana/k6:latest
          args: ["run", "--quiet", "/scripts/url-shortener.js"]
          env:
            - { name: SCENARIO, value: "$SCENARIO" }
            - { name: VUS, value: "$VUS" }
            - { name: DURATION, value: "$DURATION" }
          resources:
            limits: { cpu: "1", memory: 512Mi }
          volumeMounts:
            - { name: scripts, mountPath: /scripts }
      volumes:
        - name: scripts
          configMap: { name: k6-script }
YAML

echo "k6: scenario=$SCENARIO vus=$VUS duration=$DURATION (+25s ramp). Watch Grafana: http://localhost:3001/d/url-shortener"
kubectl -n c10 wait --for=condition=ready pod -l job-name=k6 --timeout=180s >/dev/null 2>&1 || true
kubectl -n c10 logs -f job/k6
