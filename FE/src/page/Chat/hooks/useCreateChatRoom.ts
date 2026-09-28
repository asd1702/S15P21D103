import { useCallback, useRef, useState } from "react";
import { createChatRoom, type CreateChatRoomResponse } from "../api/chatApi";

const CREATE_FAILED_MESSAGE =
  "대화를 시작하지 못했어요. 잠시 후 다시 시도해주세요.";

interface FailedAttempt {
  message: string;
  clientRequestId: string;
}

export const useCreateChatRoom = () => {
  const [isCreating, setIsCreating] = useState(false);
  const [error, setError] = useState("");
  const isCreatingRef = useRef(false);
  // 실패로 보였어도 서버에는 방이 만들어졌을 수 있다. 같은 메시지로 다시 시도하면
  // 같은 식별자를 보내 서버가 그 방을 돌려주게 한다.
  const failedAttemptRef = useRef<FailedAttempt | null>(null);

  const createRoom = useCallback(
    async (message: string): Promise<CreateChatRoomResponse | null> => {
      if (isCreatingRef.current) {
        return null;
      }

      const previous = failedAttemptRef.current;
      const clientRequestId =
        previous?.message === message
          ? previous.clientRequestId
          : crypto.randomUUID();

      isCreatingRef.current = true;
      setIsCreating(true);
      setError("");

      try {
        const room = await createChatRoom(message, clientRequestId);
        failedAttemptRef.current = null;
        return room;
      } catch (caught) {
        console.error(caught);
        failedAttemptRef.current = { message, clientRequestId };
        setError(CREATE_FAILED_MESSAGE);
        return null;
      } finally {
        isCreatingRef.current = false;
        setIsCreating(false);
      }
    },
    [],
  );

  const clearError = useCallback(() => setError(""), []);

  return { createRoom, isCreating, error, clearError };
};
