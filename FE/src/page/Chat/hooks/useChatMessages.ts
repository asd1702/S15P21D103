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
  type OrderSnapshotResponse,
} from "../api/chatApi";
import {
  parseAiJobEvent,
  parseOrderStateEvent,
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

/** 아직 끝나지 않은 주문. 연결이 다시 붙었을 때 이 상태만 다시 확인한다. */
const RECOVERABLE_STATUSES = new Set<ApprovalStatus>([
  "SUBMITTING",
  "SUBMITTED",
  "PARTIALLY_FILLED",
  "UNKNOWN",
]);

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
  // 이벤트 핸들러가 최신 retry 를 부를 수 있게 담아 둔다. retry 는 아래에서 만든다.
  const retryRef = useRef<() => void>(() => {});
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

  /**
   * 주문 카드를 approvalId 로 찾아 고친다.
   *
   * <p>서버가 주는 messageId 는 이번 변경으로 새로 생긴 안내 메시지라서 카드를
   * 찾는 데 쓸 수 없다. 카드의 신원은 approvalId 하나뿐이다.</p>
   */
  const applyApprovalByApprovalId = useCallback(
    (
      approvalId: string,
      update: (approval: NonNullable<ChatMessage["approval"]>) => NonNullable<ChatMessage["approval"]>,
    ) => {
      setConversations((prev) => {
        const next = { ...prev };

        for (const [chatId, conversation] of Object.entries(prev)) {
          next[Number(chatId)] = {
            ...conversation,
            messages: conversation.messages.map((message) =>
              message.approval !== null && message.approval.approvalId === approvalId
                ? { ...message, approval: update(message.approval) }
                : message,
            ),
          };
        }

        return next;
      });
    },
    [],
  );

  /**
   * 주문별로 마지막에 반영한 stateVersion.
   *
   * <p>알림은 같은 이벤트를 두 번 보낼 수 있고, 늦게 도착하기도 한다. 이 값보다
   * 크지 않은 이벤트는 버려서 카드가 과거 상태로 되돌아가지 않게 한다.</p>
   */
  const latestOrderVersions = useRef(new Map<number, number>());

  /** 이 주문 상태를 반영해도 되는지 본다. 반영할 값이면 기록까지 남긴다. */
  const acceptOrderVersion = useCallback((orderId: number, stateVersion: number) => {
    const current = latestOrderVersions.current.get(orderId) ?? -1;

    if (stateVersion <= current) {
      return false;
    }

    latestOrderVersions.current.set(orderId, stateVersion);
    return true;
  }, []);

  const applySnapshot = useCallback(
    (snapshot: OrderSnapshotResponse) => {
      if (!acceptOrderVersion(snapshot.orderId, snapshot.stateVersion)) {
        return;
      }

      applyApprovalByApprovalId(snapshot.approvalId, (approval) => ({
        ...approval,
        status: toApprovalStatus(snapshot.status),
        filledQty: snapshot.filledQuantity,
        filledPrice: snapshot.averageFillPrice,
      }));
    },
    [acceptOrderVersion, applyApprovalByApprovalId],
  );

  const receiveOrderState = useCallback(
    (data: unknown) => {
      const event = parseOrderStateEvent(data);

      if (event === null) {
        return;
      }
      if (!acceptOrderVersion(event.orderId, event.stateVersion)) {
        return;
      }

      setSubmittingApprovalIds((prev) => {
        if (!prev.has(event.approvalId)) {
          return prev;
        }
        const next = new Set(prev);
        next.delete(event.approvalId);
        return next;
      });

      applyApprovalByApprovalId(event.approvalId, (approval) => ({
        ...approval,
        status: event.status,
        filledQty: event.filledQuantity,
        filledPrice: event.averageFillPrice,
      }));

      // 안내 메시지가 생겼고 그 대화를 보고 있으면 본문을 받아 온다.
      // 메시지 내용은 이벤트에 없으므로 여기서 만들어 내지 않는다.
      if (
        event.chatId !== null &&
        event.messageId !== null &&
        event.chatId === activeChatId
      ) {
        retryRef.current();
      }
    },
    [acceptOrderVersion, activeChatId, applyApprovalByApprovalId],
  );

  useServerEvent(SERVER_EVENT.ORDER_STATE, receiveOrderState);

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

      // 주문 응답은 첫 상태일 뿐이다. 체결 여부는 이후 order-state-event 로 온다.
      confirmOrder(approvalId)
        .then((result) => {
          applyApprovalByApprovalId(approvalId, (approval) => ({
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
    [
      applyApprovalByApprovalId,
      conversations,
      decliningApprovalIds,
      submittingApprovalIds,
    ],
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
        .then(applySnapshot)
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
    [applySnapshot, checkingApprovalIds, conversations],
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

      setDecliningApprovalIds((prev) => new Set(prev).add(approvalId));

      declineOrder(approvalId)
        .then((result) => {
          applyApprovalByApprovalId(approvalId, (approval) => ({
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
    [
      applyApprovalByApprovalId,
      conversations,
      decliningApprovalIds,
      submittingApprovalIds,
    ],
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

  useEffect(() => {
    retryRef.current = retry;
  }, [retry]);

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

  const conversationsRef = useRef(conversations);
  useEffect(() => {
    conversationsRef.current = conversations;
  }, [conversations]);

  /**
   * 연결이 끊긴 동안 놓친 주문 결과를 메꾼다.
   *
   * <p>아직 끝나지 않은 주문만 한 번씩 물어본다. 계속 물어보는 방식으로 바꾸면
   * 증권사 호출 제한을 쓰는 대사와 부딪힌다.</p>
   */
  const recoverActiveOrders = useCallback(() => {
    const pending = new Set<string>();

    for (const conversation of Object.values(conversationsRef.current)) {
      for (const message of conversation.messages) {
        const approval = message.approval;
        if (approval !== null && RECOVERABLE_STATUSES.has(approval.status)) {
          pending.add(approval.approvalId);
        }
      }
    }

    for (const approvalId of pending) {
      getOrderStatus(approvalId)
        .then((snapshot) => {
          applySnapshot(snapshot);
          if (snapshot.chatId !== null && snapshot.chatId === activeChatId) {
            retryRef.current();
          }
        })
        .catch((caught: unknown) => {
          // 복구는 곁다리다. 실패해도 화면에 오류를 띄우지 않는다.
          console.error(caught);
        });
    }
  }, [activeChatId, applySnapshot]);

  useServerEvent(SERVER_EVENT.RECONNECTED, recoverActiveOrders);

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
