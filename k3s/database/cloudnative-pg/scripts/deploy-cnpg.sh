#!/usr/bin/env bash
set -euo pipefail
umask 077

ROOT_DIR="${CI_PROJECT_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)}"
CNPG_DIR="${ROOT_DIR}/k3s/database/cloudnative-pg"
ENV_DIR="${CNPG_DIR}/environments/dev"
EXPECTED_CONTEXT="s15-fintech-finance-sub1/S15P21D103:runtime-dev"
KUBE_CONTEXT="${KUBE_CONTEXT:-}"
KUBE_NAMESPACE="${KUBE_NAMESPACE:-saddallar}"
TIMEOUT_SECONDS="${CNPG_DEPLOY_TIMEOUT_SECONDS:-900}"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf -- "${TMP_DIR}"' EXIT INT TERM

fail() {
  echo "$1" >&2
  exit 1
}

for command_name in kubectl python3; do
  command -v "${command_name}" >/dev/null || fail "${command_name} is required."
done
[[ "${KUBE_CONTEXT}" == "${EXPECTED_CONTEXT}" ]] || fail "Refusing deployment outside runtime-dev Agent context."
[[ "${KUBE_NAMESPACE}" == "saddallar" ]] || fail "Refusing deployment outside namespace saddallar."
[[ "${TIMEOUT_SECONDS}" =~ ^[1-9][0-9]*$ ]] || fail "CNPG_DEPLOY_TIMEOUT_SECONDS must be positive."
[[ "$(kubectl config current-context)" == "${KUBE_CONTEXT}" ]] || fail "kubectl current context does not match runtime-dev."

can_i() {
  local verb="$1" resource="$2" namespace="${3-${KUBE_NAMESPACE}}" result
  if [[ -n "${namespace}" ]]; then
    result="$(kubectl --context "${KUBE_CONTEXT}" auth can-i "${verb}" "${resource}" -n "${namespace}")"
  else
    result="$(kubectl --context "${KUBE_CONTEXT}" auth can-i "${verb}" "${resource}")"
  fi
  [[ "${result}" == "yes" ]] || fail "Agent RBAC lacks ${verb} permission for ${resource}."
}

can_i get clusters.postgresql.cnpg.io
can_i patch clusters.postgresql.cnpg.io
can_i get pods
can_i list pods
can_i get persistentvolumeclaims
can_i list persistentvolumeclaims
can_i get nodes ""
can_i list nodes ""

kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" \
  get cluster saddallar-db -o json > "${TMP_DIR}/current.json" || \
  fail "Existing Cluster saddallar-db was not found; this deploy path only updates it."
kubectl kustomize "${ENV_DIR}" > "${TMP_DIR}/desired.yaml"

DESIRED_DATA="$(python3 - "${TMP_DIR}/desired.yaml" <<'PY'
import sys
import yaml

with open(sys.argv[1]) as stream:
    docs = [doc for doc in yaml.safe_load_all(stream) if doc]
if len(docs) != 1 or docs[0].get("kind") != "Cluster":
    raise SystemExit("Expected exactly one rendered CNPG Cluster")
spec = docs[0].get("spec", {})
instances = spec.get("instances")
sync = spec.get("postgresql", {}).get("synchronous")
affinity = spec.get("affinity", {})
selector = affinity.get("nodeSelector", {})
if selector.get("database") != "postgres":
    raise SystemExit("Every profile must retain database=postgres node selection")
anti_affinity = (
    affinity.get("enablePodAntiAffinity") is True
    and affinity.get("topologyKey") == "kubernetes.io/hostname"
    and affinity.get("podAntiAffinityType") == "required"
)
expected_sync = {"method": "any", "number": 1, "dataDurability": "required", "failoverQuorum": True}
if instances == 1 and not sync:
    if selector.get("database-single") != "primary":
        raise SystemExit("single profile must select database-single=primary")
    profile = "single"
elif instances == 3 and not sync:
    if not anti_affinity:
        raise SystemExit("HA profiles require hostname pod anti-affinity")
    profile = "ha-async"
elif instances == 3 and sync == expected_sync:
    if not anti_affinity:
        raise SystemExit("HA profiles require hostname pod anti-affinity")
    profile = "ha-sync"
else:
    raise SystemExit("Unsupported Dev CNPG profile")
