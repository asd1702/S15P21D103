# CI/CD 구조 개선 (Phase별 진행 기록)

이 문서는 GitLab monorepo CI/CD 구조 개선의 공통 컨텍스트와 Phase별 결과를 기록한다.
각 Phase는 별도로 진행하며, 한 Phase에서 다른 Phase 작업을 미리 하지 않는다.

## 현재 구조

- 루트 `.gitlab-ci.yml` (stages: test → build → migrate → deploy)와 `.gitlab/*.yml` include:
  `common.yml`, `database.yml`(Flyway), `cnpg.yml`, `runtime.yml`(redis/runtime), `backend.yml`,
  `kafka.yml`, `agent-server.yml`, `mcp-server.yml`
- 매니페스트: `k3s/` (backend, agent-server, mcp-server, redis, database/flyway,
  database/cloudnative-pg, infra/kafka, runtime)
- 클러스터 2개 (VPC 다름)
  - CI/infra cluster: GitLab Runner, BuildKit, Kafka, 일부 observability.
    Kafka는 `k3s-cd` runner Pod의 in-cluster ServiceAccount로 배포한다
    (`deploy-kafka.sh`가 임시 kubeconfig를 직접 생성).
  - Runtime k3s (cp + app-01~03): Backend, Agent/MCP, Redis, CNPG(PostgreSQL 16).
    GitLab Agent context `s15-fintech-finance-sub1/S15P21D103:runtime-dev`로 배포(`.k8s-deploy`).
- 배포 브랜치: `Dev`. `RUNTIME_DEPLOY_MODE=manual` (fail-closed).
- Git이 desired state의 source of truth다. live cluster를 `kubectl edit/patch`로 바꾸지 않는다.
- CNPG profile(single/ha-async/ha-sync)은
  `k3s/database/cloudnative-pg/environments/dev/kustomization.yaml`, 앱 profile(low-cost/ha)은
  `k3s/ACTIVE_PROFILE`이 가리킨다.
- CNPG deploy와 Flyway migrate는 `resource_group`으로 직렬화되어 있다.

## 목표 구조

- 단일 pipeline 유지 (parent/child, dynamic child, `include:rules`로 파일 숨기기 도입 안 함).
- component마다 경로를 `src` / `state` / `ci-own`으로 나누고, 공유 CI 파일
  (`.gitlab-ci.yml`, `.gitlab/common.yml`)은 `ci-shared`.
  - validate(읽기 전용) trigger = src ∪ state ∪ ci-own ∪ ci-shared
  - build trigger = src ∪ ci-own
  - deploy(mutation) trigger = src ∪ state ∪ ci-own (ci-shared 제외)
- `changes` 기반 rule은 반드시 pipeline source 조건과 함께 쓴다
  (web/schedule pipeline에서 `rules:changes`는 항상 true).
- 모든 deploy job에 `environment:` 부여 (배포 이력 + "Prevent outdated deployment jobs").
- `resource_group`: `dev-database`(cnpg, migrate) / `dev-runtime`(backend, redis, agent, mcp) /
  `ci-infra-kafka`.
- 배포 정책: CNPG·Kafka·Flyway migrate·Redis = 항상 manual, Backend·Agent·MCP = auto
  (마지막 Phase에서 전환).
- 부하 테스트/HA 실험/reconcile은 web에서만 뜨는 별도 ops pipeline 흐름으로 분리.

## 판단 기준 (충돌 시 위쪽 우선)

1. stateful infra 변경 안전성
2. unrelated deploy 방지
3. blast radius 최소화
4. Git이 source of truth
5. 장애 시 어떤 job이 무엇을 바꿨는지 추적 가능
6. 이해하기 쉬운 pipeline
7. 학생 팀 규모에 과하지 않을 것

## Phase 0: 보안 위생 (완료)

### Secret 추적 점검

- `k3s/**/env/*.secret.env`는 Git에 추적되지 않는다. 추적되는 것은 `*.secret.env.example`뿐이다.
- 로컬 ref와 fetch된 remote ref 전체 이력에서 `*.secret.env`가 커밋된 적이 없다.
  (fetch하지 않은 remote 브랜치는 점검 범위 밖이다.)
- `.gitignore`의 env negation 규칙들 뒤에 `*.secret.env`를 명시적으로 추가했다.
  나중에 넓은 `!*.env` 예외가 생겨도 secret 파일은 계속 무시된다.
- `__pycache__/`는 루트 `.gitignore`가 레포 전체에서 무시하며, 추적 이력도 없다.

### Kafka 배포 권한 분리

`k3s-cd` runner는 runtime 배포(`.k8s-deploy`)도 실행하므로, runner 전체의 기본
ServiceAccount에 Kafka 권한을 주지 않는다. `kafka-deploy` job만 전용 SA로 바꿔서 실행한다.

- `k3s/infra/kafka/bootstrap/serviceaccount.yaml`: `gitlab-cd/kafka-deployer`
- `rolebinding.yaml`: subject를 `kafka-deployer`로 바꿈. 전환 기간에는 `default`도 함께 둔다.
- `.gitlab/kafka.yml`: `kafka-deploy`에 `KUBERNETES_SERVICE_ACCOUNT_OVERWRITE: kafka-deployer`
- runner 설정 (레포 밖, Helm values): `[runners.kubernetes]`의
  `service_account_overwrite_allowed = "^kafka-deployer$"`. `service_account`는 바꾸지 않는다.
- `deploy-kafka.sh`: `kubectl auth whoami`가 `system:serviceaccount:gitlab-cd:kafka-deployer`가
  아니면 mutation 전에 실패한다 (fail-closed).

