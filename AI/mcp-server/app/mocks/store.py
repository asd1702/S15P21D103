"""Mock 응답 저장소.

`MCP_MODE=mock` 일 때 KIS 호출 대신 `app/mocks/data/*.json` 을 읽는다.
**바꿔치기는 KIS 호출 지점 한 군데뿐이고, 그 위의 변환·검증 로직은 실연동과
동일하게 동작한다.**

`tests/fixtures/kis/` 는 실제 KIS 응답 원본(수집 증거)이고, 여기 `data/` 는
그것을 바탕으로 손질한 Mock 재료다. 실계좌가 비어 있어 보유 종목·주문 내역은
손으로 채워야 하므로 둘을 분리한다.
"""

from __future__ import annotations

import json
from functools import cache
from pathlib import Path
from typing import Any

DATA_DIR = Path(__file__).parent / "data"


@cache
def _read(name: str) -> str:
    path = DATA_DIR / f"{name}.json"
    if not path.exists():
        raise FileNotFoundError(f"Mock 픽스처가 없다: {path}")
    return path.read_text(encoding="utf-8")


def load(name: str) -> Any:
    """픽스처를 읽어 **매번 새 객체로** 돌려준다.

    호출부가 응답을 손대도 캐시가 오염되지 않도록 문자열만 캐시하고
    파싱은 매번 한다.
    """
    return json.loads(_read(name))
