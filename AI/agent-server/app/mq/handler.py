"""브로커에 독립적인 MQ 요청 처리기.

브로커 어댑터는 ``respond`` 결과를 응답 큐에 publish-confirm한 뒤 ACK하고,
``dead_letter`` 결과는 해당 브로커의 DLQ 정책으로 라우팅한다.
"""

import asyncio
import json
import logging
import re
import uuid
from collections.abc import Awaitable, Callable, Mapping
from dataclasses import dataclass
from datetime import UTC, datetime
from enum import StrEnum
from typing import Any

from pydantic import ValidationError

from app.mq.schemas import (
    SCHEMA_VERSION,
    AgentRequestMessage,
    AgentResponseMessage,
    MQError,
    MQErrorCode,
    MQResult,
    OrderApprovalMessage,
    ResponseSession,
)
from app.schemas import AgentRequest, AgentResult
from app.services import orchestrator
from app.services.sessions import (
    InMemorySessionManager,
    SessionBinding,
    SessionBindingMismatchError,
    SessionBusyError,
    get_session_manager,
)

logger = logging.getLogger(__name__)

MAX_ATTEMPTS = 3
_SUPPORTED_MAJOR = int(SCHEMA_VERSION.split(".", maxsplit=1)[0])
_VERSION_PATTERN = re.compile(r"^(\d+)\.")

AgentRunner = Callable[[AgentRequest], Awaitable[AgentResult]]
Clock = Callable[[], datetime]


class MQRoute(StrEnum):
    RESPOND = "respond"
    DEAD_LETTER = "dead_letter"


@dataclass(frozen=True)
class MQHandlingOutcome:
    """브로커 어댑터가 publish/ACK/DLQ를 결정하는 처리 결과."""

    route: MQRoute
    response: AgentResponseMessage | None = None
    error_code: MQErrorCode | None = None
    reason: str | None = None

    def __post_init__(self) -> None:
        if self.route is MQRoute.RESPOND and self.response is None:
            raise ValueError("respond 경로에는 response가 필요합니다.")
        if self.route is MQRoute.DEAD_LETTER and not self.reason:
            raise ValueError("dead_letter 경로에는 reason이 필요합니다.")


def _dead_letter(reason: str, error_code: MQErrorCode | None = None) -> MQHandlingOutcome:
    return MQHandlingOutcome(
        route=MQRoute.DEAD_LETTER,
        error_code=error_code,
        reason=reason,
    )


def _decode(raw: bytes | str | Mapping[str, Any]) -> Any:
    if isinstance(raw, Mapping):
        return dict(raw)
    if isinstance(raw, (bytes, str)):
        return json.loads(raw)
    raise TypeError("MQ 메시지는 JSON bytes, str 또는 mapping이어야 합니다.")


def _has_unsupported_major(document: Any) -> bool:
    if not isinstance(document, dict):
        return False
    version = document.get("schemaVersion")
    if not isinstance(version, str):
        return False
    match = _VERSION_PATTERN.match(version)
    return match is not None and int(match.group(1)) != _SUPPORTED_MAJOR


def _response_session(request: AgentRequestMessage, thread_id: str) -> ResponseSession:
    return ResponseSession(
        user_id=request.session.user_id,
        chat_id=request.session.chat_id,
        thread_id=thread_id,
        env=request.session.env,
    )


def _error_response(
    request: AgentRequestMessage,
    thread_id: str,
    produced_at: datetime,
    *,
    code: MQErrorCode,
    message: str,
    retryable: bool,
) -> AgentResponseMessage:
    return AgentResponseMessage(
        request_id=request.request_id,
        correlation_id=request.correlation_id,
        trace_id=request.trace_id,
        produced_at=produced_at,
        attempt=request.attempt,
        session=_response_session(request, thread_id),
        status="error",
        error=MQError(code=code, message=message, retryable=retryable),
    )


