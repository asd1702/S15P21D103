"""MQ 경계부터 주문 LangGraph까지의 통합·장애 시나리오."""

import asyncio
from collections import deque
from uuid import uuid4

from langchain_core.messages import AIMessage
from langchain_core.tools import tool

from app.clients.mcp import MCPUnavailableError
from app.graph.builder import build_graph
from app.graph.nodes.agent import ITERATION_LIMIT_REPLY
from app.graph.nodes.order_guardrail import UNSUPPORTED_FULL_BUY_REPLY
from app.graph.state import OrderIntent
from app.mq.handler import MQRoute, handle_message
from app.services import orchestrator
from app.services.sessions import InMemorySessionManager


class StructuredInvoker:
    """라우터와 Guardrail의 구조화 출력을 순서대로 반환한다."""

    def __init__(self, replies: deque, calls: list[list]):
        self.replies = replies
        self.calls = calls

    async def ainvoke(self, messages):
        self.calls.append(messages)
        return self.replies.popleft()


class ScenarioLLM:
    """실제 그래프 배선을 결정적으로 통과시키는 시나리오 LLM."""

    def __init__(self, *, routes, intents, agent_replies):
        self.routes = deque(routes)
        self.intents = deque(intents)
        self.agent_replies = deque(agent_replies)
        self.route_calls: list[list] = []
        self.intent_calls: list[list] = []
        self.agent_calls: list[list] = []
        self.bound_tool_names: list[list[str]] = []

    def with_structured_output(self, schema):
        if schema.__name__ == "RouteDecision":
            return StructuredInvoker(self.routes, self.route_calls)
        if schema is OrderIntent:
            return StructuredInvoker(self.intents, self.intent_calls)
        raise AssertionError(f"예상하지 못한 구조화 출력 타입: {schema}")

    def bind_tools(self, tools):
        self.bound_tool_names.append([item.name for item in tools])
        return self

    async def ainvoke(self, messages):
        self.agent_calls.append(messages)
        return self.agent_replies.popleft()


def mq_request(
    message: str,
    *,
    request_id: str | None = None,
    chat_id: str = "chat-integration",
    thread_id: str = "thread-integration",
) -> dict:
    return {
        "schemaVersion": "0.1.0",
        "requestId": request_id or str(uuid4()),
        "correlationId": request_id or str(uuid4()),
        "traceId": str(uuid4()),
        "issuedAt": "2026-09-10T00:00:00Z",
        "attempt": 1,
        "session": {
            "userId": "integration-user",
            "chatId": chat_id,
            "threadId": thread_id,
            "env": "demo",
        },
        "payload": {"message": message},
    }


def install_real_graph(monkeypatch, llm: ScenarioLLM, tools=()):
    """실제 그래프와 격리된 세션 관리자를 MQ/오케스트레이터에 연결한다."""
    manager = InMemorySessionManager()
    graph = build_graph(tools, checkpointer=manager.checkpointer)

    monkeypatch.setattr("app.graph.nodes.router.get_llm", lambda *args, **kwargs: llm)
    monkeypatch.setattr("app.graph.nodes.order_guardrail.get_llm", lambda *args, **kwargs: llm)
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *args, **kwargs: llm)
    monkeypatch.setattr(orchestrator, "_session_manager", manager)

    async def get_graph():
        return graph

    monkeypatch.setattr(orchestrator, "get_compiled_graph", get_graph)
    return manager


def install_graph(monkeypatch, graph):
    """장애용 그래프를 실제 오케스트레이터와 MQ 경계에 연결한다."""
    manager = InMemorySessionManager()
    monkeypatch.setattr(orchestrator, "_session_manager", manager)

    async def get_graph():
        return graph

    monkeypatch.setattr(orchestrator, "get_compiled_graph", get_graph)
    return manager


