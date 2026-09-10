"""그래프 실행 진입점.

전송 계층(HTTP·MQ)과 무관하다. 어떤 진입점이든 AgentRequest를 만들어
run()에 넘기고 AgentResult를 받는다.

그래프와 체크포인터는 프로세스당 한 번만 만들어 재사용한다.
"""

import asyncio
import logging
import uuid

from langchain_core.messages import HumanMessage
from langchain_core.runnables import RunnableConfig
from langgraph.graph.state import CompiledStateGraph

from app.clients.mcp import (
    MCPToolContractError,
    MCPUnavailableError,
    load_mcp_tools,
    make_request_context,
)
from app.config import get_settings
from app.graph.builder import build_graph
from app.graph.state import GraphState, RequestContext
from app.schemas import AgentRequest, AgentResult
from app.services.sessions import get_session_manager

logger = logging.getLogger(__name__)

# 타임아웃 예산(Java 20s > agent 15s > MCP 8s > KIS 2.5s)을 넘겼을 때
# 사용자에게 보여줄 문구.
TIMEOUT_REPLY = "요청 처리가 지연되어 중단했습니다. 잠시 후 다시 시도해 주세요."
MCP_UNAVAILABLE_REPLY = "주식 조회 도구에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요."

_compiled_graph: CompiledStateGraph[GraphState, RequestContext, GraphState, GraphState] | None = (
    None
)
_graph_lock = asyncio.Lock()
_session_manager = get_session_manager()
_checkpointer = _session_manager.checkpointer


async def get_compiled_graph() -> CompiledStateGraph[
    GraphState, RequestContext, GraphState, GraphState
]:
    """MCP tools/list 결과로 그래프를 한 번만 조립한다."""
    global _compiled_graph
    if _compiled_graph is not None:
        return _compiled_graph

    async with _graph_lock:
        if _compiled_graph is None:
            tools = await load_mcp_tools()
            _compiled_graph = build_graph(tools, checkpointer=_checkpointer)
    return _compiled_graph


async def run(request: AgentRequest) -> AgentResult:
    """사용자 메시지를 그래프에 흘리고 결과를 돌려준다.

    상위(Java)가 20s에서 끊으므로 그 안쪽인 15s에서 먼저 정리한다.
    """
    settings = get_settings()
    thread_id = request.thread_id or str(uuid.uuid4())

    graph_input: GraphState = {
        "messages": [HumanMessage(content=request.message)],
        "iteration": 0,
        # 체크포인터에 남은 이전 턴의 승인안을 이번 응답에 재사용하지 않는다.
        "approval": None,
    }
    context = make_request_context(request.user_id, request.env, request.trace_id)
    config: RunnableConfig = {
        "configurable": {"thread_id": thread_id},
        # 루프 폭주 시 크레딧을 지키기 위한 상한.
        "recursion_limit": settings.recursion_limit,
    }

    try:
        async with _session_manager.exclusive(thread_id):
            async with asyncio.timeout(settings.agent_timeout_seconds):
                graph = await get_compiled_graph()
                result = await graph.ainvoke(graph_input, config=config, context=context)
    except TimeoutError:
        logger.warning(
            "agent timeout after %ss (trace_id=%s, thread_id=%s)",
            settings.agent_timeout_seconds,
            request.trace_id,
            thread_id,
        )
        return AgentResult(reply=TIMEOUT_REPLY, thread_id=thread_id)
    except (MCPUnavailableError, MCPToolContractError):
        logger.exception("MCP integration failed (trace_id=%s)", request.trace_id)
        return AgentResult(reply=MCP_UNAVAILABLE_REPLY, thread_id=thread_id)

    return AgentResult(
        reply=result["messages"][-1].text,
        thread_id=thread_id,
        approval=result.get("approval"),
    )
