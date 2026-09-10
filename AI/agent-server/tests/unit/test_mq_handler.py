"""MQ 요청·응답 경계의 계약 및 오류 매핑 테스트."""

import json
from datetime import UTC, datetime

import pytest
from pydantic import ValidationError

from app.mq.handler import MAX_ATTEMPTS, MQRoute, handle_message
from app.mq.schemas import AgentResponseMessage, MQError, ResponseSession
from app.schemas import AgentResult, OrderApproval
from app.services.sessions import InMemorySessionManager, SessionBinding, SessionBusyError

NOW = datetime(2026, 9, 10, 1, 0, tzinfo=UTC)


def request_message(**overrides):
    value = {
        "schemaVersion": "0.1.0",
        "requestId": "2b12ae20-38c2-4eb3-a574-43385a5702e7",
        "correlationId": "corr-1",
        "traceId": "trace-1",
        "issuedAt": "2026-09-10T00:59:50Z",
        "deadlineAt": "2026-09-10T01:00:20Z",
        "attempt": 1,
        "session": {
            "userId": "user-1",
            "chatId": "chat-1",
            "threadId": "thread-1",
            "env": "demo",
        },
        "payload": {"message": "삼성전자 1주 시장가로 사줘"},
    }
    value.update(overrides)
    return value


async def test_valid_request_maps_to_orchestrator_and_camel_case_response():
    received = []

    async def runner(request):
        received.append(request)
        return AgentResult(reply="주문 내용을 확인해 주세요.", thread_id=request.thread_id)

    outcome = await handle_message(
        request_message(),
        runner=runner,
        session_manager=InMemorySessionManager(),
        clock=lambda: NOW,
    )

    assert outcome.route is MQRoute.RESPOND
    assert outcome.response is not None
    assert received[0].model_dump() == {
        "message": "삼성전자 1주 시장가로 사줘",
        "user_id": "user-1",
        "env": "demo",
        "trace_id": "trace-1",
        "thread_id": "thread-1",
    }
    assert outcome.response.to_payload() == {
        "schemaVersion": "0.1.0",
        "requestId": "2b12ae20-38c2-4eb3-a574-43385a5702e7",
        "correlationId": "corr-1",
        "traceId": "trace-1",
        "producedAt": "2026-09-10T01:00:00Z",
        "attempt": 1,
        "replayed": False,
        "session": {
            "userId": "user-1",
            "chatId": "chat-1",
            "threadId": "thread-1",
            "env": "demo",
        },
        "status": "ok",
        "result": {"reply": "주문 내용을 확인해 주세요.", "approval": None},
        "error": None,
    }


async def test_new_chat_allocates_and_binds_thread_before_run():
    manager = InMemorySessionManager()
    received = []

    async def runner(request):
        received.append(request)
        binding = await manager.binding_for_thread(request.thread_id)
        assert binding is not None
        return AgentResult(reply="새 대화입니다.", thread_id=request.thread_id)

    message = request_message()
    message["session"]["threadId"] = None
    outcome = await handle_message(
        message,
        runner=runner,
        session_manager=manager,
        clock=lambda: NOW,
    )

    assert outcome.response is not None
    generated_thread = received[0].thread_id
    assert generated_thread
    assert outcome.response.session.thread_id == generated_thread
    assert await manager.binding_for_thread(generated_thread) == SessionBinding(
        user_id="user-1",
        chat_id="chat-1",
        thread_id=generated_thread,
        env="demo",
    )


async def test_approval_is_forwarded_with_contract_field_names():
    async def runner(request):
        return AgentResult(
            reply="승인해 주세요.",
            thread_id=request.thread_id,
            approval=OrderApproval(
                approvalId="approval-1",
                env="demo",
                symbol="005930",
                name="삼성전자",
                side="BUY",
                qty=1,
                orderType="LIMIT",
                price=70_000,
                estimatedAmount=70_000,
                expiresAt="2026-09-10T01:03:00Z",
                warnings=["지정가 주문입니다."],
            ),
        )

    outcome = await handle_message(
        request_message(),
        runner=runner,
        session_manager=InMemorySessionManager(),
        clock=lambda: NOW,
    )

    assert outcome.response is not None
    approval = outcome.response.to_payload()["result"]["approval"]
    assert approval["approvalId"] == "approval-1"
    assert approval["orderType"] == "LIMIT"
    assert approval["estimatedAmount"] == 70_000
    assert approval["price"] == 70_000


