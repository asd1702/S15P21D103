import { useLayoutEffect, useRef } from "react";
import type { ConversationMessage } from "./useChatMessages";

interface ScrollSnapshot {
  chatId: number | null;
  firstKey: string | undefined;
  lastKey: string | undefined;
  scrollHeight: number;
}

export const useConversationScroll = (
  chatId: number | null,
  messages: ConversationMessage[],
  isAwaitingReply: boolean,
) => {
  const containerRef = useRef<HTMLDivElement>(null);
  const snapshotRef = useRef<ScrollSnapshot | null>(null);

  useLayoutEffect(() => {
    const container = containerRef.current;

    if (!container) {
      snapshotRef.current = null;
      return;
    }

    const firstKey = messages[0]?.key;
    const lastKey = messages[messages.length - 1]?.key;
    const previous = snapshotRef.current;

    if (!previous || previous.chatId !== chatId || previous.lastKey !== lastKey) {
      container.scrollTop = container.scrollHeight;
    } else if (previous.firstKey !== firstKey) {
      container.scrollTop += container.scrollHeight - previous.scrollHeight;
    }

    snapshotRef.current = {
      chatId,
      firstKey,
      lastKey,
      scrollHeight: container.scrollHeight,
    };
  }, [chatId, messages, isAwaitingReply]);

  return containerRef;
};
