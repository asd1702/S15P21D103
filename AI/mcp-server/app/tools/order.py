"""주문 tool.

**이 서버는 주문을 실행하지 않는다.** 검증된 승인안(`approvalId`)만 만들고,
실제 주문은 사용자 승인 후 Java 가 KIS 로 직접 호출한다.

주문 취소·정정은 지원하지 않는다 — 사용자가 증권사 앱에서 직접 취소한다.
"""

import uuid
from datetime import UTC, datetime, timedelta
from typing import Any, Literal

from mcp.server.mcpserver import Context

from app.auth import extract_context
from app.calculators import fallback_tick_size, is_valid_tick
from app.calculators.pricing import round_to_tick
from app.clients import get_kis_client
from app.config import settings
from app.envelope import ErrorCode, ToolError, tool_envelope
from app.guards.market import check_market_open
from app.guards.trading import check_killswitch, check_limits, check_whitelist
from app.server import mcp
from app.tools.account import to_holding
from app.tools.quote import to_quote

DRAFT_TTL = timedelta(minutes=3)

# ⚠️ `qty="ALL"` 같은 문자열을 여기서 받아주려던 계획은 불가능하다.
# MCP 프레임워크가 tool 호출 전에 스키마(`qty: int | None`)로 검증해 거절한다
# ("Tool ... rejected arguments: ['qty']"). tool 함수 본문에 도달하지 못한다.
# 관대하게 받으려면 `qty: int | str` union 이 필요한데, 그건 소형 모델 때문에
# 없앤 바로 그 union 이다. 그래서 전량 매도는 `full_sell` 한 길만 남긴다.