async def test_expired_request_does_not_bind_or_run():
    manager = InMemorySessionManager()
    called = False

    async def runner(request):
        nonlocal called
        called = True
        return AgentResult(reply="실행되면 안 됩니다.", thread_id=request.thread_id)

    message = request_message(deadlineAt="2026-09-10T01:00:00Z")
    outcome = await handle_message(
        message,
        runner=runner,
        session_manager=manager,
        clock=lambda: NOW,
    )

    assert not called
    assert await manager.binding_for_thread("thread-1") is None
    assert outcome.response is not None
    assert outcome.response.status == "error"
    assert outcome.response.error.code == "DEADLINE_EXCEEDED"
    assert outcome.response.error.retryable is False


async def test_session_binding_mismatch_is_non_retryable_error():
    manager = InMemorySessionManager()
    await manager.validate_and_bind(
        SessionBinding(user_id="other", chat_id="chat-1", thread_id="thread-1", env="demo")
    )

    outcome = await handle_message(
        request_message(),
        runner=lambda request: pytest.fail("runner must not be called"),
        session_manager=manager,
        clock=lambda: NOW,
    )

    assert outcome.response is not None
    assert outcome.response.error.code == "SESSION_BINDING_MISMATCH"
    assert outcome.response.error.retryable is False


@pytest.mark.parametrize(
    ("exception", "code", "retryable"),
    [
        (SessionBusyError("busy"), "SESSION_BUSY", True),
        (RuntimeError("boom"), "INTERNAL", False),
    ],
)
async def test_runner_error_is_mapped(exception, code, retryable):
    async def runner(request):
        raise exception

    outcome = await handle_message(
        request_message(),
        runner=runner,
        session_manager=InMemorySessionManager(),
        clock=lambda: NOW,
    )

    assert outcome.response is not None
    assert outcome.response.error.code == code
    assert outcome.response.error.retryable is retryable


@pytest.mark.parametrize(
    ("raw", "code"),
    [
        (b"not-json", "SCHEMA_INVALID"),
        ({"schemaVersion": "0.1.0"}, "SCHEMA_INVALID"),
        (request_message(issuedAt=1_789_000_000), "SCHEMA_INVALID"),
        (request_message(attempt=True), "SCHEMA_INVALID"),
        (request_message(schemaVersion="1.0.0"), "UNSUPPORTED_VERSION"),
    ],
)
async def test_poison_messages_are_sent_to_dead_letter(raw, code):
    outcome = await handle_message(raw, clock=lambda: NOW)

    assert outcome.route is MQRoute.DEAD_LETTER
    assert outcome.response is None
    assert outcome.error_code == code
    assert outcome.reason


async def test_attempt_over_limit_is_sent_to_dead_letter_without_running():
    outcome = await handle_message(
        request_message(attempt=MAX_ATTEMPTS + 1),
        runner=lambda request: pytest.fail("runner must not be called"),
        clock=lambda: NOW,
    )

    assert outcome.route is MQRoute.DEAD_LETTER
    assert outcome.response is None
    assert "3회" in outcome.reason


def test_request_rejects_timezone_without_offset():
    message = request_message(issuedAt="2026-09-10T00:59:50")

    with pytest.raises(ValidationError, match="UTC 오프셋"):
        from app.mq.schemas import AgentRequestMessage

        AgentRequestMessage.model_validate(message)


def test_response_status_requires_matching_payload():
    common = {
        "request_id": "2b12ae20-38c2-4eb3-a574-43385a5702e7",
        "correlation_id": "corr-1",
        "trace_id": "trace-1",
        "produced_at": NOW,
        "attempt": 1,
        "session": ResponseSession(
            user_id="user-1",
            chat_id="chat-1",
            thread_id="thread-1",
            env="demo",
        ),
    }

    with pytest.raises(ValidationError, match="result만"):
        AgentResponseMessage(
            **common,
            status="ok",
            error=MQError(code="INTERNAL", message="오류", retryable=True),
        )


async def test_json_string_input_is_supported():
    async def runner(request):
        return AgentResult(reply="완료", thread_id=request.thread_id)

    outcome = await handle_message(
        json.dumps(request_message()),
        runner=runner,
        session_manager=InMemorySessionManager(),
        clock=lambda: NOW,
    )

    assert outcome.route is MQRoute.RESPOND
    assert outcome.response.status == "ok"
