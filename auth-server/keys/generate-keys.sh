#!/usr/bin/env bash
# Generates an RSA key pair for the auth server.
#   private.pem -> SECRET. Only the auth server has it. Used to SIGN tokens.
#   public.pem  -> shareable. Anyone can use it to VERIFY tokens.
# *.pem files are git-ignored: never commit private keys!
set -euo pipefail
cd "$(dirname "$0")"

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out private.pem
openssl rsa -in private.pem -pubout -out public.pem

echo "Created $(pwd)/private.pem and $(pwd)/public.pem"