@mcp.tool()
@tool_envelope
async def create_order_draft(
    symbol: str,
    side: Literal["BUY", "SELL"],
    ctx: Context,
    qty: int | None = None,
    full_sell: bool = False,
    order_type: Literal["LIMIT", "MARKET"] = "LIMIT",
    price: int | None = None,
    origin_utterance: str = "",
) -> dict[str, Any]:
    """주문 승인안을 만든다. 주문을 실제로 내지는 않는다.

    호가단위·상하한가·잔고·매도가능수량을 검증한 뒤 approvalId 를 발급한다.
    사용자가 승인 카드를 눌러야 실제 주문이 나간다. 승인안은 3분 뒤 만료된다.

    LIMIT(지정가)은 price 가 필요하다. MARKET(시장가)은 price 를 무시하며
    체결 가격이 확정되지 않으므로 estimatedAmount 는 추정치다(isEstimate=true).
    기본은 지정가로 제안하고, 사용자가 즉시 체결을 원할 때만 시장가를 쓴다.

    전량 매도는 qty 를 비우고 full_sell=true 로 지정한다. 수량은 서버가
    매도가능수량으로 확정한다. 직접 계산하지 않는다.

    응답의 숫자를 다시 계산하거나 반올림하지 않는다. 받은 값을 그대로 전달한다.
    """
    rc = extract_context(ctx)

    # --- 가드가 가장 먼저다 (명세 검증순서 ①②) ---
    # 킬스위치가 켜져 있으면 KIS를 부르기도 전에 막는다.
    check_killswitch()
    check_whitelist(symbol)
    # 장이 닫혀 있으면 어차피 KIS 가 거절한다. 먼저 걸러야 LLM 이
    # "일시적 오류"로 얼버무리지 않고 휴장이라고 정확히 말한다.
    await check_market_open()

    if full_sell:
        qty = None
    if full_sell and side == "BUY":
        raise ToolError(ErrorCode.INVALID_QTY, "전량 매수는 지원하지 않습니다.")
    if not full_sell and (qty is None or qty <= 0):
        raise ToolError(ErrorCode.INVALID_QTY)

    client = get_kis_client()
    quote = to_quote((await client.inquire_price(symbol)).get("output") or {}, symbol)

    # --- 종목 상태 ---
    if quote["isHalted"]:
        raise ToolError(ErrorCode.TRADING_HALTED)

    # --- 주문유형 ---
    if order_type == "MARKET" and not settings.allow_market_order:
        raise ToolError(
            ErrorCode.ORDER_TYPE_NOT_ALLOWED,
            "현재는 지정가 주문만 가능합니다.",
        )

    # --- 가격 (LIMIT 만) ---
    tick = quote["tickSize"] or fallback_tick_size(quote["price"])
    warnings: list[str] = []

    if order_type == "LIMIT":
        if price is None or price <= 0:
            raise ToolError(ErrorCode.INVALID_PRICE, "지정가 주문은 가격이 필요합니다.")
        if not is_valid_tick(price, tick):
            raise ToolError(
                ErrorCode.INVALID_PRICE,
                f"이 종목의 호가단위는 {tick:,}원입니다. "
                f"{price:,}원 대신 {round_to_tick(price, tick):,}원으로 주문해 주세요.",
            )
        if not (quote["lowerLimit"] <= price <= quote["upperLimit"]):
            raise ToolError(
                ErrorCode.INVALID_PRICE,
                f"주문 가격이 가격제한폭을 벗어났습니다. "
                f"({quote['lowerLimit']:,}원 ~ {quote['upperLimit']:,}원)",
            )
    else:
        if price is not None:
            warnings.append("시장가 주문이라 지정한 가격은 무시됩니다.")
        price = None
        warnings.append("시장가 주문입니다. 실제 체결 가격은 예상과 다를 수 있습니다.")

    # --- 수량 확정 (전량 매도) ---
    holding: dict[str, Any] | None = None
    if side == "SELL":
        rows = (await client.inquire_balance()).get("output1") or []
        row = next((r for r in rows if r.get("pdno") == symbol), None)
        if row is None:
            raise ToolError(ErrorCode.INVALID_HOLDING)
        holding = to_holding(row)

        if full_sell:
            qty = holding["sellableQty"]
            if qty <= 0:
                raise ToolError(
                    ErrorCode.INVALID_HOLDING,
                    "지금 매도할 수 있는 수량이 없습니다.",
                )
            warnings.append(f"보유 종목 전량({qty}주)을 매도합니다.")

    assert qty is not None

    # --- 금액 ---
    # 💰 시장가는 최악의 체결가(상한가) 기준으로 검증한다. 현재가로 하면
    # 체결 시점에 급등한 경우 상한을 넘는 주문이 통과한다.
    is_estimate = order_type == "MARKET"
    reference_price = quote["price"] if is_estimate else price
    assert reference_price is not None
    estimated = reference_price * qty
    worst_unit = quote["upperLimit"] if is_estimate else reference_price
    worst_case = worst_unit * qty

    # --- 개발 상한 (명세 검증순서 ⑨) ---
    # 💰 시장가는 최악의 체결가로 계산된 worst_case 로 검증한다.
    check_limits(qty, worst_case if side == "BUY" else 0)

    # --- 잔고 / 보유 ---
    if side == "BUY":
        out = (await client.inquire_psbl_order(symbol, worst_unit)).get("output") or {}
        cash = int(float(out.get("ord_psbl_cash") or 0))
        if worst_case > cash:
            raise ToolError(
                ErrorCode.INSUFFICIENT_FUNDS,
                f"주문 가능 금액이 부족합니다. (필요 {worst_case:,}원 / 가능 {cash:,}원)",
            )
    else:
        assert holding is not None
        if qty > holding["sellableQty"]:
            raise ToolError(
                ErrorCode.INSUFFICIENT_QTY,
                f"매도 가능 수량은 {holding['sellableQty']}주입니다. "
                f"(보유 {holding['qty']}주 중 미결제분 제외)",
            )

    now = datetime.now(UTC).astimezone()
    draft = {
        "approvalId": str(uuid.uuid4()),
        "env": rc.env,
        "symbol": symbol,
        "name": quote["name"],
        "side": side,
        "qty": qty,
        "orderType": order_type,
        "price": price,
        "estimatedAmount": estimated,
        "isEstimate": is_estimate,
        "referencePrice": reference_price if is_estimate else None,
        "worstCaseAmount": worst_case if is_estimate else None,
        "isFullSell": full_sell,
        "profitLoss": holding["profitLoss"] if holding else None,
        "profitLossRate": holding["profitLossRate"] if holding else None,
        "originUtterance": origin_utterance,
        "expiresAt": (now + DRAFT_TTL).isoformat(timespec="seconds"),
        "warnings": warnings,
    }
    # Redis 에 저장하지 않는다 (2026-09-07 결정). Java 가 콜백으로 받은 값을
    # 그대로 쓰기로 했으므로, 아무도 읽지 않는 키를 쓰는 셈이 된다.
    # → MCP 는 Redis 를 **읽기만** 한다 (토큰, trading:enabled).
    #
    # 💰 대신 `expiresAt` 만료와 `env` 일치 검증은 **Java 가 실행 직전에** 해야 한다.
    #    여기서 TTL 로 강제하던 것을 넘긴 것이다.
    return draft


@mcp.tool()
@tool_envelope
async def get_order_history(
    ctx: Context,
    days: int = 1,
    status: Literal["ALL", "FILLED", "PENDING"] = "ALL",
) -> dict[str, Any]:
    """주문 내역과 체결 상태를 조회한다.

    "아까 주문한 거 체결됐어", "오늘 뭐 샀지", "미체결 주문 있어" 류의 질문에 쓴다.
    status="PENDING" 이면 아직 체결되지 않은 주문만 준다.

    주문 취소는 이 서비스에서 할 수 없다. 사용자가 증권사 앱에서 직접 취소해야
    한다고 안내한다. 취소했다고 말하지 않는다.
    """
    extract_context(ctx)
    res = await get_kis_client().order_history(days, status)
    orders = res.get("orders") or []

    if status == "FILLED":
        orders = [o for o in orders if o.get("status") == "FILLED"]
    elif status == "PENDING":
        orders = [o for o in orders if o.get("status") in ("PENDING", "PARTIAL")]

    return {"orders": orders}
