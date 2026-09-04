"""MCP 서버 인스턴스.

tool 등록은 `app/tools/` 의 `@mcp.tool()` 이 하고, `app/__main__.py` 가
`import app.tools` 로 그 부수효과를 일으킨다. 여기서 import 하면 순환이 된다.
"""

from mcp.server.mcpserver import MCPServer
from starlette.requests import Request
from starlette.responses import JSONResponse

from app import __version__
from app.config import settings

INSTRUCTIONS = """\
한국 주식 거래 도구. KIS Open API로 시세·계좌를 조회하고 주문 승인안을 만든다.

- 이 서버는 주문을 실행하지 않는다. `create_order_draft`는 검증된 승인안만 만들며,
  실제 주문은 사용자가 승인 카드를 누른 뒤 별도 경로로 나간다.
- 종목코드를 추측하지 말고 반드시 `search_stock`으로 조회한다.
- 응답의 숫자를 다시 계산하거나 반올림하지 않는다. 받은 값을 그대로 쓴다.
"""


mcp: MCPServer = MCPServer(
    name="sadalla-mcp",
    title="사달라 주식 도구",
    version=__version__,
    instructions=INSTRUCTIONS,
    log_level=settings.log_level,
)


@mcp.custom_route("/health", methods=["GET"], include_in_schema=False)
async def health(request: Request) -> JSONResponse:
    """기동 확인용. 시크릿은 노출하지 않는다."""
    return JSONResponse(
        {
            "status": "ok",
            "version": __version__,
            "mode": settings.mcp_mode,
            "trading_enabled": settings.trading_enabled,
            "tools": len(await mcp.list_tools()),
        }
    )
