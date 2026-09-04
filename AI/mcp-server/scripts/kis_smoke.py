"""KIS 연동 스모크 테스트 — 조회 전용.

    uv run python scripts/kis_smoke.py           # 전부
    uv run python scripts/kis_smoke.py price
    uv run python scripts/kis_smoke.py balance

주문 관련 호출은 일절 하지 않는다. 조회만 한다.

토큰은 `.kis_token.json` 에 캐시한다(gitignore 대상). KIS가 토큰 발급 빈도를
제한하므로 실행할 때마다 새로 받으면 곧 막힌다.

엔드포인트·TR_ID·파라미터는 **미검증 초안**이다. 실패하면 스크립트 버그가 아니라
이 값이 틀린 것일 수 있으니 KIS 문서를 먼저 확인할 것.
"""

from __future__ import annotations

import json
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.config import settings  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
TOKEN_CACHE = ROOT / ".kis_token.json"
FIXTURES = ROOT / "tests" / "fixtures" / "kis"

TR_PRICE = "FHKST01010100"
TR_BALANCE = "TTTC8434R"  # 실전. 모의는 VTTC8434R
TR_PSBL_ORDER = "TTTC8908R"  # 매수가능조회. 실전


# --- HTTP ---------------------------------------------------------------


def _request(method: str, path: str, *, params=None, body=None, headers=None) -> dict[str, Any]:
    url = settings.kis_base_url + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(
        url,
        data=data,
        headers={"content-type": "application/json; charset=utf-8", **(headers or {})},
        method=method,
    )
    with urllib.request.urlopen(req, timeout=10, context=ssl.create_default_context()) as r:
        return json.loads(r.read())


def auth_headers(token: str, tr_id: str) -> dict[str, str]:
    return {
        "authorization": f"Bearer {token}",
        "appkey": settings.kis_appkey,
        "appsecret": settings.kis_appsecret,
        "tr_id": tr_id,
        "custtype": "P",
    }


def get_token() -> str:
    if TOKEN_CACHE.exists():
        cached = json.loads(TOKEN_CACHE.read_text())
        left = cached.get("expires_at", 0) - time.time()
        if left > 600:
            h, m = int(left / 3600), int(left % 3600 / 60)
            print(f"[token] 캐시 재사용 (만료까지 {h}시간 {m}분)")
            return cached["token"]

    print("[token] 신규 발급")
    res = _request(
        "POST",
        "/oauth2/tokenP",
        body={
            "grant_type": "client_credentials",
            "appkey": settings.kis_appkey,
            "appsecret": settings.kis_appsecret,
        },
    )
    expires_at = time.time() + int(res.get("expires_in", 86400))
    TOKEN_CACHE.write_text(json.dumps({"token": res["access_token"], "expires_at": expires_at}))
    print(f"[token] 발급 완료 · 만료 {res.get('access_token_token_expired')}")
    return res["access_token"]


# --- 마스킹 -------------------------------------------------------------


# 🔒 값과 무관하게 통째로 지우는 키. 계좌번호가 **문자열 안에 섞여** 들어온다.
#
# `ctx_area_fk100`(연속조회 컨텍스트)이 대표적이다. 계좌번호를 포함한 100자
# 패딩 문자열이라 "값이 secrets 와 정확히 일치할 때만 지운다"는 규칙으로는
# 걸러지지 않는다.
MASK_KEYS = frozenset(
    {
        "cano",
        "ctx_area_fk100",
        "ctx_area_nk100",
        "ctx_area_fk200",
        "ctx_area_nk200",
        "ctx_area_fk",
        "ctx_area_nk",
    }
)


def mask(obj: Any) -> Any:
    """픽스처 커밋용. 계좌번호·앱키를 지운다.

    🔒 세 겹으로 막는다.
      ① 키 이름이 MASK_KEYS 면 값 통째로
      ② 값이 비밀값과 정확히 일치하면 통째로
      ③ 값 **안에 비밀값이 섞여 있으면** 그 부분만
    ③이 없으면 연속조회 컨텍스트 같은 합성 문자열로 샌다.
    """
    secrets = [s for s in (settings.kis_cano, settings.kis_appkey, settings.kis_appsecret) if s]

    if isinstance(obj, dict):
        return {
            k: ("*" * len(v) if k.lower() in MASK_KEYS and isinstance(v, str) else mask(v))
            for k, v in obj.items()
        }
    if isinstance(obj, list):
        return [mask(v) for v in obj]
    if isinstance(obj, str):
        for s in secrets:
            if s in obj:
                obj = obj.replace(s, "*" * len(s))
        return obj
    return obj


