import type { ChatMessage, MessageRole } from "./chatApi";

const ROLES: readonly MessageRole[] = ["USER", "ASSISTANT"];

const isRole = (value: unknown): value is MessageRole =>
  typeof value === "string" && ROLES.includes(value as MessageRole);

export const parseChatMessage = (data: unknown): ChatMessage | null => {
  if (typeof data !== "object" || data === null) {
    return null;
  }

  const { messageId, chatId, role, content, createdAt } = data as Record<
    string,
    unknown
  >;

  if (typeof messageId !== "number" || typeof chatId !== "number") {
    return null;
  }

  if (
    !isRole(role) ||
    typeof content !== "string" ||
    typeof createdAt !== "string"
  ) {
    return null;
  }

  return { messageId, chatId, role, content, createdAt };
};
