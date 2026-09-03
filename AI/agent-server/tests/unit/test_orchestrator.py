"""orchestrator 계약 테스트.

실제 LLM은 호출하지 않는다.
"""

import asyncio

import pytest

from app.schemas import AgentRequest
from app.services import orchestrator


def make_request(**overrides) -> AgentRequest:
    payload = {
        "message": "삼성전자 얼마야?",
        "user_id": "u1",
        "env": "vps",
        "trace_id": "trace-1",
    }
    payload.update(overrides)
    return AgentRequest(**payload)


async def test_run_returns_reply_and_generates_thread_id(monkeypatch):
    async def fake_ainvoke(graph_input, config):
        # 컨텍스트가 그래프 상태로 전달되어야 한다.
        assert graph_input["user_id"] == "u1"
        assert graph_input["env"] == "vps"
        assert graph_input["trace_id"] == "trace-1"
        return {"messages": [_FakeMessage("253,500원입니다.")]}

    _patch_graph(monkeypatch, fake_ainvoke)

    result = await orchestrator.run(make_request())

    assert result.reply == "253,500원입니다."
    assert result.thread_id  # 미지정이면 새로 발급
    assert result.approval is None


async def test_run_keeps_given_thread_id(monkeypatch):
    async def fake_ainvoke(graph_input, config):
        assert config["configurable"]["thread_id"] == "t-42"
        return {"messages": [_FakeMessage("ok")]}

    _patch_graph(monkeypatch, fake_ainvoke)

    result = await orchestrator.run(make_request(thread_id="t-42"))

    assert result.thread_id == "t-42"


async def test_run_returns_message_instead_of_hanging_on_timeout(monkeypatch):
    async def slow_ainvoke(graph_input, config):
        await asyncio.sleep(1)
        raise AssertionError("타임아웃으로 중단되어야 한다")

    _patch_graph(monkeypatch, slow_ainvoke)
    # 상위(Java 20s)보다 먼저 끊는지만 확인하면 되므로 짧게 줄인다.
    monkeypatch.setattr(orchestrator.get_settings(), "agent_timeout_seconds", 0.05)

    result = await orchestrator.run(make_request())

    assert result.reply == orchestrator.TIMEOUT_REPLY


class _FakeMessage:
    def __init__(self, text: str):
        self.text = text


def _patch_graph(monkeypatch, ainvoke):
    class FakeGraph:
        async def ainvoke(self, graph_input, config):
            return await ainvoke(graph_input, config)

    monkeypatch.setattr(orchestrator, "get_compiled_graph", lambda: FakeGraph())


@pytest.mark.parametrize("bad_env", ["dev", "PROD", ""])
def test_env_is_restricted_to_prod_or_vps(bad_env):
    with pytest.raises(ValueError):
        make_request(env=bad_env)
