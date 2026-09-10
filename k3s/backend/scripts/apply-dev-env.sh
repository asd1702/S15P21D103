#!/usr/bin/env bash

# Disable inherited tracing before handling runtime configuration.
set +xv
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
CONFIG_FILE="${BACKEND_DIR}/env/dev.config.env"
SECRET_FILE="${BACKEND_DIR}/env/dev.secret.env"
NAMESPACE="${KUBE_NAMESPACE:-saddallar}"

fail() {
  echo "$1" >&2
  exit 1
}

for file_path in "${CONFIG_FILE}" "${SECRET_FILE}"; do
  if [[ ! -f "${file_path}" ]]; then
    fail "Missing k3s/backend/env/$(basename "${file_path}"). Copy its .example file first and fill required values."
  fi
done

[[ -n "${KUBE_CONTEXT:-}" ]] || fail "KUBE_CONTEXT must explicitly name the intended development cluster context."
command -v python3 >/dev/null 2>&1 || fail "python3 is required for env validation."
command -v kubectl >/dev/null 2>&1 || fail "kubectl is required."

# Validate both files before making any Kubernetes change. Never source env files.
python3 "${SCRIPT_DIR}/validate_env.py" "${CONFIG_FILE}" "${SECRET_FILE}"

kube=(kubectl --context "${KUBE_CONTEXT}" --namespace "${NAMESPACE}")
"${kube[@]}" config get-contexts "${KUBE_CONTEXT}" -o name | \
  grep -Fxq -- "${KUBE_CONTEXT}" || fail "KUBE_CONTEXT was not found in kubeconfig."

# Suppress kubectl diagnostics here: failed apply may echo resource data.
# With pipefail, either generation or apply failure stops the script.
if ! "${kube[@]}" create configmap saddallar-backend-config \
  --from-env-file="${CONFIG_FILE}" --dry-run=client -o yaml 2>/dev/null | \
  "${kube[@]}" apply -f - >/dev/null 2>&1; then
  fail "ConfigMap update failed. Check context, namespace, connectivity and RBAC without dumping resource values."
fi
echo "Backend ConfigMap updated: saddallar-backend-config"

if ! "${kube[@]}" create secret generic saddallar-backend-secret \
  --from-env-file="${SECRET_FILE}" --dry-run=client -o yaml 2>/dev/null | \
  "${kube[@]}" apply -f - >/dev/null 2>&1; then
  fail "Secret update failed; ConfigMap was already updated. Correct the cause and rerun before replacing Pods."
fi
echo "Backend Secret updated: saddallar-backend-secret"
echo "Existing Pods keep their old environment. Deploy a new image or perform an operator-approved Backend rollout."
