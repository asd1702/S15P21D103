"""그래프 실행 진입점.

전송 계층(HTTP·MQ)과 무관하다. 어떤 진입점이든 AgentRequest를 만들어
run()에 넘기고 AgentResult를 받는다.

그래프와 체크포인터는 프로세스당 한 번만 만들어 재사용한다.
"""

import asyncio
import logging
import uuid
from functools import lru_cache

from langchain_core.messages import HumanMessage
from langchain_core.runnables import RunnableConfig
from langgraph.checkpoint.memory import InMemorySaver
from langgraph.graph.state import CompiledStateGraph

from app.config import get_settings
from app.graph.builder import build_graph
from app.schemas import AgentRequest, AgentResult

logger = logging.getLogger(__name__)

# 타임아웃 예산(Java 20s > agent 15s > MCP 8s > KIS 2.5s)을 넘겼을 때
# 사용자에게 보여줄 문구.
TIMEOUT_REPLY = "요청 처리가 지연되어 중단했습니다. 잠시 후 다시 시도해 주세요."


@lru_cache
def get_compiled_graph() -> CompiledStateGraph:
    return build_graph(checkpointer=InMemorySaver())


async def run(request: AgentRequest) -> AgentResult:
    """사용자 메시지를 그래프에 흘리고 결과를 돌려준다.

    상위(Java)가 20s에서 끊으므로 그 안쪽인 15s에서 먼저 정리한다.
    """
    settings = get_settings()
    graph = get_compiled_graph()
    thread_id = request.thread_id or str(uuid.uuid4())

    graph_input = {
        "messages": [HumanMessage(content=request.message)],
        "iteration": 0,
        "user_id": request.user_id,
        "env": request.env,
        "trace_id": request.trace_id,
    }
    config: RunnableConfig = {
        "configurable": {"thread_id": thread_id},
        # 루프 폭주 시 크레딧을 지키기 위한 상한.
        "recursion_limit": settings.recursion_limit,
    }

    try:
        async with asyncio.timeout(settings.agent_timeout_seconds):
            result = await graph.ainvoke(graph_input, config=config)
    except TimeoutError:
        logger.warning(
            "agent timeout after %ss (trace_id=%s, thread_id=%s)",
            settings.agent_timeout_seconds,
            request.trace_id,
            thread_id,
        )
        return AgentResult(reply=TIMEOUT_REPLY, thread_id=thread_id)

    return AgentResult(
        reply=result["messages"][-1].text,
        thread_id=thread_id,
        # TODO(MCP 연동): create_order_draft 의 tool 결과에서 승인안을 뽑아 채운다.
        approval=None,
    )
