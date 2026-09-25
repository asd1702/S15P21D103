# GitLab Runner (CI cluster) 자원 설정

CI node `4dollar-cicd-01`(4 CPU / 16 GiB)는 runner 3개(`k3s-ci`, `k3s-build`, `k3s-cd`), Kafka broker 3개, 관측 스택이 함께 쓴다. runner는 Helm chart `gitlab/gitlab-runner` **0.92.1**(runner 19.3.1)로 설치돼 있다. values에는 runner token이 들어 있으므로 **이 저장소에는 values 파일을 두지 않는다.** 여기에는 변경할 키와 절차만 둔다.

## 현재 상태 (2026-09-25 측정)

| runner | concurrent | job 요청 / 제한 | 비고 |
| --- | --- | --- | --- |
| k3s-ci (`gitlab-ci`) | 2 | 250m, 256Mi / 2 CPU, 4Gi | test/validate. 대기 시간 중앙값: backend-test 162초, agent-test 181초, mcp-test 228초 |
| k3s-build (`gitlab-build`) | 1 | 250m, 256Mi / 3 CPU, 6Gi | rootless BuildKit. agent → mcp → backend 빌드가 차례로 실행 |
| k3s-cd (`gitlab-cd`) | 1 | 100m, 128Mi / 1 CPU, 1Gi | deploy, ops |

- Kafka broker 각각 request 200m/768Mi, limit 1 CPU/1536Mi. 실제 사용 약 20m/530–630Mi → **Burstable이고 사용량이 request보다 작다.**
- 관측 스택은 request/limit이 없다(BestEffort). LimitRange, ResourceQuota 없음. PriorityClass는 `system-*`뿐.
- `[runners.cache]` 없음.

## 문제

- CPU는 limit 합으로 이미 포화 상태다. concurrent를 늘리는 효과는 주로 **가벼운 job의 대기 해소**다.
- **메모리가 실제 위험이다.** job request 256Mi는 JVM job(Gradle daemon과 test JVM)의 실제 사용량보다 훨씬 작다. 그래서 scheduler가 node에 과하게 배치하고, 부족분은 node의 memory pressure(eviction/OOM)로 드러난다.

## 1. job 메모리 실측 (변경 전에)

job 로그의 `Waiting for pod gitlab-ci/<pod>` 줄에 pod 이름이 있다. cAdvisor 메트릭은 pod 이름으로만 구분되므로, 그 이름으로 CI cluster의 Prometheus에서 조회한다(읽기 전용).

```promql
# job pod 하나의 컨테이너별 최대 working set (build / helper / svc-0=postgres)
max by (container) (max_over_time(container_memory_working_set_bytes{namespace="gitlab-ci", pod="<pod>", container!="", container!="POD"}[20m]))
# 최근 24시간 모든 job pod의 컨테이너별 최대값 (runner별 분포)
topk(20, max by (pod, container) (max_over_time(container_memory_working_set_bytes{namespace="gitlab-ci", container!="", container!="POD"}[24h])))
```

최근 job의 pod(2026-09-24~25, `k3s-ci`):

| job | pod |
| --- | --- |
| backend-test (221681, 221705, 222056, 222225, 222255) | `runner-ob5chytle-project-1446548-concurrent-0-gstyxjdn`, `…-0-ydnncfq5`, `…-1-hlcv32vl`, `…-0-vgu8brwz`, `…-1-snlpj33z` |
| database-verify (같은 pipeline) | `…-1-n877ikig`, `…-1-v42oczvv`, `…-1-yc5z96dm`, `…-1-wfid4b48`, `…-1-110fjyms` |

Prometheus 보존 기간이 지났으면 다음 대안을 쓴다. 측정용 커밋에서 JVM job의 `after_script`에 `cat /sys/fs/cgroup/memory.peak`(cgroup v2, 컨테이너 최대 사용량)를 한 줄 넣어 5회 수집한 뒤 되돌린다.

