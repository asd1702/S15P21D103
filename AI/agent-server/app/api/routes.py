"""HTTP 엔드포인트."""

import uuid

from fastapi import APIRouter
from pydantic import BaseModel, Field

from app.services import orchestrator

router = APIRouter()


class ChatRequest(BaseModel):
    message: str = Field(min_length=1)
    # 생략하면 새 대화로 시작한다.
    thread_id: str | None = None


class ChatResponse(BaseModel):
    reply: str
    thread_id: str


@router.get("/health")
async def health() -> dict[str, str]:
    """의존성 없는 헬스체크."""
    return {"status": "ok"}


@router.post("/chat", response_model=ChatResponse)
async def chat(request: ChatRequest) -> ChatResponse:
    thread_id = request.thread_id or str(uuid.uuid4())
    reply = await orchestrator.run(request.message, thread_id)

    return ChatResponse(reply=reply, thread_id=thread_id)
