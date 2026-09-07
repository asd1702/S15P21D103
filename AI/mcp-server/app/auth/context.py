"""요청 컨텍스트 추출.

**`userId` 는 tool 파라미터가 아니라 헤더로 받는다.** LLM이 조작할 수 있는 값을
인증에 쓰지 않는다.

원본은 Java가 MQ 메시지 payload 에 실어 보낸 값이고, agent-server 컨슈머가
꺼내 MCP 호출 헤더로 옮긴다. (Java→agent-server 는 HTTP가 아니라 MQ라 헤더가 없다.)
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Literal

from mcp.server.mcpserver import Context

from app.envelope import ErrorCode, ToolError

HEADER_USER_ID = "x-user-id"
HEADER_ENV = "x-env"
HEADER_TRACE_ID = "x-trace-id"

Env = Literal["prod", "vps"]
VALID_ENVS: frozenset[str] = frozenset({"prod", "vps"})


@dataclass(frozen=True, slots=True)
class RequestContext:
    user_id: str
    env: Env
    trace_id: str


def extract_context(ctx: Context) -> RequestContext:
    """헤더에서 컨텍스트를 꺼낸다. 누락·오류 시 `MISSING_CONTEXT`.

    stdio 트랜스포트는 헤더가 없어 `ctx.headers` 가 None 이다. 우리는
    Streamable HTTP 만 쓰므로 그 경우도 누락으로 처리한다.
    """
    raw = ctx.headers or {}
    # HTTP 헤더는 대소문자를 구분하지 않는다. 트랜스포트가 무엇을 주든 맞춘다.
    headers = {k.lower(): v for k, v in raw.items()}

    missing = [
        name
        for name in (HEADER_USER_ID, HEADER_ENV, HEADER_TRACE_ID)
        if not headers.get(name, "").strip()
    ]
    if missing:
        raise ToolError(
            ErrorCode.MISSING_CONTEXT,
            f"요청에 필수 정보가 없습니다: {', '.join(missing)}",
        )

    env = headers[HEADER_ENV].strip().lower()
    if env not in VALID_ENVS:
        raise ToolError(
            ErrorCode.MISSING_CONTEXT,
            f"알 수 없는 실행 환경입니다: {env}",
        )

    return RequestContext(
        user_id=headers[HEADER_USER_ID].strip(),
        env=env,  # type: ignore[arg-type]  # VALID_ENVS 로 좁혔다
        trace_id=headers[HEADER_TRACE_ID].strip(),
    )
