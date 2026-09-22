"""기능 라우터 테스트."""

from langchain_core.messages import AIMessage, HumanMessage, ToolMessage

from app.graph.nodes.router import ROUTER_PROMPT, route_node


def test_router_prompt_keeps_price_questions_out_of_order_flow() -> None:
    assert "실제 주문 생성 요청 없이 현재 가격만 물으면 stock_analysis" in ROUTER_PROMPT


async def test_router_uses_conversation_messages_only(monkeypatch):
    captured = None

    class FakeStructuredRouter:
        async def ainvoke(self, messages):
            nonlocal captured
            captured = messages
            return {"route": "portfolio"}

    class FakeLLM:
        def with_structured_output(self, schema):
            return FakeStructuredRouter()

    monkeypatch.setattr("app.graph.nodes.router.get_llm", lambda *a, **kw: FakeLLM())
    state = {
        "messages": [
            HumanMessage(content="삼성전자 얼마야?"),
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
            ToolMessage(content="large tool result", tool_call_id="call-1"),
            AIMessage(content="현재가는 1,000원입니다."),
            HumanMessage(content="내 보유 종목도 보여줘"),
        ]
    }

    result = await route_node(state)

    assert result == {"route": "portfolio"}
    assert [message.type for message in captured[1:]] == ["human", "ai", "human"]
