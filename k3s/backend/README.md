# Backend Kubernetes 런타임 설정

Backend의 런타임 설정은 Git에 실제 값을 저장하지 않는 env 파일과 Kubernetes의
ConfigMap/Secret으로 관리한다. Deployment는 이름이 고정된 아래 리소스를
참조하므로, Backend 배포 전에 환경 설정을 먼저 적용해야 한다.

```text
saddallar-backend-config (ConfigMap)
├─ SPRING_PROFILES_ACTIVE
├─ SECURE
├─ SPRING_DATASOURCE_URL
├─ GOOGLE_CLIENT_ID
└─ GOOGLE_REDIRECT_URI

saddallar-backend-secret (Secret)
├─ JWT_SECRET
└─ GOOGLE_CLIENT_SECRET

saddallar-db-app (기존 CloudNativePG Secret)
├─ username
└─ password
```

DB credential은 CloudNativePG가 관리하는 `saddallar-db-app`을 그대로 사용한다.
Backend의 일반 설정/애플리케이션 Secret과 합치지 않는다.

## 환경변수 근거와 분류

| 환경변수 | Spring 설정 | Java 사용 | 분류 | 주입 방식 |
| --- | --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `spring.profiles.active` | Spring profile 선택 | 비민감 | ConfigMap `envFrom` |
| `SECURE` | `cookie.secure` | `AuthController`의 `@Value` | 비민감 | ConfigMap `envFrom` |
| `SPRING_DATASOURCE_URL` | `spring.datasource.url` | Spring datasource | 비민감 | ConfigMap `envFrom` |
| `SPRING_DATASOURCE_USERNAME` | `spring.datasource.username` | Spring datasource | 민감 | `saddallar-db-app` 명시적 env mapping |
| `SPRING_DATASOURCE_PASSWORD` | `spring.datasource.password` | Spring datasource | 민감 | `saddallar-db-app` 명시적 env mapping |
| `JWT_SECRET` | `jwt.secret` | `JwtProperties`, `JwtProvider` | 민감 | Secret `envFrom` |
| `GOOGLE_CLIENT_ID` | `oauth.google.client-id` | `GoogleOauthProperties` | 비민감 | ConfigMap `envFrom` |
| `GOOGLE_CLIENT_SECRET` | `oauth.google.client-secret` | `GoogleOauthProperties` | 민감 | Secret `envFrom` |
| `GOOGLE_REDIRECT_URI` | `oauth.google.redirect-uri` | `GoogleOauthProperties` | 비민감 | ConfigMap `envFrom` |

`application.yaml`의 Google token/user-info URI와 JWT 만료 시간은 코드에 고정된
비민감 설정이라 Kubernetes 환경변수로 주입하지 않는다.

현재 k3s도 `SPRING_PROFILES_ACTIVE=local`을 사용한다. 향후에는
`local`(개발자 PC) / `dev`(k3s) / `prod`(운영) profile을 분리하는 것이 적절하지만,
이번 작업에서는 profile 구조를 변경하지 않는다.

## 최초 설정

```bash
cp k3s/backend/env/dev.config.env.example \
   k3s/backend/env/dev.config.env

cp k3s/backend/env/dev.secret.env.example \
   k3s/backend/env/dev.secret.env
```

복사한 실제 env 파일에 아래 값을 입력한다. `dev.config.env`와 `dev.secret.env`는
`.gitignore`의 `*.env` 규칙으로 Git 추적에서 제외된다.

비민감 설정 예:

```dotenv
SPRING_PROFILES_ACTIVE=local
SECURE=true
SPRING_DATASOURCE_URL=jdbc:postgresql://saddallar-db-rw:5432/saddallar
GOOGLE_CLIENT_ID=<actual client id>
GOOGLE_REDIRECT_URI=<actual redirect uri>
```

민감 설정 예:

```dotenv
JWT_SECRET=<generated jwt secret>
GOOGLE_CLIENT_SECRET=<actual google client secret>
```

JWT Secret은 현재 `JwtProvider`가 UTF-8 문자열을 그대로 HMAC 키로 사용하므로
최소 32 bytes여야 한다. 다음 명령은 64자 hexadecimal 문자열을 생성하므로 충분하다.

```bash
openssl rand -hex 32
```

## 설정 적용

env 파일을 작성한 뒤 다음 script를 실행한다.

```bash
export KUBE_CONTEXT='<개발 클러스터의 kubeconfig context 이름>'
./k3s/backend/scripts/apply-dev-env.sh
```

Python 3와 kubectl이 필요하다. `KUBE_CONTEXT`는 반드시 명시해야 하며, 현재
context에 자동으로 적용하지 않는다. 로컬 kubeconfig에 등록된 개발 context를
사용한다. GitLab Agent context가 로컬에도 존재한다고 가정하지 않는다.
모든 kubectl 호출에 같은 context와 namespace를 전달한다.
기본 namespace는 `saddallar`이며 `KUBE_NAMESPACE`로 override할 수 있다.
Deployment의 namespace와 일치시켜야 한다. Script는 다음을 fail-fast로 검증한다.

