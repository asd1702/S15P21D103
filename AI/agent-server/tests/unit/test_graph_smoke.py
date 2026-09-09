"""기능별 그래프 구조와 Tool 루프 테스트."""

from langchain_core.messages import AIMessage, HumanMessage
from langchain_core.tools import tool
from langgraph.checkpoint.memory import InMemorySaver

from app.graph.builder import build_graph
from app.graph.state import OrderIntent, RequestContext


class FakeLLM:
    def __init__(self, replies: list[AIMessage] | None = None):
        self.replies = replies or [AIMessage(content="pong")]
        self.calls: list[list] = []
        self.bound_tool_names: list[str] = []

    def bind_tools(self, tools):
        self.bound_tool_names = [item.name for item in tools]
        return self

    async def ainvoke(self, messages, **kwargs):
        self.calls.append(messages)
        return self.replies.pop(0)


async def general_router(state):
    return {"route": "general"}


async def stock_router(state):
    return {"route": "stock_analysis"}


async def order_router(state):
    return {"route": "order"}


def request_context():
    return RequestContext(user_id="u1", env="demo", trace_id="trace-1")


def test_graph_compiles_with_feature_nodes():
    graph = build_graph(router=general_router)
    nodes = graph.get_graph().nodes

    assert {
        "router",
        "general_agent",
        "order_agent",
        "order_tools",
        "stock_analysis_agent",
        "stock_analysis_tools",
        "portfolio_agent",
        "portfolio_tools",
        "insight_agent",
        "insight_tools",
        "capture_order_approval",
        "iteration_limit",
    } <= set(nodes)


async def test_general_graph_appends_response(monkeypatch):
    fake = FakeLLM()
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph(router=general_router)
    result = await graph.ainvoke(
        {"messages": [HumanMessage(content="안녕")], "iteration": 0},
        context=request_context(),
    )

    assert result["messages"][-1].text == "pong"
    assert result["iteration"] == 1
    assert result["route"] == "general"
    assert fake.calls[0][0].type == "system"


async def test_feature_agent_calls_only_bound_tool_and_returns_to_agent(monkeypatch):
    @tool
    def get_stock_quote(symbol: str) -> dict:
        """현재 주가를 조회한다."""
        return {"ok": True, "data": {"symbol": symbol, "price": 1000}}

    fake = FakeLLM(
        [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "get_stock_quote",
                        "args": {"symbol": "005930"},
                        "id": "call-1",
                        "type": "tool_call",
                    }
                ],
            ),
            AIMessage(content="현재가는 1,000원입니다."),
        ]
    )
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph([get_stock_quote], router=stock_router)
    result = await graph.ainvoke(
        {"messages": [HumanMessage(content="삼성전자 얼마야?")], "iteration": 0},
        context=request_context(),
    )

    assert result["messages"][-1].text == "현재가는 1,000원입니다."
    assert fake.bound_tool_names == ["get_stock_quote"]
    assert result["iteration"] == 2


async def test_order_tool_result_is_captured_as_approval(monkeypatch):
    @tool
    def create_order_draft(symbol: str, qty: int) -> dict:
        """주문 승인안을 만든다."""
        return {
            "ok": True,
            "data": {
                "approvalId": "approval-1",
                "env": "demo",
                "symbol": symbol,
                "name": "삼성전자",
                "side": "BUY",
                "qty": qty,
                "orderType": "LIMIT",
                "price": 1000,
                "estimatedAmount": 1000,
                "expiresAt": "2026-09-07T12:03:00+09:00",
            },
        }

    fake = FakeLLM(
        [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "create_order_draft",
                        "args": {"symbol": "005930", "qty": 1},
                        "id": "call-1",
                        "type": "tool_call",
                    }
                ],
            ),
            AIMessage(content="주문 승인안을 만들었습니다."),
        ]
    )
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph([create_order_draft], router=order_router)
    result = await graph.ainvoke(
        {
            "messages": [HumanMessage(content="삼성전자 1주를 1000원에 매수해줘")],
            "iteration": 0,
            "approval": None,
        },
        context=request_context(),
    )

    assert result["approval"].approval_id == "approval-1"
    assert result["approval"].order_type == "LIMIT"
    assert result["messages"][-1].text == "주문 승인안을 만들었습니다."


async def test_order_agent_binds_tools_for_structured_intent(monkeypatch):
    @tool
    def create_order_draft(symbol: str) -> dict:
        """주문 승인안을 만든다."""
        return {"ok": True, "data": {"symbol": symbol}}

    @tool
    def get_order_history() -> dict:
        """주문 내역을 조회한다."""
        return {"ok": True, "data": {"orders": []}}

    fake = FakeLLM([AIMessage(content="주문 내역이 없습니다.")])
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph([create_order_draft, get_order_history], router=order_router)
    await graph.ainvoke(
        {
            "messages": [HumanMessage(content="오늘 주문 내역 보여줘")],
            "iteration": 0,
            "order_intent": OrderIntent(
                kind="HISTORY",
                origin_utterance="오늘 주문 내역 보여줘",
            ),
        },
        context=request_context(),
    )

    assert fake.bound_tool_names == ["get_order_history"]


async def test_checkpointer_keeps_thread_history(monkeypatch):
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: FakeLLM())

    graph = build_graph(checkpointer=InMemorySaver(), router=general_router)
    config = {"configurable": {"thread_id": "t1"}}

    first_input = {"messages": [HumanMessage(content="첫 번째")], "iteration": 0}
    await graph.ainvoke(first_input, config=config, context=request_context())
    second = await graph.ainvoke(
        {"messages": [HumanMessage(content="두 번째")], "iteration": 0},
        config=config,
        context=request_context(),
    )

    assert len(second["messages"]) == 4
