import { useCallback, useEffect, useRef, useState } from "react";
import { SERVER_EVENT } from "../../../api/eventStream";
import { useServerEvent } from "../../../hooks/useServerEvent";
import {
  getChatMessages,
  sendChatMessage,
  type ChatMessage,
} from "../api/chatApi";
import { parseChatMessage } from "../api/chatEvents";

const LOAD_FAILED_MESSAGE = "대화를 불러오지 못했어요.";
const LOAD_OLDER_FAILED_MESSAGE = "이전 대화를 불러오지 못했어요.";
const REPLY_TIMEOUT_MESSAGE = "답변을 받지 못했어요. 잠시 후 다시 확인해주세요.";
const REPLY_TIMEOUT_MS = 60000;

export type MessageStatus = "sending" | "sent" | "failed";

export interface ConversationMessage extends ChatMessage {
  key: string;
  status: MessageStatus;
  isLocal: boolean;
}

interface Conversation {
  messages: ConversationMessage[];
  nextCursor: number | null;
  hasOlder: boolean;
}

interface LoadResult {
  chatId: number;
  reloadKey: number;
  failed: boolean;
}

interface OlderLoadState {
  chatId: number;
  status: "loading" | "failed";
}

const EMPTY_CONVERSATION: Conversation = {
  messages: [],
  nextCursor: null,
  hasOlder: false,
};

const keyOf = (messageId: number) => `message-${messageId}`;

const fromServer = (message: ChatMessage): ConversationMessage => ({
  ...message,
  key: keyOf(message.messageId),
  status: "sent",
  isLocal: false,
});

const mergeFirstPage = (
  current: ConversationMessage[],
  page: ChatMessage[],
): ConversationMessage[] => {
  const serverIds = new Set(page.map((message) => message.messageId));
  const localOnly = current.filter(
    (message) => message.isLocal && !serverIds.has(message.messageId),
  );

  return [...page.map(fromServer), ...localOnly];
};

const prependOlder = (
  current: ConversationMessage[],
  older: ChatMessage[],
): ConversationMessage[] => {
  const existingKeys = new Set(current.map((message) => message.key));
  const newOnes = older
    .map(fromServer)
    .filter((message) => !existingKeys.has(message.key));

  return [...newOnes, ...current];
};