전환 순서:

1. C1 merge 후 운영자가 `kubectl apply -k k3s/infra/kafka/bootstrap`을 실행한다
   (SA 생성, subject 두 개가 됨. 기존 job은 계속 동작).
2. `k3s-cd` runner Helm values에 overwrite 허용 정규식을 추가하고 `helm upgrade`한다.
3. C2 merge 후 manual `kafka-deploy`를 1회 실행해 whoami preflight 통과를 확인한다.
4. 후속 작업 (아래)

### 후속 작업 (Phase 0 잔여, C2 검증 후 별도 진행)

- RoleBinding에서 `gitlab-cd/default` subject를 제거하고 bootstrap을 다시 apply한다.
- `validate-kafka-render.sh`의 subject 검사를 "`default` 없음"으로 강화한다.
- 확인: `kubectl auth can-i patch statefulsets.apps -n kafka --as=system:serviceaccount:gitlab-cd:default`
  → `no`.

### GitLab UI에서 할 일

- `k3s-cd` runner를 protected로 설정한다. `k3s-ci`는 MR validate가 돌아야 하므로 바꾸지 않는다.
- `Dev` 브랜치가 protected인지, push/merge 권한이 누구에게 있는지 확인한다.

## Phase 2.5: CNPG deploy 성공 조건을 runtime 기준으로 강화 (완료)

배경: [2026-09-24 사고](incidents/2026-09-24-cnpg-ha-sync-not-reloaded.md). ha-sync 전환은 CI상 성공이었지만 PostgreSQL은 async였다.

### 결정 사항

| # | 결정 |
| --- | --- |
| D1 | DB 접근은 일회성 검증 Job → `saddallar-db-rw`. `pods/exec`는 쓰지 않는다. |
| D2 | 모니터링 계정은 `pg_monitor`만 가진다. `pg_file_settings`는 읽을 수 없으므로 파일/runtime 비교는 구현하지 않는다. 대신 ha-sync에서 `pg_settings.source = 'default'`이면 FAIL로 한다. |
| D3 | 쓰기 probe는 구현하지 않는다(근거는 사고 기록). |
| D4 | verifier의 read-only 성질은 kubectl 동사 허용 목록 + 계약 테스트로 강제한다. |
| D5 | `cnpg-verify`는 Dev의 web pipeline에서 `OPS_TASK == "cnpg-verify"`일 때만 생성되고, manual, `allow_failure: false`다. |

### 역할 분담: 동시 변경 방지

- MR 단계: Phase 5의 infra 격리 검사가 CNPG와 Flyway 동시 변경을 먼저 막는다.
- Dev push 단계: `db-change-guard`가 한 번 더 막는다. 실패하면 `cnpg-deploy`와 `database-migrate`가 실행되지 않는다.

### 알려진 한계와 후속 작업

- **Phase 2 후속 (`access_as: ci_job`)**: agent `runtime-dev`가 `ci_access`만 쓰고 있어 모든 deploy job이 agentk ServiceAccount 권한으로 실행된다. "verifier는 mutation 권한이 없다"를 Kubernetes RBAC로 강제하려면 `access_as: {ci_job: {}}` impersonation과 environment별 RoleBinding이 필요하다. 이 작업은 `environment:` 도입과 함께 한다.
- **Phase 1 전 web pipeline**: `cnpg-verify`를 띄우는 web pipeline에서 다른 job도 생성된다(`rules:changes`가 항상 true). 운영자는 `cnpg-verify`만 실행해야 한다. `db-change-guard`도 web pipeline에서는 뜨지 않는다.
- **긴급 강등 경로 (Phase 2.5 후속 B)**: ha-sync → ha-async 전환만 HA node 수/hostname preflight를 면제한다(`cnpg_profiles.is_sync_demotion`, primary Running/Ready는 필수). 사후 gate는 완화하지 않는다. node가 죽은 상태에서는 job이 실패로 끝나고, RESULT의 `replication_mode`로 sync 해제 반영 여부를 판단한다([runbook](runbooks/cnpg-deploy-failure.md) 6절).
- **후속 작업: primary node 장애 break-glass 미정**: primary가 있던 node가 죽어 Ready primary가 없으면 강등 경로도 거부된다(failover quorum이 promotion을 막을 수 있음). 누가 어떤 수단으로 조치하고 사후에 Git을 어떻게 맞출지 팀이 정해야 한다. 정해지기 전에는 node 복구를 우선한다.
- **검증 Job TLS**: `sslmode=require`로 암호화는 하지만 서버 인증서는 검증하지 않는다. `verify-full`(CNPG CA 마운트)은 후속 검토 대상이다.
- **Job timeout 예산 (Phase 2.5 후속 A)**: 실제 적용 timeout은 `CI_JOB_TIMEOUT`이다. gitlab-runner가 job payload의 `RunnerInfo.Timeout`으로 채우며, Pod `activeDeadlineSeconds`와 같은 값이다. `timeout: 45m` 키워드는 요청값일 뿐이다. `deploy-cnpg.sh`는 apply 전에 최악의 경우 필요한 시간을 남은 timeout과 비교한다. instance 수가 바뀌는 전환에는 약 35분이 필요하므로 프로젝트 Timeout(1h로 변경함)과 runner Maximum job timeout을 40분 이상으로 둔다. `cnpg-verify`와 `database-migrate` preflight는 한 회차가 최대 약 3분이라 예산 검사를 두지 않는다.
- **root cause 미확정**: reload 누락의 원인은 operator 버전과 instance-manager 로그로 추가 조사가 필요하다.
