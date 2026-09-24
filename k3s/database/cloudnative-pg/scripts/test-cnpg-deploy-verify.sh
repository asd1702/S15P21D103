#!/usr/bin/env bash
# Offline behaviour tests for verify-cnpg-runtime.sh and the deploy-cnpg.sh
# converge/verify loop, using a fake kubectl. Never contacts a cluster.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../../.." && pwd)"
REAL_KUBECTL="$(command -v kubectl)" || { echo "kubectl (for kustomize) is required" >&2; exit 1; }
WORK="$(mktemp -d)"
trap 'rm -rf -- "${WORK}"' EXIT
CONTEXT="s15-fintech-finance-sub1/S15P21D103:runtime-dev"
failures=0

# Fixture JSON from the same builders the verdict unit tests use.
write_fixtures() {
  local dir="$1" live_profile="$2" after_profile="$3" pg_state="$4" pods_ready="$5"
  mkdir -p "${dir}"
  PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="${SCRIPT_DIR}" python3 - "${dir}" "${live_profile}" "${after_profile}" "${pg_state}" "${pods_ready}" <<'PY'
import json, sys
from pathlib import Path
from test_cnpg_runtime_verify import healthy, IncidentReproductionTest

out, live, after, pg_state, pods_ready = Path(sys.argv[1]), *sys.argv[2:]
before = healthy(live)
target = healthy(after)
if pg_state == "incident":
    target = IncidentReproductionTest().incident()
if pods_ready == "no":
    for pod in target["pods"]["items"]:
        pod["status"]["conditions"][0]["status"] = "False"
(out / "cluster-before.json").write_text(json.dumps(before["cluster"]))
(out / "cluster-after.json").write_text(json.dumps(target["cluster"]))
(out / "cluster.json").write_text(json.dumps(before["cluster"]))
(out / "pods.json").write_text(json.dumps(target["pods"]))
(out / "pvcs.json").write_text(json.dumps(target["pvcs"]))
nodes = target["nodes"]
for node in nodes["items"]:
    node["status"] = {"conditions": [{"type": "Ready", "status": "True"}]}
    node["spec"] = {}
    node["metadata"]["labels"]["kubernetes.io/hostname"] = node["metadata"]["name"]
(out / "nodes.json").write_text(json.dumps(nodes))
(out / "fq.json").write_text(json.dumps(target["failover_quorum"]) if target["failover_quorum"] else "")
(out / "pg.json").write_text(json.dumps(target["pg"]))
PY
}

make_fake_kubectl() {
  mkdir -p "${WORK}/bin"
  cat > "${WORK}/bin/kubectl" <<EOF
#!/usr/bin/env bash
REAL_KUBECTL="${REAL_KUBECTL}"
EOF
  cat >> "${WORK}/bin/kubectl" <<'EOF'
echo "kubectl $*" >> "${FAKE_DIR}/calls.log"
args=" $* "
if [[ "$1" == "kustomize" ]]; then exec "${REAL_KUBECTL}" "$@"; fi
if [[ "$1 $2" == "config current-context" ]]; then echo "${FAKE_CONTEXT}"; exit 0; fi
case "${args}" in
  *" auth can-i "*) echo yes ;;
  *" get secret saddallar-db-monitor -o name "*) echo secret/saddallar-db-monitor ;;
  *" apply --dry-run=server "*) echo "cluster.postgresql.cnpg.io/saddallar-db configured (server dry run)" ;;
  *" apply -k "*) cp "${FAKE_DIR}/cluster-after.json" "${FAKE_DIR}/cluster.json"; echo "cluster.postgresql.cnpg.io/saddallar-db configured" ;;
  *" get cluster saddallar-db -o json "*) cat "${FAKE_DIR}/cluster.json" ;;
  *" get pods "*"instanceRole=primary"*) cat "${FAKE_DIR}/pods.json" ;;
  *" get pods "*"-o jsonpath"*) echo "saddallar-db-1" ;;
  *" get pods "*) cat "${FAKE_DIR}/pods.json" ;;
  *" get pvc "*) cat "${FAKE_DIR}/pvcs.json" ;;
  *" get nodes "*) cat "${FAKE_DIR}/nodes.json" ;;
  *" get failoverquorums.postgresql.cnpg.io "*) cat "${FAKE_DIR}/fq.json" ;;
  *" create -f "*)
    manifest="${@: -1}"
    grep -q 'image: ghcr.io/cloudnative-pg/postgresql@sha256:' "${manifest}" || exit 1
    grep -o 'name: cnpg-verify-[a-z0-9-]*' "${manifest}" | head -n 1 | cut -d' ' -f2 > "${FAKE_DIR}/job-name"
    echo created ;;
  *" get job "*) echo "1 " ;;
  *" logs job/"*)
    echo CNPG_VERIFY_JSON_BEGIN; cat "${FAKE_DIR}/pg.json"; echo; echo CNPG_VERIFY_JSON_END ;;
  *" delete job "*) echo "deleted" ;;
  *" get events "*) echo "LAST SEEN TYPE REASON" ;;
  *" logs "*) echo '{"level":"error","msg":"SQLSTATE 42704"}' ;;
  *) echo "fake kubectl: unexpected call: $*" >&2; exit 97 ;;
