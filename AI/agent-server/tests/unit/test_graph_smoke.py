"""기능별 그래프 구조와 Tool 루프 테스트."""

from typing import Literal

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


def guardrail_for(intent: OrderIntent):
    async def guardrail_node(state):
        return {"order_intent": intent, "order_missing_slots": ()}

    return guardrail_node


def test_graph_compiles_with_feature_nodes():
    graph = build_graph(router=general_router)
    nodes = graph.get_graph().nodes

    assert {
        "router",
        "general_agent",
        "order_agent",
        "order_guardrail",
        "order_guardrail_reply",
        "order_tools",
        "stock_analysis_agent",
        "stock_analysis_tools",
        "portfolio_agent",
        "portfolio_tools",
        "insight_agent",
        "insight_tools",
        "capture_order_approval",
        "order_confirmation",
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


async def test_order_guardrail_stops_incomplete_order_before_agent(monkeypatch):
    intent = OrderIntent(
        kind="CREATE",
        origin_utterance="삼성전자 매수해줘",
        stock="삼성전자",
        side="BUY",
    )

    async def incomplete_order_guardrail(state):
        return {
            "order_intent": intent,
            "order_missing_slots": ("quantity", "order_type"),
        }

    fake = FakeLLM()
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)
    graph = build_graph(router=order_router, order_guardrail=incomplete_order_guardrail)

    result = await graph.ainvoke(
        {"messages": [HumanMessage(content="삼성전자 매수해줘")], "iteration": 0},
        context=request_context(),
    )

    assert result["messages"][-1].text == (
        "주문을 준비하려면 다음 정보를 말씀해 주세요: 수량, 주문 유형(지정가·시장가)."
    )
    assert fake.calls == []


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
        ]
    )
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph(
        [create_order_draft],
        router=order_router,
        order_guardrail=guardrail_for(
            OrderIntent(
                kind="CREATE",
                origin_utterance="삼성전자 1주를 1000원에 매수해줘",
                stock="삼성전자",
                side="BUY",
                quantity=1,
                order_type="LIMIT",
                price=1000,
            )
        ),
    )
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
    assert result["messages"][-1].text == (
        "삼성전자 1주를 1,000원 지정가로 매수하는 주문을 준비했습니다. "
        "내용을 확인한 뒤 승인해 주세요."
    )
    assert len(fake.calls) == 1


async def test_failed_order_draft_returns_to_agent_without_confirmation(monkeypatch):
    @tool
    def create_order_draft(symbol: str, qty: int) -> dict:
        """주문 승인안을 만든다."""
        return {
            "ok": False,
            "error": {
                "code": "INSUFFICIENT_FUNDS",
                "message": "주문 가능 금액이 부족합니다.",
            },
        }

    fake = FakeLLM(
        [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "create_order_draft",
                        "args": {"symbol": "005930", "qty": 10},
                        "id": "call-failed-order",
                        "type": "tool_call",
                    }
                ],
            ),
            AIMessage(content="주문 가능 금액이 부족합니다."),
        ]
    )
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph(
        [create_order_draft],
        router=order_router,
        order_guardrail=guardrail_for(
            OrderIntent(
                kind="CREATE",
                origin_utterance="삼성전자 10주 매수해줘",
                stock="삼성전자",
                side="BUY",
                quantity=10,
                order_type="MARKET",
            )
        ),
    )
    result = await graph.ainvoke(
        {
            "messages": [HumanMessage(content="삼성전자 10주 매수해줘")],
            "iteration": 0,
            "approval": None,
        },
        context=request_context(),
    )

    assert result.get("approval") is None
    assert result["messages"][-1].text == "주문 가능 금액이 부족합니다."
    assert len(fake.calls) == 2


