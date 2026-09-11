import { authorizedRequest } from "../../../api/apiClient";
import { mockChatRooms } from "../../../mocks/ChatMocks";

export interface ChatRoom {
  chatId: number;
  chatTitle: string;
}

export interface CreateChatRoomRequest {
  message: string;
}

export interface CreateChatRoomResponse extends ChatRoom {
  createdAt: string;
}

export interface ChatMessage {
  id: number;
  role: "user" | "assistant";
  content: string;
  createdAt: string;
}

const MOCK_DELAY = 600;

export const getChatRooms = async (): Promise<ChatRoom[]> => {
  await new Promise((resolve) => setTimeout(resolve, MOCK_DELAY));
  return mockChatRooms;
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
