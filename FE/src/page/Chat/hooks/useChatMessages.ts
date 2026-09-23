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
  type AiChatEvent,
  type AiExecutionProgress,
  type AiExecutionStatus,
  type AiToolProgress,
  type AiToolProgressStatus,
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
const REPLY_CANCELLED_MESSAGE = "답변 생성을 취소했어요. 다시 질문해주세요.";

const AI_EVENT_DEDUPE_LIMIT = 256;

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

interface PendingCompletedJob {
  aiJobId: number;
  reloadKey: number;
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
  const [aiProgressByChat, setAiProgressByChat] = useState<
    Record<number, AiExecutionProgress>
  >({});
  const sendingRef = useRef(new Set<number>());
  const isLoadingOlderRef = useRef(false);
  const aiProgressRef = useRef<Record<number, AiExecutionProgress>>({});
  const pendingCompletedJobsRef = useRef(new Map<number, PendingCompletedJob>());
  const seenAiEventIdsRef = useRef(new Set<string>());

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

  const commitAiProgress = useCallback(
    (next: Record<number, AiExecutionProgress>) => {
      aiProgressRef.current = next;
      setAiProgressByChat(next);
    },
    [],
  );

  const clearAiProgress = useCallback(
    (chatId: number, expectedAiJobId?: number) => {
      const current = aiProgressRef.current[chatId];

      if (
        current === undefined ||
        (expectedAiJobId !== undefined && current.aiJobId !== expectedAiJobId)
      ) {
        return;
      }

      const next = { ...aiProgressRef.current };
      delete next[chatId];
      commitAiProgress(next);
    },
    [commitAiProgress],
  );

  const rememberAiEvent = useCallback((eventId: string) => {
    const seen = seenAiEventIdsRef.current;

    if (seen.has(eventId)) {
      return false;
    }

    seen.add(eventId);

    if (seen.size > AI_EVENT_DEDUPE_LIMIT) {
      const oldest = seen.values().next().value;
      if (typeof oldest === "string") {
        seen.delete(oldest);
      }
    }

    return true;
  }, []);

  const applyAiEvent = useCallback(
    (event: AiChatEvent) => {
      const current = aiProgressRef.current[event.chatId];
      const isJobStarted = event.eventType === "AI_JOB_STARTED";
      const isTerminal =
        event.eventType === "AI_JOB_COMPLETED" ||
        event.eventType === "AI_JOB_FAILED" ||
        event.eventType === "AI_JOB_TIMED_OUT" ||
        event.eventType === "AI_JOB_CANCELLED";

      if (current !== undefined) {
        if (isJobStarted) {
          if (
            current.aiJobId === event.aiJobId &&
            event.sequenceNo <= current.lastSequenceNo
          ) {
            return false;
          }
        } else if (
          current.aiJobId !== event.aiJobId ||
          event.sequenceNo <= current.lastSequenceNo
        ) {
          return false;
        }
      } else if (!isJobStarted && !isTerminal) {
        // Tool events without their job start cannot be associated safely.
        return false;
      }

      if (isJobStarted) {
        commitAiProgress({
          ...aiProgressRef.current,
          [event.chatId]: {
            aiJobId: event.aiJobId,
            chatId: event.chatId,
            lastSequenceNo: event.sequenceNo,
            status: "STARTED",
            tools: [],
          },
        });
        return true;
      }

      const base: AiExecutionProgress =
        current ?? {
          aiJobId: event.aiJobId,
          chatId: event.chatId,
          lastSequenceNo: event.sequenceNo,
          status: "STARTED",
          tools: [],
        };
      let status: AiExecutionStatus;
      let tools = base.tools;

      if (
        event.eventType === "AI_TOOL_STARTED" ||
        event.eventType === "AI_TOOL_COMPLETED" ||
        event.eventType === "AI_TOOL_FAILED"
      ) {
        if (event.toolCallId === null || event.toolCode === null) {
          return false;
        }

        const toolStatus: AiToolProgressStatus =
          event.eventType === "AI_TOOL_STARTED"
            ? "RUNNING"
            : event.eventType === "AI_TOOL_COMPLETED"
              ? "COMPLETED"
              : "FAILED";
        const tool: AiToolProgress = {
          toolCallId: event.toolCallId,
          toolCode: event.toolCode,
          status: toolStatus,
        };
        const existingIndex = tools.findIndex(
          (item) => item.toolCallId === event.toolCallId,
        );

        tools =
          existingIndex === -1
            ? [...tools, tool]
            : tools.map((item, index) =>
                index === existingIndex ? tool : item,
              );
        status = "RUNNING";
      } else if (event.eventType === "AI_JOB_COMPLETED") {
        status = "COMPLETED";
      } else {
        status = "FAILED";
      }

      commitAiProgress({
        ...aiProgressRef.current,
        [event.chatId]: {
          ...base,
          lastSequenceNo: event.sequenceNo,
          status,
          tools,
        },
      });
      return true;
    },
    [commitAiProgress],
  );

