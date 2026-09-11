"""포트폴리오 Intent, 결정적 Tool 호출과 계산 방지 Guardrail 테스트."""

import json

import pytest
from langchain_core.messages import AIMessage, HumanMessage, ToolMessage

from app.graph.nodes.portfolio import (
    PORTFOLIO_TOOL_MISMATCH_REPLY,
    PORTFOLIO_TOOL_REQUIRED_REPLY,
    UNKNOWN_PORTFOLIO_REPLY,
    portfolio_guardrail_node,
    portfolio_tool_call_node,
    render_portfolio_tool_result,
    should_block_portfolio,
)
from app.graph.state import PortfolioIntent

BALANCE_DATA = {
    "cash": 1000,
    "settlementD1": 1100,
    "settlementD2": 1200,
    "totalEvalAmount": 7000,
    "totalPurchaseAmount": 5500,
    "totalProfitLoss": 1500,
    "netAssetAmount": 6800,
}


def tool_result(name: str, payload: dict) -> ToolMessage:
    return ToolMessage(
        content=json.dumps(payload, ensure_ascii=False),
        tool_call_id="call-1",
        name=name,
    )


def holding(symbol: str, name: str, **overrides) -> dict:
    return {
        "symbol": symbol,
        "name": name,
        "qty": 3,
        "sellableQty": 2,
        "avgPrice": 70000,
        "currentPrice": 71000,
        "evalAmount": 213000,
        "profitLoss": 3000,
        "profitLossRate": 1.43,
        **overrides,
    }


def position(symbol: str, name: str, **overrides) -> dict:
    return {
        "symbol": symbol,
        "name": name,
        "weight": 21.3,
        "evalAmount": 213000,
        "profitLoss": 3000,
        "profitLossRate": 1.43,
        **overrides,
    }


def analysis_data(**overrides) -> dict:
    return {
        "totalEvalAmount": 1000000,
        "cash": 200000,
        "cashRatio": 20.0,
        "totalProfitLoss": 50000,
        "totalProfitLossRate": 5.26,
        "positions": [],
        "topGainer": None,
        "topLoser": None,
        "positionCount": 0,
        **overrides,
    }


def balance_state(message) -> dict:
    return {
        "portfolio_intent": PortfolioIntent(kind="BALANCE", origin_utterance="잔고 알려줘"),
        "messages": [message],
    }


def holdings_state(holdings: list[dict], **intent_fields) -> dict:
    return {
        "portfolio_intent": PortfolioIntent(
            kind="HOLDINGS", origin_utterance="보유 종목 알려줘", **intent_fields
        ),
        "messages": [tool_result("get_holdings", {"ok": True, "data": {"holdings": holdings}})],
    }


def analysis_state(data: dict) -> dict:
    return {
        "portfolio_intent": PortfolioIntent(
            kind="ANALYSIS", origin_utterance="포트폴리오 분석해줘"
        ),
        "messages": [tool_result("analyze_portfolio", {"ok": True, "data": data})],
    }


SAMSUNG = holding("005930", "삼성전자")
HYNIX = holding(
    "000660",
    "SK하이닉스",
    qty=1,
    sellableQty=1,
    avgPrice=200000,
    currentPrice=205000,
    evalAmount=205000,
    profitLoss=5000,
    profitLossRate=2.5,
)


async def test_guardrail_extracts_intent_and_preserves_latest_user_utterance(monkeypatch):
    captured_messages = None

    class FakeStructuredLLM:
        def with_structured_output(self, schema):
            assert schema is PortfolioIntent
            return self

        async def ainvoke(self, messages):
            nonlocal captured_messages
            captured_messages = messages
            return {
                "kind": "HOLDINGS",
                "origin_utterance": "모델이 바꾼 문장",
                "stock": "삼성전자",
            }

    monkeypatch.setattr(
        "app.graph.nodes.portfolio.get_llm", lambda *a, **kw: FakeStructuredLLM()
    )
    latest = "그럼 삼성전자는 몇 주 있어?"
    state = {
        "messages": [
            HumanMessage(content="내 보유 종목 알려줘"),
            AIMessage(content="보유 종목을 확인해 드릴게요."),
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "get_holdings",
                        "args": {},
                        "id": "old-call",
                        "type": "tool_call",
                    }
                ],
            ),
            ToolMessage(content="이전 결과", tool_call_id="old-call"),
            HumanMessage(content=latest),
        ]
    }

    result = await portfolio_guardrail_node(state)

    assert result["portfolio_intent"].kind == "HOLDINGS"
    assert result["portfolio_intent"].origin_utterance == latest
    assert result["portfolio_intent"].stock == "삼성전자"
    assert [message.type for message in captured_messages[1:]] == ["human", "ai", "human"]


