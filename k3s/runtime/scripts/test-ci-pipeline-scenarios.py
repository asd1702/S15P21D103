#!/usr/bin/env python3
"""Pipeline scenario contract: which jobs each pipeline type creates.

The GitLab CI Lint API cannot simulate MR, web or schedule pipelines or take
variables, so these scenarios are evaluated offline with ci_pipeline_sim.py.
Its push result was cross-checked against the Lint API dry-run (Phase 1).
"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.dont_write_bytecode = True

from ci_pipeline_sim import (  # noqa: E402
    evaluate_if,
    evaluate_rules,
    jobs,
    load_config,
    scenario,
    simulate,
    stage_of,
)

CONFIG = load_config()
BE = "BE/src/main/java/App.java"
CNPG = "k3s/database/cloudnative-pg/environments/dev/kustomization.yaml"
MIGRATION = "database/migrations/V99__example.sql"
MUTATION_STAGES = {"build", "migrate", "deploy"}
# Every job that mutates a cluster records a deployment in exactly this
# environment. Read-only jobs (validate, guard, cnpg-verify) have none: an
# environment would put them in the deployer's impersonation groups once the
# agent uses access_as: ci_job.
EXPECTED_ENVIRONMENTS = {
    "cnpg-deploy": "dev/database-topology",
    "database-migrate": "dev/database-schema",
    "backend-deploy": "dev/backend",
    "backend-config-deploy": "dev/backend",
    "redis-deploy": "dev/redis",
    "agent-deploy": "dev/agent-server",
    "mcp-deploy": "dev/mcp-server",
    "kafka-deploy": "ci-infra/kafka",
}
READ_ONLY_IN_DEPLOY_STAGE = {"cnpg-verify"}
GUARD_PATHS_FILE = Path(__file__).resolve().parents[1] / "gitlab" / "desired-state-paths.txt"
GUARD_SCRIPT = 'bash "$CI_PROJECT_DIR/k3s/runtime/scripts/require-latest-desired-state.sh" {job}'
# Paths that change the deployed result beyond rules:changes (image sources,
# shared contracts, deploy scripts). Each must be in the job's guard section.
REQUIRED_GUARD_PATHS = {
    "backend-deploy": {"BE/**/*", "k3s/backend/**/*", "k3s/runtime/**/*"},
    "backend-config-deploy": {"k3s/backend/**/*", "k3s/runtime/**/*"},
    "agent-deploy": {"AI/agent-server/**/*", "AI/contracts/**/*", "k3s/runtime/scripts/deploy-ai-runtime.sh"},
    "mcp-deploy": {"AI/mcp-server/**/*", "AI/contracts/**/*", "k3s/runtime/scripts/deploy-ai-runtime.sh"},
    "database-migrate": {"database/migrations/**/*", "database/Dockerfile", "k3s/database/flyway/**/*",
                         "k3s/database/cloudnative-pg/scripts/**/*"},
    "cnpg-deploy": {"k3s/database/cloudnative-pg/**/*"},
    "redis-deploy": {"k3s/redis/**/*"},
    "kafka-deploy": {"k3s/infra/kafka/**/*"},
}


def mr(*files, target="Dev"):
    return scenario("merge_request_event", mr_target=target, changed_files=files)


def push(*files, branch="Dev"):
    return scenario("push", branch=branch, changed_files=files)


def web(**variables):
    return scenario("web", branch="Dev", variables=variables)


def run(scen):
    return simulate(CONFIG, scen)


def representative_files():
    patterns = set()
    for job in jobs(CONFIG).values():
        for rule in job.get("rules", []):
            if isinstance(rule.get("changes"), list):
                patterns.update(rule["changes"])
    return sorted({pattern.replace("**/*", "sim/file.txt") for pattern in patterns})


def workflow_admits(scen):
    scen = dict(scen, variables={**{k: str(v) for k, v in CONFIG["variables"].items()}, **scen["variables"]})
    return evaluate_rules(CONFIG["workflow"]["rules"], scen) is not None


def check_workflow_itself():
    # D1: a web/schedule pipeline without a known task is refused by
    # workflow:rules itself, not merely left without jobs.
    assert not workflow_admits(web())
    assert not workflow_admits(web(OPS_TASK="reconcile"))
    assert not workflow_admits(web(OPS_TASK="cnpg-verify", RUNTIME_CONFIG_ONLY="true"))
    assert not workflow_admits(scenario("schedule", branch="Dev"))
    assert not workflow_admits(push(BE, branch="Dev_infra"))
    assert not workflow_admits(mr(BE, target="Dev_BE"))
    assert workflow_admits(web(OPS_TASK="cnpg-verify"))
    assert workflow_admits(web(RUNTIME_CONFIG_ONLY="true"))
    assert workflow_admits(push("README.md"))
    assert workflow_admits(mr("README.md"))
    # A Dev push is never suppressed by an open MR (no $CI_OPEN_MERGE_REQUESTS rule).
    assert workflow_admits(scenario("push", branch="Dev", variables={"CI_OPEN_MERGE_REQUESTS": "g/p!1"}))
    assert "CI_OPEN_MERGE_REQUESTS" not in str(CONFIG["workflow"])


def check_expression_semantics():
    variables = {"A": "x", "EMPTY": ""}
    assert evaluate_if('$A == "x" || $B == "y" && $C == "z"', variables)  # && binds tighter
    assert not evaluate_if('($A == "y" || $A == "x") && $B', variables)
    assert not evaluate_if("$EMPTY", variables) and not evaluate_if("$MISSING", variables)
    assert evaluate_if('$MISSING != "x"', variables)
    assert evaluate_if("$A =~ /^(x|y)$/", variables) and not evaluate_if("$MISSING =~ /x/", variables)


def check_requested_scenarios():
    # (a) BE-only MR: validation only.
    assert run(mr(BE)) == {"backend-test": "on_success", "database-verify": "on_success"}
    # (b) CNPG-only MR.
    assert run(mr(CNPG)) == {"cnpg-validate": "on_success"}
    # (c) Dev push: build + manual mutations for the changed component only.
    assert run(push(BE)) == {
        "backend-test": "on_success",
        "database-verify": "on_success",
        "backend-build": "on_success",
        "flyway-build": "on_success",
        "runtime-validate": "on_success",
        "database-migrate": "manual",
        "backend-deploy": "manual",
    }
    assert run(push(CNPG)) == {
        "cnpg-validate": "on_success",
        "db-change-guard": "on_success",
        "cnpg-deploy": "manual",
    }
    # CNPG + migration in one push: the guard is in the same pipeline and both
    # DB mutation jobs depend on it (it fails at runtime, so neither runs).
    both = run(push(CNPG, MIGRATION))
    assert {"db-change-guard", "cnpg-deploy", "database-migrate"} <= set(both)
    all_jobs = jobs(CONFIG)
    for name in ("cnpg-deploy", "database-migrate"):
        assert {"job": "db-change-guard", "optional": True} in all_jobs[name]["needs"], name
    # (d) Dev web without variables: no pipeline at all.
    assert run(web()) is None
    # (e) Config-only web flow keeps working and nothing else appears.
    assert run(web(RUNTIME_CONFIG_ONLY="true")) == {
        "runtime-validate": "on_success",
        "backend-config-deploy": "on_success",
    }
    assert run(web(RUNTIME_CONFIG_ONLY="true", REDIS_CONFIG_ONLY="true")) == {
        "runtime-validate": "on_success",
        "backend-config-deploy": "on_success",
        "redis-deploy": "on_success",
    }


def check_ops_and_filtered_pipelines():
    # web + OPS_TASK=cnpg-verify creates cnpg-verify and nothing else.
    assert run(web(OPS_TASK="cnpg-verify")) == {"cnpg-verify": "manual"}
    # Ops and config-only flows are never mixed; unknown tasks are refused.
    assert run(web(OPS_TASK="cnpg-verify", RUNTIME_CONFIG_ONLY="true")) is None
    assert run(web(OPS_TASK="reconcile")) is None
    # Schedules are admitted only for known tasks; no job runs on schedule yet.
    assert run(scenario("schedule", branch="Dev")) is None
    assert run(scenario("schedule", branch="Dev", variables={"OPS_TASK": "cnpg-verify"})) is None
    # Feature branch pushes, MRs into other branches, and web on other branches.
    assert run(push(BE, branch="Dev_infra")) is None
    assert run(mr(BE, target="Dev_BE")) is None
    assert run(scenario("web", branch="Dev_infra", variables={"OPS_TASK": "cnpg-verify"})) is None
    # A Dev push that touches no pipeline path creates no pipeline.
    assert run(push("README.md")) is None


def check_invariants_for_every_path():
    files = representative_files()
    assert len(files) > 20, files
    for path in files + ["README.md"]:
        mr_jobs = run(mr(path)) or {}
        # MR pipelines never build, migrate or deploy.
        assert not {job for job in mr_jobs if stage_of(CONFIG, job) in MUTATION_STAGES}, (path, mr_jobs)
        # runtime-validate reads protected secrets: never in MR pipelines.
        assert "runtime-validate" not in mr_jobs, path
        # Push pipelines: every job's needs are satisfiable (simulate raises otherwise).
        push_jobs = run(push(path)) or {}
        # Mutations stay manual in manual mode.
        for job, when in push_jobs.items():
            if stage_of(CONFIG, job) in {"migrate", "deploy"}:
                assert when == "manual", (path, job, when)
    # Everything at once (the Lint dry-run equivalent) is also consistent.
    everything = run(push(*files))
    assert "cnpg-verify" not in everything and "backend-config-deploy" not in everything


def check_mutations_only_in_push_or_explicit_web():
    web_flows = {
        "backend-config-deploy": "RUNTIME_CONFIG_ONLY",
        "redis-deploy": "REDIS_CONFIG_ONLY",
    }
    for name, job in jobs(CONFIG).items():
        if stage_of(CONFIG, name) not in {"migrate", "deploy"} or name == "cnpg-verify":
            continue
        for rule in job["rules"]:
            condition = rule.get("if", "")
            if rule.get("when") == "never":
                continue
            assert condition, (name, rule)
            if '$CI_PIPELINE_SOURCE == "push"' in condition:
                continue
            assert name in web_flows and web_flows[name] in condition, (name, condition)
            assert "changes" not in rule, (name, rule)


def check_environments():
    all_jobs = jobs(CONFIG)
    mutation_jobs = {
        name for name in all_jobs
        if stage_of(CONFIG, name) in {"migrate", "deploy"} and name not in READ_ONLY_IN_DEPLOY_STAGE
    }
    assert mutation_jobs == set(EXPECTED_ENVIRONMENTS), mutation_jobs ^ set(EXPECTED_ENVIRONMENTS)
    for name, job in all_jobs.items():
        environment = job.get("environment")
        if name in EXPECTED_ENVIRONMENTS:
            # action defaults to start: the job creates a deployment and is
            # subject to "Prevent outdated deployment jobs".
            assert environment == {
                "name": EXPECTED_ENVIRONMENTS[name],
                "deployment_tier": "development",
            }, (name, environment)
        else:
            assert environment is None, (name, environment)
    # Config-only and normal Backend deploys share one deployment history so an
    # outdated normal deploy cannot undo a newer config-only deploy.
    assert all_jobs["backend-deploy"]["environment"] == all_jobs["backend-config-deploy"]["environment"]
    # database-migrate is bounded as a whole (preflight + Flyway Job).
    assert all_jobs["database-migrate"]["timeout"] == "15m"


def guard_sections():
    sections, current = {}, None
    for raw in GUARD_PATHS_FILE.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("["):
            current = line[1:-1]
            assert current not in sections, f"duplicate guard section {current}"
            sections[current] = set()
            continue
        assert current, f"guard path outside a section: {line}"
        sections[current].add(line)
    return sections


def check_latest_desired_state_guard():
    all_jobs = jobs(CONFIG)
    sections = guard_sections()
    # Exactly the mutation jobs are guarded, each with its own section.
    assert set(sections) == set(EXPECTED_ENVIRONMENTS), set(sections) ^ set(EXPECTED_ENVIRONMENTS)
    for name, guarded in sections.items():
        job = all_jobs[name]
        # The guard is the first thing the job runs: nothing mutates before it.
        assert job["script"][0] == GUARD_SCRIPT.format(job=name), (name, job["script"][0])
        assert sum("require-latest-desired-state.sh" in line for line in job["script"]) == 1, name
        assert any("apk add" in line and " git" in line for line in job["before_script"]), name
        # Every trigger path is compared: rules:changes ⊆ guard paths.
        for rule in job["rules"]:
            missing = set(rule.get("changes", [])) - guarded
            assert not missing, (name, missing)
        # Image sources and deploy scripts are compared too.
        assert REQUIRED_GUARD_PATHS[name] <= guarded, (name, REQUIRED_GUARD_PATHS[name] - guarded)
    # Read-only jobs never run the deploy guard.
    for name, job in all_jobs.items():
        if name not in sections:
            assert "require-latest-desired-state.sh" not in str(job.get("script")), name


def main():
    check_expression_semantics()
    check_workflow_itself()
    check_requested_scenarios()
    check_ops_and_filtered_pipelines()
    check_invariants_for_every_path()
    check_mutations_only_in_push_or_explicit_web()
    check_environments()
    check_latest_desired_state_guard()
    print("CI pipeline scenarios: PASS")


if __name__ == "__main__":
    main()
