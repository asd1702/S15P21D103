"""가격 계산.

**호가단위의 1차 소스는 KIS 응답의 `aspr_unit` 이다.** 아래 표는 그 값이 없거나
이상할 때만 쓰는 fallback 이다. 종목·시장·제도 변경에 자동으로 따라가려면
응답값을 쓰는 게 맞다.

표는 2023-01-25 KRX 개정 기준이며, 005930(253,500원 → 500원) 실측과 일치했다.
"""

from __future__ import annotations

# (미만 가격, 호가단위). 위에서부터 처음 걸리는 구간을 쓴다.
_TICK_TABLE: tuple[tuple[int, int], ...] = (
    (2_000, 1),
    (5_000, 5),
    (20_000, 10),
    (50_000, 50),
    (200_000, 100),
    (500_000, 500),
)
_TICK_ABOVE = 1_000


def fallback_tick_size(price: int) -> int:
    """KIS `aspr_unit` 을 못 쓸 때의 호가단위."""
    for limit, tick in _TICK_TABLE:
        if price < limit:
            return tick
    return _TICK_ABOVE


def is_valid_tick(price: int, tick: int) -> bool:
    return tick > 0 and price % tick == 0


def round_to_tick(price: int, tick: int) -> int:
    """가장 가까운 유효 호가로 내림한다. 안내 메시지용."""
    if tick <= 0:
        return price
    return (price // tick) * tick
