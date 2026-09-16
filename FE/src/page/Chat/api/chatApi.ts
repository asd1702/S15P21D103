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

export interface ChatMessage {
  id: number;
  role: "user" | "assistant";
  content: string;
  createdAt: string;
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
