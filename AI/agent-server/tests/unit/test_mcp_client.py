"""MCP Tool 계약과 요청 헤더 테스트."""

from types import SimpleNamespace

import pytest
from langchain_core.tools import StructuredTool
from langchain_mcp_adapters.interceptors import MCPToolCallRequest
from mcp.types import CallToolResult, TextContent

from app.clients.mcp import (
    FEATURE_TOOL_NAMES,
    REQUIRED_TOOL_NAMES,
    MCPContextError,
    MCPToolContractError,
    MCPUnavailableError,
    inject_context_headers,
    tools_by_feature,
    validate_tool_contract,
)
from app.graph.state import RequestContext


def fake_tool(name: str) -> StructuredTool:
    return StructuredTool.from_function(
        func=lambda: {"ok": True},
        name=name,
        description=f"{name} test tool",
    )


def test_required_tool_contract_and_feature_allowlists():
    tools = [fake_tool(name) for name in sorted(REQUIRED_TOOL_NAMES)]

    validate_tool_contract(tools)
    grouped = tools_by_feature(tools)

    assert len(tools) == 12
    for feature, feature_tools in grouped.items():
        assert {tool.name for tool in feature_tools} == FEATURE_TOOL_NAMES[feature]


def test_missing_required_tool_fails_fast():
    with pytest.raises(MCPToolContractError, match="search_stock"):
        validate_tool_contract([])


async def test_runtime_context_is_injected_as_headers():
    captured = None

    async def handler(request):
        nonlocal captured
        captured = request
        return CallToolResult(content=[TextContent(type="text", text="ok")])

    request = MCPToolCallRequest(
        name="get_holdings",
        args={},
        server_name="sadalla",
        runtime=SimpleNamespace(
            context=RequestContext(user_id="u-1", env="demo", trace_id="trace-1")
        ),
    )
    await inject_context_headers(request, handler)

    assert captured.headers == {
        "X-User-Id": "u-1",
        "X-Env": "demo",
        "X-Trace-Id": "trace-1",
    }
    assert captured.args == {}


async def test_missing_runtime_context_is_rejected():
    async def handler(request):
        raise AssertionError("컨텍스트가 없으면 MCP를 호출하면 안 된다")

    request = MCPToolCallRequest(
        name="get_holdings",
        args={},
        server_name="sadalla",
        runtime=None,
    )
    with pytest.raises(MCPContextError):
        await inject_context_headers(request, handler)


async def test_transport_failure_is_normalized():
    async def handler(request):
        raise OSError("offline")

    request = MCPToolCallRequest(
        name="get_holdings",
        args={},
        server_name="sadalla",
        runtime=SimpleNamespace(
            context=RequestContext(user_id="u-1", env="demo", trace_id="trace-1")
        ),
    )
    with pytest.raises(MCPUnavailableError):
        await inject_context_headers(request, handler)
