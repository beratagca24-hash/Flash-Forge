#!/usr/bin/env bash
# Starts or removes the isolated stack of compose.e2e.yaml (browser tests and screenshots).
#
#   tests/e2e/stack.sh up     builds the backend image from the working tree, starts a fresh stack
#   tests/e2e/stack.sh down   removes the stack; its database lives in memory and goes with it
#
# A second stack beside the first one: E2E_STACK=<name> with its own E2E_APP_PORT and, for Playwright, E2E_WEB_PORT.
#
# The passwords are generated for each start and written to tests/e2e/.env.<stack> (git-ignored), where the Playwright
# configuration reads them. The development stack and its database are never touched.
set -euo pipefail
export MSYS_NO_PATHCONV=1

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && { pwd -W 2>/dev/null || pwd; })"
STACK="${E2E_STACK:-e2e}"
ENV_FILE="$DIR/.env.$STACK"
COMPOSE=(docker compose -p "flashforge-$STACK" -f "$DIR/compose.e2e.yaml")

random_secret() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }

down() {
  # The compose file refuses to load without the passwords, also for `down`.
  E2E_DB_PASSWORD=x E2E_CUSTOMER_PASSWORD=x E2E_ADMIN_PASSWORD=x "${COMPOSE[@]}" down --remove-orphans
  rm -f "$ENV_FILE"
}

case "${1:-}" in
  up)
    down >/dev/null 2>&1 || true
    (umask 077 && cat >"$ENV_FILE" <<ENV
E2E_DB_PASSWORD=$(random_secret)
E2E_CUSTOMER_PASSWORD=$(random_secret)
E2E_ADMIN_PASSWORD=$(random_secret)
E2E_APP_PORT=${E2E_APP_PORT:-18081}
ENV
    )
    "${COMPOSE[@]}" --env-file "$ENV_FILE" up -d --build --wait
    ;;
  down) down ;;
  *)
    echo "usage: $0 up|down" >&2
    exit 2
    ;;
esac
