import { authorizedRequest } from "../../../api/apiClient";

export interface ChatRoom {
  chatId: number;
  chatTitle: string;
  createdAt: string;
}

export interface ChatRoomPage {
  chats: ChatRoom[];
  nextCursor: number | null;
  hasNext: boolean;
}

export interface CreateChatRoomRequest {
  message: string;
}

export type CreateChatRoomResponse = ChatRoom;

export type MessageRole = "USER" | "ASSISTANT";

export type OrderSide = "BUY" | "SELL";

export type OrderType = "LIMIT" | "MARKET";

export type ApprovalStatus =
  | "READY"
  | "EXPIRED"
  | "SUPERSEDED"
  | "SUBMITTED"
  | "PARTIALLY_FILLED"
  | "FILLED"
  | "REJECTED"
  | "CANCELED";

export interface OrderApproval {
  approvalId: string;
  env: string;
  symbol: string;
  name: string;
  side: OrderSide;
  qty: number;
  orderType: OrderType;
  price: number | null;
  estimatedAmount: number;
  isEstimate: boolean;
  referencePrice: number | null;
  worstCaseAmount: number | null;
  isFullSell: boolean;
  profitLoss: number | null;
  profitLossRate: number | null;
  warnings: string[];
  expiresAt: string;
  status: ApprovalStatus;
  orderId: string | null;
  filledQty?: number | null;
  filledPrice?: number | null;
  reason?: string | null;
}

export interface ChatMessage {
  messageId: number;
  chatId: number;
  role: MessageRole;
  content: string;
  createdAt: string;
  approval: OrderApproval | null;
}

export interface ConfirmOrderResponse {
  orderId: string;
  status: ApprovalStatus;
}

export interface ChatMessagePage {
  messages: ChatMessage[];
  nextCursor: number | null;
  hasNext: boolean;
}

export interface SendChatMessageRequest {
  content: string;
}

export const MESSAGE_MAX_LENGTH = 4000;

export const CHAT_TITLE_MAX_LENGTH = 50;

export interface UpdateChatRoomTitleRequest {
  chatTitle: string;
}

const PAGE_SIZE = 20;

export const getChatRooms = (cursor?: number | null): Promise<ChatRoomPage> => {
  const params = new URLSearchParams({ size: String(PAGE_SIZE) });

  if (cursor) {
    params.set("cursor", String(cursor));
  }

  return authorizedRequest<ChatRoomPage>(`/v1/chats?${params}`);
};

export const createChatRoom = (
  message: string,
): Promise<CreateChatRoomResponse> => {
  const payload: CreateChatRoomRequest = { message };

  return authorizedRequest<CreateChatRoomResponse>("/v1/chats", {
    method: "POST",
    body: JSON.stringify(payload),
  });
};

export const deleteChatRoom = (chatId: number): Promise<void> =>
  authorizedRequest<void>(`/v1/chats/${chatId}`, { method: "DELETE" });

export const updateChatRoomTitle = (
  chatId: number,
  chatTitle: string,
): Promise<ChatRoom> => {
  const payload: UpdateChatRoomTitleRequest = { chatTitle };

  return authorizedRequest<ChatRoom>(`/v1/chats/${chatId}`, {
    method: "PATCH",
    body: JSON.stringify(payload),
  });
};

export const getChatMessages = (
  chatId: number,
  cursor?: number | null,
): Promise<ChatMessagePage> => {
  const params = new URLSearchParams({ size: String(PAGE_SIZE) });

  if (cursor) {
    params.set("cursor", String(cursor));
  }

  return authorizedRequest<ChatMessagePage>(
    `/v1/chats/${chatId}/messages?${params}`,
  );
};

export const confirmOrder = (
  approvalId: string,
): Promise<ConfirmOrderResponse> =>
  authorizedRequest<ConfirmOrderResponse>("/v1/orders", {
    method: "POST",
    body: JSON.stringify({ approvalId }),
  });

export const sendChatMessage = (
  chatId: number,
  content: string,
): Promise<ChatMessage> => {
  const payload: SendChatMessageRequest = { content };

  return authorizedRequest<ChatMessage>(`/v1/chats/${chatId}/messages`, {
    method: "POST",
    body: JSON.stringify(payload),
  });
};
