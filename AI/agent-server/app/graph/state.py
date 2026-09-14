"""그래프 상태와 요청별 런타임 컨텍스트."""

from dataclasses import dataclass
from typing import Annotated, Literal, TypedDict

from langchain_core.messages import AnyMessage
from langgraph.graph.message import add_messages
from pydantic import BaseModel, ConfigDict, Field, PositiveInt

from app.schemas import Env, OrderApproval

Feature = Literal["general", "order", "stock_analysis", "portfolio", "insight"]

PortfolioIntentKind = Literal["BALANCE", "HOLDINGS", "ANALYSIS", "UNKNOWN"]


class PortfolioIntent(BaseModel):
    """포트폴리오 기능의 구조화된 사용자 의도.

    BALANCE는 현금과 계좌 총액 조회, HOLDINGS는 전체 또는 특정 보유 종목
    조회, ANALYSIS는 비중과 손익 집계를 뜻한다. 어느 요청에도 명확히
    해당하지 않는 경우는 UNKNOWN으로 보존한다.

    stock과 symbol은 사용자가 특정 보유 종목을 지목한 경우에만 채운다.
    전체 보유 내역과 계좌 요약·분석 요청에서는 둘 다 생략할 수 있다.
    """

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    kind: PortfolioIntentKind
    origin_utterance: str = Field(min_length=1)
    stock: str | None = Field(default=None, min_length=1)
    symbol: str | None = Field(default=None, min_length=1)


class PortfolioState(TypedDict, total=False):
    """포트폴리오 하위 그래프가 GraphState에 추가로 기록하는 값."""

    portfolio_intent: PortfolioIntent | None


OrderIntentKind = Literal[
    "CREATE",
    "HISTORY",
    "ORDERABLE",
    "CANCEL",
    "MODIFY",
    "UNKNOWN",
]
OrderSide = Literal["BUY", "SELL"]
OrderType = Literal["LIMIT", "MARKET"]
OrderQuantity = PositiveInt | Literal["ALL"]
OrderHistoryStatus = Literal["ALL", "FILLED", "PENDING"]
OrderSlot = Literal["stock", "side", "quantity", "order_type", "price"]


class OrderIntent(BaseModel):
    """주문 기능에서 여러 턴에 걸쳐 채워 가는 구조화된 사용자 의도.

    CREATE는 승인안 생성, HISTORY는 체결·미체결 조회, ORDERABLE은 주문 가능
    수량 조회를 뜻한다. CANCEL과 MODIFY는 지원하지 않는 요청을 실행 가능한
    주문으로 오인하지 않도록 별도로 보존한다.

    주문 생성 필드는 일부만 채워진 상태도 허용한다. 필수 슬롯 확인과 업무 규칙
    검증은 후속 노드가 담당하며, 사용자가 말한 전량은 수량을 임의 계산하지 않고
    ``ALL``로 유지한다.
    """

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    kind: OrderIntentKind
    origin_utterance: str = Field(min_length=1)
    stock: str | None = Field(default=None, min_length=1)
    symbol: str | None = Field(default=None, min_length=1)
    side: OrderSide | None = None
    quantity: OrderQuantity | None = None
    order_type: OrderType | None = None
    price: PositiveInt | None = None
    history_days: PositiveInt | None = None
    history_status: OrderHistoryStatus | None = None


class OrderState(TypedDict, total=False):
    """주문 하위 그래프가 GraphState에 추가로 기록하는 값."""

    order_intent: OrderIntent | None
    order_missing_slots: tuple[OrderSlot, ...]


@dataclass(frozen=True)
class RequestContext:
    """한 번의 그래프 실행에만 유효한 MCP 호출 컨텍스트.

    체크포인트에 저장되는 state와 분리해 이전 사용자 정보가 다음 요청에
    섞이지 않도록 한다.
    """

    user_id: str
    env: Env
    trace_id: str


class GraphState(OrderState, PortfolioState, total=False):
    """노드 간에 공유되는 상태.

    messages는 add_messages 리듀서로 누적된다. 지금은 도구가 없지만,
    이후 ReAct 루프에서 도구 호출/결과가 이 리스트에 쌓이는 것을 전제로 한다.
    iteration은 루프가 폭주해 크레딧을 소진하는 것을 막기 위한 카운터다.

    user_id / env / trace_id 는 RequestContext에 두어 LLM과 체크포인트에서
    숨긴다. approval은 create_order_draft의 정상 응답을 프론트 계약으로
    전달하기 위한 값이다.
    """

    messages: Annotated[list[AnyMessage], add_messages]
    iteration: int
    route: Feature
    approval: OrderApproval | None
