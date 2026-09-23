import type {
  ApprovalStatus,
  OrderApproval,
  OrderSide,
  OrderType,
} from "./chatApi";

const SIDES: readonly OrderSide[] = ["BUY", "SELL"];
const ORDER_TYPES: readonly OrderType[] = ["LIMIT", "MARKET"];
const STATUSES: readonly ApprovalStatus[] = [
  "READY",
  "APPROVED",
  "EXPIRED",
  "SUPERSEDED",
  "SUBMITTING",
  "SUBMITTED",
  "PARTIALLY_FILLED",
  "FILLED",
  "REJECTED",
  "FAILED",
  "CANCELED",
  "DECLINED",
  // 승인 카드의 ApprovalStatus 와 같은 집합이어야 한다. 빠지면 그 상태의 SSE 가 조용히 버려진다.
  "UNKNOWN",
];

export type AiJobOutcome = "COMPLETED" | "FAILED";

export interface AiJobEvent {
  chatId: number;
  outcome: AiJobOutcome;
  message: string | null;
}

const AI_JOB_OUTCOMES: Record<string, AiJobOutcome> = {
  AI_JOB_COMPLETED: "COMPLETED",
  AI_JOB_FAILED: "FAILED",
  AI_JOB_TIMED_OUT: "FAILED",
  AI_JOB_CANCELLED: "FAILED",
};

/** 서버가 orders 에 기록하는 주문 생애주기 상태. 승인 카드의 상태 집합과 다르다. */
const ORDER_STATE_STATUSES: readonly ApprovalStatus[] = [
  "SUBMITTING",
  "SUBMITTED",
  "PARTIALLY_FILLED",
  "FILLED",
  "CANCELED",
  "REJECTED",
  "FAILED",
  "UNKNOWN",
];

/**
 * 주문 상태가 바뀔 때 오는 이벤트.
 *
 * <p>주의할 것이 둘 있다. {@code orderId} 는 서버 내부 번호이지 증권사 주문번호가
 * 아니고, {@code messageId} 는 주문 카드가 붙은 메시지가 아니라 이번 변경으로 새로
 * 만들어진 안내 메시지다. 카드를 찾을 때는 반드시 {@code approvalId} 를 쓴다.</p>
 */
export interface OrderStateEvent {
  eventId: string;
  orderId: number;
  approvalId: string;
  userId: number;
  /** 이벤트 순서. 같거나 작은 값이 오면 이미 반영했거나 뒤늦게 온 것이다. */
  stateVersion: number;
  status: ApprovalStatus;
  requestedQuantity: number;
  filledQuantity: number;
  brokerRemainingQuantity: number | null;
  brokerCanceledQuantity: number | null;
  filledNotional: number | null;
  averageFillPrice: number | null;
  side: OrderSide;
  orderType: OrderType;
  /** 이번 변경으로 안내 메시지가 생겼을 때만 채워진다. 시장가 접수·부분체결은 비어 있다. */
  chatId: number | null;
  messageId: number | null;
}

const isOneOf = <T extends string>(
  value: unknown,
  allowed: readonly T[],
): value is T => typeof value === "string" && allowed.includes(value as T);

// 모르는 상태라고 카드를 비우면 주문 기록이 조용히 사라진다. 결과 확인 안내로 남긴다.
export const toApprovalStatus = (value: unknown): ApprovalStatus =>
  isOneOf(value, STATUSES) ? value : "UNKNOWN";

const optionalNumber = (value: unknown): number | null =>
  typeof value === "number" ? value : null;

const optionalString = (value: unknown): string | null =>
  typeof value === "string" ? value : null;

const asRecord = (value: unknown): Record<string, unknown> | null =>
  typeof value === "object" && value !== null
    ? (value as Record<string, unknown>)
    : null;

