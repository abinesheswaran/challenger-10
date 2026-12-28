# Kubernetes (minikube)

## First time
```bash
minikube start --driver=docker --cpus=4 --memory=5g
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
