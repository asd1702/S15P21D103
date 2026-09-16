"""종목 분석 Intent 추출과 search_stock 기반 종목 식별."""

import json
import uuid
from collections.abc import Awaitable, Callable, Mapping
from typing import Any, Protocol, cast

from langchain_core.messages import AIMessage, HumanMessage, ToolMessage
from pydantic import ValidationError

from app.clients.llm import get_llm
from app.config import get_settings
from app.graph.state import (
    GraphState,
    ResolvedStock,
    StockAnalysisIntent,
    StockAnalysisSlot,
    StockIdentificationStatus,
    StockSearchCandidate,
)

STOCK_ANALYSIS_INTENT_PROMPT = """사용자의 최신 종목 분석 요청을 구조화하세요.
- QUOTE_BASIC: 현재가, 등락률, 거래량, PER, PBR, 52주 최고·최저, 시가총액 조회
- TREND: 1주·1개월·3개월·1년 가격 추세와 변동성 조회
- OPINION: 증권사 투자의견, 목표주가, 컨센서스 조회
한 요청에 여러 항목이 있으면 aspects에 모두 포함하세요.
"종목을 분석해줘"처럼 전반적인 분석을 요청하면 세 항목을 모두 포함하세요.
이전 대화가 있어야 이해되는 후속 발화는 대화 맥락을 반영하세요.
사용자가 직접 말한 종목명만 stock에, 직접 말한 6자리 종목코드만 symbol에 넣으세요.
종목명만 말했다면 symbol은 null로 두고 종목코드를 추측하지 마세요.
조회 기간을 명시하지 않았다면 period는 null로 두세요.
요청에서 확인할 수 없는 값은 추측하지 말고 비워 두세요."""

SEARCH_STOCK_LIMIT = 5


class IntentModel(Protocol):
    async def ainvoke(self, messages: Any) -> Any: ...


class StockAnalysisIntentError(ValueError):
    """종목 분석 Intent 입력 또는 구조화 출력 계약 오류."""


def missing_stock_analysis_slots(
    intent: StockAnalysisIntent,
) -> tuple[StockAnalysisSlot, ...]:
    """종목 분석을 진행하기 전에 사용자에게 확인할 값을 반환한다."""
    missing: list[StockAnalysisSlot] = []
    if intent.stock is None and intent.symbol is None:
        missing.append("target")
    if not intent.aspects:
        missing.append("aspects")
    return tuple(missing)


def _conversation_messages(state: GraphState) -> list[HumanMessage | AIMessage]:
    return [
        message
        for message in state["messages"]
        if isinstance(message, HumanMessage)
        or (isinstance(message, AIMessage) and not message.tool_calls and bool(message.text))
    ][-8:]


def _initial_identification(
    intent: StockAnalysisIntent,
) -> tuple[StockIdentificationStatus, ResolvedStock | None]:
    """Intent의 명시적 식별자만으로 최초 종목 식별 상태를 만든다."""
    if intent.stock is not None:
        # 이름과 코드가 함께 있어도 search_stock으로 둘의 일치를 확인한다.
        return "SEARCH_REQUIRED", None
    if intent.symbol is not None:
        return (
            "RESOLVED",
            ResolvedStock(symbol=intent.symbol, source="USER_SYMBOL"),
        )
    return "UNRESOLVED", None


async def stock_analysis_intent_node(
    state: GraphState,
    *,
    model: IntentModel | None = None,
) -> GraphState:
    """대화에서 종목 분석 Intent를 추출하고 최초 식별 상태를 설정한다."""
    messages = _conversation_messages(state)
    latest_user = next(
        (message.text for message in reversed(messages) if isinstance(message, HumanMessage)),
        None,
    )
    if not latest_user:
        raise StockAnalysisIntentError(
            "종목 분석 Intent 추출에는 사용자 메시지가 필요합니다."
        )

    try:
        resolved_model = model
        if resolved_model is None:
            settings = get_settings()
            resolved_model = cast(
                IntentModel,
                get_llm(settings.llm_model_utility).with_structured_output(
                    StockAnalysisIntent
                ),
            )
        intent = await resolved_model.ainvoke(
            [{"role": "system", "content": STOCK_ANALYSIS_INTENT_PROMPT}, *messages]
        )
        if not isinstance(intent, StockAnalysisIntent):
            intent = StockAnalysisIntent.model_validate(intent)
    except Exception as exc:
        raise StockAnalysisIntentError("종목 분석 Intent 추출에 실패했습니다.") from exc
    # 출처 필드는 모델이 요약하거나 바꾸지 못하도록 최신 사용자 원문으로 고정한다.
    intent = intent.model_copy(update={"origin_utterance": latest_user})
    status, resolved_stock = _initial_identification(intent)

    # 체크포인터에 남은 이전 종목 후보와 오류가 새 요청에 섞이지 않게 초기화한다.
    return {
        "stock_analysis_intent": intent,
        "stock_analysis_missing_slots": missing_stock_analysis_slots(intent),
        "stock_identification_status": status,
        "stock_search_candidates": (),
        "resolved_stock": resolved_stock,
        "stock_identification_error": None,
        "stock_analysis_error": None,
        "stock_quote_result": None,
        "stock_price_history_result": None,
        "stock_investment_opinion_result": None,
        "stock_tool_errors": (),
        "stock_analysis_narrative": None,
    }


