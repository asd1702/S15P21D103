"""진입점.

uv run python -m app
"""

from app.config import settings
from app.server import mcp

# tool 등록 — import 부수효과로 @mcp.tool() 이 실행된다.
import app.tools  # noqa: E402,F401  isort:skip


def main() -> None:
    mcp.run(
        transport="streamable-http",
        host=settings.host,
        port=settings.port,
        # 설계 v8 — 파이썬은 stateless. 세션 상태를 서버에 들고 있지 않는다.
        stateless_http=True,
    )


if __name__ == "__main__":
    main()
