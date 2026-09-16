import { Ellipsis } from "lucide-react";
import type { ChatRoom } from "../../api/chatApi";
import style from "./ChatRoomItem.module.css";

interface ChatRoomItemProps {
  room: ChatRoom;
  isActive: boolean;
  isMenuOpen: boolean;
  onSelect: (chatId: number) => void;
  onOpenMenu: (room: ChatRoom, anchor: HTMLElement) => void;
  onCloseMenu: () => void;
}

export default function ChatRoomItem({
  room,
  isActive,
  isMenuOpen,
  onSelect,
  onOpenMenu,
  onCloseMenu,
}: ChatRoomItemProps) {
  return (
    <li className={`${style.row} ${isMenuOpen ? style.rowMenuOpen : ""}`}>
      <button
        type="button"
        className={`${style.item} ${isActive ? style.active : ""}`}
        aria-current={isActive ? "page" : undefined}
        onClick={() => onSelect(room.chatId)}
      >
        <span className={style.title}>{room.chatTitle}</span>
      </button>

      <button
        type="button"
        className={style.menuButton}
        data-room-menu-trigger=""
        aria-label={`${room.chatTitle} 메뉴 열기`}
        aria-haspopup="menu"
        aria-expanded={isMenuOpen}
        onClick={(event) => {
          if (isMenuOpen) {
            onCloseMenu();
            return;
          }
          onOpenMenu(room, event.currentTarget);
        }}
      >
        <Ellipsis size={16} />
      </button>
    </li>
  );
}
