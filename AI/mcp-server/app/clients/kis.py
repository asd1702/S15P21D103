"""KIS 데이터 소스.

**Mock / 실연동 분기는 오직 여기 한 군데다.** 이 위의 변환·검증 로직은 양쪽에서
똑같이 동작한다. "Mock이라 대충 도는" 게 아니라 KIS만 가짜다.

반환값은 **KIS 응답 원형 그대로**다. 우리 응답 형태로의 변환은 tool 쪽에서 한다.
그래야 실연동으로 바꿔도 tool 코드가 그대로 살아남는다.
"""

from __future__ import annotations

from typing import Any, Protocol

from app.config import settings
from app.envelope import ErrorCode, ToolError
from app.mocks import load


class KisClient(Protocol):
    async def inquire_price(self, symbol: str) -> dict[str, Any]: ...
    async def inquire_balance(self) -> dict[str, Any]: ...
    async def inquire_psbl_order(self, symbol: str, price: int) -> dict[str, Any]: ...
    async def inquire_daily_ccld(
        self, start: str, end: str, ccld_dvsn: str = "00"
    ) -> dict[str, Any]: ...
    # --- v1.2 시장 tool ---
    async def chk_holiday(self, base_date: str) -> dict[str, Any]: ...
    async def inquire_daily_chart(
        self, symbol: str, start: str, end: str, period: str
    ) -> dict[str, Any]: ...
    async def inquire_index_price(self, index_code: str) -> dict[str, Any]: ...
    async def fluctuation(self, market_code: str, sort_code: str) -> dict[str, Any]: ...
    async def invest_opbysec(self, symbol: str, start: str, end: str) -> dict[str, Any]: ...


def _master() -> dict[str, dict[str, str]]:
    return {s["symbol"]: s for s in load("stock_master")["stocks"]}


