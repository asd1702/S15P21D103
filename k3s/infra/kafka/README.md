# Kafka 4.3.1 infrastructure

This directory is the declarative manifest for the external Kafka cluster on
the `4dollar-cicd-01` k3s node. It is intentionally separate from the
application runtime manifests under `k3s/runtime`.

## Topology

There are three explicitly managed Kafka 4.3.1 StatefulSets in the `kafka`
namespace. Each has one combined broker/controller process and its own 20 GiB
`local-path` PVC. The three processes are process-level replicas on one
physical host; this is not host-level high availability. Required pod
anti-affinity is therefore not used.

The fixed, non-secret KRaft cluster ID is
`922E75qPTdiP9UzwKBYfJQ`. All three nodes use the same static controller
quorum:

```text
1@kafka-1-0.kafka-headless.kafka.svc.cluster.local:9093,
2@kafka-2-0.kafka-headless.kafka.svc.cluster.local:9093,
3@kafka-3-0.kafka-headless.kafka.svc.cluster.local:9093
```

The image is pinned to `apache/kafka:4.3.1`; the official image entrypoint is
used without a custom command or args.

## Listeners and bootstrap address

Each broker has three listeners:

| Listener | Purpose | Port |
| --- | --- | ---: |
| `INTERNAL` | broker-to-broker traffic | 9092 |
| `CONTROLLER` | KRaft quorum | 9093 |
| `EXTERNAL` | runtime clients over Tailscale | 9094 |

The internal advertised names are the stable per-pod DNS names. External
advertised addresses use the infra node's Tailscale IP, because runtime Pods
cannot resolve Tailscale MagicDNS:

```text
100.76.119.79:31092
100.76.119.79:31093
100.76.119.79:31094
```

The corresponding NodePort Services are `kafka-1-external`,
`kafka-2-external`, and `kafka-3-external`. A future Backend runtime config
update must use all three addresses as bootstrap servers; this K-3 change does
not modify `k3s/backend/env/prod.config.env`.

Kafka uses PLAINTEXT listeners inside the private Tailscale network for this
initial deployment. SASL/TLS hardening is deferred; the external NodePorts are
not intended for public Internet exposure.

The existing application does not provision topics in this part. Automatic
topic creation remains explicitly enabled for compatibility with the current
application smoke path; explicit `ai.chat.request` and `ai.chat.events` topic
creation/verification is a follow-up task.

## Storage and resources

Each broker mounts `/var/lib/kafka/data` from a separate 20 GiB PVC using the
`local-path` StorageClass. The pod `fsGroup` is 1000 so the official image user
can write the volume. Kafka data is not stored in `emptyDir` and AOF/RDB-style
ephemeral storage is not used.

Per broker defaults are:

```text
requests: cpu 200m, memory 768Mi
limits:   cpu 1,    memory 1536Mi
heap:     -Xms512m -Xmx512m
```

StatefulSet deletion does not delete its PVCs. Deleting a PVC directly can
irreversibly lose broker data, so PVC deletion requires an explicit operational
decision.

## Offline verification

No cluster access is required to render or verify these resources:

```bash
kubectl kustomize k3s/infra/kafka
k3s/infra/kafka/scripts/verify-render.sh
```

The verifier checks the image, KRaft IDs/quorum/cluster ID, listener and
advertised address contracts, NodePorts, resources, PVC templates, and the
absence of placeholders or `emptyDir`. It never applies resources.

## First manual apply (after review)

The first deployment is intentionally operator-controlled; no GitLab CI job is
added in K-3:

```bash
kubectl apply -k k3s/infra/kafka
kubectl -n kafka rollout status statefulset/kafka-1 --timeout=180s
kubectl -n kafka rollout status statefulset/kafka-2 --timeout=180s
kubectl -n kafka rollout status statefulset/kafka-3 --timeout=180s
kubectl -n kafka get pods,svc,pvc
```

After the brokers are healthy, perform an external client smoke test against
the three Tailscale NodePorts. Topic creation and the Backend
`KAFKA_BOOTSTRAP_SERVERS` update are deliberately deferred until that smoke
test succeeds.
