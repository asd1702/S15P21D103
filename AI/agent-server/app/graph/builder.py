"""기능별 LangGraph와 MCP Tool ReAct 루프 조립."""

from collections.abc import Callable, Sequence
from functools import partial
from typing import Any

from langchain_core.messages import AIMessage
from langchain_core.tools import BaseTool
from langgraph.graph import END, START, StateGraph
from langgraph.graph.state import CompiledStateGraph
from langgraph.prebuilt import ToolNode

from app.clients.mcp import tools_by_feature
from app.config import get_settings
from app.graph.nodes.agent import create_agent_node, create_order_agent_node, iteration_limit_node
from app.graph.nodes.approval import capture_order_approval
from app.graph.nodes.confirmation import order_confirmation_node
from app.graph.nodes.guardrail import (
    order_guardrail_node,
    order_guardrail_reply_node,
    should_block_order,
)
from app.graph.nodes.news_error import guard_news_entry, guard_news_node
from app.graph.nodes.news_filter import news_filter_node
from app.graph.nodes.news_guardrail import (
    news_guardrail_node,
    news_guardrail_reply_node,
    should_block_news,
)
from app.graph.nodes.news_impact import news_impact_node
from app.graph.nodes.news_render import news_render_node
from app.graph.nodes.news_search import news_search_node
from app.graph.nodes.news_summary import news_summary_node
from app.graph.nodes.portfolio import (
    portfolio_guardrail_node,
    portfolio_guardrail_reply_node,
    portfolio_result_guardrail_node,
    portfolio_tool_call_node,
    should_block_portfolio,
)
from app.graph.nodes.router import route_node
from app.graph.state import Feature, GraphState, RequestContext

# 포트폴리오와 뉴스는 Intent 확정 뒤 정해진 노드 순서로 처리하므로 ReAct 루프에서 제외한다.
_REACT_FEATURES: tuple[Feature, ...] = ("order", "stock_analysis", "insight")


def _route_to_agent(state: GraphState) -> str:
    if state["route"] == "order":
        return "order_guardrail"
    if state["route"] == "portfolio":
        return "portfolio_guardrail"
    if state["route"] == "news":
        return "news_guardrail"
    return f"{state['route']}_agent"


def _after_news_summary(state: GraphState) -> str:
    """영향 분석 요청일 때만 추가 LLM 호출 노드를 거친다."""
    if state.get("news_error") is not None:
        return "news_render"
    intent = state.get("news_intent")
    if intent is not None and intent.kind == "IMPACT_ANALYSIS":
        return "news_impact"
    return "news_render"


def _after_agent(feature: Feature, max_iterations: int, state: GraphState) -> str:
    last_message = state["messages"][-1]
    has_tool_calls = isinstance(last_message, AIMessage) and bool(last_message.tool_calls)
    if not has_tool_calls:
        return END
    if state.get("iteration", 0) >= max_iterations:
        return "iteration_limit"
    return f"{feature}_tools"


def _after_order_approval(state: GraphState) -> str:
    """승인안 생성 성공 시 결정적 확인 응답으로, 그 외에는 Agent로 보낸다."""
    return "order_confirmation" if state.get("approval") is not None else "order_agent"


