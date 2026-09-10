import type { ChatRoom } from "../../api/chatApi";
import style from "./ChatRoomItem.module.css";

interface ChatRoomItemProps {
  room: ChatRoom;
  isActive: boolean;
  onSelect: (chatId: number) => void;
}

export default function ChatRoomItem({
  room,
  isActive,
  onSelect,
}: ChatRoomItemProps) {
  return (
    <li>
      <button
        type="button"
        className={`${style.item} ${isActive ? style.active : ""}`}
        aria-current={isActive ? "page" : undefined}
        onClick={() => onSelect(room.chatId)}
      >
        <span className={style.title}>{room.chatTitle}</span>
      </button>
    </li>
  );
}
