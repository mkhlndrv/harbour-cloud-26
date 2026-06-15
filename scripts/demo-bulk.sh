#!/usr/bin/env bash
# Submit a bulk of payments, poll until done, and show how the rows are split
# across the Postgres shards. Run `./gradlew bootRun` first.
set -euo pipefail

APP="${1:-http://localhost:8080}"

echo "== submitting a bulk of 6 payments across 6 loyalty cards =="
resp=$(curl -fsS -X POST "$APP/api/v1/bulk-payments" \
  -H "Content-Type: application/json" \
  -d '{
    "storeId": "DEMO_STORE",
    "items": [
      {"coffeeType":"LATTE","price":3.50,"currency":"EUR","loyaltyCardId":"alice"},
      {"coffeeType":"ESPRESSO","price":2.00,"currency":"EUR","loyaltyCardId":"bob"},
      {"coffeeType":"MOCHA","price":4.20,"currency":"EUR","loyaltyCardId":"carol"},
      {"coffeeType":"CAPPUCCINO","price":3.20,"currency":"EUR","loyaltyCardId":"dave"},
      {"coffeeType":"FLAT_WHITE","price":3.80,"currency":"EUR","loyaltyCardId":"erin"},
      {"coffeeType":"COLD_BREW","price":4.10,"currency":"EUR","loyaltyCardId":"frank"}
    ]
  }')
echo "  $resp"
reqid=$(echo "$resp" | grep -oE '"requestId":"[^"]+"' | cut -d'"' -f4)

echo "== polling status until DONE =="
for _ in $(seq 1 20); do
  status=$(curl -fsS "$APP/api/v1/bulk-payments/$reqid")
  echo "  $status"
  echo "$status" | grep -q '"status":"DONE"' && break
  sleep 1
done

echo "== payment rows per shard =="
echo "shard 0 (:5432):"
docker exec harbour-cloud-26-postgres-shard-0-1 \
  psql -U postgres -d payments -t -c \
  "SELECT loyalty_card_id, coffee_type, status FROM payment ORDER BY loyalty_card_id;"
echo "shard 1 (:5433):"
docker exec harbour-cloud-26-postgres-shard-1-1 \
  psql -U postgres -d payments -t -c \
  "SELECT loyalty_card_id, coffee_type, status FROM payment ORDER BY loyalty_card_id;"