export const parseOrderApproval = (data: unknown): OrderApproval | null => {
  const source = asRecord(data);

  if (source === null) {
    return null;
  }

  const { approvalId, symbol, side, qty, orderType, estimatedAmount, expiresAt, status } =
    source;

  if (typeof approvalId !== "string" || typeof symbol !== "string") {
    return null;
  }

  if (!isOneOf(side, SIDES) || !isOneOf(orderType, ORDER_TYPES)) {
    return null;
  }

  if (typeof qty !== "number" || typeof estimatedAmount !== "number") {
    return null;
  }

  if (typeof expiresAt !== "string" || typeof status !== "string") {
    return null;
  }

  return {
    approvalId,
    env: typeof source.env === "string" ? source.env : "demo",
    symbol,
    name: typeof source.name === "string" ? source.name : symbol,
    side,
    qty,
    orderType,
    price: optionalNumber(source.price),
    estimatedAmount,
    isEstimate: source.isEstimate === true,
    referencePrice: optionalNumber(source.referencePrice),
    worstCaseAmount: optionalNumber(source.worstCaseAmount),
    isFullSell: source.isFullSell === true,
    profitLoss: optionalNumber(source.profitLoss),
    profitLossRate: optionalNumber(source.profitLossRate),
    warnings: Array.isArray(source.warnings)
      ? source.warnings.filter(
          (warning): warning is string => typeof warning === "string",
        )
      : [],
    expiresAt,
    status: toApprovalStatus(status),
    orderId: optionalString(source.orderId),
    filledQty: optionalNumber(source.filledQty),
    filledPrice: optionalNumber(source.filledPrice),
    reason: optionalString(source.reason),
  };
};

export const parseOrderStateEvent = (data: unknown): OrderStateEvent | null => {
  const source = asRecord(data);

  if (source === null) {
    return null;
  }

  const { eventId, eventType, orderId, approvalId, userId, stateVersion, status } =
    source;

  if (eventType !== "ORDER_STATE_CHANGED" || typeof eventId !== "string") {
    return null;
  }
  if (typeof orderId !== "number" || typeof approvalId !== "string") {
    return null;
  }
  if (typeof userId !== "number" || typeof stateVersion !== "number") {
    return null;
  }
  // 모르는 상태를 카드에 밀어 넣으면 화면이 엉뚱해진다. 버리는 편이 안전하다.
  if (!isOneOf(status, ORDER_STATE_STATUSES)) {
    return null;
  }
  if (!isOneOf(source.side, SIDES) || !isOneOf(source.orderType, ORDER_TYPES)) {
    return null;
  }
  if (
    typeof source.requestedQuantity !== "number" ||
    typeof source.filledQuantity !== "number"
  ) {
    return null;
  }

  return {
    eventId,
    orderId,
    approvalId,
    userId,
    stateVersion,
    status,
    requestedQuantity: source.requestedQuantity,
    filledQuantity: source.filledQuantity,
    brokerRemainingQuantity: optionalNumber(source.brokerRemainingQuantity),
    brokerCanceledQuantity: optionalNumber(source.brokerCanceledQuantity),
    filledNotional: optionalNumber(source.filledNotional),
    averageFillPrice: optionalNumber(source.averageFillPrice),
    side: source.side,
    orderType: source.orderType,
    // 시장가 접수와 부분체결은 안내 메시지를 만들지 않는다. 없다고 이벤트를 버리면 안 된다.
    chatId: optionalNumber(source.chatId),
    messageId: optionalNumber(source.messageId),
  };
};

export const parseAiJobEvent = (data: unknown): AiJobEvent | null => {
  const source = asRecord(data);

  if (source === null) {
    return null;
  }

  const { chatId, eventType } = source;

  if (typeof chatId !== "number" || typeof eventType !== "string") {
    return null;
  }

  const outcome = AI_JOB_OUTCOMES[eventType];

  if (outcome === undefined) {
    return null;
  }

  const message = optionalString(source.publicMessage);

  return {
    chatId,
    outcome,
    message: message !== null && message.trim() !== "" ? message : null,
  };
};
