"""기능별 agent 노드."""

from collections.abc import Sequence

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage
from langchain_core.tools import BaseTool

from app.clients.llm import get_llm
from app.clients.mcp import tools_for_order_intent
from app.config import get_settings
from app.graph.state import Feature, GraphState
from app.prompts.system import FEATURE_PROMPTS

ITERATION_LIMIT_REPLY = (
    "도구 호출 횟수 제한에 도달했습니다. 질문을 조금 더 구체적으로 말씀해 주세요."
)


def create_agent_node(feature: Feature, tools: Sequence[BaseTool]):
    """지정 기능의 Tool만 노출하는 agent 노드를 만든다."""
    prompt = FEATURE_PROMPTS[feature]
    feature_tools = list(tools)

    async def agent_node(state: GraphState) -> dict:
        llm = get_llm()
        model = llm.bind_tools(feature_tools) if feature_tools else llm
        messages = [SystemMessage(content=prompt), *state["messages"]]
        response = await model.ainvoke(messages)

        return {
            "messages": [response],
            "iteration": state.get("iteration", 0) + 1,
            "route": feature,
        }

    agent_node.__name__ = f"{feature}_agent_node"
    return agent_node


def create_order_agent_node(tools: Sequence[BaseTool]):
    """구조화된 주문 Intent에 맞춰 최소 Tool만 바인딩하는 노드를 만든다."""
    order_tools = list(tools)

    async def order_agent_node(state: GraphState) -> dict:
        intent = state.get("order_intent")
        selected_tools = tools_for_order_intent(
            order_tools,
            intent.kind if intent is not None else None,
        )
        llm = get_llm()
        model = llm.bind_tools(selected_tools) if selected_tools else llm
        messages = [SystemMessage(content=FEATURE_PROMPTS["order"]), *state["messages"]]
        response = await model.ainvoke(messages)

        return {
            "messages": [response],
            "iteration": state.get("iteration", 0) + 1,
            "route": "order",
        }

    return order_agent_node


async def finance_education_agent_node(state: GraphState) -> dict:
    """주식 기초 개념만 저비용 모델과 제한된 자연어 대화로 설명한다."""
    settings = get_settings()
    model = get_llm(settings.llm_model_utility)
    conversational_messages = [
        message
        for message in state["messages"]
        if isinstance(message, HumanMessage)
        or (isinstance(message, AIMessage) and not message.tool_calls and bool(message.text))
    ]
    messages = [
        SystemMessage(content=FEATURE_PROMPTS["finance_education"]),
        *conversational_messages[-8:],
    ]
    response = await model.ainvoke(messages)

    return {
        "messages": [response],
        "iteration": state.get("iteration", 0) + 1,
        "route": "finance_education",
    }


async def iteration_limit_node(state: GraphState) -> dict:
    """비용과 무한 루프를 막고 사용자에게 재질문을 요청한다."""
    return {"messages": [AIMessage(content=ITERATION_LIMIT_REPLY)]}


# 이전 단일 노드 import를 사용하는 코드와 테스트를 위한 호환 함수.
agent_node = create_agent_node("general", [])
