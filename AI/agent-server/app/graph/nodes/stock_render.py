"""검증된 종목 분석 결과를 결정적 Markdown 응답으로 렌더링."""

from datetime import date, datetime, timedelta, timezone

from langchain_core.messages import AIMessage

from app.graph.nodes.reply_source import fixed_reply
from app.graph.nodes.stock_error import STOCK_ANALYSIS_ERROR_REPLIES
from app.graph.state import (
    GraphState,
    StockAnalysisNarrative,
    StockBrokerOpinion,
    StockInvestmentOpinionResult,
    StockPriceHistoryResult,
    StockQuoteResult,
    StockSearchCandidate,
    StockToolError,
)

KOREA_TIMEZONE = timezone(timedelta(hours=9), name="Asia/Seoul")
PERIOD_LABELS = {
    "1W": "일주일",
    "1M": "한 달",
    "3M": "세 달",
    "1Y": "일 년",
}
TOOL_LABELS = {
    "get_stock_quote": "현재 시세·기본정보",
    "get_price_history": "기간 추세",
    "get_investment_opinion": "증권사 투자의견",
    "stock_identity": "종목 식별",
    "stock_analysis": "종목 분석",
}
FALLBACK_CAVEAT = (
    "이 응답은 조회 시점의 정보이며 투자 판단을 대신하지 않습니다."
)


class StockAnalysisRenderError(ValueError):
    """종목 분석 결과를 안전하게 렌더링할 수 없음."""


def _single_line(value: str) -> str:
    return " ".join(value.split())


def _number(value: int | float) -> str:
    return f"{value:,}"


def _money(value: int) -> str:
    return f"{_number(value)}원"


def _signed_money(value: int) -> str:
    prefix = "+" if value > 0 else ""
    return f"{prefix}{_number(value)}원"


def _rate(value: float, *, signed: bool = False) -> str:
    prefix = "+" if signed and value > 0 else ""
    return f"{prefix}{value}%"


def _date(value: date) -> str:
    return value.isoformat()


def _datetime(value: datetime) -> str:
    return value.astimezone(KOREA_TIMEZONE).strftime("%Y-%m-%d %H:%M KST")


def _target_label(state: GraphState) -> str:
    resolved = state.get("resolved_stock")
    if resolved is None:
        raise StockAnalysisRenderError("종목 분석 응답에는 확정된 종목이 필요합니다.")
    results = (
        state.get("stock_quote_result"),
        state.get("stock_price_history_result"),
        state.get("stock_investment_opinion_result"),
    )
    name = resolved.name or next(
        (result.name for result in results if result is not None),
        None,
    )
    if name is None:
        return resolved.symbol
    return f"{_single_line(name)}({resolved.symbol})"


def render_stock_quote(
    quote: StockQuoteResult,
    comment: str | None = None,
) -> str:
    """시세·기본정보의 서버 제공 값을 계산 없이 표시한다."""
    market_sector = " · ".join(
        _single_line(value) for value in (quote.market, quote.sector) if value
    )
    status = "거래 정지" if quote.is_halted else "정상 거래"
    admin = "관리종목" if quote.is_admin_issue else "관리종목 아님"
    # marketOpen 이 False 면 price 는 종가다. "현재가"라고 쓰면 사용자가 지금 값으로 오해한다.
    closed = quote.market_open is False
    lines = ["**현재 시세·기본정보**" + (" (장 마감 · 종가 기준)" if closed else "")]
    if market_sector:
        lines.append(f"- 시장·업종: {market_sector}")
    lines.extend(
        [
            f"- {'종가' if closed else '현재가'}: {_money(quote.price)} "
            f"(전일 대비 {_signed_money(quote.change)}, {_rate(quote.change_rate, signed=True)})",
            f"- 시가·고가·저가·전일 종가: {_money(quote.open)} · {_money(quote.high)} · "
            f"{_money(quote.low)} · {_money(quote.prev_close)}",
            f"- 거래량: {_number(quote.volume)}주",
            f"- 호가단위·상한가·하한가: {_money(quote.tick_size)} · "
            f"{_money(quote.upper_limit)} · {_money(quote.lower_limit)}",
            f"- PER·PBR: {quote.per}배 · {quote.pbr}배",
            f"- EPS·BPS: {_money(quote.eps)} · {_money(quote.bps)}",
            f"- 52주 최고·최저: {_money(quote.high_52w)} · {_money(quote.low_52w)}",
            f"- 시가총액·상장주식수: {_number(quote.market_cap)}억원 · "
            f"{_number(quote.shares_outstanding)}주",
            f"- 종목 상태: {status} · {admin}",
            f"- 기준 시각: {_datetime(quote.as_of)}",
        ]
    )
    if comment is not None:
        lines.append(f"- 정성 설명: {_single_line(comment)}")
    return "\n".join(lines)