print(profile)
print(instances)
print("true" if sync else "false")
PY
)" || fail "Could not inspect rendered Dev profile."
mapfile -t DESIRED <<< "${DESIRED_DATA}"
[[ "${#DESIRED[@]}" -eq 3 ]] || fail "Could not determine active Dev profile."
DESIRED_PROFILE="${DESIRED[0]}" DESIRED_INSTANCES="${DESIRED[1]}" DESIRED_SYNC="${DESIRED[2]}"

if [[ "${DESIRED_INSTANCES}" == "3" ]]; then
  DB_NODES="$(kubectl --context "${KUBE_CONTEXT}" get nodes -l database=postgres -o json)" || \
    fail "Could not inspect database=postgres nodes before HA deployment."
  printf '%s\n' "${DB_NODES}" > "${TMP_DIR}/db-nodes.json"
  python3 "${CNPG_DIR}/scripts/cnpg_preflight.py" ha-nodes "${TMP_DIR}/db-nodes.json" || \
    fail "HA node readiness/schedulability preflight failed."
fi

CURRENT_DATA="$(python3 - "${TMP_DIR}/current.json" <<'PY'
import json
import sys

with open(sys.argv[1]) as stream:
    spec = json.load(stream).get("spec", {})
instances = spec.get("instances")
if not isinstance(instances, int):
    raise SystemExit("Live Cluster has invalid spec.instances")
print(instances)
print("true" if spec.get("postgresql", {}).get("synchronous") else "false")
PY
)" || fail "Could not inspect live Cluster profile."
mapfile -t CURRENT <<< "${CURRENT_DATA}"
[[ "${#CURRENT[@]}" -eq 2 ]] || fail "Could not determine live Cluster state."

if [[ "${CURRENT[0]}" == "1" && "${DESIRED_SYNC}" == "true" ]]; then
  fail "Unsafe direct transition single -> ha-sync. Apply ha-async and verify catch-up first."
fi
if [[ "${CURRENT[1]}" == "true" && "${DESIRED_INSTANCES}" == "1" ]]; then
  fail "Unsafe direct transition ha-sync -> single. Apply ha-async and verify sync removal first."
fi

if [[ "${DESIRED_PROFILE}" == "single" ]]; then
  SINGLE_NODES="$(kubectl --context "${KUBE_CONTEXT}" get nodes -l database-single=primary -o json)" || \
    fail "Could not inspect the designated single DB node."
  printf '%s\n' "${SINGLE_NODES}" > "${TMP_DIR}/single-nodes.json"
  SINGLE_NODE="$(python3 "${CNPG_DIR}/scripts/cnpg_preflight.py" single-node "${TMP_DIR}/single-nodes.json")" || \
    fail "Designated single-node preflight failed."

  PRIMARY_JSON="$(kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" \
    get pods -l 'cnpg.io/cluster=saddallar-db,cnpg.io/podRole=instance,cnpg.io/instanceRole=primary' -o json)" || \
    fail "Could not inspect current primary before single-node placement."
  printf '%s\n' "${PRIMARY_JSON}" > "${TMP_DIR}/primary-pods.json"
  PRIMARY_DATA="$(python3 "${CNPG_DIR}/scripts/cnpg_preflight.py" single-primary \
    "${TMP_DIR}/primary-pods.json" "${SINGLE_NODE}")" || \
    fail "Primary placement preflight failed; controlled switchover may be required."
  mapfile -t PRIMARY <<< "${PRIMARY_DATA}"
  [[ "${#PRIMARY[@]}" -eq 2 ]] || fail "Could not determine current primary placement."
  echo "Verified single placement: designated node=${SINGLE_NODE}, current primary pod=${PRIMARY[0]}, node=${PRIMARY[1]}"
fi

echo "CNPG preflight passed: profile=${DESIRED_PROFILE}, instances=${DESIRED_INSTANCES}"
kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" apply --dry-run=server -k "${ENV_DIR}"
kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" apply -k "${ENV_DIR}"

POD_REPORT="${TMP_DIR}/pods.tsv"
DEADLINE=$((SECONDS + TIMEOUT_SECONDS))
while (( SECONDS < DEADLINE )); do
  ACTUAL_CLUSTER="$(kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" get cluster saddallar-db -o json 2>/dev/null || true)"
  if [[ -n "${ACTUAL_CLUSTER}" ]] && python3 -c '
import json, sys
spec = json.load(sys.stdin).get("spec", {})
expected_instances, expected_sync, expected_profile = int(sys.argv[1]), sys.argv[2] == "true", sys.argv[3]
sync = spec.get("postgresql", {}).get("synchronous")
if spec.get("instances") != expected_instances:
    raise SystemExit(1)