async def test_full_sell_uses_flag_without_all_qty_and_captures_approval(monkeypatch):
    captured_args = None

    @tool
    def create_order_draft(
        symbol: str,
        side: Literal["BUY", "SELL"],
        qty: int | None = None,
        full_sell: bool = False,
        order_type: Literal["LIMIT", "MARKET"] = "LIMIT",
        price: int | None = None,
        origin_utterance: str = "",
    ) -> dict:
        """주문 승인안을 만든다."""
        nonlocal captured_args
        captured_args = {
            "symbol": symbol,
            "side": side,
            "qty": qty,
            "full_sell": full_sell,
            "order_type": order_type,
            "price": price,
            "origin_utterance": origin_utterance,
        }
        return {
            "ok": True,
            "data": {
                "approvalId": "approval-full-sell",
                "env": "demo",
                "symbol": symbol,
                "name": "삼성전자",
                "side": side,
                # 실제 수량은 MCP가 sellableQty로 확정한다.
                "qty": 8,
                "orderType": order_type,
                "price": price,
                "estimatedAmount": 8000,
                "isFullSell": full_sell,
                "expiresAt": "2026-09-07T12:03:00+09:00",
                "warnings": ["보유 종목 전량(8주)을 매도합니다."],
            },
        }

    utterance = "삼성전자 보유분 다 1000원 지정가로 팔아줘"
    fake = FakeLLM(
        [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "create_order_draft",
                        "args": {
                            "symbol": "005930",
                            "side": "SELL",
                            "full_sell": True,
                            "order_type": "LIMIT",
                            "price": 1000,
                            "origin_utterance": utterance,
                        },
                        "id": "call-full-sell",
                        "type": "tool_call",
                    }
                ],
            ),
        ]
    )
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph(
        [create_order_draft],
        router=order_router,
        order_guardrail=guardrail_for(
            OrderIntent(
                kind="CREATE",
                origin_utterance=utterance,
                stock="삼성전자",
                side="SELL",
                quantity="ALL",
                order_type="LIMIT",
                price=1000,
            )
        ),
    )
    result = await graph.ainvoke(
        {
            "messages": [HumanMessage(content=utterance)],
            "iteration": 0,
            "approval": None,
        },
        context=request_context(),
    )

    assert captured_args == {
        "symbol": "005930",
        "side": "SELL",
        "qty": None,
        "full_sell": True,
        "order_type": "LIMIT",
        "price": 1000,
        "origin_utterance": utterance,
    }
    assert result["approval"].qty == 8
    assert result["approval"].is_full_sell is True
    assert result["approval"].warnings == ["보유 종목 전량(8주)을 매도합니다."]
    assert result["messages"][-1].text == (
        "보유 중인 삼성전자 8주를 1,000원 지정가로 전량 매도하는 주문을 "
        "준비했습니다. 내용을 확인한 뒤 승인해 주세요."
    )
    assert len(fake.calls) == 1
    system_prompt = fake.calls[0][0].text
    assert 'side="SELL", full_sell=true' in system_prompt
    assert 'qty="ALL"은 유효한 Tool 인자가 아닙니다.' in system_prompt
    assert "전량 매수는 지원하지 않으므로" in system_prompt


async def test_order_agent_binds_tools_for_structured_intent(monkeypatch):
    @tool
    def create_order_draft(symbol: str) -> dict:
        """주문 승인안을 만든다."""
        return {"ok": True, "data": {"symbol": symbol}}

    @tool
    def get_order_history() -> dict:
        """주문 내역을 조회한다."""
        return {"ok": True, "data": {"orders": []}}

    fake = FakeLLM(
        [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "get_order_history",
                        "args": {},
                        "id": "call-history",
                        "type": "tool_call",
                    }
                ],
            ),
            AIMessage(content="주문 내역이 없습니다."),
        ]
    )
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph(
        [create_order_draft, get_order_history],
        router=order_router,
        order_guardrail=guardrail_for(
            OrderIntent(
                kind="HISTORY",
                origin_utterance="오늘 주문 내역 보여줘",
            )
        ),
    )
    result = await graph.ainvoke(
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
    assert result["messages"][-1].text == "주문 내역이 없습니다."
    assert len(fake.calls) == 2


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
