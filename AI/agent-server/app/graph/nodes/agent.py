"""agent 노드 — LLM에 대화를 넘겨 응답을 받는다."""

from langchain_core.messages import SystemMessage

from app.clients.llm import get_llm
from app.graph.state import GraphState
from app.prompts.system import SYSTEM_PROMPT


async def agent_node(state: GraphState) -> dict:
    """시스템 프롬프트 + 누적 대화를 LLM에 전달하고 응답을 상태에 추가한다."""
    llm = get_llm()
    messages = [SystemMessage(content=SYSTEM_PROMPT), *state["messages"]]
    response = await llm.ainvoke(messages)

    return {
        "messages": [response],
        "iteration": state.get("iteration", 0) + 1,
    }