export const useChatMessages = (activeChatId: number | null) => {
  const [conversations, setConversations] = useState<
    Record<number, Conversation>
  >({});
  const [reloadKey, setReloadKey] = useState(0);
  const [loadResult, setLoadResult] = useState<LoadResult | null>(null);
  const [olderLoad, setOlderLoad] = useState<OlderLoadState | null>(null);
  const [sendingChatIds, setSendingChatIds] = useState<ReadonlySet<number>>(
    () => new Set(),
  );
  const [sentMessageIds, setSentMessageIds] = useState<ReadonlySet<number>>(
    () => new Set(),
  );
  const [timedOutChatIds, setTimedOutChatIds] = useState<ReadonlySet<number>>(
    () => new Set(),
  );
  const sendingRef = useRef(new Set<number>());
  const isLoadingOlderRef = useRef(false);

  const updateConversation = useCallback(
    (chatId: number, update: (conversation: Conversation) => Conversation) => {
      setConversations((prev) => ({
        ...prev,
        [chatId]: update(prev[chatId] ?? EMPTY_CONVERSATION),
      }));
    },
    [],
  );

  const clearReplyTimeout = useCallback((chatId: number) => {
    setTimedOutChatIds((prev) => {
      if (!prev.has(chatId)) {
        return prev;
      }
      const next = new Set(prev);
      next.delete(chatId);
      return next;
    });
  }, []);

  const receiveMessage = useCallback(
    (data: unknown) => {
      const message = parseChatMessage(data);

      if (message === null) {
        return;
      }

      clearReplyTimeout(message.chatId);
      setConversations((prev) => {
        const conversation = prev[message.chatId];

        if (
          conversation === undefined ||
          conversation.messages.some(
            (item) => item.messageId === message.messageId,
          )
        ) {
          return prev;
        }

        return {
          ...prev,
          [message.chatId]: {
            ...conversation,
            messages: [...conversation.messages, fromServer(message)],
          },
        };
      });
    },
    [clearReplyTimeout],
  );

  useServerEvent(SERVER_EVENT.MESSAGE, receiveMessage);

  const setSending = useCallback((chatId: number, sending: boolean) => {
    if (sending) {
      sendingRef.current.add(chatId);
    } else {
      sendingRef.current.delete(chatId);
    }
    setSendingChatIds(new Set(sendingRef.current));
  }, []);

  useEffect(() => {
    if (activeChatId === null) {
      return;
    }

    let isStale = false;
    const chatId = activeChatId;

    getChatMessages(chatId)
      .then((page) => {
        if (isStale) {
          return;
        }
        updateConversation(chatId, (conversation) => ({
          messages: mergeFirstPage(conversation.messages, page.messages),
          nextCursor: page.nextCursor,
          hasOlder: page.hasNext,
        }));
        setLoadResult({ chatId, reloadKey, failed: false });
      })
      .catch((caught) => {
        console.error(caught);
        if (!isStale) {
          setLoadResult({ chatId, reloadKey, failed: true });
        }
      });

    return () => {
      isStale = true;
    };
  }, [activeChatId, reloadKey, updateConversation]);

  const retry = useCallback(() => {
    setReloadKey((key) => key + 1);
  }, []);

  const conversation =
    activeChatId === null
      ? EMPTY_CONVERSATION
      : (conversations[activeChatId] ?? EMPTY_CONVERSATION);

  const isCurrentLoad =
    loadResult !== null &&
    loadResult.chatId === activeChatId &&
    loadResult.reloadKey === reloadKey;
  const isLoading = activeChatId !== null && !isCurrentLoad;
  const error = isCurrentLoad && loadResult.failed ? LOAD_FAILED_MESSAGE : "";

  const loadOlder = useCallback(async () => {
    if (activeChatId === null || isLoadingOlderRef.current) {
      return;
    }

    const chatId = activeChatId;
    const current = conversations[chatId];

    if (!current?.hasOlder || current.nextCursor === null) {
      return;
    }

    isLoadingOlderRef.current = true;
    setOlderLoad({ chatId, status: "loading" });

    try {
      const page = await getChatMessages(chatId, current.nextCursor);
      updateConversation(chatId, (previous) => ({
        messages: prependOlder(previous.messages, page.messages),
        nextCursor: page.nextCursor,
        hasOlder: page.hasNext,
      }));
      setOlderLoad(null);
    } catch (caught) {
      console.error(caught);
      setOlderLoad({ chatId, status: "failed" });
    } finally {
      isLoadingOlderRef.current = false;
    }
  }, [activeChatId, conversations, updateConversation]);

  const deliver = useCallback(
    async (chatId: number, key: string, content: string) => {
      try {
        const saved = await sendChatMessage(chatId, content);
        updateConversation(chatId, (previous) => ({
          ...previous,
          messages: previous.messages.map((message) =>
            message.key === key
              ? {
                  ...saved,
                  key: keyOf(saved.messageId),
                  status: "sent",
                  isLocal: true,
                }
              : message,
          ),
        }));
        setSentMessageIds((prev) => new Set(prev).add(saved.messageId));
      } catch (caught) {
        console.error(caught);
        updateConversation(chatId, (previous) => ({
          ...previous,
          messages: previous.messages.map((message) =>
            message.key === key ? { ...message, status: "failed" } : message,
          ),
        }));
      } finally {
        setSending(chatId, false);
      }
    },
    [setSending, updateConversation],
  );

  const send = useCallback(
    (chatId: number, content: string): boolean => {
      if (sendingRef.current.has(chatId)) {
        return false;
      }

      const key = `pending-${crypto.randomUUID()}`;
      const pending: ConversationMessage = {
        messageId: 0,
        chatId,
        role: "USER",
        content,
        createdAt: new Date().toISOString(),
        key,
        status: "sending",
        isLocal: true,
      };

      clearReplyTimeout(chatId);
      setSending(chatId, true);
      updateConversation(chatId, (previous) => ({
        ...previous,
        messages: [...previous.messages, pending],
      }));
      void deliver(chatId, key, content);

      return true;
    },
    [clearReplyTimeout, deliver, setSending, updateConversation],
  );

  const resend = useCallback(
    (message: ConversationMessage) => {
      const { chatId, key, content } = message;

      if (sendingRef.current.has(chatId)) {
        return;
      }

      setSending(chatId, true);
      updateConversation(chatId, (previous) => ({
        ...previous,
        messages: previous.messages.map((item) =>
          item.key === key ? { ...item, status: "sending" } : item,
        ),
      }));
      void deliver(chatId, key, content);
    },
    [deliver, setSending, updateConversation],
  );

  const lastMessage = conversation.messages[conversation.messages.length - 1];
  const isAwaitingReply =
    lastMessage !== undefined &&
    lastMessage.role === "USER" &&
    lastMessage.status === "sent" &&
    sentMessageIds.has(lastMessage.messageId);
  const awaitingMessageId = isAwaitingReply ? lastMessage.messageId : null;
  const isReplyTimedOut =
    isAwaitingReply &&
    activeChatId !== null &&
    timedOutChatIds.has(activeChatId);

  useEffect(() => {
    if (activeChatId === null || awaitingMessageId === null) {
      return;
    }

    const chatId = activeChatId;
    const timer = setTimeout(() => {
      setTimedOutChatIds((prev) => new Set(prev).add(chatId));
    }, REPLY_TIMEOUT_MS);

    return () => clearTimeout(timer);
  }, [activeChatId, awaitingMessageId]);

  return {
    messages: conversation.messages,
    isLoading,
    error,
    retry,
    hasOlder: conversation.hasOlder,
    isLoadingOlder:
      olderLoad?.chatId === activeChatId && olderLoad.status === "loading",
    olderError:
      olderLoad?.chatId === activeChatId && olderLoad.status === "failed"
        ? LOAD_OLDER_FAILED_MESSAGE
        : "",
    loadOlder,
    isSending: activeChatId !== null && sendingChatIds.has(activeChatId),
    send,
    resend,
    isAwaitingReply: isAwaitingReply && !isReplyTimedOut,
    replyError: isReplyTimedOut ? REPLY_TIMEOUT_MESSAGE : "",
  };
};
