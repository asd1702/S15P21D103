#!/usr/bin/env python3
"""Static CI contract checks for the unified Backend generator deployment."""

from pathlib import Path

import yaml


ROOT = Path(__file__).resolve().parents[3]
BACKEND_YAML = ROOT / ".gitlab" / "backend.yml"
RUNTIME_YAML = ROOT / ".gitlab" / "runtime.yml"
DATABASE_YAML = ROOT / ".gitlab" / "database.yml"
COMMON_YAML = ROOT / ".gitlab" / "common.yml"
COMMON_SCRIPT = ROOT / "k3s" / "runtime" / "scripts" / "deploy-backend-runtime.sh"
REDIS_SCRIPT = ROOT / "k3s" / "runtime" / "scripts" / "deploy-redis-runtime.sh"
TEST_ENCRYPTION_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="


def rules_text(job):
    return "\n".join(str(rule) for rule in job.get("rules", []))


def main():
    backend = yaml.safe_load(BACKEND_YAML.read_text(encoding="utf-8"))
    runtime = yaml.safe_load(RUNTIME_YAML.read_text(encoding="utf-8"))
    database = yaml.safe_load(DATABASE_YAML.read_text(encoding="utf-8"))
    common = yaml.safe_load(COMMON_YAML.read_text(encoding="utf-8"))
    common_script = COMMON_SCRIPT.read_text(encoding="utf-8")
    redis_script = REDIS_SCRIPT.read_text(encoding="utf-8")

    bash_deploy = common[".runtime-bash-deploy"]
    assert bash_deploy["extends"] == ".k8s-deploy"
    bash_before_script = "\n".join(bash_deploy["before_script"])
    assert "apk add --no-cache bash" in bash_before_script
    assert "command -v bash" in bash_before_script
    assert 'kubectl config use-context "$KUBE_CONTEXT"' in bash_before_script

    for job in (
        runtime["redis-deploy"],
        backend["backend-deploy"],
        backend["backend-config-deploy"],
    ):
        assert ".runtime-bash-deploy" in job["extends"]
        assert "before_script" not in job

    redis_job = runtime["redis-deploy"]
    redis_inline = "\n".join(redis_job["script"])
    assert "deploy-redis-runtime.sh" in redis_inline
    assert "<<<" not in redis_inline
    assert "[[" not in redis_inline
    assert "local " not in redis_inline
    assert "pipefail" not in redis_inline
    assert "kubectl apply" not in redis_inline
    assert redis_script.startswith("#!/usr/bin/env bash\n")
    for fragment in (
        "set -euo pipefail",
        "umask 077",
        "materialize-runtime-inputs.sh",
        "cleanup-runtime-inputs.sh",
        "trap cleanup_redis_inputs EXIT INT TERM",
        "kustomize build",
        "REDIS_SELECTOR",
        "--dry-run=client",
        "kubectl apply",
        "rollout status",
        "saddallar-redis-secret-*",
        "get secret",
        "cleanup_redis_inputs",
    ):
        assert fragment in redis_script, fragment

    # Spring contexts in CI use a deterministic test-only key. Runtime deploy
    # jobs must continue to obtain keys only from File Variable materialization.
    for job in (backend["backend-test"], database["database-verify"]):
        assert job["variables"]["APPKEY_ENC_CURRENT_KEY_ID"] == "v1"
        assert job["variables"]["APPKEY_ENC_KEY_V1"] == TEST_ENCRYPTION_KEY
    for job in (
        backend["backend-deploy"],
        backend["backend-config-deploy"],
        runtime["redis-deploy"],
        database["database-migrate"],
    ):
        assert "APPKEY_ENC_CURRENT_KEY_ID" not in job.get("variables", {})
        assert "APPKEY_ENC_KEY_V1" not in job.get("variables", {})

    config_job = backend["backend-config-deploy"]
    assert config_job["resource_group"] == "runtime-deploy"
    assert config_job["needs"] == ["runtime-validate", "redis-deploy"]
    assert "RUNTIME_CONFIG_ONLY" in rules_text(config_job)
    config_script = "\n".join(config_job["script"])
    assert "CURRENT_BACKEND_IMAGE" in config_script
    assert "EXPECTED_IMAGE_PREFIX" in config_script
    assert "backend-build" not in config_script
    assert "database-migrate" not in config_script
    assert "pipefail" not in config_script
    assert "\n[[" not in config_script
    assert "<<<" not in config_script

    normal_job = backend["backend-deploy"]
    assert normal_job["resource_group"] == "runtime-deploy"
    assert set(normal_job["needs"]) >= {
        "backend-build",
        "database-migrate",
        "runtime-validate",
        "redis-deploy",
    }
    assert "k3s/runtime/**/*" in rules_text(normal_job)
    normal_script = "\n".join(normal_job["script"])
    assert "deploy-backend-runtime.sh" in normal_script
    assert "pipefail" not in normal_script
    assert "\n[[" not in normal_script
    assert "<<<" not in normal_script

    for job_name in ("backend-test", "backend-build", "backend-deploy"):
        assert "RUNTIME_CONFIG_ONLY" in rules_text(backend[job_name])
        assert "k3s/runtime/**/*" in rules_text(backend[job_name])

    assert "backend-runtime-rollout" not in runtime
    assert "rollout restart" not in "\n".join(
        str(value) for value in runtime.values()
    )
    assert "RUNTIME_CONFIG_ONLY" in rules_text(database["database-migrate"])
    assert "k3s/runtime/**/*" in rules_text(database["database-migrate"])

    required_fragments = (
        "BACKEND_IMAGE",
        "materialize-runtime-inputs.sh",
        "kustomize edit set image",
        "BACKEND_SELECTOR",
        "REDIS_SELECTOR",
        "CURRENT_REDIS_SECRET_NAME",
        "EXPECTED_REDIS_SECRET_NAME",
        "kubectl apply",
        "rollout status",
        "ACTUAL_IMAGE",
        "ACTUAL_CONFIG_NAME",
        "ACTUAL_BACKEND_SECRET_NAME",
        "ACTUAL_REDIS_SECRET_NAME",
        "selected_service_monitor_count",
        "servicemonitor.monitoring.coreos.com/saddallar-backend",
        "saddallar-db-app",
        "metadata.name",
        "cleanup_backend_runtime",
        "cleanup-runtime-inputs.sh",
        "prune-runtime-generations.sh",
    )
    for fragment in required_fragments:
        assert fragment in common_script, fragment
    assert "rollout restart" not in common_script
    prune_index = common_script.index("prune-runtime-generations.sh")
    assert "--apply" in common_script[prune_index:]
    assert prune_index < common_script.index("cleanup_backend_runtime\ntrap")

    runtime_script = "\n".join(str(value) for value in runtime.values())
    assert "prune-runtime-generations.sh" not in runtime_script

    print("Backend CI deployment contract: PASS")


if __name__ == "__main__":
    main()