def _success_response(
    request: AgentRequestMessage,
    result: AgentResult,
    produced_at: datetime,
) -> AgentResponseMessage:
    return AgentResponseMessage(
        request_id=request.request_id,
        correlation_id=request.correlation_id,
        trace_id=request.trace_id,
        produced_at=produced_at,
        attempt=request.attempt,
        session=_response_session(request, result.thread_id),
        status="ok",
        result=MQResult(
            reply=result.reply,
            approval=(
                OrderApprovalMessage.from_domain(result.approval)
                if result.approval is not None
                else None
            ),
        ),
    )


async def handle_message(
    raw: bytes | str | Mapping[str, Any],
    *,
    runner: AgentRunner | None = None,
    session_manager: InMemorySessionManager | None = None,
    clock: Clock | None = None,
) -> MQHandlingOutcome:
    """MQ 요청 한 건을 검증·실행하고 응답 또는 DLQ 경로를 반환한다."""
    run_agent = runner or orchestrator.run
    manager = session_manager or get_session_manager()
    get_time = clock or (lambda: datetime.now(UTC))
    now = get_time()
    if now.utcoffset() is None:
        raise ValueError("clock은 UTC 오프셋이 있는 datetime을 반환해야 합니다.")

    try:
        document = _decode(raw)
    except (json.JSONDecodeError, UnicodeDecodeError, TypeError) as exc:
        return _dead_letter(f"요청 JSON을 파싱할 수 없습니다: {exc}", "SCHEMA_INVALID")

    if _has_unsupported_major(document):
        return _dead_letter("지원하지 않는 schemaVersion major입니다.", "UNSUPPORTED_VERSION")

    try:
        request = AgentRequestMessage.model_validate(document)
    except ValidationError as exc:
        return _dead_letter(f"요청 봉투가 스키마를 위반했습니다: {exc}", "SCHEMA_INVALID")

    if request.attempt > MAX_ATTEMPTS:
        return _dead_letter(f"최대 처리 시도 {MAX_ATTEMPTS}회를 초과했습니다.")

    thread_id = request.session.thread_id or str(uuid.uuid4())
    if request.deadline_at is not None and now >= request.deadline_at:
        return MQHandlingOutcome(
            route=MQRoute.RESPOND,
            response=_error_response(
                request,
                thread_id,
                now,
                code="DEADLINE_EXCEEDED",
                message="요청 처리 마감 시각이 지났습니다.",
                retryable=False,
            ),
        )

    binding = SessionBinding(
        user_id=request.session.user_id,
        chat_id=request.session.chat_id,
        thread_id=thread_id,
        env=request.session.env,
    )
    agent_request = AgentRequest(
        message=request.payload.message,
        user_id=request.session.user_id,
        env=request.session.env,
        trace_id=request.trace_id,
        thread_id=thread_id,
    )

    try:
        await manager.validate_and_bind(binding)
        if request.deadline_at is None:
            result = await run_agent(agent_request)
        else:
            remaining = (request.deadline_at - get_time()).total_seconds()
            async with asyncio.timeout(remaining):
                result = await run_agent(agent_request)
        response = _success_response(request, result, get_time())
    except SessionBindingMismatchError:
        response = _error_response(
            request,
            thread_id,
            get_time(),
            code="SESSION_BINDING_MISMATCH",
            message="세션 결속 정보가 기존 대화와 일치하지 않습니다.",
            retryable=False,
        )
    except SessionBusyError:
        response = _error_response(
            request,
            thread_id,
            get_time(),
            code="SESSION_BUSY",
            message="같은 대화의 요청이 이미 처리 중입니다.",
            retryable=True,
        )
    except TimeoutError:
        response = _error_response(
            request,
            thread_id,
            get_time(),
            code="DEADLINE_EXCEEDED",
            message="요청 처리 중 마감 시각을 초과했습니다.",
            retryable=False,
        )
    except Exception:
        logger.exception(
            "unexpected MQ request failure (trace_id=%s, request_id=%s)",
            request.trace_id,
            request.request_id,
        )
        response = _error_response(
            request,
            thread_id,
            get_time(),
            code="INTERNAL",
            message="요청 처리 중 내부 오류가 발생했습니다.",
            retryable=False,
        )
    return MQHandlingOutcome(route=MQRoute.RESPOND, response=response)
