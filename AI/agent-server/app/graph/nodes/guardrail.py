"""주문 의도를 구조화하고 위험하거나 불완전한 Tool 호출을 사전에 막는다."""

from langchain_core.messages import AIMessage, HumanMessage

from app.clients.llm import get_llm
from app.config import get_settings
from app.graph.state import GraphState, OrderIntent, OrderSlot

ORDER_INTENT_PROMPT = """사용자의 최신 주문 관련 요청을 구조화하세요.
- CREATE: 매수·매도 승인안 생성
- HISTORY: 주문·체결·미체결 내역 조회
- ORDERABLE: 매수·매도 가능 수량 조회
- CANCEL: 주문 취소 요청
- MODIFY: 주문 정정 요청
- UNKNOWN: 위 분류를 확정할 수 없는 주문 관련 요청
이전 대화가 있어야 이해되는 후속 발화는 대화 맥락을 반영하세요.
사용자가 직접 말하지 않은 종목, 방향, 수량, 주문유형, 가격은 추측하지 말고 null로 두세요.
전량·모두·다·보유분 전체·ALL은 quantity="ALL"로 보존하세요.
지정가는 LIMIT, 시장가는 MARKET으로 표기하세요."""

_SLOT_LABELS: dict[OrderSlot, str] = {
    "stock": "종목",
    "side": "매수·매도 방향",
    "quantity": "수량",
    "order_type": "주문 유형(지정가·시장가)",
    "price": "지정가 가격",
}

UNSUPPORTED_FULL_BUY_REPLY = (
    "전량 매수는 지원하지 않습니다. 매수할 수량을 주 단위로 지정해 주세요."
)
UNSUPPORTED_CANCEL_REPLY = (
    "주문 취소는 지원하지 않습니다. 미체결 상태는 확인할 수 있으며, "
    "취소는 증권사 앱(HTS/MTS)에서 직접 해 주세요."
)
UNSUPPORTED_MODIFY_REPLY = (
    "주문 정정은 지원하지 않습니다. 현재 주문 상태를 확인한 뒤, "
    "정정은 증권사 앱(HTS/MTS)에서 직접 해 주세요."
)


def missing_order_slots(intent: OrderIntent) -> tuple[OrderSlot, ...]:
    """주문 승인안을 만들기 전에 사용자에게 확인할 필드를 반환한다."""
    if intent.kind != "CREATE":
        return ()

    missing: list[OrderSlot] = []
    if intent.stock is None and intent.symbol is None:
        missing.append("stock")
    if intent.side is None:
        missing.append("side")
    if intent.quantity is None:
        missing.append("quantity")
    if intent.order_type is None:
        missing.append("order_type")
    elif intent.order_type == "LIMIT" and intent.price is None:
        missing.append("price")
    return tuple(missing)


def should_block_order(state: GraphState) -> bool:
    """Tool 호출 전에 사용자 응답으로 돌려보내야 하는 상태인지 판정한다."""
    intent = state.get("order_intent")
    if intent is None:
        return True
    if intent.kind in ("CANCEL", "MODIFY"):
        return True
    if intent.kind != "CREATE":
        return False
    if state.get("order_missing_slots"):
        return True
    return intent.quantity == "ALL" and intent.side == "BUY"


def render_order_guardrail_reply(state: GraphState) -> str:
    """차단 이유를 사용자가 다음 행동을 알 수 있는 문구로 바꾼다."""
    intent = state.get("order_intent")
    if intent is None:
        return "주문 요청을 확인하지 못했습니다. 주문 내용을 다시 말씀해 주세요."
    if intent.kind == "CANCEL":
        return UNSUPPORTED_CANCEL_REPLY
    if intent.kind == "MODIFY":
        return UNSUPPORTED_MODIFY_REPLY
    if intent.kind == "CREATE" and intent.quantity == "ALL" and intent.side == "BUY":
        return UNSUPPORTED_FULL_BUY_REPLY

    missing = state.get("order_missing_slots", ())
    if missing:
        labels = ", ".join(_SLOT_LABELS[slot] for slot in missing)
        return f"주문을 준비하려면 다음 정보를 말씀해 주세요: {labels}."
    return "주문 요청을 확인하지 못했습니다. 주문 내용을 다시 말씀해 주세요."


def _conversation_messages(state: GraphState) -> list[HumanMessage | AIMessage]:
    return [
        message
        for message in state["messages"]
        if isinstance(message, HumanMessage)
        or (isinstance(message, AIMessage) and not message.tool_calls and bool(message.text))
    ][-8:]


async def order_guardrail_node(state: GraphState) -> dict:
    """대화에서 주문 Intent를 추출하고 필수 슬롯을 검증한다."""
    messages = _conversation_messages(state)
    latest_user = next(
        (message.text for message in reversed(messages) if isinstance(message, HumanMessage)),
        None,
    )
    if not latest_user:
        raise ValueError("주문 Guardrail에는 사용자 메시지가 필요합니다.")

    settings = get_settings()
    model = get_llm(settings.llm_model_utility).with_structured_output(OrderIntent)
    intent = await model.ainvoke(
        [{"role": "system", "content": ORDER_INTENT_PROMPT}, *messages]
    )
    if isinstance(intent, dict):
        intent = OrderIntent.model_validate(intent)
    # 출처 필드는 모델이 요약하거나 바꾸지 못하도록 최신 사용자 원문으로 고정한다.
    intent = intent.model_copy(update={"origin_utterance": latest_user})

    return {
        "order_intent": intent,
        "order_missing_slots": missing_order_slots(intent),
    }


async def order_guardrail_reply_node(state: GraphState) -> dict[str, list[AIMessage]]:
    """차단된 주문 요청에 Tool을 호출하지 않고 안내한다."""
    return {"messages": [AIMessage(content=render_order_guardrail_reply(state))]}