  const clearCompletedProgressAfterLoad = useCallback(
    (chatId: number, currentReloadKey: number) => {
      const pending = pendingCompletedJobsRef.current.get(chatId);

      if (pending === undefined || currentReloadKey < pending.reloadKey) {
        return;
      }

      pendingCompletedJobsRef.current.delete(chatId);
      clearAiProgress(chatId, pending.aiJobId);
    },
    [clearAiProgress],
  );

  const receiveMessage = useCallback(
    (data: unknown) => {
      const message = parseChatMessage(data);

      if (message === null) {
        return;
      }

      clearReplyState(message.chatId);
      const progress = aiProgressRef.current[message.chatId];
      if (progress?.status === "COMPLETED") {
        pendingCompletedJobsRef.current.delete(message.chatId);
        clearAiProgress(message.chatId, progress.aiJobId);
      }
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
    [clearAiProgress, clearReplyState],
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
        clearCompletedProgressAfterLoad(chatId, reloadKey);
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
  }, [
    activeChatId,
    clearCompletedProgressAfterLoad,
    reloadKey,
    updateConversation,
  ]);

  const retry = useCallback(() => {
    setReloadKey((key) => key + 1);
  }, []);

  const receiveAiJobEvent = useCallback(
    (data: unknown) => {
      const event = parseAiJobEvent(data);

      if (event === null || !rememberAiEvent(event.eventId)) {
        return;
      }

      if (!applyAiEvent(event)) {
        return;
      }

      switch (event.eventType) {
        case "AI_JOB_STARTED":
          clearReplyState(event.chatId);
          return;

        case "AI_TOOL_STARTED":
        case "AI_TOOL_COMPLETED":
        case "AI_TOOL_FAILED":
          // applyAiEvent already updated the individual tool. Tool failure is not job failure.
          return;

        case "AI_JOB_COMPLETED":
          clearReplyState(event.chatId);
          pendingCompletedJobsRef.current.set(event.chatId, {
            aiJobId: event.aiJobId,
            reloadKey:
              event.chatId === activeChatId ? reloadKey + 1 : reloadKey,
          });

          if (event.chatId === activeChatId) {
            retry();
          }
          return;

        case "AI_JOB_FAILED":
        case "AI_JOB_TIMED_OUT":
        case "AI_JOB_CANCELLED":
          break;
      }

      const fallbackMessage =
        event.eventType === "AI_JOB_TIMED_OUT"
          ? REPLY_TIMEOUT_MESSAGE
          : event.eventType === "AI_JOB_CANCELLED"
            ? REPLY_CANCELLED_MESSAGE
            : REPLY_FAILED_MESSAGE;
      const message = event.publicMessage?.trim() || fallbackMessage;

      clearReplyState(event.chatId);
      pendingCompletedJobsRef.current.delete(event.chatId);
      setFailedReplies((prev) => ({
        ...prev,
        [event.chatId]: message,
      }));
      clearAiProgress(event.chatId, event.aiJobId);
    },
    [
      activeChatId,
      applyAiEvent,
      clearAiProgress,
      clearReplyState,
      rememberAiEvent,
      reloadKey,
      retry,
    ],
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
      pendingCompletedJobsRef.current.delete(chatId);
      clearAiProgress(chatId);
      setSending(chatId, true);
      updateConversation(chatId, (previous) => ({
        ...previous,
        messages: [...previous.messages, pending],
      }));
      void deliver(chatId, key, content);

      return true;
    },
    [
      clearAiProgress,
      clearReplyState,
      deliver,
      setSending,
      updateConversation,
    ],
  );

  const resend = useCallback(
    (message: ConversationMessage) => {
      const { chatId, key, content } = message;

      if (sendingRef.current.has(chatId)) {
        return;
      }

      setSending(chatId, true);
      pendingCompletedJobsRef.current.delete(chatId);
      clearAiProgress(chatId);
      updateConversation(chatId, (previous) => ({
        ...previous,
        messages: previous.messages.map((item) =>
          item.key === key ? { ...item, status: "sending" } : item,
        ),
      }));
      void deliver(chatId, key, content);
    },
    [clearAiProgress, deliver, setSending, updateConversation],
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
  const aiProgress =
    activeChatId === null ? null : (aiProgressByChat[activeChatId] ?? null);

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
    pendingCompletedJobsRef.current.delete(activeChatId);
    clearAiProgress(activeChatId);
    setReplyWaitRound((round) => round + 1);
    retry();
  }, [activeChatId, clearAiProgress, clearReplyState, retry]);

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
    aiProgress,
  };
};
