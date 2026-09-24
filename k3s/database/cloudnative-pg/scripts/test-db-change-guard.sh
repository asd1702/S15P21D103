#!/usr/bin/env bash
set -euo pipefail

GUARD="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/db-change-guard.sh"
WORK="$(mktemp -d)"
trap 'rm -rf -- "${WORK}"' EXIT
failures=0

git -C "${WORK}" init -q
git -C "${WORK}" config user.email test@example.invalid
git -C "${WORK}" config user.name test
commit() {
  local file
  for file in "$@"; do
    mkdir -p "${WORK}/$(dirname "${file}")"
    date +%s%N >> "${WORK}/${file}"
  done
  git -C "${WORK}" add -A
  git -C "${WORK}" commit -q -m change
  git -C "${WORK}" rev-parse HEAD
}

expect_rc() {
  local name="$1" expected="$2" before="$3" after="$4" rc=0
  (cd "${WORK}" && CI_COMMIT_BEFORE_SHA="${before}" CI_COMMIT_SHA="${after}" bash "${GUARD}") >/dev/null 2>&1 || rc=$?
  if [[ "${rc}" -eq "${expected}" ]]; then
    echo "PASS ${name}"
  else
    echo "FAIL ${name}: rc=${rc}, expected ${expected}" >&2
    failures=$((failures + 1))
  fi
}

base="$(commit README.md)"
cnpg="$(commit k3s/database/cloudnative-pg/environments/dev/kustomization.yaml)"
expect_rc "CNPG only passes" 0 "${base}" "${cnpg}"
flyway="$(commit database/migrations/V99__x.sql)"
expect_rc "Flyway only passes" 0 "${cnpg}" "${flyway}"
expect_rc "CNPG + Flyway in one push fails" 1 "${base}" "${flyway}"
both="$(commit k3s/database/cloudnative-pg/overlays/ha-sync/patch-cluster.yaml k3s/database/flyway/flyway-job.yaml)"
expect_rc "one commit touching both fails" 1 "${flyway}" "${both}"
other="$(commit BE/src/Main.java database/scripts/run-k8s-migration.sh)"
expect_rc "migration runner alone passes" 0 "${both}" "${other}"
expect_rc "zero before SHA fails closed" 1 "0000000000000000000000000000000000000000" "${other}"
expect_rc "empty before SHA fails closed" 1 "" "${other}"
expect_rc "unknown before SHA fails closed" 1 "1111111111111111111111111111111111111111" "${other}"

if [[ "${failures}" -ne 0 ]]; then
  echo "${failures} DB change guard test(s) failed." >&2
  exit 1
fi
echo "DB change guard tests passed."
