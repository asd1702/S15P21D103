"""포트폴리오 Intent 분류, 결정적 Tool 호출과 LLM 계산 방지 Guardrail."""

import json
import uuid
from collections.abc import Mapping, Sequence
from typing import Any

from langchain_core.messages import AIMessage, HumanMessage, ToolMessage

from app.clients.llm import get_llm
from app.clients.mcp import PORTFOLIO_INTENT_TOOL_NAMES
from app.config import get_settings
from app.graph.state import GraphState, PortfolioIntent

PORTFOLIO_INTENT_PROMPT = """사용자의 최신 포트폴리오 관련 요청을 구조화하세요.
- BALANCE: 예수금, 결제 예정 금액, 계좌 총액, 순자산 등 계좌 요약 조회
- HOLDINGS: 전체 또는 특정 보유 종목의 수량, 평단가, 평가액, 손익 조회
- ANALYSIS: 포트폴리오 전반에 대한 분석. 종목별 비중, 현금 비중, 전체 손익률,
  최고·최저 수익 종목 분석이 여기에 속합니다. "포트폴리오 분석해줘", "내 포트폴리오 어때"처럼
  확인할 항목을 좁히지 않은 포괄적인 분석 요청도 ANALYSIS입니다.
- UNKNOWN: 계좌, 보유 종목, 포트폴리오 어느 쪽과도 관련이 없는 요청
UNKNOWN은 위 세 분류 중 어디에도 해당하지 않을 때만 사용하세요. 포트폴리오 요청인데
어느 분류인지 애매하면 UNKNOWN 대신 가장 가까운 분류를 선택하세요.
이전 대화가 있어야 이해되는 후속 발화는 대화 맥락을 반영하세요.
사용자가 특정 종목을 직접 말한 경우에만 stock 또는 symbol을 채우세요.
종목명만 말했다면 symbol은 null로, 종목코드만 말했다면 stock은 null로 두세요.
사용자가 말하지 않은 종목명이나 종목코드는 추측하지 말고 null로 두세요."""

UNKNOWN_PORTFOLIO_REPLY = (
    "원하시는 포트폴리오 정보를 확인하지 못했습니다. "
    "계좌 잔고, 보유 종목 또는 포트폴리오 분석 중 하나를 말씀해 주세요."
)
PORTFOLIO_TOOL_REQUIRED_REPLY = "계좌 정보를 안전하게 조회하지 못했습니다. 다시 요청해 주세요."
PORTFOLIO_TOOL_MISMATCH_REPLY = (
    "요청과 다른 계좌 조회가 감지되어 결과를 표시하지 않았습니다. 다시 요청해 주세요."
)


def _conversation_messages(state: GraphState) -> list[HumanMessage | AIMessage]:
    return [
        message
        for message in state["messages"]
        if isinstance(message, HumanMessage)
        or (isinstance(message, AIMessage) and not message.tool_calls and bool(message.text))
    ][-8:]


async def portfolio_guardrail_node(state: GraphState) -> dict[str, PortfolioIntent]:
    """대화에서 포트폴리오 Intent를 추출하고 사용자 원문을 보존한다."""
    messages = _conversation_messages(state)
    latest_user = next(
        (message.text for message in reversed(messages) if isinstance(message, HumanMessage)),
        None,
    )
    if not latest_user:
        raise ValueError("포트폴리오 Guardrail에는 사용자 메시지가 필요합니다.")

    settings = get_settings()
    model = get_llm(settings.llm_model_utility).with_structured_output(PortfolioIntent)
    intent = await model.ainvoke(
        [{"role": "system", "content": PORTFOLIO_INTENT_PROMPT}, *messages]
    )
    if isinstance(intent, dict):
        intent = PortfolioIntent.model_validate(intent)
    intent = intent.model_copy(update={"origin_utterance": latest_user})
    return {"portfolio_intent": intent}


def should_block_portfolio(state: GraphState) -> bool:
    """불명확한 요청이 계좌 Tool을 호출하지 못하게 한다."""
    intent = state.get("portfolio_intent")
    return intent is None or intent.kind == "UNKNOWN"


async def portfolio_guardrail_reply_node(
    state: GraphState,
) -> dict[str, list[AIMessage]]:
    """불명확한 요청을 계좌 Tool 호출 없이 안내로 종료한다."""
    return {"messages": [AIMessage(content=UNKNOWN_PORTFOLIO_REPLY)]}