async def test_all_sell_runs_from_mq_envelope_to_confirmation(monkeypatch):
    captured_args = None

    @tool
    def create_order_draft(
        symbol: str,
        side: str,
        full_sell: bool,
        order_type: str,
        price: int,
        origin_utterance: str,
    ) -> dict:
        """테스트용 주문 승인안을 만든다."""
        nonlocal captured_args
        captured_args = {
            "symbol": symbol,
            "side": side,
            "full_sell": full_sell,
            "order_type": order_type,
            "price": price,
            "origin_utterance": origin_utterance,
        }
        return {
            "ok": True,
            "data": {
                "approvalId": "approval-all-sell",
                "env": "demo",
                "symbol": symbol,
                "name": "삼성전자",
                "side": "SELL",
                "qty": 8,
                "orderType": "LIMIT",
                "price": price,
                "estimatedAmount": 560_000,
                "isFullSell": True,
                "expiresAt": "2026-09-10T09:03:00+09:00",
                "warnings": ["보유 종목 전량(8주)을 매도합니다."],
            },
        }

    utterance = "삼성전자 보유분 다 7만원 지정가로 팔아줘"
    llm = ScenarioLLM(
        routes=[{"route": "order"}],
        intents=[
            OrderIntent(
                kind="CREATE",
                origin_utterance=utterance,
                stock="삼성전자",
                symbol="005930",
                side="SELL",
                quantity="ALL",
                order_type="LIMIT",
                price=70_000,
            )
        ],
        agent_replies=[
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
                            "price": 70_000,
                            "origin_utterance": utterance,
                        },
                        "id": "call-all-sell",
                        "type": "tool_call",
                    }
                ],
            )
        ],
    )
    manager = install_real_graph(monkeypatch, llm, [create_order_draft])

    outcome = await handle_message(mq_request(utterance), session_manager=manager)

    assert outcome.route is MQRoute.RESPOND
    assert outcome.response is not None
    assert outcome.response.status == "ok"
    assert outcome.response.result.reply == (
        "보유 중인 삼성전자 8주를 70,000원 지정가로 전량 매도하는 주문을 "
        "준비했습니다. 내용을 확인한 뒤 승인해 주세요."
    )
    assert outcome.response.result.approval.approval_id == "approval-all-sell"
    assert outcome.response.result.approval.is_full_sell is True
    assert outcome.response.result.approval.warnings == [
        "보유 종목 전량(8주)을 매도합니다."
    ]
    assert captured_args == {
        "symbol": "005930",
        "side": "SELL",
        "full_sell": True,
        "order_type": "LIMIT",
        "price": 70_000,
        "origin_utterance": utterance,
    }
    assert llm.bound_tool_names == [["create_order_draft"]]


async def test_unsupported_all_buy_is_blocked_before_tool_execution(monkeypatch):
    utterance = "살 수 있는 만큼 전부 삼성전자 시장가로 사줘"
    llm = ScenarioLLM(
        routes=[{"route": "order"}],
        intents=[
            OrderIntent(
                kind="CREATE",
                origin_utterance=utterance,
                stock="삼성전자",
                side="BUY",
                quantity="ALL",
                order_type="MARKET",
            )
        ],
        agent_replies=[],
    )
    manager = install_real_graph(monkeypatch, llm)

    outcome = await handle_message(mq_request(utterance), session_manager=manager)

    assert outcome.response is not None
    assert outcome.response.status == "ok"
    assert outcome.response.result.reply == UNSUPPORTED_FULL_BUY_REPLY
    assert outcome.response.result.approval is None
    assert llm.agent_calls == []
    assert llm.bound_tool_names == []


async def test_failed_order_tool_returns_safe_reply_without_approval(monkeypatch):
    @tool
    def create_order_draft(symbol: str, qty: int) -> dict:
        """항상 잔액 부족을 반환한다."""
        return {
            "ok": False,
            "error": {
                "code": "INSUFFICIENT_FUNDS",
                "message": "주문 가능 금액이 부족합니다.",
            },
        }

    utterance = "삼성전자 100주 시장가로 사줘"
    llm = ScenarioLLM(
        routes=[{"route": "order"}],
        intents=[
            OrderIntent(
                kind="CREATE",
                origin_utterance=utterance,
                stock="삼성전자",
                side="BUY",
                quantity=100,
                order_type="MARKET",
            )
        ],
        agent_replies=[
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "create_order_draft",
                        "args": {"symbol": "005930", "qty": 100},
                        "id": "call-insufficient-funds",
                        "type": "tool_call",
                    }
                ],
            ),
            AIMessage(content="주문 가능 금액이 부족합니다."),
        ],
    )
    manager = install_real_graph(monkeypatch, llm, [create_order_draft])

    outcome = await handle_message(mq_request(utterance), session_manager=manager)

    assert outcome.response is not None
    assert outcome.response.status == "ok"
    assert outcome.response.result.reply == "주문 가능 금액이 부족합니다."
    assert outcome.response.result.approval is None
    assert len(llm.agent_calls) == 2


async def test_checkpoint_carries_first_turn_into_completed_follow_up(monkeypatch):
    @tool
    def create_order_draft(symbol: str, qty: int) -> dict:
        """후속 발화에서 완성된 주문 승인안을 만든다."""
        return {
            "ok": True,
            "data": {
                "approvalId": "approval-follow-up",
                "env": "demo",
                "symbol": symbol,
                "name": "삼성전자",
                "side": "BUY",
                "qty": qty,
                "orderType": "MARKET",
                "price": None,
                "estimatedAmount": 70_000,
                "expiresAt": "2026-09-10T09:03:00+09:00",
            },
        }

    first_utterance = "삼성전자 매수해줘"
    second_utterance = "1주 시장가로"
    llm = ScenarioLLM(
        routes=[{"route": "order"}, {"route": "order"}],
        intents=[
            OrderIntent(
                kind="CREATE",
                origin_utterance=first_utterance,
                stock="삼성전자",
                side="BUY",
            ),
            OrderIntent(
                kind="CREATE",
                origin_utterance=second_utterance,
                stock="삼성전자",
                symbol="005930",
                side="BUY",
                quantity=1,
                order_type="MARKET",
            ),
        ],
        agent_replies=[
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "create_order_draft",
                        "args": {"symbol": "005930", "qty": 1},
                        "id": "call-follow-up",
                        "type": "tool_call",
                    }
                ],
            )
        ],
    )
    manager = install_real_graph(monkeypatch, llm, [create_order_draft])

    first = await handle_message(
        mq_request(first_utterance, request_id=str(uuid4())),
        session_manager=manager,
    )
    second = await handle_message(
        mq_request(second_utterance, request_id=str(uuid4())),
        session_manager=manager,
    )

    assert first.response.result.reply == (
        "주문을 준비하려면 다음 정보를 말씀해 주세요: 수량, 주문 유형(지정가·시장가)."
    )
    assert second.response.result.approval.approval_id == "approval-follow-up"
    second_guardrail_messages = llm.intent_calls[1]
    conversation_text = [
        item.text for item in second_guardrail_messages[1:] if hasattr(item, "text")
    ]
    assert first_utterance in conversation_text
    assert first.response.result.reply in conversation_text
    assert second_utterance in conversation_text