def save_fixture(name: str, payload: dict[str, Any]) -> None:
    FIXTURES.mkdir(parents=True, exist_ok=True)
    path = FIXTURES / name
    path.write_text(json.dumps(mask(payload), ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"  픽스처 저장 → {path.relative_to(ROOT)} (계좌번호 마스킹됨)")


# --- 조회 ---------------------------------------------------------------


def check_price(token: str, symbol: str = "005930") -> None:
    print(f"\n{'=' * 60}\n현재가 조회 · {symbol}\n{'=' * 60}")
    res = _request(
        "GET",
        "/uapi/domestic-stock/v1/quotations/inquire-price",
        params={"FID_COND_MRKT_DIV_CODE": "J", "FID_INPUT_ISCD": symbol},
        headers=auth_headers(token, TR_PRICE),
    )
    print(f"rt_cd={res.get('rt_cd')} {res.get('msg1', '').strip()}")
    out = res.get("output") or {}
    if not out:
        print(json.dumps(res, ensure_ascii=False, indent=2)[:1500])
        return

    print(f"  현재가   {int(out['stck_prpr']):,}원")
    print(f"  호가단위 {out.get('aspr_unit')}원")
    print(f"  상/하한  {int(out['stck_mxpr']):,} / {int(out['stck_llam']):,}")
    print(f"  정지여부 temp_stop_yn={out.get('temp_stop_yn')} mang={out.get('mang_issu_cls_code')}")
    save_fixture(f"inquire_price_{symbol}.json", res)


def check_balance(token: str) -> None:
    print(f"\n{'=' * 60}\n잔고 조회\n{'=' * 60}")
    if not settings.kis_cano:
        print("KIS_CANO 가 비어 있다. .env 에 계좌번호를 넣어야 한다.")
        return

    res = _request(
        "GET",
        "/uapi/domestic-stock/v1/trading/inquire-balance",
        params={
            "CANO": settings.kis_cano,
            "ACNT_PRDT_CD": settings.kis_acnt_prdt_cd,
            "AFHR_FLPR_YN": "N",
            "OFL_YN": "",
            "INQR_DVSN": "02",
            "UNPR_DVSN": "01",
            "FUND_STTL_ICLD_YN": "N",
            "FNCG_AMT_AUTO_RDPT_YN": "N",
            "PRCS_DVSN": "01",
            "CTX_AREA_FK100": "",
            "CTX_AREA_NK100": "",
        },
        headers=auth_headers(token, TR_BALANCE),
    )
    print(f"rt_cd={res.get('rt_cd')} {res.get('msg1', '').strip()}")

    holdings = res.get("output1") or []
    summary = (res.get("output2") or [{}])[0]

    # ★ 최대 관심사 — 매도가능수량 필드가 있는가
    print(f"\n[output1] 보유종목 {len(holdings)}건")
    if holdings:
        print(f"  필드 {len(holdings[0])}개:")
        print("    " + ", ".join(sorted(holdings[0].keys())))
        print("\n  보유 내역:")
        for h in holdings:
            print(
                f"    {h.get('pdno')} {h.get('prdt_name', ''):14} "
                f"보유 {h.get('hldg_qty')} / 주문가능 {h.get('ord_psbl_qty')}"
            )
    else:
        print("  보유 종목 없음 — 매도가능수량 필드를 확인하려면 1주라도 매수한 뒤 다시 조회할 것")

    print(f"\n[output2] 계좌 요약 · 필드 {len(summary)}개")
    if summary:
        print("    " + ", ".join(sorted(summary.keys())))
        for k in ("dnca_tot_amt", "prvs_rcdl_excc_amt", "tot_evlu_amt", "evlu_pfls_smtl_amt"):
            if k in summary:
                print(f"  {k:22} {int(float(summary[k])):,}")

    save_fixture("inquire_balance.json", res)


def check_psbl_order(token: str, symbol: str = "005930", price: int = 250000) -> None:
    """매수가능조회. 잔고조회에 없는 '주문가능현금'의 출처 후보."""
    print(f"\n{'=' * 60}\n매수가능조회 · {symbol} @ {price:,}원\n{'=' * 60}")
    if not settings.kis_cano:
        print("KIS_CANO 가 비어 있다.")
        return

    res = _request(
        "GET",
        "/uapi/domestic-stock/v1/trading/inquire-psbl-order",
        params={
            "CANO": settings.kis_cano,
            "ACNT_PRDT_CD": settings.kis_acnt_prdt_cd,
            "PDNO": symbol,
            "ORD_UNPR": str(price),
            "ORD_DVSN": "00",  # 지정가
            "CMA_EVLU_AMT_ICLD_YN": "N",
            "OVRS_ICLD_YN": "N",
        },
        headers=auth_headers(token, TR_PSBL_ORDER),
    )
    print(f"rt_cd={res.get('rt_cd')} {res.get('msg1', '').strip()}")

    out = res.get("output") or {}
    if not out:
        print(json.dumps(res, ensure_ascii=False, indent=2)[:1500])
        return

    print(f"\n필드 {len(out)}개:")
    print("  " + ", ".join(sorted(out.keys())))
    print("\n값:")
    for k, v in sorted(out.items()):
        print(f"  {k:26} {v}")

    save_fixture(f"inquire_psbl_order_{symbol}.json", res)


# --- main ---------------------------------------------------------------


def main() -> int:
    if not settings.kis_appkey or not settings.kis_appsecret:
        print("KIS_APPKEY / KIS_APPSECRET 가 비어 있다 (.env 확인)", file=sys.stderr)
        return 1

    what = sys.argv[1] if len(sys.argv) > 1 else "all"
    try:
        token = get_token()
        if what in ("all", "price"):
            check_price(token)
        if what in ("all", "balance"):
            check_balance(token)
        if what in ("all", "psbl"):
            check_psbl_order(token)
    except urllib.error.HTTPError as e:
        print(f"\n[HTTP {e.code}] {e.read().decode('utf-8', 'replace')}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
