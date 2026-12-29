#!/usr/bin/env bash
# Writes .env with random secrets for the local stack. It never changes an existing .env.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .env ] && { echo ".env exists already; nothing changed"; exit 0; }
s() { python3 -c 'import secrets; print(secrets.token_urlsafe(24))'; }
umask 077
cat > .env <<EOF
APP_BASE_URL=http://localhost:8080
DB_PASSWORD=$(s)
KEYCLOAK_ADMIN_PASSWORD=$(s)
DESK_CLIENT_SECRET=$(s)
GATEWAY_CLIENT_SECRET=$(s)
AGENT_CLIENT_SECRET=$(s)
ASSISTANT_PASSWORD=$(s)
UNDERWRITER_PASSWORD=$(s)
# none (no model, free), anthropic or ollama
MODEL_PROVIDER=none
ANTHROPIC_API_KEY=
EOF
echo "Wrote .env. The passwords for the users 'assistant' and 'underwriter' are in it."
