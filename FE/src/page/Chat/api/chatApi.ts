import { mockChatRooms } from "../../../mocks/ChatMocks";

export interface ChatRoom {
  chatId: number;
  chatTitle: string;
}

const MOCK_DELAY = 600;

export const getChatRooms = async (): Promise<ChatRoom[]> => {
  await new Promise((resolve) => setTimeout(resolve, MOCK_DELAY));
  return mockChatRooms;
};
