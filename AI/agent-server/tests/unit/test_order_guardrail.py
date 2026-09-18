"""주문 Guardrail 테스트."""

import pytest
from langchain_core.messages import AIMessage, HumanMessage, ToolMessage

from app.graph.nodes.order_guardrail import (
    UNSUPPORTED_CANCEL_REPLY,
    UNSUPPORTED_FULL_BUY_REPLY,
    UNSUPPORTED_MODIFY_REPLY,
    missing_order_slots,
    order_guardrail_node,
    render_order_guardrail_reply,
    should_block_order,
)
from app.graph.state import OrderIntent


def create_intent(**overrides) -> OrderIntent:
    payload = {
        "kind": "CREATE",
        "origin_utterance": "삼성전자 1주 시장가로 매수해줘",
        "stock": "삼성전자",
        "side": "BUY",
        "quantity": 1,
        "order_type": "MARKET",
    }
    payload.update(overrides)
    return OrderIntent.model_validate(payload)


@pytest.mark.parametrize(
    ("overrides", "expected"),
    [
        ({"stock": None}, ("stock",)),
        ({"side": None}, ("side",)),
        ({"quantity": None}, ("quantity",)),
        ({"order_type": None}, ("order_type",)),
        ({"order_type": "LIMIT", "price": None}, ("price",)),
        ({"order_type": "MARKET", "price": None}, ()),
    ],
)
def test_missing_order_slots(overrides, expected):
    assert missing_order_slots(create_intent(**overrides)) == expected


@pytest.mark.parametrize("kind", ["HISTORY", "ORDERABLE", "UNKNOWN"])
def test_non_mutating_order_intents_are_not_blocked(kind):
    intent = OrderIntent(kind=kind, origin_utterance="주문 조회")
    state = {"order_intent": intent, "order_missing_slots": ()}

    assert should_block_order(state) is False


def test_incomplete_create_is_blocked_with_missing_slot_reply():
    intent = create_intent(quantity=None, order_type=None)
    state = {
        "order_intent": intent,
        "order_missing_slots": missing_order_slots(intent),
    }

    assert should_block_order(state) is True
    assert render_order_guardrail_reply(state) == (
        "주문을 준비하려면 다음 정보를 말씀해 주세요: 수량, 주문 유형(지정가·시장가)."
    )


def test_full_buy_is_blocked_before_tool_call():
    intent = create_intent(quantity="ALL")
    state = {"order_intent": intent, "order_missing_slots": ()}

    assert should_block_order(state) is True
    assert render_order_guardrail_reply(state) == UNSUPPORTED_FULL_BUY_REPLY


def test_full_sell_with_complete_slots_is_allowed():
    intent = create_intent(side="SELL", quantity="ALL")
    state = {"order_intent": intent, "order_missing_slots": ()}

    assert should_block_order(state) is False


def test_symbol_satisfies_stock_slot():
    intent = create_intent(stock=None, symbol="005930")

    assert missing_order_slots(intent) == ()


@pytest.mark.parametrize(
    ("kind", "reply"),
    [("CANCEL", UNSUPPORTED_CANCEL_REPLY), ("MODIFY", UNSUPPORTED_MODIFY_REPLY)],
)
def test_unsupported_order_mutation_is_blocked(kind, reply):
    intent = OrderIntent(kind=kind, origin_utterance="주문 변경해줘")
    state = {"order_intent": intent, "order_missing_slots": ()}

    assert should_block_order(state) is True
    assert render_order_guardrail_reply(state) == reply


async def test_guardrail_extracts_intent_and_preserves_latest_user_utterance(monkeypatch):
    captured_messages = None

    class FakeStructuredLLM:
        def with_structured_output(self, schema):
            assert schema is OrderIntent
            return self

        async def ainvoke(self, messages):
            nonlocal captured_messages
            captured_messages = messages
            return {
                "kind": "CREATE",
                "origin_utterance": "모델이 바꾼 문장",
                "stock": "삼성전자",
                "side": "SELL",
                "quantity": "ALL",
                "order_type": None,
            }

    monkeypatch.setattr(
        "app.graph.nodes.order_guardrail.get_llm", lambda *a, **kw: FakeStructuredLLM()
    )
    latest = "그럼 삼성전자 보유분은 다 팔아줘"
    state = {
        "messages": [
            HumanMessage(content="삼성전자 주문할래"),
            AIMessage(content="주문 내용을 말씀해 주세요."),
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
            ToolMessage(content="도구 결과", tool_call_id="call-1"),
            HumanMessage(content=latest),
        ]
    }

    result = await order_guardrail_node(state)

    assert result["order_intent"].quantity == "ALL"
    assert result["order_intent"].origin_utterance == latest
    assert result["order_missing_slots"] == ("order_type",)
    assert [message.type for message in captured_messages[1:]] == ["human", "ai", "human"]
