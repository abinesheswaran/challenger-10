#!/usr/bin/env bash
# Opens tunnels from your Mac into the cluster. Keep this terminal open; Ctrl+C closes all.
# (Ports differ from the local apps / docker-compose ones so both setups can run together.)
set -u
trap 'kill 0' EXIT

kubectl -n c10 port-forward svc/url-shortener 8090:8080 &
kubectl -n c10 port-forward svc/auth-server   9600:9500 &
kubectl -n c10 port-forward svc/prometheus    9091:9090 &
kubectl -n c10 port-forward svc/grafana       3001:3000 &

echo "url-shortener -> http://localhost:8090"
echo "auth-server   -> http://localhost:9600"
echo "prometheus    -> http://localhost:9091"
echo "grafana       -> http://localhost:3001/d/url-shortener"
wait
