# Runbook: CNPG deploy/verify 실패

`cnpg-deploy`는 apply 뒤 runtime verifier가 연속 3회 통과해야 성공한다. 실패하면 **자동 rollback이나 자동 교정은 없다.** job은 failed로 남고, 판단은 사람이 한다.

## 1. 어디서 실패했는지 확인

job 로그의 마지막 줄을 본다.

```text
RESULT: preflight=OK, apply=OK, converge=OK, semantic=FAIL(pg.sync_state,failover_quorum.status)
```

| 실패 단계 | 의미 | 클러스터 변경 여부 |
| --- | --- | --- |
| `preflight=FAIL(job-timeout-budget)` | 최악의 경우 필요한 시간이 남은 job timeout보다 김. 로그에 필요한 값, 남은 값, 조정 위치가 나온다 | 변경 없음. 프로젝트 Timeout과 runner Maximum job timeout을 올린 뒤 재실행 |
| `preflight=FAIL` | 권한, context, 금지된 전환, node 조건, 모니터링 Secret 누락 | 변경 없음 |
| `apply=FAIL` | server dry-run 또는 apply 거부 | 대체로 변경 없음 |
| `converge=FAIL` | 기한 안에 Cluster spec 반영 + Pod Running/Ready가 안 됨 | spec은 적용됨 |
| `semantic=FAIL(...)` | Pod는 떠 있지만 PostgreSQL runtime이 목표 profile과 다름 | spec은 적용됨 |

## 2. 진단 번들 확인

job artifact `cnpg-verify-report/`에 다음이 있다. Secret 값은 포함하지 않는다.

- `round-N-report.json`: 회차별 gate 결과
- `diagnostics/cluster-status.json`: phase, conditions, currentPrimary/targetPrimary, instancesStatus, managedRolesStatus
- `diagnostics/pods.json`: Pod별 role, node, Ready
- `diagnostics/postgres-runtime.json`: `synchronous_standby_names` runtime 값과 `source`/`sourcefile`, metadata, `pg_conf_load_time`, `pending_restart`, `pg_stat_replication`
- `diagnostics/failover-quorum-status.json`
- `diagnostics/events.txt`, `diagnostics/instance-manager-<pod>.log`(ERROR 줄만)

`pg_file_settings`는 모니터링 계정(`pg_monitor`)으로 읽을 수 없다. 파일은 갱신됐는데 runtime에 반영되지 않았는지는 아래 신호로 판단한다: runtime 값이 비어 있고 `source = default`, metadata가 `null`(42704), `pg_conf_load_time`이 변경 시각보다 이전.

## 3. gate별 해석

| 실패 gate | 흔한 원인 | 사람이 검토할 선택지 |
| --- | --- | --- |
| `pg.synchronous_standby_names`, `…_source`, `pg.sync_metadata`, `failover_quorum.status`가 함께 실패 | 설정 파일이 갱신됐는데 reload되지 않음([2026-09-24 사고](../incidents/2026-09-24-cnpg-ha-sync-not-reloaded.md)) | instance-manager 로그를 확인한 뒤 primary에서 수동 reload, 또는 Git revert |
| `pg.sync_state`만 실패 | standby가 아직 catch-up 중이거나 끊김 | `pg_stat_replication`의 lag과 state 확인 후 기다리거나 원인 해소 |
| `pg.replication_set` | replica 누락, 추가 walsender(basebackup 등) 존재 | replica Pod와 로그 확인 |
| `cluster.primary_consistent` | switchover/failover 진행 중, 또는 status와 실제 Pod 불일치 | operator 로그 확인. 끝날 때까지 추가 변경 금지 |
| `cluster.spec_profile` | apply 결과가 목표 profile이 아님 | 수동으로 바뀐 live spec이 있는지 확인. Git이 기준 |
| `pg.collect` | 검증 Job 실패(Secret, 네트워크, 권한) | Job events 확인. 모니터링 Secret과 role 반영 상태 확인(CNPG README) |

## 4. 교정할지 revert할지 결정

1. **교정**: 원인이 명확하고 조치가 되돌릴 수 있는 것일 때(예: reload 누락). 운영자가 직접 수행하고, 무엇을 언제 했는지 MR이나 이슈에 기록한다. live spec을 `kubectl edit`/`patch`로 바꾸지 않는다.
2. **Git revert**: 원인이 불명확하거나 교정이 위험할 때. 이전 profile로 되돌리는 MR을 만들고, 검증을 통과시킨 뒤 `cnpg-deploy`를 다시 실행한다.

## 5. 교정 후 재검증 (재적용 없음)

1. Dev 브랜치에서 **Run pipeline**을 실행하고 변수 `OPS_TASK=cnpg-verify`를 넣는다.
2. 생성된 pipeline에서 manual `cnpg-verify` job만 실행한다. Phase 1 전까지는 web pipeline에서 다른 job도 함께 생성되므로 다른 manual job은 누르지 않는다.
3. `cnpg-verify`는 live Cluster spec에서 도출한 profile 기준으로 검증하고, DB `resource_group`을 공유해 migrate/deploy와 겹치지 않는다. 통과해야 복구 완료로 본다.

## 6. 긴급: ha-sync + `dataDurability: required`에서 쓰기가 멈춤

`dataDurability: required`에서는 sync 가능한 standby가 없으면 commit이 무기한 대기한다.

**증상:** 애플리케이션 쓰기 timeout, `pg_stat_activity.wait_event = 'SyncRep'`인 backend 증가, `pg_stat_replication`에 `streaming` + `quorum`인 standby가 없음.

**판단 기준:**

1. standby가 없는 원인이 곧 복구되는지(Pod 재시작, 일시적 네트워크) 먼저 본다. 복구되면 대기 중이던 commit이 풀린다.
2. 쓰기 중단이 서비스 허용 한도(팀이 정한 값, 예: 5분)를 넘거나 복구 시점이 불명확하면, `environments/dev`를 `ha-async`로 되돌리는 **revert MR**을 만들고 `cnpg-deploy`를 실행한다(설정만 바뀌는 전환).
3. 주의: 현재 `deploy-cnpg.sh`의 HA preflight는 Ready 상태인 schedulable DB node 3개를 요구한다. **node 장애로 standby를 잃은 경우에는 ha-async revert도 preflight에서 거부된다.** 이 경우의 break-glass 절차(누가, 어떤 수단으로, 사후에 Git을 어떻게 맞추는지)는 아직 정해지지 않았다. 팀이 결정해서 이 문서에 추가해야 한다.
4. SyncRep에서 대기 중인 backend는 `statement_timeout`으로 풀리지 않는다(사고 기록의 실험 참고). sync 조건이 해소되거나 명시적으로 cancel해야 풀린다.
