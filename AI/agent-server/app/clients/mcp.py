"""MCP Tool 로딩과 요청별 인증 컨텍스트 전달."""

import logging
from collections.abc import Awaitable, Callable, Mapping, Sequence
from typing import Any

from langchain_core.tools import BaseTool
from langchain_mcp_adapters.client import MultiServerMCPClient
from langchain_mcp_adapters.interceptors import MCPToolCallRequest, MCPToolCallResult

from app.config import Settings, get_settings
from app.graph.state import Feature, RequestContext
from app.schemas import Env

logger = logging.getLogger(__name__)

# MCP 명세 v1.2의 전체 Tool. 하나라도 사라지면 계약 불일치로 본다.
REQUIRED_TOOL_NAMES = frozenset(
    {
        "search_stock",
        "get_stock_quote",
        "get_price_history",
        "get_account_balance",
        "get_holdings",
        "get_orderable_qty",
        "analyze_portfolio",
        "create_order_draft",
        "get_order_history",
        "get_market_index",
        "get_market_movers",
        "get_investment_opinion",
    }
)

FEATURE_TOOL_NAMES: dict[Feature, frozenset[str]] = {
    "general": frozenset(),
    "order": frozenset(
        {
            "create_order_draft",
            "get_order_history",
            "get_orderable_qty",
            "get_stock_quote",
            "search_stock",
        }
    ),
    "stock_analysis": frozenset(
        {
            "get_stock_quote",
            "get_price_history",
            "get_investment_opinion",
            "search_stock",
        }
    ),
    "portfolio": frozenset(
        {
            "analyze_portfolio",
            "get_holdings",
            "get_account_balance",
        }
    ),
    "insight": frozenset(
        {
            "get_market_index",
            "get_market_movers",
            "get_investment_opinion",
            "search_stock",
        }
    ),
}


class MCPUnavailableError(RuntimeError):
    """MCP 서버 연결 또는 tools/list 로딩 실패."""


class MCPToolContractError(RuntimeError):
    """필수 MCP Tool이 tools/list에서 누락됨."""


class MCPContextError(RuntimeError):
    """Tool 호출에 필요한 요청 컨텍스트가 없음."""


def _context_value(context: object, name: str) -> Any:
    if isinstance(context, Mapping):
        return context.get(name)
    return getattr(context, name, None)


async def inject_context_headers(
    request: MCPToolCallRequest,
    handler: Callable[[MCPToolCallRequest], Awaitable[MCPToolCallResult]],
) -> MCPToolCallResult:
    """LangGraph runtime context를 MCP HTTP 헤더로 변환한다."""
    runtime = request.runtime
    context = getattr(runtime, "context", None)
    if context is None:
        raise MCPContextError("MCP 호출에 RequestContext가 필요합니다.")

    user_id = _context_value(context, "user_id")
    env = _context_value(context, "env")
    trace_id = _context_value(context, "trace_id")
    if not all((user_id, env, trace_id)):
        raise MCPContextError("MCP 호출 컨텍스트의 필수 값이 누락되었습니다.")

    headers = {
        "X-User-Id": str(user_id),
        "X-Env": str(env),
        "X-Trace-Id": str(trace_id),
    }
    try:
        return await handler(request.override(headers=headers))
    except MCPContextError:
        raise
    except Exception as exc:
        raise MCPUnavailableError("MCP Tool 호출에 실패했습니다.") from exc


def validate_tool_contract(tools: Sequence[BaseTool]) -> None:
    """명세 v1.2의 12개 Tool이 모두 노출되는지 확인한다."""
    names = {tool.name for tool in tools}
    missing = REQUIRED_TOOL_NAMES - names
    if missing:
        joined = ", ".join(sorted(missing))
        raise MCPToolContractError(f"필수 MCP Tool이 누락되었습니다: {joined}")


def tools_by_feature(tools: Sequence[BaseTool]) -> dict[Feature, list[BaseTool]]:
    """tools/list 결과를 명세의 기능별 허용 목록으로 제한한다."""
    return {
        feature: [tool for tool in tools if tool.name in allowed]
        for feature, allowed in FEATURE_TOOL_NAMES.items()
    }


async def load_mcp_tools(settings: Settings | None = None) -> list[BaseTool]:
    """Streamable HTTP MCP 서버에서 LangChain 호환 Tool을 읽는다."""
    settings = settings or get_settings()
    client = MultiServerMCPClient(
        {
            "sadalla": {
                "transport": "streamable_http",
                "url": settings.mcp_server_url,
                "timeout": settings.mcp_timeout_seconds,
                "sse_read_timeout": settings.mcp_timeout_seconds,
            }
        },
        tool_interceptors=[inject_context_headers],
        handle_tool_errors=True,
    )
    try:
        tools = await client.get_tools(server_name="sadalla")
    except Exception as exc:
        raise MCPUnavailableError("MCP 서버에서 Tool 목록을 불러오지 못했습니다.") from exc

    validate_tool_contract(tools)
    return tools


def make_request_context(user_id: str, env: Env, trace_id: str) -> RequestContext:
    """타입 검증을 마친 AgentRequest 값으로 런타임 컨텍스트를 만든다."""
    return RequestContext(user_id=user_id, env=env, trace_id=trace_id)