class MockKisClient:
    """픽스처로 응답한다. KIS를 호출하지 않는다."""

    async def inquire_price(self, symbol: str) -> dict[str, Any]:
        if symbol not in _master():
            raise ToolError(ErrorCode.INVALID_SYMBOL)
        res = load("inquire_price_005930")
        # 픽스처는 005930 한 종목만 있다. 마스터에 있는 종목이면 코드만 바꿔
        # 같은 시세로 응답한다 — 시세값 자체는 Mock 단계에서 의미가 없다.
        res["output"]["stck_shrn_iscd"] = symbol
        return res

    async def inquire_balance(self) -> dict[str, Any]:
        return load("inquire_balance")

    async def inquire_psbl_order(self, symbol: str, price: int) -> dict[str, Any]:
        if symbol not in _master():
            raise ToolError(ErrorCode.INVALID_SYMBOL)
        res = load("inquire_psbl_order_005930")
        out = res["output"]
        # 요청 단가를 반영해 수량을 다시 계산한다. 그래야 price 파라미터가
        # 실제로 동작하는지 LangGraph가 확인할 수 있다.
        cash = int(out["ord_psbl_cash"])
        out["psbl_qty_calc_unpr"] = str(price)
        out["nrcvb_buy_qty"] = str(cash // price if price > 0 else 0)
        out["nrcvb_buy_amt"] = str((cash // price) * price if price > 0 else 0)
        return res

    async def inquire_daily_ccld(
        self, start: str, end: str, ccld_dvsn: str = "00"
    ) -> dict[str, Any]:
        res = load("inquire_daily_ccld")
        # KIS 는 CCLD_DVSN 을 서버에서 걸러 준다. Mock 도 같게 만들어야
        # 파라미터가 실제로 동작하는지 확인할 수 있다.
        if ccld_dvsn in ("01", "02"):
            filled = ccld_dvsn == "01"
            res["output1"] = [
                r
                for r in res["output1"]
                if (int(r.get("tot_ccld_qty") or 0) > 0) is filled
            ]
        return res

    # --- v1.2 시장 tool -------------------------------------------------

    async def chk_holiday(self, base_date: str) -> dict[str, Any]:
        # 픽스처는 2026-09-04 기준 24일치다. 날짜 무관하게 같은 표를 돌려준다 —
        # 장 운영 판정 자체는 `app/guards/market.py` 의 순수 함수가 하고,
        # 그쪽이 표에 없는 날짜를 어떻게 다루는지 테스트가 못 박고 있다.
        return load("chk_holiday")

    async def inquire_daily_chart(
        self, symbol: str, start: str, end: str, period: str
    ) -> dict[str, Any]:
        if symbol not in _master():
            raise ToolError(ErrorCode.INVALID_SYMBOL)
        res = load("inquire_daily_itemchartprice_005930")
        # 픽스처는 005930 일봉뿐이다. 코드·종목명만 갈아끼운다 —
        # 시세값 자체는 Mock 단계에서 의미가 없다.
        res["output1"]["stck_shrn_iscd"] = symbol
        res["output1"]["hts_kor_isnm"] = _master()[symbol]["name"]
        return res

    async def inquire_index_price(self, index_code: str) -> dict[str, Any]:
        try:
            return load(f"inquire_index_price_{index_code}")
        except FileNotFoundError:
            # 픽스처가 없는 지수(코스피200 등)는 코스피로 대체한다.
            return load("inquire_index_price_0001")

    async def fluctuation(self, market_code: str, sort_code: str) -> dict[str, Any]:
        # 픽스처는 전체 시장 기준 둘뿐이라 market_code 는 Mock 에서 무시된다.
        return load("fluctuation_down" if sort_code == "1" else "fluctuation_up")

    async def invest_opbysec(self, symbol: str, start: str, end: str) -> dict[str, Any]:
        if symbol not in _master():
            raise ToolError(ErrorCode.INVALID_SYMBOL)
        if symbol != "005930":
            # 💰 의견이 없는 종목은 에러가 아니라 빈 목록이다. 이 경로를 Mock 에서
            # 재현해야 LangGraph 가 "의견 없음" 응대를 짤 수 있다.
            return {"output": [], "rt_cd": "0", "msg1": "조회할 내용이 없습니다."}
        return load("invest_opbysec_005930")


class LiveKisClient:
    """실제 KIS 호출. D+3~D+4에 채운다.

    타임아웃 2.5s, 401 → AUTH_EXPIRED, 독립 호출은 asyncio.gather 로 병렬.
    """

    async def inquire_price(self, symbol: str) -> dict[str, Any]:
        raise NotImplementedError("실연동은 D+3에 붙인다")

    async def inquire_balance(self) -> dict[str, Any]:
        raise NotImplementedError("실연동은 D+4에 붙인다")

    async def inquire_psbl_order(self, symbol: str, price: int) -> dict[str, Any]:
        raise NotImplementedError("실연동은 D+4에 붙인다")

    async def inquire_daily_ccld(
        self, start: str, end: str, ccld_dvsn: str = "00"
    ) -> dict[str, Any]:
        # 💰 조회 기간으로 TR 이 갈린다. 3개월 이내 TTTC0081R / 이전 CTSC9215R.
        #    분기가 없으면 오래된 내역이 조용히 안 나온다.
        # 🔒 응답에 ctac_tlno·inqr_ip_addr·ordr_empno 가 들어 있다.
        #    tool 응답에도 로그에도 싣지 않는다.
        raise NotImplementedError("TTTC0081R / CTSC9215R · CCLD_DVSN · EXCG_ID_DVSN_CD=KRX")

    # --- v1.2 시장 tool ---
    # TR_ID·파라미터는 2026-09-04 실호출로 확인됐다. 조사 체크리스트 §11 참조.
    # 💰 레이트리밋은 HTTP 429 가 아니라 500 + msg_cd=EGW00201 로 온다.
    #    상태 코드만 보면 UPSTREAM_ERROR(재시도 불가)로 잘못 매핑된다.

    async def chk_holiday(self, base_date: str) -> dict[str, Any]:
        raise NotImplementedError("CTCA0903R · BASS_DT")

    async def inquire_daily_chart(
        self, symbol: str, start: str, end: str, period: str
    ) -> dict[str, Any]:
        raise NotImplementedError("FHKST03010100 · J / 종목 / 시작·종료 / D|W|M|Y / 0")

    async def inquire_index_price(self, index_code: str) -> dict[str, Any]:
        raise NotImplementedError("FHPUP02100000 · U / 0001 코스피 | 1001 코스닥")

    async def fluctuation(self, market_code: str, sort_code: str) -> dict[str, Any]:
        raise NotImplementedError("FHPST01700000 · 20170 / CNT_1=0 은 누적일수다")

    async def invest_opbysec(self, symbol: str, start: str, end: str) -> dict[str, Any]:
        raise NotImplementedError("FHKST663400C0 · 16634 / DIV_CLS_CODE=0")


def get_kis_client() -> KisClient:
    return MockKisClient() if settings.mcp_mode == "mock" else LiveKisClient()
