import { useCallback, useRef, useState } from "react";
import type { ChatMessage } from "../api/chatApi";

const EMPTY_MESSAGES: ChatMessage[] = [];

export const useChatMessages = (activeChatId: number | null) => {
  const [messagesByChatId, setMessagesByChatId] = useState<
    Record<number, ChatMessage[]>
  >({});
  const nextIdRef = useRef(1);

  const addMessage = useCallback(
    (chatId: number, message: Omit<ChatMessage, "id">) => {
      const id = nextIdRef.current;
      nextIdRef.current += 1;

      setMessagesByChatId((prev) => ({
        ...prev,
        [chatId]: [...(prev[chatId] ?? []), { ...message, id }],
      }));
    },
    [],
  );

  const messages =
    activeChatId === null
      ? EMPTY_MESSAGES
      : (messagesByChatId[activeChatId] ?? EMPTY_MESSAGES);

  return { messages, addMessage };
};
