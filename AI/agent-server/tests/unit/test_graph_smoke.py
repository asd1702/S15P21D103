"""그래프 구조 스모크 테스트.

실제 LLM은 호출하지 않는다(크레딧 보호). agent 노드가 쓰는 get_llm을 가짜로 바꿔치기한다.
"""

from langchain_core.messages import AIMessage, HumanMessage
from langgraph.checkpoint.memory import InMemorySaver

from app.graph.builder import build_graph


class FakeLLM:
    """ainvoke만 흉내내는 최소 대역."""

    def __init__(self, reply: str = "pong"):
        self.reply = reply
        self.calls: list[list] = []

    async def ainvoke(self, messages, **kwargs):
        self.calls.append(messages)
        return AIMessage(content=self.reply)


def test_graph_compiles_with_expected_nodes():
    graph = build_graph()

    assert "agent" in graph.get_graph().nodes


async def test_graph_appends_response_and_counts_iteration(monkeypatch):
    fake = FakeLLM()
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: fake)

    graph = build_graph()
    result = await graph.ainvoke({"messages": [HumanMessage(content="ping")], "iteration": 0})

    assert result["messages"][-1].text == "pong"
    assert result["iteration"] == 1
    # 시스템 프롬프트가 맨 앞에 붙어 LLM에 전달된다.
    assert fake.calls[0][0].type == "system"


async def test_checkpointer_keeps_thread_history(monkeypatch):
    monkeypatch.setattr("app.graph.nodes.agent.get_llm", lambda *a, **kw: FakeLLM())

    graph = build_graph(checkpointer=InMemorySaver())
    config = {"configurable": {"thread_id": "t1"}}

    first_input = {"messages": [HumanMessage(content="첫 번째")], "iteration": 0}
    await graph.ainvoke(first_input, config=config)
    second = await graph.ainvoke({"messages": [HumanMessage(content="두 번째")]}, config=config)

    # 같은 thread_id면 이전 대화가 남아 있어야 한다.
    assert len(second["messages"]) == 4
