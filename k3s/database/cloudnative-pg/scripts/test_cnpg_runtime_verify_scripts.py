#!/usr/bin/env python3
"""Static contract for the read-only verifier and its use in deploy-cnpg.sh."""

import re
import unittest
from pathlib import Path

import yaml

SCRIPT_DIR = Path(__file__).resolve().parent
VERIFY = (SCRIPT_DIR / "verify-cnpg-runtime.sh").read_text(encoding="utf-8")
DEPLOY = (SCRIPT_DIR / "deploy-cnpg.sh").read_text(encoding="utf-8")
JOB = yaml.safe_load((SCRIPT_DIR / "runtime-collector-job.yaml").read_text(encoding="utf-8"))

ALLOWED_KUBE_VERBS = {"auth", "get", "logs", "create", "delete"}
FORBIDDEN_KUBECTL_VERBS = {
    "apply", "patch", "edit", "exec", "annotate", "label", "scale", "rollout", "replace",
    "cordon", "uncordon", "drain", "taint", "set", "cp", "port-forward", "attach", "run", "debug",
}
FORBIDDEN_SQL = re.compile(
    r"(?i)\b(pg_reload_conf|pg_promote|pg_cancel_backend|pg_terminate_backend|pg_logical_emit_message|"
    r"alter|set|insert|update|delete|create|drop|grant|revoke|truncate|copy|call|do)\b"
)
FORBIDDEN_CORRECTIVE = re.compile(r"(?i)pg_reload_conf|pg_promote|ALTER SYSTEM|kubectl[^\n]*\bexec\b|\bpromote\b")


def code_lines(text):
    for line in text.splitlines():
        stripped = line.strip()
        if stripped and not stripped.startswith("#"):
            yield stripped


def kube_verbs(text):
    verbs = []
    for line in code_lines(text):
        for match in re.finditer(r'(?:^|[\s(|$])kube\s+(.*)', line):
            args = match.group(1).split()
            while args and args[0] in ("-n",):
                args = args[2:]
            if args:
                verbs.append((args[0], line))
    return verbs


class VerifierAllowlistTest(unittest.TestCase):
    def test_every_kube_call_uses_an_allowed_verb(self):
        verbs = kube_verbs(VERIFY)
        self.assertTrue(verbs)
        for verb, line in verbs:
            self.assertIn(verb, ALLOWED_KUBE_VERBS, line)
            if verb == "create":
                self.assertIn('create -f "${TMP_DIR}/collector-job.yaml"', line)
            if verb == "delete":
                self.assertRegex(line, r'delete job "\$\{JOB_NAME\}"')

    def test_direct_kubectl_is_limited_to_context_kustomize_and_the_wrapper(self):
        for line in code_lines(VERIFY):
            # kubectl in command position (line start, $(, pipe, &&, ;, if/!).
            for match in re.finditer(r"(?:^|\$\(|\|\s*|&&\s*|;\s*|\bif\s+|!\s+)kubectl\s+(\S+)", line):
                self.assertIn(match.group(1), {'--context', 'config', 'kustomize'}, line)
            self.assertNotRegex(line, r"\bkubectl\s+--context\s+\S+\s+(?!\"\$@\")", line)

    def test_no_mutating_or_corrective_operations(self):
        for line in code_lines(VERIFY):
            for verb in FORBIDDEN_KUBECTL_VERBS:
                self.assertNotRegex(line, rf"\bkube(ctl)?\b[^|;]*\s{re.escape(verb)}\s", line)
            self.assertNotRegex(line, FORBIDDEN_CORRECTIVE, line)
        for line in code_lines(DEPLOY):
            self.assertNotRegex(line, FORBIDDEN_CORRECTIVE, line)


class CollectorJobTest(unittest.TestCase):
    def container(self):
        return JOB["spec"]["template"]["spec"]["containers"][0]

    def test_collector_sql_is_a_single_select(self):
        sql = next(e["value"] for e in self.container()["env"] if e["name"] == "COLLECT_SQL")
        self.assertTrue(sql.lstrip().upper().startswith("SELECT JSON_BUILD_OBJECT("))
        self.assertNotIn(";", sql)
        self.assertIsNone(FORBIDDEN_SQL.search(sql.replace("current_setting", "")), sql)
        self.assertIn("current_setting('cnpg.synchronous_standby_names_metadata', true)", sql)
        self.assertIn("pg_is_in_recovery()", sql)
        self.assertIn("inet_server_addr()", sql)
        self.assertIn("FROM pg_stat_replication", sql)
        self.assertNotIn("pg_file_settings", sql)

    def test_job_is_pinned_bounded_and_uses_only_the_monitor_secret(self):
        spec, pod = JOB["spec"], JOB["spec"]["template"]["spec"]
        self.assertRegex(self.container()["image"], r"^ghcr\.io/cloudnative-pg/postgresql@sha256:[0-9a-f]{64}$")
        self.assertEqual(0, spec["backoffLimit"])
        self.assertGreater(spec["ttlSecondsAfterFinished"], 0)
        self.assertGreater(spec["activeDeadlineSeconds"], 0)
        self.assertIs(False, pod["automountServiceAccountToken"])
        self.assertIs(True, pod["securityContext"]["runAsNonRoot"])
        secret_refs = {
            (e["valueFrom"]["secretKeyRef"]["name"], e["valueFrom"]["secretKeyRef"]["key"])
            for e in self.container()["env"] if "valueFrom" in e
        }
        self.assertEqual({("saddallar-db-monitor", "username"), ("saddallar-db-monitor", "password")}, secret_refs)
        self.assertEqual("require", next(e["value"] for e in self.container()["env"] if e["name"] == "PGSSLMODE"))