esac
EOF
  chmod +x "${WORK}/bin/kubectl"
}

# A copy of the repository tree the scripts derive their paths from.
make_tree() {
  local tree="$1"
  mkdir -p "${tree}/k3s/database"
  cp -r "${REPO_ROOT}/k3s/database/cloudnative-pg" "${tree}/k3s/database/"
  find "${tree}" -name __pycache__ -prune -exec rm -rf {} +
}

expect() {
  local name="$1" condition="$2"
  if eval "${condition}"; then
    echo "PASS ${name}"
  else
    echo "FAIL ${name}: ${condition}" >&2
    failures=$((failures + 1))
  fi
}

run_verify() {
  local case_dir="$1"; shift
  PATH="${WORK}/bin:${PATH}" FAKE_DIR="${case_dir}" FAKE_CONTEXT="${CONTEXT}" \
    KUBE_CONTEXT="${CONTEXT}" CI_PROJECT_DIR="${case_dir}/tree" CI_JOB_ID=4242 \
    bash "${case_dir}/tree/k3s/database/cloudnative-pg/scripts/verify-cnpg-runtime.sh" "$@" \
    > "${case_dir}/out.log" 2>&1
}

make_fake_kubectl

# ---------------------------------------------------------------- verifier
case_dir="${WORK}/verify-healthy"; write_fixtures "${case_dir}" ha-sync ha-sync ok yes
cp "${case_dir}/cluster-after.json" "${case_dir}/cluster.json"; make_tree "${case_dir}/tree"
rc=0; run_verify "${case_dir}" --expect-from=git || rc=$?
expect "verify git ha-sync healthy exits 0" '[[ ${rc} -eq 0 ]]'
expect "verify prints PASS summary" 'grep -q "^SUMMARY: PASS" "${case_dir}/out.log"'
expect "verify deletes its collector Job" 'grep -q "delete job cnpg-verify-4242" "${case_dir}/calls.log"'
expect "verify writes JSON report" '[[ -s "${case_dir}/tree/cnpg-verify-report/verify-report.json" ]]'
expect "verify never mutates" '! grep -Eq " (apply|patch|exec|edit|annotate|label|scale|rollout) " "${case_dir}/calls.log"'

case_dir="${WORK}/verify-incident"; write_fixtures "${case_dir}" ha-sync ha-sync incident yes
cp "${case_dir}/cluster-after.json" "${case_dir}/cluster.json"; make_tree "${case_dir}/tree"
rc=0; run_verify "${case_dir}" --expect-from=git || rc=$?
expect "verify incident exits non-zero" '[[ ${rc} -ne 0 ]]'
expect "verify incident names the sync gates" 'grep -q "^SUMMARY: FAIL(.*pg.synchronous_standby_names_source" "${case_dir}/out.log"'
expect "verify incident writes diagnostics" '[[ -s "${case_dir}/tree/cnpg-verify-report/diagnostics/postgres-runtime.json" ]]'
expect "diagnostics carry pg_conf_load_time" 'grep -q conf_load_time "${case_dir}/tree/cnpg-verify-report/diagnostics/postgres-runtime.json"'

