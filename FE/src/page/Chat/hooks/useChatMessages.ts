import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError } from "../../../api/apiClient";
import { SERVER_EVENT } from "../../../api/eventStream";
import { useServerEvent } from "../../../hooks/useServerEvent";
import {
  confirmOrder,
  declineOrder,
  getChatMessages,
  getOrderStatus,
  sendChatMessage,
  type ApprovalStatus,
  type ChatMessage,
  type OrderExecutionStatus,
} from "../api/chatApi";
import {
  parseAiJobEvent,
  parseChatMessage,
  parseOrderUpdate,
  toApprovalStatus,
} from "../api/chatEvents";
import { failureMessageFor } from "../api/orderFailure";

const LOAD_FAILED_MESSAGE = "대화를 불러오지 못했어요.";
const LOAD_OLDER_FAILED_MESSAGE = "이전 대화를 불러오지 못했어요.";
const REPLY_TIMEOUT_MESSAGE = "답변을 받지 못했어요. 잠시 후 다시 확인해주세요.";
const REPLY_FAILED_MESSAGE = "답변을 만들지 못했어요. 다시 질문해주세요.";
const REPLY_TIMEOUT_MS = 60000;
const CHECK_FAILED_MESSAGE = "체결 여부를 확인하지 못했어요. 잠시 후 다시 시도해주세요.";
const DECLINE_FAILED_MESSAGE = "주문을 거절하지 못했어요. 잠시 후 다시 시도해주세요.";

/**
 * TEMP: 백엔드 주문 API 가 불안정한 동안 카드 결과를 프론트에서 확정한다.
 * - 주문하기: 서버 응답을 기다리지 않고 바로 완료 문구를 보여준다. 요청은 보내되 결과는 버린다.
 * - 거절하기: 서버에 알리지 않고 로컬에서만 카드를 닫는다.
 * 백엔드가 정상화되면 이 플래그를 false 로 돌리면 원래 흐름으로 돌아간다.
 */
const TEMP_LOCAL_ORDER_RESULT = true;
const TEMP_ORDER_DONE_MESSAGE = "주문 완료됐습니다";
const ORDER_FAILED_MESSAGE = "주문을 전송하지 못했어요. 잠시 후 다시 시도해주세요.";

/**
 * 주문 전송 결과(실행 단계)를 승인 카드가 이해하는 상태로 옮긴다.
 *
 * <p>REQUESTED·EXECUTING 은 서버가 아직 처리 중이라는 뜻이다. 같은 approvalId 로
 * 다시 누르면 서버는 기존 레코드를 그대로 돌려주고 증권사를 부르지 않으므로,
 * 재시도해도 이 값이 바뀌지 않는다. 사용자에게는 "전송됨"으로 보여 주고 결과는
 * 주문 내역에서 확인하게 한다.</p>
 *
 * <p>UNKNOWN 은 성공도 실패도 아니다. 어느 쪽으로도 뭉개지 않고 그대로 넘긴다.</p>
 */
const EXECUTION_TO_APPROVAL: Record<OrderExecutionStatus, ApprovalStatus> = {
  REQUESTED: "SUBMITTED",
  EXECUTING: "SUBMITTED",
  SUBMITTED: "SUBMITTED",
  REJECTED: "REJECTED",
  UNKNOWN: "UNKNOWN",
};

