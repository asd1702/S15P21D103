#!/usr/bin/env bash
# Crash the CNPG primary under continuous writes and record the failover timeline.
# Run on a host whose kube context is the app cluster (CP), from the repo root.
#
#   CONFIRM=yes bash tests/sre/scripts/kill-db-primary.sh > dbfail-timeline.json
#
# Unlike the planned switchover (OPS_TASK=cnpg-switchover), this force-deletes the
# primary Pod with no grace period, so PostgreSQL gets no clean shutdown and CNPG
# must detect the loss and promote a synchronous replica on its own.
#
# Every POLL_SECONDS it records changes of (a) the Cluster status (currentPrimary,
# targetPrimary, readyInstances, phase), (b) the Pod ready behind the read-write
# Service, i.e. where the application's writes go, and (c) the instance Pods.
# It stops once a different Pod is primary, the read-write Service points at it,
# all instances are ready, and SETTLE_SECONDS have passed. JSON goes to stdout.
set -euo pipefail

NS="${NS:-saddallar}"
CLUSTER="${CLUSTER:-saddallar-db}"
POLL_SECONDS="${POLL_SECONDS:-0.5}"
TIMEOUT="${TIMEOUT:-600}"
SETTLE_SECONDS="${SETTLE_SECONDS:-20}"
CR="clusters.postgresql.cnpg.io"

utc() { date -u +%Y-%m-%dT%H:%M:%S.%3NZ; }
log() { echo "[kill-db-primary] $*" >&2; }

cluster_state() {
  # currentPrimary|targetPrimary|readyInstances/instances|phase
  kubectl -n "$NS" get "$CR" "$CLUSTER" \
    -o jsonpath='{.status.currentPrimary}|{.status.targetPrimary}|{.status.readyInstances}/{.status.instances}|{.status.phase}' 2>/dev/null
}

rw_endpoint() {
  kubectl -n "$NS" get endpointslices -l "kubernetes.io/service-name=${CLUSTER}-rw" \
    -o jsonpath='{range .items[*].endpoints[?(@.conditions.ready==true)]}{.targetRef.name}{"\n"}{end}' \
    2>/dev/null | sort -u | paste -sd, -
}

pod_states() {
  # name:role:ready[:terminating], e.g. saddallar-db-3:primary:true
  kubectl -n "$NS" get pods -l "cnpg.io/cluster=${CLUSTER}" \
    -o jsonpath='{range .items[*]}{.metadata.name}{":"}{.metadata.labels.cnpg\.io/instanceRole}{":"}{.status.conditions[?(@.type=="Ready")].status}{":"}{.metadata.deletionTimestamp}{"\n"}{end}' \
    2>/dev/null | awk -F: '{r=tolower($3); if (r=="") r="false"; s=$1":"$2":"r; if ($4!="") s=s":terminating"; print s}' | sort | paste -sd, -
}

initial_cluster="$(cluster_state || true)"
IFS='|' read -r old_primary old_target old_ready old_phase <<<"$initial_cluster"
initial_rw="$(rw_endpoint || true)"
initial_pods="$(pod_states || true)"
old_node="$(kubectl -n "$NS" get pod "$old_primary" -o jsonpath='{.spec.nodeName}' 2>/dev/null || true)"
log "cluster=${CLUSTER} primary=${old_primary} node=${old_node} ready=${old_ready} phase=${old_phase} rw=${initial_rw}"

# Preflight: only crash a healthy cluster, so the result measures failover itself.
ready_now="${old_ready%/*}"; total="${old_ready#*/}"
if [[ -z "$old_primary" || "$old_primary" != "$old_target" || "$ready_now" != "$total" || "$initial_rw" != "$old_primary" ]]; then
  log "preflight failed: cluster is not steady (primary/target/ready/rw); nothing was killed"
  exit 3
fi
if [[ "${CONFIRM:-}" != "yes" ]]; then
  log "dry run: set CONFIRM=yes to force-delete ${old_primary}"
  exit 4
fi

action_utc="$(utc)"
kubectl -n "$NS" delete pod "$old_primary" --grace-period=0 --force --wait=false >/dev/null 2>&1 || true
log "${action_utc} force-deleted ${old_primary}"

events=()
last_cluster="$initial_cluster"
last_rw="$initial_rw"
last_pods="$initial_pods"
done_since=""
deadline=$((SECONDS + TIMEOUT))
while (( SECONDS < deadline )); do
  now="$(utc)"
  # A failed kubectl read during the failover must not end the timeline (set -e).
  cl="$(cluster_state || true)"
  rw="$(rw_endpoint || true)"
  pods="$(pod_states || true)"
  if [[ "$cl" != "$last_cluster" ]]; then
    events+=("{\"utc\":\"$now\",\"type\":\"cluster\",\"state\":\"$cl\"}")
    log "$now cluster: $cl"
    last_cluster="$cl"
  fi
  if [[ "$rw" != "$last_rw" ]]; then
    events+=("{\"utc\":\"$now\",\"type\":\"rw\",\"ready\":\"$rw\"}")
    log "$now rw: ${rw:-<none>}"
    last_rw="$rw"
  fi
  if [[ "$pods" != "$last_pods" ]]; then
    events+=("{\"utc\":\"$now\",\"type\":\"pods\",\"state\":\"$pods\"}")
    log "$now pods: $pods"
    last_pods="$pods"
  fi
  IFS='|' read -r primary target ready _phase <<<"$cl"
  if [[ -n "$primary" && "$primary" != "$old_primary" && "$primary" == "$target" \
        && "$rw" == "$primary" && "${ready%/*}" == "${ready#*/}" && "$pods" != *terminating* ]]; then
    [[ -z "$done_since" ]] && done_since="$SECONDS"
    (( SECONDS - done_since >= SETTLE_SECONDS )) && break
  else
    done_since=""
  fi
  sleep "$POLL_SECONDS"
done
(( SECONDS < deadline )) || log "timeout after ${TIMEOUT}s; timeline may be incomplete"

joined=""
if (( ${#events[@]} )); then joined="$(IFS=,; echo "${events[*]}")"; fi
cat <<JSON
{"mode":"force-delete-primary","action_utc":"$action_utc","old_primary":"$old_primary","old_node":"$old_node","initial_cluster":"$initial_cluster","initial_rw":"$initial_rw","initial_pods":"$initial_pods","events":[$joined],"end_utc":"$(utc)"}
JSON
