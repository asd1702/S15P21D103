"""MQ 요청·응답 봉투의 v0.1.0 전송 모델."""

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from app.schemas import Env, OrderApproval

SCHEMA_VERSION: Literal["0.1.0"] = "0.1.0"


def _to_camel(value: str) -> str:
    first, *rest = value.split("_")
    return first + "".join(part.capitalize() for part in rest)


class MQModel(BaseModel):
    """내부 snake_case와 계약의 camelCase를 엄격하게 연결한다."""

    model_config = ConfigDict(
        alias_generator=_to_camel,
        populate_by_name=True,
        extra="forbid",
    )


class RequestSession(MQModel):
    user_id: str = Field(min_length=1)
    chat_id: str = Field(min_length=1)
    thread_id: str | None = Field(default=None, min_length=1)
    env: Env


class ResponseSession(MQModel):
    user_id: str = Field(min_length=1)
    chat_id: str = Field(min_length=1)
    thread_id: str = Field(min_length=1)
    env: Env


class RequestPayload(MQModel):
    message: str = Field(min_length=1)


class AgentRequestMessage(MQModel):
    schema_version: Literal["0.1.0"]
    request_id: UUID
    correlation_id: str = Field(min_length=1)
    trace_id: str = Field(min_length=1)
    issued_at: datetime
    deadline_at: datetime | None = None
    attempt: int = Field(ge=1, strict=True)
    session: RequestSession
    payload: RequestPayload

    @field_validator("request_id", "issued_at", "deadline_at", mode="before")
    @classmethod
    def require_json_string(cls, value: object) -> object:
        if value is not None and not isinstance(value, str):
            raise ValueError("UUID와 시간 값은 JSON 문자열이어야 합니다.")
        return value

    @field_validator("issued_at", "deadline_at")
    @classmethod
    def require_timezone(cls, value: datetime | None) -> datetime | None:
        if value is not None and value.utcoffset() is None:
            raise ValueError("시간에는 UTC 오프셋이 필요합니다.")
        return value


class OrderApprovalMessage(MQModel):
    approval_id: str = Field(min_length=1)
    env: Env
    symbol: str = Field(min_length=1)
    name: str
    side: Literal["BUY", "SELL"]
    qty: int = Field(ge=1)
    order_type: Literal["LIMIT", "MARKET"]
    price: int | None = None
    estimated_amount: int
    is_estimate: bool = False
    reference_price: int | None = None
    worst_case_amount: int | None = None
    is_full_sell: bool = False
    profit_loss: int | None = None
    profit_loss_rate: float | None = None
    expires_at: str
    warnings: list[str] = Field(default_factory=list)

    @classmethod
    def from_domain(cls, approval: OrderApproval) -> OrderApprovalMessage:
        return cls.model_validate(approval.model_dump())

    @field_validator("expires_at")
    @classmethod
    def validate_expires_at(cls, value: str) -> str:
        try:
            parsed = datetime.fromisoformat(value)
        except ValueError as exc:
            raise ValueError("expires_at은 ISO-8601 date-time이어야 합니다.") from exc
        if parsed.utcoffset() is None:
            raise ValueError("expires_at에는 UTC 오프셋이 필요합니다.")
        return value

    @model_validator(mode="after")
    def validate_order_price(self) -> OrderApprovalMessage:
        if self.order_type == "LIMIT" and (self.price is None or self.price < 1):
            raise ValueError("지정가 승인안에는 1 이상의 price가 필요합니다.")
        if self.order_type == "MARKET" and self.price is not None:
            raise ValueError("시장가 승인안의 price는 null이어야 합니다.")
        return self


class MQResult(MQModel):
    reply: str
    approval: OrderApprovalMessage | None = None


MQErrorCode = Literal[
    "SCHEMA_INVALID",
    "UNSUPPORTED_VERSION",
    "SESSION_BINDING_MISMATCH",
    "DEADLINE_EXCEEDED",
    "SESSION_BUSY",
    "INTERNAL",
]


class MQError(MQModel):
    code: MQErrorCode
    message: str = Field(min_length=1)
    retryable: bool


class AgentResponseMessage(MQModel):
    schema_version: Literal["0.1.0"] = SCHEMA_VERSION
    request_id: UUID
    correlation_id: str = Field(min_length=1)
    trace_id: str = Field(min_length=1)
    produced_at: datetime
    attempt: int = Field(ge=1)
    replayed: bool = False
    session: ResponseSession
    status: Literal["ok", "error"]
    result: MQResult | None = None
    error: MQError | None = None

    @field_validator("produced_at")
    @classmethod
    def require_produced_at_timezone(cls, value: datetime) -> datetime:
        if value.utcoffset() is None:
            raise ValueError("produced_at에는 UTC 오프셋이 필요합니다.")
        return value

    @model_validator(mode="after")
    def validate_status_payload(self) -> AgentResponseMessage:
        if self.status == "ok" and (self.result is None or self.error is not None):
            raise ValueError("ok 응답에는 result만 필요합니다.")
        if self.status == "error" and (self.error is None or self.result is not None):
            raise ValueError("error 응답에는 error만 필요합니다.")
        return self

    def to_payload(self) -> dict[str, object]:
        """브로커 발행기에 넘길 JSON 호환 camelCase 사전."""
        return self.model_dump(mode="json", by_alias=True)