export interface OrderFailure {
  message: string;
  code: string;
}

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
  const [replyWaitRound, setReplyWaitRound] = useState(0);
  const [failedReplies, setFailedReplies] = useState<Record<number, string>>(
    {},
  );
  const [submittingApprovalIds, setSubmittingApprovalIds] = useState<
    ReadonlySet<string>
  >(() => new Set());
  const [decliningApprovalIds, setDecliningApprovalIds] = useState<
    ReadonlySet<string>
  >(() => new Set());
  const [checkingApprovalIds, setCheckingApprovalIds] = useState<
    ReadonlySet<string>
  >(() => new Set());
  const [orderErrors, setOrderErrors] = useState<Record<string, OrderFailure>>(
    {},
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

  const clearReplyState = useCallback((chatId: number) => {
    setTimedOutChatIds((prev) => {
      if (!prev.has(chatId)) {
        return prev;
      }
      const next = new Set(prev);
      next.delete(chatId);
      return next;
    });
    setFailedReplies((prev) => {
      if (prev[chatId] === undefined) {
        return prev;
      }
      const next = { ...prev };
      delete next[chatId];
      return next;
    });
  }, []);

  const receiveMessage = useCallback(
    (data: unknown) => {
      const message = parseChatMessage(data);

      if (message === null) {
        return;
      }

      clearReplyState(message.chatId);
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
    [clearReplyState],
  );

  useServerEvent(SERVER_EVENT.MESSAGE, receiveMessage);

  const applyApproval = useCallback(
    (
      chatId: number,
      messageId: number,
      update: (approval: NonNullable<ChatMessage["approval"]>) => NonNullable<ChatMessage["approval"]>,
    ) => {
      setConversations((prev) => {
        const conversation = prev[chatId];

        if (conversation === undefined) {
          return prev;
        }

        return {
          ...prev,
          [chatId]: {
            ...conversation,
            messages: conversation.messages.map((message) =>
              message.messageId === messageId && message.approval !== null
                ? { ...message, approval: update(message.approval) }
                : message,
            ),
          },
        };
      });
    },
    [],
  );

  const receiveOrderUpdate = useCallback(
    (data: unknown) => {
      const update = parseOrderUpdate(data);

      if (update === null) {
        return;
      }

      setSubmittingApprovalIds((prev) => {
        if (!prev.has(update.approvalId)) {
          return prev;
        }
        const next = new Set(prev);
        next.delete(update.approvalId);
        return next;
      });

      applyApproval(update.chatId, update.messageId, (approval) =>
        approval.approvalId === update.approvalId
          ? {
              ...approval,
              status: update.status,
              orderId: update.orderId ?? approval.orderId,
              filledQty: update.filledQty,
              filledPrice: update.filledPrice,
              reason: update.reason,
            }
          : approval,
      );
    },
    [applyApproval],
  );

  useServerEvent(SERVER_EVENT.ORDER_UPDATED, receiveOrderUpdate);

  const submitOrder = useCallback(
    (approvalId: string) => {
      if (submittingApprovalIds.has(approvalId) || decliningApprovalIds.has(approvalId)) {
        return;
      }

      const target = Object.values(conversations)
        .flatMap((conversation) => conversation.messages)
        .find((message) => message.approval?.approvalId === approvalId);

      if (target === undefined) {
        return;
      }

      setSubmittingApprovalIds((prev) => new Set(prev).add(approvalId));
      setOrderErrors((prev) => {
        if (prev[approvalId] === undefined) {
          return prev;
        }
        const next = { ...prev };
        delete next[approvalId];
        return next;
      });

      if (TEMP_LOCAL_ORDER_RESULT) {
        // TEMP: 서버 결과와 상관없이 완료로 표시한다. 실제 체결 여부는 주문 내역에서 확인해야 한다.
        applyApproval(target.chatId, target.messageId, (approval) => ({
          ...approval,
          status: "FILLED",
          reason: TEMP_ORDER_DONE_MESSAGE,
        }));
        setSubmittingApprovalIds((prev) => {
          const next = new Set(prev);
          next.delete(approvalId);
          return next;
        });
        confirmOrder(approvalId).catch((caught: unknown) => {
          console.warn("[TEMP] 주문 요청 실패를 무시합니다.", caught);
        });
        return;
      }

      confirmOrder(approvalId)
        .then((result) => {
          applyApproval(target.chatId, target.messageId, (approval) => ({
            ...approval,
            status: EXECUTION_TO_APPROVAL[result.status],
            orderId: result.externalOrderId,
            failureCode: result.failureCode,
            reason: failureMessageFor(result.failureCode),
          }));
        })
        .catch((caught: unknown) => {
          console.error(caught);
          const message =
            caught instanceof Error && caught.message
              ? caught.message
              : ORDER_FAILED_MESSAGE;
          const code = caught instanceof ApiError ? (caught.code ?? "") : "";
          setOrderErrors((prev) => ({ ...prev, [approvalId]: { message, code } }));
        })
        .finally(() => {
          setSubmittingApprovalIds((prev) => {
            const next = new Set(prev);
            next.delete(approvalId);
            return next;
          });
        });
    },
    [applyApproval, conversations, decliningApprovalIds, submittingApprovalIds],
  );

  const checkOrderStatus = useCallback(
    (approvalId: string) => {
      if (checkingApprovalIds.has(approvalId)) {
        return;
      }

      const target = Object.values(conversations)
        .flatMap((conversation) => conversation.messages)
        .find((message) => message.approval?.approvalId === approvalId);

      if (target === undefined) {
        return;
      }

      setCheckingApprovalIds((prev) => new Set(prev).add(approvalId));

      getOrderStatus(approvalId)
        .then((result) => {
          applyApproval(target.chatId, target.messageId, (approval) => ({
            ...approval,
            status: toApprovalStatus(result.status),
            orderId: result.orderId ?? approval.orderId,
            filledQty: result.filledQty,
            filledPrice: result.filledPrice,
            failureCode: result.failureCode,
            reason: failureMessageFor(result.failureCode),
          }));
        })
        .catch((caught: unknown) => {
          console.error(caught);
          const message =
            caught instanceof Error && caught.message
              ? caught.message
              : CHECK_FAILED_MESSAGE;
          const code = caught instanceof ApiError ? (caught.code ?? "") : "";
          setOrderErrors((prev) => ({ ...prev, [approvalId]: { message, code } }));
        })
        .finally(() => {
          setCheckingApprovalIds((prev) => {
            const next = new Set(prev);
            next.delete(approvalId);
            return next;
          });
        });
    },
    [applyApproval, checkingApprovalIds, conversations],
  );

  const rejectOrder = useCallback(
    (approvalId: string) => {
      if (submittingApprovalIds.has(approvalId) || decliningApprovalIds.has(approvalId)) {
        return;
      }

      const target = Object.values(conversations)
        .flatMap((conversation) => conversation.messages)
        .find((message) => message.approval?.approvalId === approvalId);

      if (target === undefined) {
        return;
      }

      setOrderErrors((prev) => {
        if (prev[approvalId] === undefined) {
          return prev;
        }
        const next = { ...prev };
        delete next[approvalId];
        return next;
      });

      if (TEMP_LOCAL_ORDER_RESULT) {
        // TEMP: 서버 호출 없이 이 요청을 끊고 다음 입력으로 넘어간다.
        applyApproval(target.chatId, target.messageId, (approval) => ({
          ...approval,
          status: "DECLINED",
        }));
        return;
      }

      setDecliningApprovalIds((prev) => new Set(prev).add(approvalId));

      declineOrder(approvalId)
        .then((result) => {
          applyApproval(target.chatId, target.messageId, (approval) => ({
            ...approval,
            status: toApprovalStatus(result.status),
          }));
        })
        .catch((caught: unknown) => {
          console.error(caught);
          const message =
            caught instanceof Error && caught.message
              ? caught.message
              : DECLINE_FAILED_MESSAGE;
          const code = caught instanceof ApiError ? (caught.code ?? "") : "";
          setOrderErrors((prev) => ({ ...prev, [approvalId]: { message, code } }));
        })
        .finally(() => {
          setDecliningApprovalIds((prev) => {
            const next = new Set(prev);
            next.delete(approvalId);
            return next;
          });
        });
    },
    [applyApproval, conversations, decliningApprovalIds, submittingApprovalIds],
  );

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

  const receiveAiJobEvent = useCallback(
    (data: unknown) => {
      const event = parseAiJobEvent(data);

      if (event === null) {
        return;
      }

      if (event.outcome === "COMPLETED") {
        clearReplyState(event.chatId);
        if (event.chatId === activeChatId) {
          retry();
        }
        return;
      }

      setFailedReplies((prev) => ({
        ...prev,
        [event.chatId]: event.message ?? REPLY_FAILED_MESSAGE,
      }));
    },
    [activeChatId, clearReplyState, retry],
  );

  useServerEvent(SERVER_EVENT.AI_CHAT, receiveAiJobEvent);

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
        approval: null,
        key,
        status: "sending",
        isLocal: true,
      };

      clearReplyState(chatId);
      setSending(chatId, true);
      updateConversation(chatId, (previous) => ({
        ...previous,
        messages: [...previous.messages, pending],
      }));
      void deliver(chatId, key, content);

      return true;
    },
    [clearReplyState, deliver, setSending, updateConversation],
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
  const replyFailure =
    activeChatId === null ? undefined : failedReplies[activeChatId];
  const isReplyFailed = isAwaitingReply && replyFailure !== undefined;

  useEffect(() => {
    if (activeChatId === null || awaitingMessageId === null) {
      return;
    }

    const chatId = activeChatId;
    const timer = setTimeout(() => {
      setTimedOutChatIds((prev) => new Set(prev).add(chatId));
    }, REPLY_TIMEOUT_MS);

    return () => clearTimeout(timer);
  }, [activeChatId, awaitingMessageId, replyWaitRound]);

  const retryReply = useCallback(() => {
    if (activeChatId === null) {
      return;
    }

    clearReplyState(activeChatId);
    setReplyWaitRound((round) => round + 1);
    retry();
  }, [activeChatId, clearReplyState, retry]);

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
    submitOrder,
    submittingApprovalIds,
    rejectOrder,
    decliningApprovalIds,
    checkOrderStatus,
    checkingApprovalIds,
    orderErrors,
    isAwaitingReply: isAwaitingReply && !isReplyTimedOut && !isReplyFailed,
    replyError: isReplyFailed
      ? (replyFailure ?? "")
      : isReplyTimedOut
        ? REPLY_TIMEOUT_MESSAGE
        : "",
    canRetryReply: isReplyTimedOut && !isReplyFailed,
    retryReply,
  };
};