# Migrate preflight case: live is ha-async while Git already targets ha-sync.
case_dir="${WORK}/verify-live"; write_fixtures "${case_dir}" ha-async ha-async ok yes
make_tree "${case_dir}/tree"
expect "tree git target is ha-sync" 'grep -q "overlays/ha-sync" "${case_dir}/tree/k3s/database/cloudnative-pg/environments/dev/kustomization.yaml"'
rc=0; run_verify "${case_dir}" --expect-from=live || rc=$?
expect "verify live ha-async passes while Git is ha-sync" '[[ ${rc} -eq 0 ]] && grep -q "profile=ha-async" "${case_dir}/out.log"'
rc=0; run_verify "${case_dir}" --expect-from=git || rc=$?
expect "same live state fails against the Git target" '[[ ${rc} -ne 0 ]] && grep -q "cluster.spec_profile" "${case_dir}/out.log"'

rc=0; run_verify "${case_dir}" || rc=$?
expect "verify without --expect-from is refused" '[[ ${rc} -eq 2 ]]'
rc=0; PATH="${WORK}/bin:${PATH}" FAKE_DIR="${case_dir}" FAKE_CONTEXT="other" KUBE_CONTEXT="${CONTEXT}" \
  CI_PROJECT_DIR="${case_dir}/tree" bash "${case_dir}/tree/k3s/database/cloudnative-pg/scripts/verify-cnpg-runtime.sh" \
  --expect-from=live > /dev/null 2>&1 || rc=$?
expect "verify refuses a mismatched kubectl context" '[[ ${rc} -ne 0 ]]'

# ------------------------------------------------------------- deploy loop
# The deploy copy runs a scripted fake verifier that replays PASS/FAIL rounds.
run_deploy() {
  local case_dir="$1" sequence="$2"; shift 2
  printf '%s\n' ${sequence} > "${case_dir}/sequence"
  cat > "${case_dir}/tree/k3s/database/cloudnative-pg/scripts/verify-cnpg-runtime.sh" <<'EOF'
#!/usr/bin/env bash
echo "verifier $*" >> "${FAKE_DIR}/verifier.log"
[[ " $* " == *" --diagnostics-only "* ]] && { echo diagnostics; exit 0; }
[[ " $* " == *" --expect-from=git "* ]] || { echo "SUMMARY: FAIL(wrong expectation)"; exit 1; }
next="$(head -n 1 "${FAKE_DIR}/sequence")"; sed -i '1d' "${FAKE_DIR}/sequence"
case "${next}" in
  P) echo "SUMMARY: PASS"; exit 0 ;;
  E) echo "boom"; exit 1 ;;
  *) echo "SUMMARY: FAIL(pg.sync_state,failover_quorum.status)"; exit 1 ;;
esac
EOF
  env PATH="${WORK}/bin:${PATH}" FAKE_DIR="${case_dir}" FAKE_CONTEXT="${CONTEXT}" \
    KUBE_CONTEXT="${CONTEXT}" KUBE_NAMESPACE=saddallar CI_PROJECT_DIR="${case_dir}/tree" \
    CNPG_POLL_INTERVAL_SECONDS=1 CNPG_CONVERGE_CONFIG_SECONDS=3 CNPG_CONVERGE_TOPOLOGY_SECONDS=7 \
    CNPG_SEMANTIC_SECONDS="${SEMANTIC:-12}" "$@" \
    bash "${case_dir}/tree/k3s/database/cloudnative-pg/scripts/deploy-cnpg.sh" > "${case_dir}/out.log" 2>&1
}
rounds() { grep -c -- "--expect-from=git" "$1/verifier.log" || true; }
last_line() { tail -n 1 "$1/out.log"; }

new_deploy_case() {
  local name="$1" live="$2" after="$3" ready="$4"
  case_dir="${WORK}/deploy-${name}"
  write_fixtures "${case_dir}" "${live}" "${after}" ok "${ready}"
  make_tree "${case_dir}/tree"
  : > "${case_dir}/verifier.log"
}

new_deploy_case three-passes ha-async ha-sync yes
rc=0; run_deploy "${case_dir}" "P P P" || rc=$?
expect "deploy succeeds after 3 consecutive passes" '[[ ${rc} -eq 0 && $(rounds "${case_dir}") -eq 3 ]]'
expect "deploy RESULT line is last and all OK" '[[ "$(last_line "${case_dir}")" == "RESULT: preflight=OK, apply=OK, converge=OK, semantic=OK" ]]'
expect "deploy used the configuration deadline" 'grep -q "transition=configuration, converge deadline=3s" "${case_dir}/out.log"'
expect "deploy ran server dry-run before apply" '[[ $(grep -n "apply --dry-run=server" "${case_dir}/calls.log" | cut -d: -f1) -lt $(grep -n " apply -k " "${case_dir}/calls.log" | cut -d: -f1) ]]'
expect "deploy prints collapsible sections" 'grep -q "section_start:[0-9]*:cnpg_verify" "${case_dir}/out.log"'