**값을 정하는 규칙**: 5회 중 최대값 × 1.2를 올림한 값을 `KUBERNETES_MEMORY_REQUEST`로 한다. limit은 지금 값을 유지한다. 예상 범위는 Gradle daemon 기본 heap 512MiB + test JVM(기본 최대 heap = limit의 1/4 = 1GiB) + 메타스페이스와 네이티브 메모리로 **1.5–2.5GiB**다. 실측값이 이 범위를 벗어나면 그 원인부터 본다.

## 2. 변경안

### PriorityClass (Git 관리)

[`priorityclass-ci-job.yaml`](priorityclass-ci-job.yaml): `ci-job-low`, value −100, `preemptionPolicy: Never`. `k3s-ci`와 `k3s-build`만 쓴다. `k3s-cd`는 기본 우선순위(0)를 유지한다. deploy/ops job이 apply 도중 선점되면 안 되기 때문이다.

**Kafka는 지금 QoS로 충분하다고 판단한다.**
- node memory pressure 때 kubelet은 request를 넘겨 쓰는 pod부터 축출한다. Kafka는 사용량(약 600Mi)이 request(768Mi)보다 작으므로 BestEffort 관측 스택과 request를 넘긴 CI pod보다 뒤에 축출된다.
- CI pod가 −100이면 Kafka pod가 재시작 때 Pending이 되더라도 CI pod를 선점할 수 있다.
- Kafka를 Guaranteed(request = limit)로 올리는 것은 사용량이 request에 가까워질 때 다시 본다.

### runner values (`runners.config`의 `[runners.kubernetes]`에서 바꿀 키)

`runners.config`는 하나의 문자열이다. override 파일로 일부만 덮어쓸 수 없으므로, **백업한 values를 복사해 아래 키만 고친 전체 파일**로 upgrade한다(기존 securityContext, namespace, image 등은 그대로 둔다).

k3s-ci (`gitlab-ci`):
```yaml
concurrent: 3                       # 2 -> 3
runners:
  config: |
    [[runners]]
      [runners.kubernetes]
        # ... 기존 키 유지 ...
        cpu_request = "250m"
        cpu_limit = "2"
        memory_request = "512Mi"                        # 256Mi -> 512Mi (가벼운 job 기본값)
        memory_limit = "4Gi"
        memory_request_overwrite_max_allowed = "3Gi"    # JVM job만 KUBERNETES_MEMORY_REQUEST로 올림
        service_memory_request = "256Mi"                # postgres service (database-verify)
        service_memory_limit = "1Gi"
        helper_memory_request = "64Mi"
        helper_memory_limit = "256Mi"
        priority_class_name = "ci-job-low"
```

k3s-build (`gitlab-build`):
```yaml
concurrent: 2                       # 1 -> 2 (build job 메모리 실측값 x 2가 여유 안에 들 때만)
runners:
  config: |
    [[runners]]
      [runners.kubernetes]
        # ... 기존 키 유지 (rootless securityContext 포함) ...
        cpu_request = "250m"
        cpu_limit = "2"                                  # 3 -> 2
        memory_request = "<실측 backend-build 최대값 x 1.2>"   # 256Mi -> 실측값
        memory_limit = "6Gi"                             # 실측 뒤 4Gi로 낮출지 결정
        helper_memory_request = "64Mi"
        priority_class_name = "ci-job-low"
```

k3s-cd (`gitlab-cd`):
```yaml
concurrent: 1
runners:
  config: |
    [[runners]]
      [runners.kubernetes]
        # ... 기존 키 유지 ...
        memory_request = "256Mi"                         # 128Mi -> 256Mi (kubectl + python3 + verifier)
        memory_limit = "1Gi"
        # priority_class_name 없음: deploy는 선점되지 않는다.
```

CI YAML 쪽(변경은 (e) 적용 때): `backend-test`, `database-verify` job에 `variables: KUBERNETES_MEMORY_REQUEST: "<실측값>"`.

