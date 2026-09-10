# CloudNativePG

Saddallar PostgreSQL 클러스터의 Kubernetes 선언형 설정을 관리한다.

## 현재 구성

- CloudNativePG Cluster: `saddallar-db`
- Namespace: `saddallar`
- PostgreSQL: 16
- Instances: 1
- Database: `saddallar`
- Application owner: `saddallar_app`
- StorageClass: `local-path`
- Volume size: 10Gi
- DB node selector: `database=postgres`

현재 PostgreSQL 인스턴스는 `database=postgres` 라벨이 부여된 노드에 배치된다.

## 적용

```bash
kubectl apply -f k3s/database/cloudnative-pg/cluster.yaml
```

운영 클러스터 변경은 Git의 manifest를 수정한 뒤 적용한다. 운영 환경에서
`kubectl edit cluster saddallar-db`로 영구 설정을 직접 수정하지 않는다.

`cluster.yaml`은 기존 Kubernetes Secret인 `saddallar-db-app`을 참조한다.
Secret의 실제 username/password 값은 Git에 저장하지 않는다.

CloudNativePG는 PostgreSQL 인스턴스, 스토리지, 복제 및 failover를 관리한다.
애플리케이션 DB schema는 `database/migrations/`의 Flyway migration으로
별도 관리한다.

## 향후 HA 전환

`app01`, `app02`, `app03` DB 노드가 준비되면 Primary 1개와 Replica 2개로
구성된 3-instance 전환을 검토한다. 전환 시 node label, pod anti-affinity,
storage 및 replica 상태를 함께 검토한 뒤 manifest를 수정한다.

현재 `instances: 1`과 `storageClass: local-path`은 기존 운영 구성을 그대로
기록한 값이다. HA 구성으로 변경하는 작업은 별도 단계에서 다룬다.
