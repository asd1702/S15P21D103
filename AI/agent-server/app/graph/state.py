"""그래프 상태와 요청별 런타임 컨텍스트."""

from dataclasses import dataclass
from typing import Annotated, Literal, TypedDict

from langchain_core.messages import AnyMessage
from langgraph.graph.message import add_messages

from app.schemas import Env, OrderApproval

Feature = Literal["general", "order", "stock_analysis", "portfolio", "insight"]


@dataclass(frozen=True)
class RequestContext:
    """한 번의 그래프 실행에만 유효한 MCP 호출 컨텍스트.

    체크포인트에 저장되는 state와 분리해 이전 사용자 정보가 다음 요청에
    섞이지 않도록 한다.
    """

    user_id: str
    env: Env
    trace_id: str


class GraphState(TypedDict, total=False):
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