def should_search_stock(state: GraphState) -> bool:
    """현재 상태가 종목명 검색을 필요로 하는지 판정한다."""
    intent = state.get("stock_analysis_intent")
    return (
        intent is not None
        and intent.stock is not None
        and state.get("stock_identification_status") == "SEARCH_REQUIRED"
    )


async def stock_search_tool_call_node(
    state: GraphState,
) -> dict[str, list[AIMessage]]:
    """사용자가 말한 종목명으로 search_stock 호출을 결정적으로 만든다."""
    intent = state.get("stock_analysis_intent")
    if intent is None or intent.stock is None or not should_search_stock(state):
        raise ValueError("종목 검색 Tool 호출에는 검색이 필요한 종목명이 있어야 합니다.")

    tool_call = {
        "name": "search_stock",
        "args": {"query": intent.stock, "limit": SEARCH_STOCK_LIMIT},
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


def _result_update(
    status: StockIdentificationStatus,
    *,
    candidates: tuple[StockSearchCandidate, ...] = (),
    resolved_stock: ResolvedStock | None = None,
    error: str | None = None,
) -> GraphState:
    return {
        "stock_identification_status": status,
        "stock_search_candidates": candidates,
        "resolved_stock": resolved_stock,
        "stock_identification_error": error,
    }


def _resolved_from_candidate(candidate: StockSearchCandidate) -> ResolvedStock:
    return ResolvedStock(
        symbol=candidate.symbol,
        name=candidate.name,
        market=candidate.market,
        source="SEARCH_RESULT",
    )


def resolve_stock_search_result(state: GraphState) -> GraphState:
    """search_stock 응답을 검증하고 정확히 일치한 종목만 확정한다."""
    intent = state.get("stock_analysis_intent")
    if intent is None or intent.stock is None:
        raise ValueError("종목 검색 결과 처리에는 종목명이 포함된 Intent가 필요합니다.")

    messages = state.get("messages", [])
    if not messages or not isinstance(messages[-1], ToolMessage):
        return _result_update("INVALID_RESULT")
    message = messages[-1]
    if message.name != "search_stock":
        return _result_update("INVALID_RESULT")

    payload = _tool_payload(message)
    if payload is None:
        return _result_update("INVALID_RESULT")
    if payload.get("ok") is False:
        error = payload.get("error")
        error_message = error.get("message") if isinstance(error, Mapping) else None
        return _result_update(
            "SEARCH_FAILED",
            error=error_message if isinstance(error_message, str) else None,
        )
    if payload.get("ok") is not True:
        return _result_update("INVALID_RESULT")

    data = payload.get("data")
    raw_candidates = data.get("results") if isinstance(data, Mapping) else None
    if not isinstance(raw_candidates, list):
        return _result_update("INVALID_RESULT")
    try:
        candidates = tuple(
            StockSearchCandidate.model_validate(candidate) for candidate in raw_candidates
        )
    except ValidationError:
        return _result_update("INVALID_RESULT")
    if len({candidate.symbol for candidate in candidates}) != len(candidates):
        return _result_update("INVALID_RESULT")
    if not candidates:
        return _result_update("NOT_FOUND")

    exact_name_matches = tuple(
        candidate for candidate in candidates if candidate.name == intent.stock
    )
    if intent.symbol is not None:
        exact_identifier_matches = tuple(
            candidate
            for candidate in exact_name_matches
            if candidate.symbol == intent.symbol
        )
        if len(exact_identifier_matches) == 1:
            selected = exact_identifier_matches[0]
            return _result_update(
                "RESOLVED",
                candidates=candidates,
                resolved_stock=_resolved_from_candidate(selected),
            )
        return _result_update("MISMATCH", candidates=candidates)

    if len(exact_name_matches) == 1:
        selected = exact_name_matches[0]
        return _result_update(
            "RESOLVED",
            candidates=candidates,
            resolved_stock=_resolved_from_candidate(selected),
        )
    return _result_update("AMBIGUOUS", candidates=candidates)


async def stock_search_result_node(state: GraphState) -> GraphState:
    """LangGraph 노드 형태로 종목 검색 결과를 식별 상태에 반영한다."""
    return resolve_stock_search_result(state)


def create_stock_analysis_intent_node(
    model: IntentModel,
) -> Callable[[GraphState], Awaitable[GraphState]]:
    """테스트와 그래프 조립에서 Intent 모델 의존성을 고정한다."""

    async def node(state: GraphState) -> GraphState:
        return await stock_analysis_intent_node(state, model=model)

    return node
