"""그래프 실행 진입점.

그래프와 체크포인터는 프로세스당 한 번만 만들어 재사용한다.
"""

from functools import lru_cache

from langchain_core.messages import HumanMessage
from langgraph.checkpoint.memory import InMemorySaver
from langgraph.graph.state import CompiledStateGraph

from app.config import get_settings
from app.graph.builder import build_graph


@lru_cache
def get_compiled_graph() -> CompiledStateGraph:
    return build_graph(checkpointer=InMemorySaver())


async def run(message: str, thread_id: str) -> str:
    """사용자 메시지를 그래프에 흘리고 최종 응답 텍스트를 돌려준다."""
    settings = get_settings()
    graph = get_compiled_graph()

    result = await graph.ainvoke(
        {"messages": [HumanMessage(content=message)], "iteration": 0},
        config={
            "configurable": {"thread_id": thread_id},
            # 루프 폭주 시 크레딧을 지키기 위한 상한.
            "recursion_limit": settings.recursion_limit,
        },
    )

    return result["messages"][-1].text
