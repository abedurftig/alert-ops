#!/usr/bin/env bash
# Sends one Alertmanager webhook notification (firing or resolved) to alert-ops, using the
# current time.
#
# Usage: scripts/send.sh <firing|resolved> <kind> <cluster> <namespace>
#
#   firing      starts a new episode now (or repeats the open one, like Alertmanager does)
#   resolved    resolves the open episode now
#
#   kind        flapping  KubePodCrashLooping (container api), severity warning
#               sticky    DiskFailure (instance node-1:9100), sticky with the dev example rules
#               manual    ManualAlert (container cair-app-arb) with label sticky="true"
#               errors    HighErrorRate (container web), severity critical
#
# A firing and the resolved after it belong to the same episode (same fingerprint and
# startsAt). The open episode's startsAt is kept in $STATE_DIR, so
#   send.sh firing flapping k8s_prod ccg-eai; send.sh resolved flapping k8s_prod ccg-eai
# repeated twice gives two episodes a few seconds apart.
#
# Environment:
#   ALERTOPS_URL     (default http://localhost:8080)
#   TOKEN_URL        (default http://localhost:8180/realms/alert-ops/protocol/openid-connect/token)
#   CLIENT_ID        (default alertmanager)
#   CLIENT_SECRET    (default alertmanager-secret)
#   STATE_DIR        (default ${TMPDIR:-/tmp}/alert-ops-send)
set -euo pipefail

ALERTOPS_URL="${ALERTOPS_URL:-http://localhost:8080}"
TOKEN_URL="${TOKEN_URL:-http://localhost:8180/realms/alert-ops/protocol/openid-connect/token}"
CLIENT_ID="${CLIENT_ID:-alertmanager}"
CLIENT_SECRET="${CLIENT_SECRET:-alertmanager-secret}"
STATE_DIR="${STATE_DIR:-${TMPDIR:-/tmp}/alert-ops-send}"
ZERO="0001-01-01T00:00:00Z"

usage() {
  sed -n '2,25p' "$0" | sed 's/^# \{0,1\}//'
  exit 1
}

now() {
  date -u +%Y-%m-%dT%H:%M:%SZ
}

token() {
  curl -sf -X POST "$TOKEN_URL" \
    -d grant_type=client_credentials \
    --data-urlencode "client_id=$CLIENT_ID" \
    --data-urlencode "client_secret=$CLIENT_SECRET" |
    sed -E 's/.*"access_token":"([^"]+)".*/\1/'
}

status="${1:-}"
kind="${2:-}"
cluster="${3:-}"
namespace="${4:-}"
[[ -z "$status" || -z "$kind" || -z "$cluster" || -z "$namespace" ]] && usage
[[ "$status" == "firing" || "$status" == "resolved" ]] || { echo "First argument must be firing or resolved" >&2; exit 1; }
for value in "$cluster" "$namespace"; do
  [[ "$value" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Invalid cluster or namespace: $value" >&2; exit 1; }
done

case "$kind" in
  flapping | flaping)
    kind=flapping
    labels='"alertname":"KubePodCrashLooping","container":"api","pod":"api-7d9f8b6c5-x2x9k","severity":"warning"'
    summary="Pod $namespace/api is crash looping."
    ;;
  sticky)
    labels='"alertname":"DiskFailure","instance":"node-1:9100","severity":"critical"'
    summary="SMART reports failing disk on node-1."
    ;;
  manual)
    labels='"alertname":"ManualAlert","container":"cair-app-arb","severity":"critical","sticky":"true"'
    summary="Please re-import data xyz."
    ;;
  errors)
    labels='"alertname":"HighErrorRate","container":"web","severity":"critical"'
    summary="5xx rate above 5% for 10 minutes."
    ;;
  *)
    echo "Unknown kind: $kind (flapping, sticky, manual, errors)" >&2
    exit 1
    ;;
esac
labels="{$labels,\"cluster\":\"$cluster\",\"namespace\":\"$namespace\"}"
fingerprint="$kind-$cluster-$namespace"

# startsAt of the open episode: a repeated firing keeps it, resolved closes it.
mkdir -p "$STATE_DIR"
state_file="$STATE_DIR/$fingerprint"
if [[ "$status" == "firing" ]]; then
  if [[ -f "$state_file" ]]; then
    starts=$(cat "$state_file")
    note="repeat of the open episode"
  else
    starts=$(now)
    echo "$starts" > "$state_file"
    note="new episode"
  fi
  ends="$ZERO"
else
  if [[ -f "$state_file" ]]; then
    starts=$(cat "$state_file")
    note="resolves the open episode"
  else
    starts=$(now)
    note="no open episode known, resolving one that starts now"
  fi
  ends=$(now)
fi

TOKEN=$(token)
[[ -z "$TOKEN" ]] && { echo "Could not obtain a token from $TOKEN_URL" >&2; exit 1; }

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
[[ "$status" == "resolved" ]] && rm -f "$state_file"
echo "sent $status $kind ($fingerprint, startsAt=$starts, $note)"
