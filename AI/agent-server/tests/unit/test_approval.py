"""create_order_draft 승인안 추출 테스트."""

from langchain_core.messages import AIMessage, ToolMessage

from app.graph.nodes.approval import capture_order_approval


def approval_payload(ok: bool = True):
    return {
        "ok": ok,
        "data": {
            "approvalId": "approval-1",
            "env": "demo",
            "symbol": "005930",
            "name": "삼성전자",
            "side": "BUY",
            "qty": 1,
            "orderType": "MARKET",
            "price": None,
            "estimatedAmount": 1000,
            "isEstimate": True,
            "referencePrice": 1000,
            "worstCaseAmount": 1300,
            "isFullSell": False,
            "expiresAt": "2026-09-07T12:03:00+09:00",
            "warnings": ["시장가 주문입니다."],
        },
    }


async def test_capture_structured_market_order_approval():
    message = ToolMessage(
        content="승인안",
        tool_call_id="call-1",
        name="create_order_draft",
        artifact={"structured_content": approval_payload()},
    )

    result = await capture_order_approval({"messages": [message]})

    assert result["approval"].approval_id == "approval-1"
    assert result["approval"].order_type == "MARKET"
    assert result["approval"].price is None
    assert result["approval"].is_estimate is True


async def test_capture_full_sell_flag_and_server_resolved_qty():
    payload = approval_payload()
    payload["data"].update(
        {
            "side": "SELL",
            "qty": 8,
            "isFullSell": True,
            "warnings": ["보유 종목 전량(8주)을 매도합니다."],
        }
    )
    message = ToolMessage(
        content="전량 매도 승인안",
        tool_call_id="call-full-sell",
        name="create_order_draft",
        artifact={"structured_content": payload},
    )

    result = await capture_order_approval({"messages": [message]})

    assert result["approval"].side == "SELL"
    assert result["approval"].qty == 8
    assert result["approval"].is_full_sell is True
    assert result["approval"].warnings == ["보유 종목 전량(8주)을 매도합니다."]


async def test_error_envelope_does_not_create_approval():
    message = ToolMessage(
        content="error",
        tool_call_id="call-1",
        name="create_order_draft",
        artifact={"structured_content": approval_payload(ok=False)},
    )

    assert await capture_order_approval({"messages": [message]}) == {}


async def test_old_approval_is_not_reused_after_another_tool_call():
    old_draft = ToolMessage(
        content="old",
        tool_call_id="call-1",
        name="create_order_draft",
        artifact={"structured_content": approval_payload()},
    )
    latest = ToolMessage(
        content='{"ok": true, "data": {"results": []}}',
        tool_call_id="call-2",
        name="search_stock",
    )

    result = await capture_order_approval(
        {"messages": [old_draft, AIMessage(content="", tool_calls=[]), latest]}
    )
    assert result == {}