async def portfolio_tool_call_node(state: GraphState) -> dict[str, list[AIMessage]]:
    """확정된 Intent에 대응하는 계좌 Tool 호출을 LLM 없이 만든다.

    세 계좌 Tool은 사용자 입력 인자가 없어 LLM이 정할 값이 없다. LLM을 거치지 않으므로
    Tool 미호출·중복 호출이나 근거 없는 계좌 수치가 대화 기록에 남지 않고, Tool 호출
    뒤에는 항상 ToolMessage가 이어져 이후 턴의 LLM 메시지 순서 제약을 지킨다.
    """
    intent = state.get("portfolio_intent")
    if intent is None or intent.kind == "UNKNOWN":
        raise ValueError("포트폴리오 Tool 호출에는 확정된 Intent가 필요합니다.")

    (tool_name,) = PORTFOLIO_INTENT_TOOL_NAMES[intent.kind]
    tool_call = {
        "name": tool_name,
        "args": {},
        "id": f"call_{uuid.uuid4().hex}",
        "type": "tool_call",
    }
    return {"messages": [AIMessage(content="", tool_calls=[tool_call])]}


def _tool_payload(message: ToolMessage) -> dict[str, Any] | None:
    content = message.content
    if isinstance(content, str):
        try:
            parsed = json.loads(content)
        except (TypeError, json.JSONDecodeError):
            return None
        return parsed if isinstance(parsed, dict) else None
    if isinstance(content, Mapping):
        return dict(content)
    if isinstance(content, list) and len(content) == 1:
        item = content[0]
        if isinstance(item, Mapping) and item.get("type") == "text":
            text = item.get("text")
            if isinstance(text, str):
                try:
                    parsed = json.loads(text)
                except json.JSONDecodeError:
                    return None
                return parsed if isinstance(parsed, dict) else None
    return None


def _money(value: Any) -> str:
    return f"{value:,}원" if isinstance(value, int) else f"{value}원"


def _rate(value: Any) -> str:
    return f"{value}%"


def _has_numeric_fields(data: Mapping[str, Any], fields: set[str]) -> bool:
    return all(
        isinstance(data.get(field), (int, float)) and not isinstance(data.get(field), bool)
        for field in fields
    )


def _render_balance(data: Mapping[str, Any]) -> str:
    return "\n".join(
        [
            f"예수금: {_money(data.get('cash'))}",
            f"D+1 결제 예정 금액: {_money(data.get('settlementD1'))}",
            f"D+2 결제 예정 금액: {_money(data.get('settlementD2'))}",
            f"총 평가금액: {_money(data.get('totalEvalAmount'))}",
            f"총 매입금액: {_money(data.get('totalPurchaseAmount'))}",
            f"총 평가손익: {_money(data.get('totalProfitLoss'))}",
            f"순자산: {_money(data.get('netAssetAmount'))}",
            "예수금은 실제 주문 가능 금액과 다를 수 있습니다.",
        ]
    )


def _holding_lines(holding: Mapping[str, Any]) -> list[str]:
    name = holding.get("name") or "종목명 없음"
    symbol = holding.get("symbol") or "코드 없음"
    return [
        f"{name}({symbol})",
        f"  보유 {holding.get('qty')}주 · 매도 가능 {holding.get('sellableQty')}주",
        f"  평균단가 {_money(holding.get('avgPrice'))} · "
        f"현재가 {_money(holding.get('currentPrice'))}",
        f"  평가금액 {_money(holding.get('evalAmount'))} · "
        f"평가손익 {_money(holding.get('profitLoss'))} ({_rate(holding.get('profitLossRate'))})",
    ]


def _matching_holdings(
    holdings: Sequence[Mapping[str, Any]], intent: PortfolioIntent
) -> list[Mapping[str, Any]]:
    """사용자가 지목한 종목명과 종목코드가 모두 정확히 일치하는 보유 종목만 고른다.

    둘 중 하나만 우선하면 모델이 잘못 채운 종목코드가 다른 보유 종목을 가리킬 때
    요청하지 않은 종목을 보여주게 되므로, 둘이 어긋나면 어느 종목도 고르지 않는다.
    """
    return [
        item
        for item in holdings
        if (intent.symbol is None or item.get("symbol") == intent.symbol)
        and (intent.stock is None or item.get("name") == intent.stock)
    ]


def _render_holdings(data: Mapping[str, Any], intent: PortfolioIntent) -> str:
    raw_holdings = data.get("holdings")
    if not isinstance(raw_holdings, list):
        return PORTFOLIO_TOOL_REQUIRED_REPLY
    holding_fields = {
        "qty",
        "sellableQty",
        "avgPrice",
        "currentPrice",
        "evalAmount",
        "profitLoss",
        "profitLossRate",
    }
    if any(
        not isinstance(item, Mapping) or not _has_numeric_fields(item, holding_fields)
        for item in raw_holdings
    ):
        return PORTFOLIO_TOOL_REQUIRED_REPLY
    if not raw_holdings:
        return "보유 종목이 없습니다."

    holdings = _matching_holdings(raw_holdings, intent)
    if holdings:
        lines = ["보유 종목입니다."]
    else:
        # 유사 문자열로 보정하면 다른 종목을 보여줄 수 있고 미보유로 단정하면 오답이 될 수
        # 있으므로, 전체 목록을 보여 사용자가 직접 확인하게 한다.
        target = ", ".join(value for value in (intent.stock, intent.symbol) if value)
        lines = [
            f"요청하신 종목({target})과 정확히 일치하는 보유 종목이 없어 "
            "전체 보유 종목을 보여드립니다."
        ]
        holdings = raw_holdings
    for holding in holdings:
        lines.extend(_holding_lines(holding))
    return "\n".join(lines)


