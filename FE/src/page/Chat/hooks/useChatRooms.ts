import { useCallback, useEffect, useState } from "react";
import { getChatRooms, type ChatRoom } from "../api/chatApi";

const LOAD_FAILED_MESSAGE = "대화 목록을 불러오지 못했어요.";

export const useChatRooms = () => {
  const [rooms, setRooms] = useState<ChatRoom[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState("");
  const [reloadKey, setReloadKey] = useState(0);

  const retry = useCallback(() => {
    setIsLoading(true);
    setError("");
    setReloadKey((key) => key + 1);
  }, []);

  const addRoom = useCallback((room: ChatRoom) => {
    setRooms((prev) => [
      room,
      ...prev.filter((prevRoom) => prevRoom.chatId !== room.chatId),
    ]);
  }, []);

  useEffect(() => {
    let isStale = false;

    const load = async () => {
      try {
        const data = await getChatRooms();
        if (!isStale) {
          setRooms(data);
        }
      } catch (caught) {
        console.error(caught);
        if (!isStale) {
          setError(LOAD_FAILED_MESSAGE);
        }
      } finally {
        if (!isStale) {
          setIsLoading(false);
        }
      }
    };

    load();

    return () => {
      isStale = true;
    };
  }, [reloadKey]);

  return { rooms, isLoading, error, retry, addRoom };
};