class DeployUsesVerifierTest(unittest.TestCase):
    def test_deploy_polls_git_expectation_and_requires_three_passes(self):
        self.assertIn('VERIFY_SCRIPT="${CNPG_DIR}/scripts/verify-cnpg-runtime.sh"', DEPLOY)
        self.assertIn("--expect-from=git --no-diagnostics", DEPLOY)
        self.assertNotIn("--expect-from=live", DEPLOY)
        self.assertIn("REQUIRED_CONSECUTIVE_PASSES=3\n", DEPLOY)
        self.assertIn("streak=0", DEPLOY)
        # The verifier path is not overridable from the environment.
        self.assertNotRegex(DEPLOY, r"VERIFY_SCRIPT=\"\$\{[A-Z_]+:-")

    def test_deploy_keeps_existing_safety_checks(self):
        for fragment in (
            'fail "Refusing deployment outside runtime-dev Agent context."',
            'kubectl config current-context)" == "${KUBE_CONTEXT}"',
            "apply --dry-run=server -k",
            "Unsafe direct transition single -> ha-sync",
            "Unsafe direct transition ha-sync -> single",
            "cnpg_preflight.py\" ha-nodes",
            "cnpg_preflight.py\" single-primary",
            "can_i patch clusters.postgresql.cnpg.io",
        ):
            self.assertIn(fragment, DEPLOY)
        self.assertLess(DEPLOY.index("apply --dry-run=server -k"), DEPLOY.index('apply -k "${ENV_DIR}"\nRESULT_APPLY="OK"'))

    def test_job_timeout_budget_is_checked_before_any_mutation(self):
        self.assertNotIn("MAX_WAIT_BUDGET", DEPLOY)
        budget = DEPLOY.index('fail_budget "Job timeout budget too small')
        self.assertLess(budget, DEPLOY.index("apply --dry-run=server -k"))
        self.assertIn('RESULT_PREFLIGHT="FAIL(job-timeout-budget)"', DEPLOY)
        self.assertIn('[[ "${CI_JOB_TIMEOUT:-}" =~ ^[1-9][0-9]*$ ]]', DEPLOY)
        self.assertIn('"${CI_JOB_STARTED_AT:-}"', DEPLOY)
        self.assertIn("must not be set in CI", DEPLOY)

        def constant(text, name):
            return int(re.search(rf"^{name}=(\d+)$", text, re.M).group(1))

        # One verify round may start just before the semantic deadline and run
        # for the full collector timeout; the budget must cover it.
        self.assertGreaterEqual(
            constant(DEPLOY, "ROUND_OVERRUN_SECONDS"), constant(VERIFY, "COLLECTOR_TIMEOUT_SECONDS") + 30
        )

    def test_sync_demotion_exemption_is_shared_and_preflight_only(self):
        self.assertIn('cnpg_profiles.py" demotion', DEPLOY)
        self.assertIn('cnpg_preflight.py" primary-ready', DEPLOY)
        self.assertIn('cnpg_preflight.py" ha-nodes', DEPLOY)
        # The rule itself is not re-implemented in the shell script.
        self.assertNotRegex(DEPLOY, r'==\s*"ha-sync"')
        self.assertNotRegex(DEPLOY, r'==\s*"ha-async"')
        # The exemption only affects preflight; nothing after dry-run reads it.
        dry_run = DEPLOY.index("apply --dry-run=server -k")
        self.assertTrue(all(m.start() < dry_run for m in re.finditer(r"SYNC_DEMOTION", DEPLOY)))
        self.assertTrue(all(m.start() < dry_run for m in re.finditer(r"DEMOTION_PRIMARY", DEPLOY)))

    def test_profile_classification_is_shared(self):
        self.assertIn('cnpg_profiles.py" rendered', DEPLOY)
        self.assertIn('cnpg_profiles.py" live', DEPLOY)
        self.assertNotIn("expected_sync = {", DEPLOY)


if __name__ == "__main__":
    unittest.main()
