#!/usr/bin/env bash
# Sends sample Alertmanager webhook notifications to alert-ops.
#
# Usage: scripts/send-test-alert.sh <cluster> <flap [count] | sticky | firing>
#
#   cluster         value of the "cluster" label, e.g. prod-eu (also part of the fingerprint)
#   flap [count]    fire+resolve a crash-looping container <count> times (default 5)
#   sticky          fire+resolve a DiskFailure alert (sticky with the dev example rules)
#   firing          send one firing alert that stays open
#
# Environment:
#   ALERTOPS_URL     (default http://localhost:8080)
#   TOKEN_URL        (default http://localhost:8180/realms/alert-ops/protocol/openid-connect/token)
#   CLIENT_ID        (default alertmanager)
#   CLIENT_SECRET    (default alertmanager-secret)
set -euo pipefail

ALERTOPS_URL="${ALERTOPS_URL:-http://localhost:8080}"
TOKEN_URL="${TOKEN_URL:-http://localhost:8180/realms/alert-ops/protocol/openid-connect/token}"
CLIENT_ID="${CLIENT_ID:-alertmanager}"
CLIENT_SECRET="${CLIENT_SECRET:-alertmanager-secret}"

token() {
  curl -sf -X POST "$TOKEN_URL" \
    -d grant_type=client_credentials \
    --data-urlencode "client_id=$CLIENT_ID" \
    --data-urlencode "client_secret=$CLIENT_SECRET" |
    sed -E 's/.*"access_token":"([^"]+)".*/\1/'
}

# ISO-8601 UTC timestamp for "now minus N seconds" (GNU and BSD date).
ts() {
  local epoch=$(( $(date +%s) - $1 ))
  date -u -d "@$epoch" +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || date -u -r "$epoch" +%Y-%m-%dT%H:%M:%SZ
}

# send <status> <fingerprint> <startsAt> <endsAt> <labels-json> <summary>
send() {
  local status=$1 fingerprint=$2 starts=$3 ends=$4 labels=$5 summary=$6
  local body
  body=$(cat <<JSON
{
  "version": "4",
  "groupKey": "{}/{}:{fingerprint=\"$fingerprint\"}",
  "truncatedAlerts": 0,
  "status": "$status",
  "receiver": "alert-ops",
  "groupLabels": $labels,
  "commonLabels": $labels,
  "commonAnnotations": {"summary": "$summary"},
  "externalURL": "http://alertmanager.local",
  "alerts": [
    {
      "status": "$status",
      "labels": $labels,
      "annotations": {"summary": "$summary"},
      "startsAt": "$starts",
      "endsAt": "$ends",
      "generatorURL": "http://prometheus.local/graph",
      "fingerprint": "$fingerprint"
    }
  ]
}
JSON
)
  curl -sf -X POST "$ALERTOPS_URL/api/v1/alertmanager/webhook" \
    -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' \
    -d "$body" > /dev/null
  echo "  sent $status ($fingerprint, startsAt=$starts)"
}

ZERO="0001-01-01T00:00:00Z"
cluster="${1:-}"
mode="${2:-}"
[[ -z "$cluster" || -z "$mode" ]] && { sed -n '2,16p' "$0"; exit 1; }
[[ "$cluster" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Invalid cluster name: $cluster" >&2; exit 1; }

TOKEN=$(token)
[[ -z "$TOKEN" ]] && { echo "Could not obtain a token from $TOKEN_URL" >&2; exit 1; }

case "$mode" in
  flap)
    count="${3:-5}"
    labels='{"alertname":"KubePodCrashLooping","cluster":"'"$cluster"'","namespace":"test-namespace","container":"api","pod":"api-7d9f8b6c5-x2x9k","severity":"warning"}'
    echo "Flapping KubePodCrashLooping in $cluster $count times"
    for ((i = count; i >= 1; i--)); do
      start=$(ts $((i * 1800)))
      end=$(ts $((i * 1800 - 300)))
      send firing   "crashloop-api-$cluster" "$start" "$ZERO" "$labels" "Pod test-namespace/api is crash looping."
      send resolved "crashloop-api-$cluster" "$start" "$end"  "$labels" "Pod test-namespace/api is crash looping."
    done
    ;;
  sticky)
    labels='{"alertname":"DiskFailure","cluster":"'"$cluster"'","instance":"node-1:9100","namespace":"ccg-eai","severity":"critical"}'
    start=$(ts 900)
    echo "DiskFailure in $cluster fires and resolves (stays open if a sticky rule matches)"
    send firing   "disk-node-1-$cluster" "$start" "$ZERO"   "$labels" "SMART reports failing disk on node-1."
    send resolved "disk-node-1-$cluster" "$start" "$(ts 60)" "$labels" "SMART reports failing disk on node-1."
    ;;
  sticky-label)
    labels='{"alertname":"ManualAlert","cluster":"'"$cluster"'","container":"cair-app-arb","namespace":"ccg-eai","severity":"critical","sticky":true}'
    start=$(ts 900)
    echo "ManualAlert in $cluster fires and resolves (stays open if a sticky rule matches)"
    send firing   "manual-alert-1-$cluster" "$start" "$ZERO"   "$labels" "Please re-import data xyz."
    send resolved "manual-alert-1-$cluster" "$start" "$(ts 60)" "$labels" "Please re-import data xyz."
    ;;
  firing)
    labels='{"alertname":"HighErrorRate","cluster":"'"$cluster"'","namespace":"checkout","container":"web","severity":"critical"}'
    send firing "errors-checkout-$cluster" "$(ts 120)" "$ZERO" "$labels" "5xx rate above 5% for 10 minutes."
    ;;
  *)
    echo "Unknown mode: $mode" >&2
    exit 1
    ;;
esac
