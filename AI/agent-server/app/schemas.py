"""전송 계층과 무관한 요청·응답 계약.

HTTP 라우터와 (후속 작업인) MQ 컨슈머가 **같은 타입**을 쓰도록 여기 모아 둔다.
Java -> agent-server 실제 경로는 HTTP가 아니라 MQ이므로, 진입점이 늘어나도
orchestrator 시그니처는 바뀌지 않아야 한다.

출처: AI_MCP_Tool명세_v1.0 §1, §5.1
"""

from typing import Literal

from pydantic import BaseModel, Field

# MCP가 X-Env 헤더로 받는 값.
Env = Literal["prod", "vps"]


class AgentRequest(BaseModel):
    """에이전트 1회 실행에 필요한 입력.

    user_id / env / trace_id 는 Java가 MQ payload에 실어 보내며,
    MCP 호출 시 X-User-Id / X-Env / X-Trace-Id 헤더로 옮겨진다.
    """

    message: str = Field(min_length=1)
    user_id: str = Field(min_length=1)
    env: Env
    trace_id: str = Field(min_length=1)
    # 생략하면 새 대화로 시작한다.
    thread_id: str | None = None


class OrderApproval(BaseModel):
    """create_order_draft 가 만든 승인안.

    프론트가 승인 UI를 그려야 하므로 응답 텍스트에 묻지 않고 별도 필드로 올린다.
    expires_at 은 발급 +3분이며, 만료되면 재발급이 필요하다.
    """

    approval_id: str
    env: Env
    symbol: str
    name: str
    side: Literal["BUY", "SELL"]
    qty: int
    order_type: Literal["LIMIT"]
    price: int
    estimated_amount: int
    is_full_sell: bool = False
    profit_loss: int | None = None
    profit_loss_rate: float | None = None
    expires_at: str
    warnings: list[str] = Field(default_factory=list)


class AgentResult(BaseModel):
    """에이전트 1회 실행 결과."""

    reply: str
    thread_id: str
    # 이번 턴에서 주문 승인안이 만들어졌을 때만 채워진다.
    approval: OrderApproval | None = None
