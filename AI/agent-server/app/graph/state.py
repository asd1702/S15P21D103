"""그래프 공유 상태."""

from typing import Annotated, TypedDict

from langchain_core.messages import AnyMessage
from langgraph.graph.message import add_messages


class GraphState(TypedDict, total=False):
    """노드 간에 공유되는 상태.

    messages는 add_messages 리듀서로 누적된다. 지금은 도구가 없지만,
    이후 ReAct 루프에서 도구 호출/결과가 이 리스트에 쌓이는 것을 전제로 한다.
    iteration은 루프가 폭주해 크레딧을 소진하는 것을 막기 위한 카운터다.
    """

    messages: Annotated[list[AnyMessage], add_messages]
    iteration: int