def render_stock_price(state: GraphState, quote: StockQuoteResult) -> str:
    """단순 현재가 요청에 필요한 값만 결정적으로 표시한다."""
    target = _target_label(state)
    if quote.market_open is False:
        head = f"{target}의 종가는 {_money(quote.price)}입니다. (장 마감)"
    else:
        head = f"{target}의 현재가는 {_money(quote.price)}입니다."
    return "\n".join(
        [
            head,
            f"전일 대비 {_signed_money(quote.change)} "
            f"({_rate(quote.change_rate, signed=True)})입니다.",
            f"기준 시각: {_datetime(quote.as_of)}",
        ]
    )


def render_stock_history(
    history: StockPriceHistoryResult,
    comment: str | None = None,
) -> str:
    """서버가 계산한 기간 요약을 그대로 표시한다."""
    period = PERIOD_LABELS[history.period]
    lines = [f"**기간 추세 ({period})**"]
    if history.data_points == 0:
        lines.append("- 해당 기간에 확인할 수 있는 시세 데이터가 없습니다.")
    else:
        required_values = (
            history.date_from,
            history.date_to,
            history.start_price,
            history.end_price,
            history.change,
            history.change_rate,
            history.high,
            history.high_date,
            history.low,
            history.low_date,
            history.avg_volume,
            history.volume_trend,
            history.trend,
            history.volatility,
        )
        if any(value is None for value in required_values):
            raise StockAnalysisRenderError("기간 추세 요약 필드가 누락되었습니다.")
        assert history.date_from is not None
        assert history.date_to is not None
        assert history.start_price is not None
        assert history.end_price is not None
        assert history.change is not None
        assert history.change_rate is not None
        assert history.high is not None
        assert history.high_date is not None
        assert history.low is not None
        assert history.low_date is not None
        assert history.avg_volume is not None
        assert history.volume_trend is not None
        assert history.trend is not None
        assert history.volatility is not None
        lines.extend(
            [
                f"- 조회 기간: {_date(history.date_from)} ~ {_date(history.date_to)} "
                f"({history.data_points}개 데이터)",
                f"- 시작가·종료가: {_money(history.start_price)} · "
                f"{_money(history.end_price)}",
                f"- 기간 등락: {_signed_money(history.change)} "
                f"({_rate(history.change_rate, signed=True)})",
                f"- 기간 최고가: {_money(history.high)} ({_date(history.high_date)})",
                f"- 기간 최저가: {_money(history.low)} ({_date(history.low_date)})",
                f"- 평균 거래량: {_number(history.avg_volume)}주",
                f"- 서버 판정: 가격 {history.trend} · 거래량 {history.volume_trend}",
                f"- 일간 등락률 변동성: {_rate(history.volatility)}",
            ]
        )
    if comment is not None:
        lines.append(f"- 정성 설명: {_single_line(comment)}")
    return "\n".join(lines)


def _opinion_lines(number: int, opinion: StockBrokerOpinion) -> list[str]:
    previous = (
        f" · 이전 의견: {_single_line(opinion.prev_opinion)}"
        if opinion.prev_opinion is not None
        else ""
    )
    return [
        f"{number}. {_date(opinion.date)} · {_single_line(opinion.brokerage)}",
        f"   - 증권사 의견: {_single_line(opinion.opinion_label)} "
        f"(원문: {_single_line(opinion.opinion)}){previous}",
        f"   - 목표주가: {_money(opinion.target_price)} · "
        f"괴리율: {_rate(opinion.gap_rate, signed=True)}",
    ]


def render_stock_opinion(
    result: StockInvestmentOpinionResult,
    comment: str | None = None,
) -> str:
    """날짜·증권사 출처와 함께 투자의견 원본을 표시한다."""
    lines = [
        "**증권사 투자의견**",
        f"- 조회 시점 현재가: {_money(result.current_price)}",
        f"- 기간 전체 의견·표시 의견: {result.opinion_count}건 · {result.returned}건",
    ]
    if result.consensus:
        consensus = " · ".join(
            f"{_single_line(label)} {count}건" for label, count in result.consensus.items()
        )
        lines.append(f"- 기간 전체 컨센서스: {consensus}")
    if result.opinions:
        lines.append("")
        for number, opinion in enumerate(result.opinions, start=1):
            if number > 1:
                lines.append("")
            lines.extend(_opinion_lines(number, opinion))
    else:
        message = (
            "조회 기간 내 증권사 의견을 찾지 못했습니다."
            if result.opinion_count == 0
            else "표시할 수 있는 상세 증권사 의견이 없습니다."
        )
        lines.append(f"- {message}")
    lines.append(f"- 기준 시각: {_datetime(result.as_of)}")
    if comment is not None:
        lines.append(f"- 정성 설명: {_single_line(comment)}")
    return "\n".join(lines)


def _candidate_reply(candidates: tuple[StockSearchCandidate, ...]) -> str:
    lines = [
        "검색 결과에서 종목을 하나로 확정하지 못했습니다. "
        "아래 후보의 정확한 종목명이나 종목코드를 말씀해 주세요."
    ]
    for candidate in candidates:
        market = f" · {_single_line(candidate.market)}" if candidate.market else ""
        lines.append(
            f"- {_single_line(candidate.name)} ({candidate.symbol}{market})"
        )
    return "\n".join(lines)