def _position_line(position: Mapping[str, Any]) -> str:
    name = position.get("name") or "종목명 없음"
    symbol = position.get("symbol") or "코드 없음"
    return (
        f"- {name}({symbol}): 비중 {_rate(position.get('weight'))}, "
        f"평가금액 {_money(position.get('evalAmount'))}, "
        f"손익 {_money(position.get('profitLoss'))} "
        f"({_rate(position.get('profitLossRate'))})"
    )


def _render_analysis(data: Mapping[str, Any]) -> str:
    position_fields = {
        "weight",
        "evalAmount",
        "profitLoss",
        "profitLossRate",
    }
    positions = data.get("positions")
    if not isinstance(positions, list) or any(
        not isinstance(item, Mapping) or not _has_numeric_fields(item, position_fields)
        for item in positions
    ):
        return PORTFOLIO_TOOL_REQUIRED_REPLY
    for rank_field in ("topGainer", "topLoser"):
        ranked = data.get(rank_field)
        if ranked is not None and (
            not isinstance(ranked, Mapping)
            or not _has_numeric_fields(ranked, position_fields)
        ):
            return PORTFOLIO_TOOL_REQUIRED_REPLY

    lines = [
        f"총 평가금액: {_money(data.get('totalEvalAmount'))}",
        f"예수금: {_money(data.get('cash'))} (현금 비중 {_rate(data.get('cashRatio'))})",
        f"총 평가손익: {_money(data.get('totalProfitLoss'))} "
        f"({_rate(data.get('totalProfitLossRate'))})",
        f"보유 종목 수: {data.get('positionCount')}개",
    ]
    if positions:
        lines.append("종목별 현황:")
        lines.extend(_position_line(item) for item in positions if isinstance(item, Mapping))
    top_gainer = data.get("topGainer")
    top_loser = data.get("topLoser")
    if isinstance(top_gainer, Mapping) and top_gainer == top_loser:
        # 보유 종목이 하나면 최고·최저 수익 종목이 같으므로 한 번만 표시한다.
        lines.append(f"최고·최저 수익 종목: {_position_line(top_gainer)[2:]}")
    else:
        if isinstance(top_gainer, Mapping):
            lines.append(f"최고 수익 종목: {_position_line(top_gainer)[2:]}")
        if isinstance(top_loser, Mapping):
            lines.append(f"최저 수익 종목: {_position_line(top_loser)[2:]}")
    return "\n".join(lines)


def render_portfolio_tool_result(state: GraphState) -> str:
    """MCP가 계산한 값만 결정적으로 표시하고 LLM 재계산을 거치지 않는다."""
    intent = state.get("portfolio_intent")
    if intent is None or intent.kind == "UNKNOWN":
        return UNKNOWN_PORTFOLIO_REPLY

    last_message = state["messages"][-1]
    if not isinstance(last_message, ToolMessage):
        return PORTFOLIO_TOOL_REQUIRED_REPLY
    expected_names = PORTFOLIO_INTENT_TOOL_NAMES[intent.kind]
    if last_message.name not in expected_names:
        return PORTFOLIO_TOOL_MISMATCH_REPLY

    payload = _tool_payload(last_message)
    if payload is None:
        return PORTFOLIO_TOOL_REQUIRED_REPLY
    if payload.get("ok") is False:
        error = payload.get("error")
        if isinstance(error, Mapping) and isinstance(error.get("message"), str):
            return error["message"]
        return PORTFOLIO_TOOL_REQUIRED_REPLY
    data = payload.get("data")
    if not isinstance(data, Mapping):
        return PORTFOLIO_TOOL_REQUIRED_REPLY

    required_numeric_fields = {
        "BALANCE": {
            "cash",
            "settlementD1",
            "settlementD2",
            "totalEvalAmount",
            "totalPurchaseAmount",
            "totalProfitLoss",
            "netAssetAmount",
        },
        "HOLDINGS": set(),
        "ANALYSIS": {
            "totalEvalAmount",
            "cash",
            "cashRatio",
            "totalProfitLoss",
            "totalProfitLossRate",
            "positionCount",
        },
    }
    if not _has_numeric_fields(data, required_numeric_fields[intent.kind]):
        return PORTFOLIO_TOOL_REQUIRED_REPLY

    renderers = {
        "BALANCE": _render_balance,
        "HOLDINGS": lambda value: _render_holdings(value, intent),
        "ANALYSIS": _render_analysis,
    }
    return renderers[intent.kind](data)


async def portfolio_result_guardrail_node(
    state: GraphState,
) -> dict[str, list[AIMessage]]:
    """Tool 결과를 재계산 없이 사용자 응답으로 변환한다."""
    return {"messages": [AIMessage(content=render_portfolio_tool_result(state))]}