**메모리 예산 확인** (적용 전에 계산):
- node 16GiB − 현재 사용 약 6.2GiB(Kafka, 관측 스택, 시스템 포함) = 약 9.8GiB가 CI 몫이다.
- 최악의 경우 CI 사용량은 (JVM job 2개 × 실측값) + postgres + 가벼운 job 1개 + build 2 × 실측값 + cd이다.
- 이 합이 9.8GiB를 넘으면 build concurrent는 1로 둔다.
- request를 현실적으로 잡으면 scheduler가 초과분을 Pending으로 대기시킨다. 다만 관측 스택은 BestEffort라 scheduler 계산에 들어가지 않는다(후속 작업).

## 3. 적용 절차 (운영자, CI 이외)

```bash
# 0) 준비: chart 버전 확인
helm repo add gitlab https://charts.gitlab.io 2>/dev/null; helm repo update gitlab
helm search repo gitlab/gitlab-runner --versions | grep -E '^gitlab/gitlab-runner\s+0\.92\.1\s'
helm list -A | grep -i runner          # <release>, <namespace> 확인

# 1) 백업 (token 포함: 권한 600, Git과 채팅에 올리지 않음)
umask 077; B=~/runner-backup/$(date +%Y%m%d-%H%M); mkdir -p "$B"
for r in <ci-release> <build-release> <cd-release>; do
  helm get values "$r" -n <namespace> -o yaml > "$B/$r.values.yaml"
  helm get manifest "$r" -n <namespace> > "$B/$r.manifest.yaml"
  helm history "$r" -n <namespace> > "$B/$r.history.txt"
done

# 2) PriorityClass (먼저)
kubectl apply --dry-run=server -f k3s/infra/gitlab-runner/priorityclass-ci-job.yaml
kubectl apply -f k3s/infra/gitlab-runner/priorityclass-ci-job.yaml

# 3) runner 하나씩: 백업을 복사해 위 키만 수정 -> 렌더링 비교 -> upgrade
cp "$B/<ci-release>.values.yaml" "$B/<ci-release>.new.yaml"   # 편집
helm template <ci-release> gitlab/gitlab-runner --version 0.92.1 -n <namespace> -f "$B/<ci-release>.new.yaml" > "$B/new.yaml"
diff <(grep -v '^#' "$B/<ci-release>.manifest.yaml") <(grep -v '^#' "$B/new.yaml")   # configmap(config.template.toml)과 concurrent만 달라야 함
helm upgrade <ci-release> gitlab/gitlab-runner --version 0.92.1 -n <namespace> -f "$B/<ci-release>.new.yaml" --wait --timeout 5m

# 4) 확인
kubectl -n <namespace> rollout status deploy/<ci-release>-gitlab-runner
kubectl -n <namespace> logs deploy/<ci-release>-gitlab-runner --tail=20      # "Configuration loaded", 오류 없음
# 다음 CI job pod에서: priorityClassName, resources 확인
kubectl -n gitlab-ci get pods -o custom-columns='POD:.metadata.name,PRIO:.spec.priorityClassName,MEM_REQ:.spec.containers[*].resources.requests.memory,MEM_LIM:.spec.containers[*].resources.limits.memory'

# 되돌리기
helm rollback <ci-release> <이전 REVISION> -n <namespace> --wait
```

순서: `k3s-ci` → 측정 → `k3s-build` → `k3s-cd`. 한 번에 하나씩 바꾸고 pipeline 한두 개로 확인한다.

## 4. 측정 비교 계획

기준값은 `docs/ci-cd-refactor.md`의 "CI 성능" 절에 있다(Dev push 10개, MR 8개). (f) 적용 후 Dev push 5개, (e) 적용 후 Dev push 5개를 같은 방법(GitLab API의 job duration, queued_duration, 로그 구간)으로 다시 측정해 비교한다. 같은 조건을 위해 비교 대상은 backend, agent, mcp가 모두 바뀐 pipeline으로 한다.

## 후속 작업

- **관측 스택 BestEffort**: request/limit이 없어 scheduler 계산에서 빠지고, memory pressure 때 가장 먼저 축출된다. 이번 범위 밖이다.