def render_stock_identification_reply(state: GraphState) -> str | None:
    """미완성 Intent와 종목 검색 실패를 Tool 호출 없는 안내로 변환한다."""
    missing = state.get("stock_analysis_missing_slots", ())
    if missing:
        labels = {
            "target": "종목명 또는 육 자리 종목코드",
            "aspects": "확인할 항목(현재 시세·기본정보, 기간 추세, 증권사 의견)",
        }
        return "종목 분석을 위해 다음 정보를 말씀해 주세요: " + ", ".join(
            labels[slot] for slot in missing
        )

    status = state.get("stock_identification_status")
    if status == "RESOLVED":
        return None
    if status == "NOT_FOUND":
        return "입력하신 이름과 정확히 일치하는 종목을 찾지 못했습니다."
    if status == "AMBIGUOUS":
        return _candidate_reply(state.get("stock_search_candidates", ()))
    if status == "MISMATCH":
        return "입력하신 종목명과 종목코드가 서로 일치하지 않습니다. 다시 확인해 주세요."
    if status == "SEARCH_FAILED":
        return "종목 검색에 실패했습니다. 잠시 후 다시 시도해 주세요."
    if status == "INVALID_RESULT":
        return "종목 검색 결과를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요."
    return "분석할 종목을 확인하지 못했습니다. 종목명이나 육 자리 종목코드를 말씀해 주세요."


def _tool_error_lines(errors: tuple[StockToolError, ...]) -> list[str]:
    lines: list[str] = []
    for error in errors:
        label = TOOL_LABELS.get(error.tool, _single_line(error.tool))
        if error.kind == "TOOL_ERROR":
            detail = _single_line(error.message)
        elif error.kind == "MISSING_RESULT":
            detail = "조회 결과를 받지 못했습니다."
        elif error.kind == "UNEXPECTED_TOOL":
            detail = "요청과 다른 Tool 결과가 감지되었습니다."
        else:
            detail = "조회 결과 형식을 확인하지 못했습니다."
        lines.append(f"- {label}: {detail}")
    return lines


def _narrative_comment(
    narrative: StockAnalysisNarrative | None,
    field: str,
) -> str | None:
    return getattr(narrative, field) if narrative is not None else None


def render_stock_analysis(state: GraphState) -> str:
    """State의 검증된 수치와 출처만 사용해 최종 응답을 만든다."""
    error = state.get("stock_analysis_error")
    if error in {"INTENT_FAILED", "INVALID_IDENTITY", "INVALID_TOOL_PLAN"}:
        return STOCK_ANALYSIS_ERROR_REPLIES[error]

    identification_reply = render_stock_identification_reply(state)
    if identification_reply is not None:
        return identification_reply

    quote = state.get("stock_quote_result")
    history = state.get("stock_price_history_result")
    opinion = state.get("stock_investment_opinion_result")
    narrative = state.get("stock_analysis_narrative")
    errors = state.get("stock_tool_errors", ())

    intent = state.get("stock_analysis_intent")
    if (
        intent is not None
        and set(intent.aspects) == {"QUOTE_PRICE"}
        and quote is not None
        and not errors
    ):
        return render_stock_price(state, quote)

    lines = [f"**{_target_label(state)} 종목 분석**"]
    if narrative is not None:
        lines.extend(["", _single_line(narrative.overview)])
    if error == "PROMPT_FAILED":
        lines.extend(["", STOCK_ANALYSIS_ERROR_REPLIES[error]])

    sections: list[str] = []
    if quote is not None:
        sections.append(
            render_stock_quote(
                quote,
                _narrative_comment(narrative, "quote_comment"),
            )
        )
    if history is not None:
        sections.append(
            render_stock_history(
                history,
                _narrative_comment(narrative, "trend_comment"),
            )
        )
    if opinion is not None:
        sections.append(
            render_stock_opinion(
                opinion,
                _narrative_comment(narrative, "opinion_comment"),
            )
        )
    for section in sections:
        lines.extend(["", section])

    if errors:
        lines.extend(["", "**조회하지 못한 항목**"])
        lines.extend(_tool_error_lines(errors))
    if not sections and not errors:
        lines.extend(["", "검증된 종목 분석 결과를 받지 못했습니다."])

    caveats = narrative.caveats if narrative is not None else (FALLBACK_CAVEAT,)
    lines.extend(["", "**유의사항**"])
    lines.extend(f"- {_single_line(caveat)}" for caveat in caveats)
    return "\n".join(lines)


async def stock_analysis_render_node(
    state: GraphState,
) -> dict[str, list[AIMessage]]:
    """LLM 재호출 없이 최종 종목 분석 응답을 메시지에 추가한다."""
    reply = render_stock_analysis(state)
    # 정성 설명은 LLM이 썼으므로 최종 가드레일 판정을 받는다. 수치만 있으면 코드가 만든 답변이다.
    if state.get("stock_analysis_narrative") is not None:
        return {"messages": [AIMessage(content=reply)]}
    return {"messages": [fixed_reply(reply)]}