- 두 env 파일 존재 여부
- 필수 key 존재 여부와 중복 정의 여부
- 빈 값 및 `<...>` placeholder 잔존 여부
- `SECURE`의 `true`/`false` 여부
- PostgreSQL JDBC URL 형식
- `JWT_SECRET`의 UTF-8 32 bytes 이상 여부

각 env 파일은 지정된 key만 허용한다. ConfigMap용 파일에 `JWT_SECRET` 또는
`GOOGLE_CLIENT_SECRET`을 넣거나 두 파일 사이에 key가 중복되면 적용하지 않는다.
새 설정 추가 시 example과 `scripts/validate_env.py`의 허용 목록을 함께 수정한다.

파일은 UTF-8(BOM 없음), LF 줄바꿈의 `KEY=value` 형식으로 작성한다.
값을 따옴표로 감싸지 않는다. CRLF, 공백뿐인 값, 값 안의 공백/제어문자,
따옴표, `<...>` placeholder 및 `$`/백틱 표현식을 거부한다.
`export KEY=...`, 변수 치환, 값 뒤의 공백을 동반한 인라인 주석은 지원하지 않는다.
주석은 별도 줄의 첫 글자를 `#`로 작성한다. env 파일을 shell로 source하지 않는다.
kubectl은 따옴표를 자동 제거하지 않으므로 일반 dotenv 문법과 구분해야 한다.

실제 env 파일은 접근을 제한한다 (`chmod 600 k3s/backend/env/dev.*.env`).
적용 중 파일을 편집하지 않는다. 두 리소스 갱신은 하나의 트랜잭션이 아니다.
Secret 적용이 실패하면 ConfigMap만 변경됐을 수 있으므로 오류를 해결하고
스크립트를 재실행한 뒤 Pod를 교체한다.

Secret 값은 stdout/stderr에 출력하지 않는다. 정상 완료 시 리소스 이름만 출력한다.

적용 후 값 노출 없이 존재 여부와 Secret key 구조를 확인한다.

```bash
kubectl --context "$KUBE_CONTEXT" get configmap saddallar-backend-config -n saddallar
kubectl --context "$KUBE_CONTEXT" get secret saddallar-backend-secret -n saddallar

kubectl --context "$KUBE_CONTEXT" get secret saddallar-backend-secret \
  -n saddallar \
  -o jsonpath='{.data}' | jq 'keys'
```

Secret key 확인 결과는 다음과 같아야 한다.

```json
[
  "GOOGLE_CLIENT_SECRET",
  "JWT_SECRET"
]
```

## 배포 순서

1. example 파일을 실제 env 파일로 복사한다.
2. Google OAuth 값과 JWT Secret을 안전한 로컬 파일에 입력한다.
3. `apply-dev-env.sh`를 실행한다.
4. ConfigMap/Secret 존재와 Secret key 이름을 확인한다.
5. Dev merge 후 pipeline을 실행하고, 필요한 migration 승인 및 Backend rollout을 확인한다.

최초 전환에서는 기존 `saddallar-backend-auth`/`saddallar-backend-oauth`가 있어도
새 이름의 ConfigMap/Secret을 먼저 준비해야 한다. 기존 JWT 키를 유지해야 기존
토큰을 계속 검증할 수 있다. 새 키를 생성해 교체하면 기존 토큰은 무효화된다.
이 스크립트는 기존 Secret을 삭제하거나 DB Secret을 변경하지 않는다.

### 설정만 변경하는 경우

env 파일은 Git에서 제외되므로 값을 바꿔도 CI가 자동 실행되지 않는다.
ConfigMap/Secret의 envFrom 값은 이미 실행 중인 Pod에 자동 반영되지 않는다.
새 이미지 배포가 예정돼 있으면 설정 적용 후 그 배포에서 Pod가 교체될 때 반영된다.
같은 이미지에서 설정만 갱신한다면 운영자가 설정 적용 성공 후 별도 실행한다.

```bash
kubectl --context "$KUBE_CONTEXT" -n "${KUBE_NAMESPACE:-saddallar}" rollout restart deployment/backend
kubectl --context "$KUBE_CONTEXT" -n "${KUBE_NAMESPACE:-saddallar}" rollout status deployment/backend --timeout=180s
```

이는 운영자용 절차이며 `apply-dev-env.sh`는 rollout을 자동 실행하지 않는다.
설정만 바뀐 경우 이 절차 자체에 DB migration은 필요하지 않다.

실제 env 파일, Secret 값, `kubectl get secret -o yaml` 결과는 Git·CI 로그·문서에
기록하지 않는다.
