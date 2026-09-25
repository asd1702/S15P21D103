#!/usr/bin/env python3
"""Every CI job's tools are provided by its image or its before_script.

Regression: after Phase 7, backend-deploy called verify-app-rollout.sh
(python3) while .runtime-bash-deploy installed only bash and git on the
BusyBox image; the job failed with "python3 is required" (before any apply).

    test-ci-tool-dependencies.py           offline contract (ci-policy-check)
    test-ci-tool-dependencies.py --probe   also re-probe IMAGE_TOOLS with docker
"""

import copy
import subprocess
import sys
import textwrap
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_tool_deps as deps  # noqa: E402
from ci_pipeline_sim import jobs, load_config  # noqa: E402

CONFIG = load_config()
JOBS = jobs(CONFIG)
RUNTIME_DEPLOYS = ("backend-deploy", "backend-config-deploy", "agent-deploy", "mcp-deploy")


class JobToolContractTest(unittest.TestCase):
    def test_every_in_scope_job_has_its_tools(self):
        checked = 0
        for name, job in sorted(JOBS.items()):
            if not deps.in_scope(job):
                continue
            checked += 1
            self.assertEqual(set(), deps.missing_tools(job), f"{name}: tools used but not installed")
        self.assertGreaterEqual(checked, 20)

    def test_other_images_do_not_run_repository_scripts(self):
        # buildkit, JDK and python-slim jobs run their own toolchains only;
        # a repository script there needs an IMAGE_TOOLS inventory first.
        for name, job in JOBS.items():
            if not deps.in_scope(job):
                self.assertFalse(deps.mentions_repo_scripts(job), f"{name} ({deps.image_name(job)})")

    def test_regression_runtime_deploy_without_python3(self):
        # The 7d01f90c failure, as configured then: bash and git only.
        for name in RUNTIME_DEPLOYS:
            job = copy.deepcopy(JOBS[name])
            job["before_script"] = [
                line.replace("apk add --no-cache bash git python3", "apk add --no-cache bash git")
                for line in job["before_script"]
            ]
            self.assertIn("python3", deps.missing_tools(job), name)

    def test_removing_an_install_is_detected(self):
        for name, package, tool in (("cnpg-deploy", "py3-yaml", "pymod:yaml"), ("db-change-guard", "git", "git"),
                                    ("ci-policy-check", "python3", "python3"), ("kafka-validate", "py3-yaml", "pymod:yaml")):
            job = copy.deepcopy(JOBS[name])
            job["before_script"] = [line.replace(f" {package}", "") if "apk add" in line else line
                                    for line in job["before_script"]]
            self.assertIn(tool, deps.missing_tools(job), name)

    def test_known_needs_are_found(self):
        # Canaries against a scanner that silently finds nothing.
        expected = {
            "backend-deploy": {"bash", "git", "python3", "kubectl", "kustomize", "awk", "sed", "mktemp"},
            "agent-deploy": {"bash", "git", "python3", "kubectl", "kustomize"},
            "cnpg-deploy": {"bash", "git", "python3", "pymod:yaml", "kubectl", "sleep"},
            "database-migrate": {"bash", "git", "python3", "pymod:yaml", "kubectl"},
            "db-schema-check": {"python3", "pymod:yaml", "kubectl"},
            "cnpg-switchover": {"wget", "sha256sum", "tar", "install", "python3", "kubectl"},
            "ci-policy-check": {"python3", "pymod:yaml", "git", "bash", "awk"},
            "kafka-deploy": {"bash", "git", "kubectl"},
            "runtime-validate": {"bash", "python3"},
        }
        for name, tools in expected.items():
            needs = deps.job_needs(JOBS[name])
            self.assertTrue(tools <= needs, f"{name}: {sorted(tools - needs)} not found")

    def test_runtime_image_really_lacks_what_before_script_installs(self):
        image = deps.IMAGE_TOOLS["line/kubectl-kustomize:1.36.1-5.8.1"]
        self.assertFalse({"bash", "git", "python3", "curl", "jq"} & image)


class ScannerTest(unittest.TestCase):
    def needs(self, text):
        return deps.needs_of_shell(textwrap.dedent(text), deps.ROOT / "k3s" / "runtime" / "scripts", set())

    def test_follows_scripts_through_variables_and_substitutions(self):
        needs = self.needs('''
            SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
            bash "${SCRIPT_DIR}/verify-app-rollout.sh" --preflight
        ''')
        self.assertTrue({"bash", "python3", "kubectl", "dirname"} <= needs, needs)

    def test_python_heredoc_inside_substitution(self):
        needs = self.needs('''
            value="$(python3 - "$1" <<'PY'
            import yaml
            print(1)
            PY
            )"
            jq . file
        ''')
        self.assertTrue({"python3", "pymod:yaml", "jq"} <= needs, needs)

    def test_quotes_tests_case_labels_and_arithmetic_are_not_commands(self):
        needs = self.needs('''
            case "${mode}" in low-cost|ha) ;; *) echo "curl is only text" ;; esac
            [[ "$(tr -d x < f)" == "yes" ]] || count=$((count + 1))
            echo 'wget in quotes'; find . -name x -exec rm -rf {} +
        ''')
        self.assertEqual({"tr", "find", "rm"}, needs)

    def test_unknown_syntax_fails_loudly(self):
        with self.assertRaises(deps.ToolError):
            deps.scan("/opt/tool/run --flag")  # absolute tool path: not in any inventory


def probe():
    """Re-check IMAGE_TOOLS against the real images (needs docker)."""
    failures = 0
    absent = {"bash", "git", "python3", "curl", "jq", "kubectl", "kustomize"}
    for image, tools in deps.IMAGE_TOOLS.items():
        candidates = sorted(tools | absent)
        script = "for c in " + " ".join(candidates) + '; do command -v "$c" >/dev/null && echo "$c"; done'
        found = set(subprocess.run(["docker", "run", "--rm", "--entrypoint", "", image, "sh", "-c", script],
                                   check=True, capture_output=True, text=True).stdout.split())
        missing, extra = tools - found, (found & absent) - tools
        print(f"{image}: {'OK' if not (missing or extra) else f'missing {sorted(missing)}, undeclared {sorted(extra)}'}")
        failures += bool(missing or extra)
    return failures


if __name__ == "__main__":
    if "--probe" in sys.argv:
        sys.argv.remove("--probe")
        if probe():
            raise SystemExit(1)
    unittest.main()