async def test_mcp_startup_failure_is_normal_reply_across_mq_boundary(monkeypatch):
    manager = InMemorySessionManager()
    monkeypatch.setattr(orchestrator, "_session_manager", manager)

    async def fail_to_build_graph():
        raise MCPUnavailableError("MCP offline")

    monkeypatch.setattr(orchestrator, "get_compiled_graph", fail_to_build_graph)

    outcome = await handle_message(
        mq_request("오늘 주문 내역 보여줘"),
        session_manager=manager,
    )

    assert outcome.response is not None
    assert outcome.response.status == "ok"
    assert outcome.response.error is None
    assert outcome.response.result.reply == orchestrator.MCP_UNAVAILABLE_REPLY


async def test_agent_timeout_is_normal_reply_and_releases_session_lock(monkeypatch):
    class SlowGraph:
        async def ainvoke(self, graph_input, config, context):
            await asyncio.sleep(1)
            raise AssertionError("agent timeout이 먼저 중단해야 합니다.")

    manager = install_graph(monkeypatch, SlowGraph())
    monkeypatch.setattr(orchestrator.get_settings(), "agent_timeout_seconds", 0.01)

    outcome = await handle_message(
        mq_request("오늘 주문 내역 보여줘"),
        session_manager=manager,
    )

    assert outcome.response is not None
    assert outcome.response.status == "ok"
    assert outcome.response.error is None
    assert outcome.response.result.reply == orchestrator.TIMEOUT_REPLY
    async with manager.exclusive("thread-integration"):
        pass


async def test_concurrent_same_session_returns_retryable_busy_error(monkeypatch):
    class BlockingGraph:
        def __init__(self):
            self.started = asyncio.Event()
            self.release = asyncio.Event()

        async def ainvoke(self, graph_input, config, context):
            self.started.set()
            await self.release.wait()
            return {"messages": [AIMessage(content="첫 요청 완료")], "approval": None}

    graph = BlockingGraph()
    manager = install_graph(monkeypatch, graph)
    first_task = asyncio.create_task(
        handle_message(
            mq_request("첫 요청", request_id=str(uuid4())),
            session_manager=manager,
        )
    )
    await graph.started.wait()

    try:
        second = await handle_message(
            mq_request("두 번째 요청", request_id=str(uuid4())),
            session_manager=manager,
        )
    finally:
        graph.release.set()
    first = await first_task

    assert first.response.status == "ok"
    assert second.response.status == "error"
    assert second.response.error.code == "SESSION_BUSY"
    assert second.response.error.retryable is True


async def test_iteration_limit_stops_repeated_tool_calls_at_graph_boundary(monkeypatch):
    @tool
    def get_order_history() -> dict:
        """빈 주문 내역을 반환한다."""
        return {"ok": True, "data": {"orders": []}}

    repeated_calls = [
        AIMessage(
            content="",
            tool_calls=[
                {
                    "name": "get_order_history",
                    "args": {},
                    "id": f"call-history-{index}",
                    "type": "tool_call",
                }
            ],
        )
        for index in range(2)
    ]
    llm = ScenarioLLM(
        routes=[{"route": "order"}],
        intents=[OrderIntent(kind="HISTORY", origin_utterance="주문 내역 보여줘")],
        agent_replies=repeated_calls,
    )
    manager = InMemorySessionManager()
    graph = build_graph(
        [get_order_history],
        checkpointer=manager.checkpointer,
        max_iterations=2,
    )
    monkeypatch.setattr("app.graph.nodes.router.get_llm", lambda *args, **kwargs: llm)
    monkeypatch.setattr("app.graph.nodes.order_guardrail.get_llm", lambda *args, **kwargs: llm)
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *args, **kwargs: llm)
    monkeypatch.setattr(orchestrator, "_session_manager", manager)

    async def get_graph():
        return graph

    monkeypatch.setattr(orchestrator, "get_compiled_graph", get_graph)

    outcome = await handle_message(
        mq_request("주문 내역 보여줘"),
        session_manager=manager,
    )

    assert outcome.response is not None
    assert outcome.response.status == "ok"
    assert outcome.response.result.reply == ITERATION_LIMIT_REPLY
    assert len(llm.agent_calls) == 2