def test_unknown_intent_is_blocked_before_account_tool_call():
    state = {
        "portfolio_intent": PortfolioIntent(
            kind="UNKNOWN", origin_utterance="내 계좌 괜찮아?"
        )
    }

    assert should_block_portfolio(state) is True
    assert should_block_portfolio({"messages": []}) is True
    assert render_portfolio_tool_result(state) == UNKNOWN_PORTFOLIO_REPLY


@pytest.mark.parametrize(
    ("kind", "tool_name"),
    [
        ("BALANCE", "get_account_balance"),
        ("HOLDINGS", "get_holdings"),
        ("ANALYSIS", "analyze_portfolio"),
    ],
)
async def test_tool_call_node_creates_one_argument_free_call_for_intent(kind, tool_name):
    state = {"portfolio_intent": PortfolioIntent(kind=kind, origin_utterance="계좌 알려줘")}

    first = await portfolio_tool_call_node(state)
    second = await portfolio_tool_call_node(state)

    [message] = first["messages"]
    assert message.text == ""
    assert [(call["name"], call["args"]) for call in message.tool_calls] == [(tool_name, {})]
    # 체크포인트에 여러 턴이 쌓여도 ToolMessage와의 짝이 섞이지 않아야 한다.
    assert message.tool_calls[0]["id"] != second["messages"][0].tool_calls[0]["id"]


@pytest.mark.parametrize(
    "intent",
    [None, PortfolioIntent(kind="UNKNOWN", origin_utterance="내 계좌 괜찮아?")],
    ids=["missing", "unknown"],
)
async def test_tool_call_node_rejects_unresolved_intent(intent):
    with pytest.raises(ValueError):
        await portfolio_tool_call_node({"portfolio_intent": intent})


def test_balance_result_is_rendered_without_derived_calculation():
    state = balance_state(tool_result("get_account_balance", {"ok": True, "data": BALANCE_DATA}))

    reply = render_portfolio_tool_result(state)

    assert "예수금: 1,000원" in reply
    assert "총 평가금액: 7,000원" in reply
    assert "순자산: 6,800원" in reply
    assert "8,000원" not in reply  # 예수금과 평가금액을 더한 값을 만들지 않는다.
    assert "실제 주문 가능 금액과 다를 수 있습니다" in reply


@pytest.mark.parametrize(
    "data",
    [
        {**BALANCE_DATA, "cash": "1000"},
        {**BALANCE_DATA, "cash": True},
        {**BALANCE_DATA, "cash": None},
        {key: value for key, value in BALANCE_DATA.items() if key != "netAssetAmount"},
    ],
    ids=["string", "bool", "null", "missing"],
)
def test_incomplete_balance_result_is_not_rendered(data):
    state = balance_state(tool_result("get_account_balance", {"ok": True, "data": data}))

    assert render_portfolio_tool_result(state) == PORTFOLIO_TOOL_REQUIRED_REPLY


def test_specific_holding_is_selected_without_recalculating_values():
    reply = render_portfolio_tool_result(holdings_state([SAMSUNG, HYNIX], stock="삼성전자"))

    assert reply.splitlines()[0] == "보유 종목입니다."
    assert "삼성전자(005930)" in reply
    assert "보유 3주 · 매도 가능 2주" in reply
    assert "SK하이닉스" not in reply


def test_holding_can_be_selected_by_symbol_only():
    reply = render_portfolio_tool_result(holdings_state([SAMSUNG, HYNIX], symbol="000660"))

    assert reply.splitlines()[0] == "보유 종목입니다."
    assert "SK하이닉스(000660)" in reply
    assert "삼성전자" not in reply


def test_conflicting_stock_and_symbol_do_not_select_other_holding():
    # 삼성전자 요청에 모델이 SK하이닉스 종목코드를 잘못 채운 경우다.
    reply = render_portfolio_tool_result(
        holdings_state([SAMSUNG, HYNIX], stock="삼성전자", symbol="000660")
    )

    assert reply.splitlines()[0] == (
        "요청하신 종목(삼성전자, 000660)과 정확히 일치하는 보유 종목이 없어 "
        "전체 보유 종목을 보여드립니다."
    )
    assert "삼성전자(005930)" in reply
    assert "SK하이닉스(000660)" in reply


def test_partial_stock_name_shows_all_holdings_instead_of_denying_ownership():
    reply = render_portfolio_tool_result(holdings_state([SAMSUNG, HYNIX], stock="삼성"))

    assert reply.startswith("요청하신 종목(삼성)과 정확히 일치하는 보유 종목이 없어")
    assert "삼성전자(005930)" in reply
    assert "SK하이닉스(000660)" in reply


