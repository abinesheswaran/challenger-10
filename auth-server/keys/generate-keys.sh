#!/usr/bin/env bash
# private.pem signs tokens (secret), public.pem verifies them. *.pem is git-ignored.
set -euo pipefail
cd "$(dirname "$0")"

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out private.pem
openssl rsa -in private.pem -pubout -out public.pem

echo "Created $(pwd)/private.pem and $(pwd)/public.pem"
