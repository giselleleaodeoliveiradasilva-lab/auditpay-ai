#!/usr/bin/env bash
# Gera um token JWT HS256 para uso LOCAL (desenvolvimento, Docker Compose, CI). Em produção, os tokens vêm do
# provedor OIDC configurado em JWT_ISSUER_URI, e este script não serve para nada.
#
# Uso:   scripts/dev-token.sh [sub] [escopos] [validade-em-segundos]
# Ex.:   TOKEN=$(scripts/dev-token.sh analista-maria "transactions:read transactions:review")
#        curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/transactions?status=UNDER_ANALYSIS"
#
# Usa a mesma chave e o mesmo emissor da aplicação: AUDITPAY_JWT_SECRET e AUDITPAY_JWT_ISSUER (com os mesmos
# padrões de desenvolvimento do application.properties). Precisa de openssl.
set -euo pipefail

SUB="${1:-analista-local}"
SCOPES="${2:-transactions:write transactions:read transactions:review transactions:audit metrics:read}"
TTL="${3:-3600}"
SECRET="${AUDITPAY_JWT_SECRET:-dev-only-insecure-secret-change-me-0123456789}"
ISSUER="${AUDITPAY_JWT_ISSUER:-auditpay-local}"

# Só caracteres que não precisam de escape no JSON
[[ "$SUB" =~ ^[A-Za-z0-9._@:-]+$ ]] || { echo "sub inválido: use letras, números e . _ @ : -" >&2; exit 2; }
[[ "$SCOPES" =~ ^[A-Za-z0-9:\ _.-]+$ ]] || { echo "escopos inválidos" >&2; exit 2; }
[[ "$TTL" =~ ^[0-9]+$ ]] || { echo "validade deve ser um número de segundos" >&2; exit 2; }

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

NOW=$(date +%s)
HEADER=$(printf '%s' '{"alg":"HS256","typ":"JWT"}' | b64url)
PAYLOAD=$(printf '{"sub":"%s","iss":"%s","scope":"%s","iat":%d,"exp":%d}' \
  "$SUB" "$ISSUER" "$SCOPES" "$NOW" "$((NOW + TTL))" | b64url)
SIGNATURE=$(printf '%s' "$HEADER.$PAYLOAD" | openssl dgst -sha256 -hmac "$SECRET" -binary | b64url)

printf '%s.%s.%s\n' "$HEADER" "$PAYLOAD" "$SIGNATURE"
