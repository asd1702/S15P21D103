"""그래프 조립.

현재 구조: START -> agent -> END

이후 MCP 도구가 붙으면 여기에 tools 노드와 조건부 엣지를 추가해
agent <-> tools ReAct 루프로 확장한다. state와 iteration 카운터는
그 확장을 전제로 미리 설계되어 있다.
"""

from langgraph.graph import END, START, StateGraph
from langgraph.graph.state import CompiledStateGraph

from app.graph.nodes.agent import agent_node
from app.graph.state import GraphState


def build_graph(checkpointer=None) -> CompiledStateGraph:
    """그래프를 컴파일해 반환한다.

    checkpointer를 넘기면 thread_id 단위로 대화가 이어진다.
    """
    graph = StateGraph(GraphState)

    graph.add_node("agent", agent_node)

    graph.add_edge(START, "agent")
    graph.add_edge("agent", END)

    return graph.compile(checkpointer=checkpointer)