def build_graph(
    tools: Sequence[BaseTool] = (),
    checkpointer: Any = None,
    *,
    router: Callable = route_node,
    order_guardrail: Callable = order_guardrail_node,
    portfolio_guardrail: Callable = portfolio_guardrail_node,
    news_guardrail: Callable = news_guardrail_node,
    max_iterations: int | None = None,
) -> CompiledStateGraph[GraphState, RequestContext, GraphState, GraphState]:
    """MCP Tool을 기능별로 제한하고 그래프를 컴파일한다."""
    max_iterations = max_iterations or get_settings().max_iterations
    grouped_tools = tools_by_feature(tools)
    graph = StateGraph(GraphState, context_schema=RequestContext)

    graph.add_node("router", router)
    graph.add_node("general_agent", create_agent_node("general", []))
    graph.add_node("iteration_limit", iteration_limit_node)

    graph.add_node("order_agent", create_order_agent_node(grouped_tools["order"]))
    graph.add_node("order_tools", ToolNode(grouped_tools["order"]))
    graph.add_node("order_guardrail", order_guardrail)
    graph.add_node("order_guardrail_reply", order_guardrail_reply_node)

    graph.add_node("portfolio_guardrail", portfolio_guardrail)
    graph.add_node("portfolio_guardrail_reply", portfolio_guardrail_reply_node)
    graph.add_node("portfolio_tool_call", portfolio_tool_call_node)
    graph.add_node("portfolio_tools", ToolNode(grouped_tools["portfolio"]))
    graph.add_node("portfolio_result_guardrail", portfolio_result_guardrail_node)

    for feature in ("stock_analysis", "insight"):
        graph.add_node(
            f"{feature}_agent",
            create_agent_node(feature, grouped_tools[feature]),
        )
        graph.add_node(f"{feature}_tools", ToolNode(grouped_tools[feature]))

    graph.add_node("news_guardrail", guard_news_entry(news_guardrail))
    graph.add_node("news_guardrail_reply", news_guardrail_reply_node)
    graph.add_node("news_search", guard_news_node(news_search_node))
    graph.add_node("news_filter", guard_news_node(news_filter_node))
    graph.add_node("news_summary", guard_news_node(news_summary_node))
    graph.add_node("news_impact", guard_news_node(news_impact_node))
    graph.add_node("news_render", news_render_node)

    graph.add_node("capture_order_approval", capture_order_approval)
    graph.add_node("order_confirmation", order_confirmation_node)

    graph.add_edge(START, "router")
    graph.add_conditional_edges(
        "router",
        _route_to_agent,
        {
            "general_agent": "general_agent",
            "order_guardrail": "order_guardrail",
            **{
                f"{feature}_agent": f"{feature}_agent"
                for feature in ("stock_analysis", "insight")
            },
            "portfolio_guardrail": "portfolio_guardrail",
            "news_guardrail": "news_guardrail",
        },
    )
    graph.add_edge("general_agent", END)
    graph.add_conditional_edges(
        "order_guardrail",
        should_block_order,
        {
            True: "order_guardrail_reply",
            False: "order_agent",
        },
    )
    graph.add_edge("order_guardrail_reply", END)

    graph.add_conditional_edges(
        "portfolio_guardrail",
        should_block_portfolio,
        {
            True: "portfolio_guardrail_reply",
            False: "portfolio_tool_call",
        },
    )
    graph.add_edge("portfolio_guardrail_reply", END)
    graph.add_edge("portfolio_tool_call", "portfolio_tools")
    graph.add_edge("portfolio_tools", "portfolio_result_guardrail")
    graph.add_edge("portfolio_result_guardrail", END)

    graph.add_conditional_edges(
        "news_guardrail",
        should_block_news,
        {
            True: "news_guardrail_reply",
            False: "news_search",
        },
    )
    graph.add_edge("news_guardrail_reply", END)
    graph.add_edge("news_search", "news_filter")
    graph.add_edge("news_filter", "news_summary")
    graph.add_conditional_edges(
        "news_summary",
        _after_news_summary,
        {
            "news_impact": "news_impact",
            "news_render": "news_render",
        },
    )
    graph.add_edge("news_impact", "news_render")
    graph.add_edge("news_render", END)

    for feature in _REACT_FEATURES:
        agent_name = f"{feature}_agent"
        tool_name = f"{feature}_tools"
        graph.add_conditional_edges(
            agent_name,
            partial(_after_agent, feature, max_iterations),
            {
                tool_name: tool_name,
                "iteration_limit": "iteration_limit",
                END: END,
            },
        )

    graph.add_edge("order_tools", "capture_order_approval")
    graph.add_conditional_edges(
        "capture_order_approval",
        _after_order_approval,
        {
            "order_confirmation": "order_confirmation",
            "order_agent": "order_agent",
        },
    )
    graph.add_edge("order_confirmation", END)
    for feature in ("stock_analysis", "insight"):
        graph.add_edge(f"{feature}_tools", f"{feature}_agent")

    graph.add_edge("iteration_limit", END)
    return graph.compile(checkpointer=checkpointer)