@pytest.mark.parametrize("intent_fields", [{}, {"stock": "삼성전자"}], ids=["all", "specific"])
def test_empty_holdings_is_normal_state(intent_fields):
    reply = render_portfolio_tool_result(holdings_state([], **intent_fields))

    assert reply == "보유 종목이 없습니다."


def test_malformed_holding_blocks_rendering():
    state = holdings_state([SAMSUNG, holding("000660", "SK하이닉스", qty="1")])

    assert render_portfolio_tool_result(state) == PORTFOLIO_TOOL_REQUIRED_REPLY


def test_analysis_uses_only_server_supplied_aggregates():
    reply = render_portfolio_tool_result(analysis_state(analysis_data()))

    assert "현금 비중 20.0%" in reply
    assert "총 평가손익: 50,000원 (5.26%)" in reply


def test_analysis_renders_positions_and_ranked_positions_as_returned():
    samsung = position("005930", "삼성전자")
    hynix = position(
        "000660",
        "SK하이닉스",
        weight=20.5,
        evalAmount=205000,
        profitLoss=5000,
        profitLossRate=2.5,
    )
    data = analysis_data(
        positions=[samsung, hynix],
        topGainer=hynix,
        topLoser=samsung,
        positionCount=2,
    )

    lines = render_portfolio_tool_result(analysis_state(data)).splitlines()

    samsung_line = "삼성전자(005930): 비중 21.3%, 평가금액 213,000원, 손익 3,000원 (1.43%)"
    hynix_line = "SK하이닉스(000660): 비중 20.5%, 평가금액 205,000원, 손익 5,000원 (2.5%)"
    assert "보유 종목 수: 2개" in lines
    assert f"- {samsung_line}" in lines
    assert f"- {hynix_line}" in lines
    assert f"최고 수익 종목: {hynix_line}" in lines
    assert f"최저 수익 종목: {samsung_line}" in lines


def test_single_position_is_ranked_once():
    only = position("005930", "삼성전자", weight=80.0)
    data = analysis_data(
        positions=[only],
        topGainer=dict(only),
        topLoser=dict(only),
        positionCount=1,
    )

    lines = render_portfolio_tool_result(analysis_state(data)).splitlines()

    assert [line for line in lines if "수익 종목:" in line] == [
        "최고·최저 수익 종목: 삼성전자(005930): 비중 80.0%, 평가금액 213,000원, "
        "손익 3,000원 (1.43%)"
    ]


@pytest.mark.parametrize(
    "overrides",
    [
        {"positions": [position("005930", "삼성전자", weight=None)], "positionCount": 1},
        {"positions": None},
        {"topGainer": {"symbol": "005930", "name": "삼성전자"}},
        {"cashRatio": "20.0"},
    ],
    ids=["position-field", "positions-missing", "ranked-field", "aggregate-type"],
)
def test_incomplete_analysis_result_is_not_rendered(overrides):
    state = analysis_state(analysis_data(**overrides))

    assert render_portfolio_tool_result(state) == PORTFOLIO_TOOL_REQUIRED_REPLY


def test_mismatched_tool_result_is_rejected():
    state = {
        "portfolio_intent": PortfolioIntent(
            kind="ANALYSIS", origin_utterance="분석해줘"
        ),
        "messages": [tool_result("get_holdings", {"ok": True, "data": {"holdings": []}})],
    }

    assert render_portfolio_tool_result(state) == PORTFOLIO_TOOL_MISMATCH_REPLY


def test_malformed_result_is_rejected_and_tool_error_is_preserved():
    malformed = balance_state(
        ToolMessage(content="not-json", tool_call_id="call-1", name="get_account_balance")
    )
    failed = balance_state(
        tool_result(
            "get_account_balance",
            {"ok": False, "error": {"message": "계좌 조회에 실패했습니다."}},
        )
    )

    assert render_portfolio_tool_result(malformed) == PORTFOLIO_TOOL_REQUIRED_REPLY
    assert render_portfolio_tool_result(failed) == "계좌 조회에 실패했습니다."


@pytest.mark.parametrize(
    "message",
    [
        tool_result("get_account_balance", {"ok": False, "error": {"code": "INTERNAL"}}),
        ToolMessage(
            content="Error: get_account_balance is not a valid tool, try one of [].",
            tool_call_id="call-1",
            name="get_account_balance",
            status="error",
        ),
        AIMessage(content="계좌 잔고는 1억 원입니다."),
    ],
    ids=["error-without-message", "tool-node-error", "no-tool-result"],
)
def test_unverifiable_result_falls_back_to_safe_reply(message):
    assert render_portfolio_tool_result(balance_state(message)) == PORTFOLIO_TOOL_REQUIRED_REPLY
