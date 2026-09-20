"""consumer — 커밋 규칙만. 실제 Kafka 는 통합 테스트(브로커 있을 때만)."""

from dataclasses import dataclass, field
from typing import Any

import pytest
from aiokafka import TopicPartition

from app.config import Settings
from app.worker import consumer as consumer_module
from app.worker import handler
from app.worker.consumer import Worker
from app.worker.publisher import AiEventPublisher


@dataclass
class FakeConsumer:
    commits: list[dict[TopicPartition, int]] = field(default_factory=list)
    seeks: list[tuple[TopicPartition, int]] = field(default_factory=list)

    async def commit(self, offsets: dict[TopicPartition, int]) -> None:
        self.commits.append(offsets)

    def seek(self, tp: TopicPartition, offset: int) -> None:
        self.seeks.append((tp, offset))


@dataclass
class Record:
    value: bytes
    offset: int


TP = TopicPartition("ai.chat.request", 0)


@pytest.fixture
def worker(monkeypatch: pytest.MonkeyPatch) -> tuple[Worker, FakeConsumer]:
    w = Worker(Settings())
    fake = FakeConsumer()
    w._consumer = fake  # type: ignore[assignment]
    monkeypatch.setattr(consumer_module, "REPROCESS_BACKOFF_SECONDS", 0)
    return w, fake


def stub_handle(monkeypatch: pytest.MonkeyPatch, outcome: handler.Outcome) -> None:
    async def fake(raw: Any, publisher: Any) -> handler.Outcome:
        return outcome

    monkeypatch.setattr(handler, "handle", fake)


@pytest.mark.parametrize(
    "outcome", [handler.Outcome.COMPLETED, handler.Outcome.FAILED, handler.Outcome.SKIPPED]
)
async def test_terminal_이_나갔거나_건너뛴_레코드는_다음_오프셋으로_커밋한다(
    worker: tuple[Worker, FakeConsumer], monkeypatch: pytest.MonkeyPatch, outcome: handler.Outcome
) -> None:
    w, fake = worker
    stub_handle(monkeypatch, outcome)

    await w._process(TP, Record(b"{}", offset=41), AiEventPublisher(None, "x"))  # type: ignore[arg-type]

    assert fake.commits == [{TP: 42}]
    assert fake.seeks == []


async def test_terminal_publish_실패면_커밋하지_않고_되감는다(
    worker: tuple[Worker, FakeConsumer], monkeypatch: pytest.MonkeyPatch
) -> None:
    """💰 명세 §26. 커밋하면 Java 가 그 Job 을 영원히 PROCESSING 으로 본다."""
    w, fake = worker
    stub_handle(monkeypatch, handler.Outcome.PUBLISH_FAILED)

    await w._process(TP, Record(b"{}", offset=41), AiEventPublisher(None, "x"))  # type: ignore[arg-type]

    assert fake.commits == []
    assert fake.seeks == [(TP, 41)]


def test_max_poll_records_기본은_1이다() -> None:
    """LLM 동시 호출 = 이 값. 기본값이 커지면 GMS 크레딧이 폭발한다."""
    assert Settings().kafka_max_poll_records == 1


def test_토픽_그룹_기본값은_Java_상수와_같다() -> None:
    """BE `AiKafkaTopics`·명세 §3. 글자 하나 다르면 아무것도 안 온다."""
    s = Settings()
    assert s.kafka_request_topic == "ai.chat.request"
    assert s.kafka_events_topic == "ai.chat.events"
    assert s.kafka_consumer_group == "ai-chat-workers"
