# Runtime Deploy 운영 가이드

`ACTIVE_PROFILE`은 Git에 저장되는 Kubernetes desired state이고,
`RUNTIME_DEPLOY_MODE`는 GitLab CI/CD Variable로 관리하는 배포 실행 정책이다.

## 운영 모드

| 상황 | `ACTIVE_PROFILE` | `RUNTIME_DEPLOY_MODE` | Runtime EC2 | CI | Deploy |
|---|---|---|---|---|---|
| 평소 로컬 개발 | `low-cost` | `manual` | OFF | test/build/ECR push 자동 | migration 수동 승인 대기 |
| 통합 테스트 | `low-cost` | `auto` 또는 `manual` | 필요한 CP/worker ON | test/build/ECR push 자동 | auto 또는 migration 승인 후 변경 서비스 배포 |
| HA 테스트 | `ha` | `auto` 또는 `manual` | CP/app-01/app-02/app-03 ON | test/build/ECR push 자동 | 서비스별 3 replicas와 topology spread 적용 |
| 테스트 종료 후 비용 절감 | `low-cost` | 보통 `manual` | 축소 배포 확인 후 app-02/app-03 또는 전체 runtime OFF | test/build/ECR push 자동 | 세 서비스 1 replica 적용 확인 |

개발 기간의 기본 추천값은 GitLab CI/CD Variable
`RUNTIME_DEPLOY_MODE=manual`이다. 통합 테스트나 상시 runtime 운영 기간에는
`RUNTIME_DEPLOY_MODE=auto`로 변경할 수 있다. 허용값은 `manual`, `auto`뿐이다.
변수가 비어 있거나 다른 값이면 migration 및 deploy job을 생성하지 않는다.

`manual`에서도 test와 image build/ECR push는 자동 실행된다. 이때
`database-migrate`가 유일한 blocking manual job으로 생성된다. runtime을 켠 뒤
migration을 승인하면, 성공 후 변경된 서비스의 deploy job이 자동 실행된다.

## Profile 변경 명령

`ACTIVE_PROFILE`은 Git desired state이므로 파일을 변경한 뒤 MR을 통해 Dev에
반영한다. 허용값은 `low-cost`, `ha`뿐이다.

low-cost로 변경:

```bash
printf 'low-cost\n' > k3s/ACTIVE_PROFILE
git diff -- k3s/ACTIVE_PROFILE
git add k3s/ACTIVE_PROFILE
git commit -m "infra: switch runtime profile to low-cost"
git push origin <작업-브랜치>
```

HA로 변경:

```bash
printf 'ha\n' > k3s/ACTIVE_PROFILE
git diff -- k3s/ACTIVE_PROFILE
git add k3s/ACTIVE_PROFILE
git commit -m "infra: switch runtime profile to ha"
git push origin <작업-브랜치>
```

`ACTIVE_PROFILE` 변경은 Backend, Agent, MCP pipeline을 모두 실행한다. `ha`를
Dev에 반영하기 전에 CP와 app-01/app-02/app-03을 모두 준비한다.

## 수동/자동 배포 모드 변경

`RUNTIME_DEPLOY_MODE`는 Git에 commit하지 않고 GitLab project CI/CD Variable로
관리한다. 아래 명령은 GitLab CLI인 `glab` 로그인과 project 변수 수정 권한이
필요하며, 저장소 디렉터리에서 실행한다.

변수를 처음 생성할 때:

```bash
glab variable set RUNTIME_DEPLOY_MODE manual
```

자동 배포에서 수동 배포로 변경:

```bash
glab variable update RUNTIME_DEPLOY_MODE manual
glab variable get RUNTIME_DEPLOY_MODE
```

수동 배포에서 자동 배포로 변경:

```bash
glab variable update RUNTIME_DEPLOY_MODE auto
glab variable get RUNTIME_DEPLOY_MODE
```

변수 변경은 이후 생성되는 pipeline부터 적용된다. 이미 생성된 pipeline의 manual
job이 자동 job으로 바뀌거나, 자동 job이 manual job으로 바뀌지는 않는다.

자주 사용하는 조합:

| 전환 | 먼저 확인할 것 | 명령/변경 | 결과 |
|---|---|---|---|
| 로컬 개발 시작 | `ACTIVE_PROFILE=low-cost` 배포 완료 | `glab variable update RUNTIME_DEPLOY_MODE manual` | test/build 자동, migration 승인 대기 |
| 통합 테스트 시작 | 필요한 runtime node `Ready` | 필요 시 `ACTIVE_PROFILE=low-cost`, 이후 mode를 `auto` 또는 `manual`로 설정 | 실제 cluster 배포 가능 |
| HA 테스트 시작 | CP와 worker 3대 `Ready` | `ACTIVE_PROFILE=ha`를 MR로 반영 | 서비스별 3 replicas와 topology spread |
| HA 테스트 종료 | 세 서비스를 먼저 축소해야 함 | `ACTIVE_PROFILE=low-cost` 배포 후 mode를 `manual`로 변경 | worker 종료 준비 완료 |

## Runtime 서버 재가동

1. 필요한 EC2를 시작한다. HA profile이면 CP와 app-01/app-02/app-03을 모두 시작한다.
2. `kubectl get nodes`로 필요한 node가 `Ready`인지 확인한다.
3. `k3s/ACTIVE_PROFILE`이 원하는 `low-cost` 또는 `ha`인지 확인한다.
4. `manual` 모드이면 최신 적절한 pipeline의 `database-migrate` job을 실행한다.
   migration이 성공하면 변경된 서비스의 deploy job이 자동 실행된다.
5. `auto` 모드이면 이후 Dev merge부터 영향받은 서비스가 자동 배포된다.
6. 배포 상태를 확인한다.

```bash
kubectl get nodes
kubectl -n saddallar get deploy
kubectl -n saddallar get pods -o wide
```

## 서버 종료 전 절차

HA 테스트 후 worker를 줄일 때는 다음 순서를 지킨다.

1. `k3s/ACTIVE_PROFILE`을 `low-cost`로 변경한다.
2. 변경을 Git commit/MR/Dev merge로 반영한다.
3. 자동 또는 manual deploy를 완료한다.
4. Backend, Agent, MCP가 모두 `1/1`인지 확인한다.
5. 그 후 app-02/app-03 worker EC2를 중지한다.

Runtime 전체를 장기간 사용하지 않는다면 축소 배포 상태를 확인한 뒤 control
plane과 app-01을 포함한 runtime EC2 전체를 중지할 수 있다.
전체 중지/시작은 DB hibernation을 포함한
[EC2 전체 중지/시작 runbook](runbooks/ec2-stop-start.md)을 따른다(EC2는 terminate하지 않는다).

## 오래된 Pipeline

Runtime이 꺼져 있던 기간의 deploy job을 commit 순서대로 전부 재실행하지 않는다.
서버를 다시 켠 뒤 각 서비스에서 현재 Dev 상태에 대응하는 최신 적절한 deploy
job만 실행한다. 오래된 commit A/B/C의 deploy를 차례로 실행하면 이전 desired
state가 일시적으로 다시 적용될 수 있다.

현재 pipeline은 변경된 서비스만 해당 commit SHA image를 생성한다. 따라서 서로
다른 시점에 만들어진 Backend/Agent/MCP image를 하나의 임의 commit SHA로 묶어
배포하지 않는다.