new_deploy_case reset ha-async ha-sync yes
rc=0; run_deploy "${case_dir}" "P P F P P P" || rc=$?
expect "one failure resets the streak (6 rounds)" '[[ ${rc} -eq 0 && $(rounds "${case_dir}") -eq 6 ]]'
expect "reset is reported" 'grep -q "verify round 3: FAIL(pg.sync_state,failover_quorum.status) (streak reset)" "${case_dir}/out.log"'

new_deploy_case semantic-deadline ha-async ha-sync yes
rc=0; SEMANTIC=4 run_deploy "${case_dir}" "P P F F F F F F F F" || rc=$?
expect "semantic deadline exits non-zero" '[[ ${rc} -ne 0 ]]'
expect "semantic failure RESULT names the gates" '[[ "$(last_line "${case_dir}")" == "RESULT: preflight=OK, apply=OK, converge=OK, semantic=FAIL(pg.sync_state,failover_quorum.status)" ]]'
expect "semantic failure collects diagnostics" 'grep -q -- "--diagnostics-only" "${case_dir}/verifier.log"'

new_deploy_case two-then-deadline ha-async ha-sync yes
rc=0; SEMANTIC=3 run_deploy "${case_dir}" "P P F F F F" || rc=$?
expect "two passes are not enough" '[[ ${rc} -ne 0 ]]'

new_deploy_case verifier-error ha-async ha-sync yes
rc=0; SEMANTIC=3 run_deploy "${case_dir}" "E E E E E E" || rc=$?
expect "verifier error is a failure, not a warning" '[[ ${rc} -ne 0 ]] && last_line "${case_dir}" | grep -q "semantic=FAIL(verifier error: boom)"'

new_deploy_case converge-deadline ha-async ha-sync no
rc=0; run_deploy "${case_dir}" "P P P" || rc=$?
expect "converge deadline exits non-zero" '[[ ${rc} -ne 0 ]]'
expect "converge failure RESULT" '[[ "$(last_line "${case_dir}")" == "RESULT: preflight=OK, apply=OK, converge=FAIL, semantic=NOT_RUN" ]]'
expect "converge failure never runs semantic rounds" '[[ $(rounds "${case_dir}") -eq 0 ]] && grep -q -- "--diagnostics-only" "${case_dir}/verifier.log"'

new_deploy_case topology single ha-async yes
sed -i 's|overlays/ha-sync|overlays/ha-async|' "${case_dir}/tree/k3s/database/cloudnative-pg/environments/dev/kustomization.yaml"
rc=0; run_deploy "${case_dir}" "P P P" || rc=$?
expect "instance-count change uses the topology deadline" '[[ ${rc} -eq 0 ]] && grep -q "transition=topology, converge deadline=7s" "${case_dir}/out.log"'

new_deploy_case forbidden single ha-sync yes
rc=0; run_deploy "${case_dir}" "P P P" || rc=$?
expect "forbidden transition fails before apply" '[[ ${rc} -ne 0 ]] && ! grep -q " apply " "${case_dir}/calls.log"'
expect "preflight failure RESULT" '[[ "$(last_line "${case_dir}")" == "RESULT: preflight=FAIL, apply=NOT_RUN, converge=NOT_RUN, semantic=NOT_RUN" ]]'

new_deploy_case budget ha-async ha-sync yes
rc=0; run_deploy "${case_dir}" "P P P" CNPG_CONVERGE_TOPOLOGY_SECONDS=2400 || rc=$?
expect "deadlines beyond the job budget are refused" '[[ ${rc} -ne 0 ]] && grep -q "exceed the 2400s budget" "${case_dir}/out.log"'

if [[ "${failures}" -ne 0 ]]; then
  echo "${failures} CNPG deploy/verify behaviour test(s) failed." >&2
  exit 1
fi
echo "CNPG deploy/verify behaviour tests passed."
