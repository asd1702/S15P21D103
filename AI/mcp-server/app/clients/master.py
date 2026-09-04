"""종목마스터.

KIS 시세 응답에는 **종목명이 없다**(`hts_kor_isnm` 은 실제로 내려오지 않는다).
코드→이름, 이름→코드 모두 이 마스터가 있어야 한다. `search_stock` 이 존재하는
이유이기도 하다.

Mock 단계에서는 축소판 JSON을 쓰고, D+6에 KIS 종목마스터 파일을 일 1회
내려받는 배치로 바꾼다.
"""

from __future__ import annotations

from typing import Any

from app.mocks import load


def _all() -> list[dict[str, Any]]:
    return load("stock_master")["stocks"]


def lookup(symbol: str) -> dict[str, Any] | None:
    return next((s for s in _all() if s["symbol"] == symbol), None)


def name_of(symbol: str) -> str:
    found = lookup(symbol)
    return found["name"] if found else symbol


def search(query: str, limit: int) -> list[dict[str, Any]]:
    """부분 일치. 이름이 정확히 같은 것을 앞으로 보낸다."""
    q = query.strip()
    if not q:
        return []

    hits = [s for s in _all() if q in s["name"] or q == s["symbol"]]
    hits.sort(key=lambda s: (s["name"] != q, s["name"]))
    return hits[:limit]