if expected_sync:
    if sync != {"method": "any", "number": 1, "dataDurability": "required", "failoverQuorum": True}:
        raise SystemExit(1)
elif sync:
    raise SystemExit(1)
affinity = spec.get("affinity", {})
selector = affinity.get("nodeSelector", {})
if selector.get("database") != "postgres":
    raise SystemExit(1)
if expected_profile == "single" and selector.get("database-single") != "primary":
    raise SystemExit(1)
if expected_instances == 3 and (affinity.get("enablePodAntiAffinity") is not True or affinity.get("topologyKey") != "kubernetes.io/hostname" or affinity.get("podAntiAffinityType") != "required"):
    raise SystemExit(1)
' "${DESIRED_INSTANCES}" "${DESIRED_SYNC}" "${DESIRED_PROFILE}" <<< "${ACTUAL_CLUSTER}" \
    && kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" \
      get pods -l 'cnpg.io/cluster=saddallar-db,cnpg.io/podRole=instance' -o json \
      | python3 -c '
import json, sys
expected = int(sys.argv[1])
items = json.load(sys.stdin).get("items", [])
pods = [p for p in items if p.get("metadata", {}).get("labels", {}).get("cnpg.io/podRole") == "instance"]
if len(pods) != expected:
    raise SystemExit(1)
rows, nodes, roles = [], set(), []
for pod in pods:
    metadata, status = pod.get("metadata", {}), pod.get("status", {})
    ready = any(c.get("type") == "Ready" and c.get("status") == "True" for c in status.get("conditions", []))
    node = pod.get("spec", {}).get("nodeName")
    role = metadata.get("labels", {}).get("cnpg.io/instanceRole", "")
    claims = [v.get("persistentVolumeClaim", {}).get("claimName") for v in pod.get("spec", {}).get("volumes", []) if v.get("persistentVolumeClaim", {}).get("claimName")]
    if status.get("phase") != "Running" or not ready or not node or not claims:
        raise SystemExit(1)
    rows.append("\t".join((metadata.get("name", ""), node, role, ",".join(claims))))
    nodes.add(node)
    roles.append(role)
if expected == 3 and (len(nodes) != 3 or roles.count("primary") != 1 or roles.count("replica") != 2):
    raise SystemExit(1)
if expected == 1 and roles.count("primary") != 1:
    raise SystemExit(1)
print("\n".join(rows))
' "${DESIRED_INSTANCES}" > "${POD_REPORT}"; then
    break
  fi
  sleep 5
done

[[ -s "${POD_REPORT}" ]] || {
  kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" get cluster saddallar-db -o wide || true
  kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" get pods -l 'cnpg.io/cluster=saddallar-db' -o wide || true
  fail "CNPG did not converge to ${DESIRED_PROFILE} within ${TIMEOUT_SECONDS}s."
}

while IFS=$'\t' read -r pod_name node_name role pvc_names; do
  [[ -n "${pod_name}" ]] || continue
  IFS=',' read -r -a claims <<< "${pvc_names}"
  for claim in "${claims[@]}"; do
    [[ -n "${claim}" ]] || continue
    pvc_phase="$(kubectl --context "${KUBE_CONTEXT}" -n "${KUBE_NAMESPACE}" get pvc "${claim}" -o jsonpath='{.status.phase}')"
    [[ "${pvc_phase}" == "Bound" ]] || fail "Active instance PVC ${claim} is not Bound."
  done
  DB_LABEL="$(kubectl --context "${KUBE_CONTEXT}" get node "${node_name}" -o jsonpath='{.metadata.labels.database}')"
  [[ "${DB_LABEL}" == "postgres" ]] || fail "Instance node ${node_name} lacks database=postgres."
  if [[ "${DESIRED_PROFILE}" == "single" ]]; then
    SINGLE_LABEL="$(kubectl --context "${KUBE_CONTEXT}" get node "${node_name}" -o jsonpath='{.metadata.labels.database-single}')"
    [[ "${SINGLE_LABEL}" == "primary" ]] || fail "Single instance is not on the designated always-on DB node."
  fi
  echo "Verified instance=${pod_name} role=${role} node=${node_name} active PVCs Bound"
done < "${POD_REPORT}"

echo "CNPG post-deploy verification passed: profile=${DESIRED_PROFILE}, instances=${DESIRED_INSTANCES}"
