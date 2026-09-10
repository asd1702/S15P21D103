import {
  ChevronRight,
  Clock,
  LineChart,
  PanelLeftClose,
  Plus,
  Search,
  User,
} from "lucide-react";
import logo from "../../../../assets/logo.svg";
import type { ChatRoom } from "../../api/chatApi";
import ChatRoomItem from "../ChatRoomItem/ChatRoomItem";
import { useAuthStore } from "../../../../store/authStore";
import style from "./ChatSidebar.module.css";

const SKELETON_ROWS = [1, 2, 3, 4, 5];

const QUICK_START = [
  { icon: LineChart, label: "오늘의 시장" },
  { icon: Clock, label: "내 투자 현황" },
];

interface ChatSidebarProps {
  rooms: ChatRoom[];
  isLoading: boolean;
  error: string;
  onRetry: () => void;
  activeChatId: number | null;
  onSelectRoom: (chatId: number) => void;
  onNewChat: () => void;
  onCollapse: () => void;
}

export default function ChatSidebar({
  rooms,
  isLoading,
  error,
  onRetry,
  activeChatId,
  onSelectRoom,
  onNewChat,
  onCollapse,
}: ChatSidebarProps) {
  const user = useAuthStore((state) => state.user);

  return (
    <aside className={style.sidebar}>
      <div className={style.header}>
        <div className={style.brand}>
          <img className={style.logo} src={logo} alt="" />
          <span className={style.brandName}>사달라</span>
        </div>

        <div className={style.headerActions}>
          <button type="button" className={style.iconButton} aria-label="대화 검색">
            <Search size={18} />
          </button>
          <button
            type="button"
            className={style.iconButton}
            aria-label="사이드바 접기"
            onClick={onCollapse}
          >
            <PanelLeftClose size={18} />
          </button>
        </div>
      </div>

      <button type="button" className={style.newChat} onClick={onNewChat}>
        <Plus size={18} />
        새 대화
      </button>

      <nav className={style.section} aria-label="빠른 시작">
        <p className={style.sectionLabel}>빠른 시작</p>
        <ul className={style.list}>
          {QUICK_START.map(({ icon: Icon, label }) => (
            <li key={label}>
              <button type="button" className={style.item}>
                <Icon className={style.itemIcon} size={16} />
                <span className={style.itemLabel}>{label}</span>
              </button>
            </li>
          ))}
        </ul>
      </nav>

      <div className={style.divider} />

      <section className={style.recentSection} aria-label="최근 대화">
        <p className={style.sectionLabel}>최근 대화</p>

        {isLoading ? (
          <ul className={style.list} aria-label="불러오는 중">
            {SKELETON_ROWS.map((row) => (
              <li key={row} className={style.skeleton} />
            ))}
          </ul>
        ) : error ? (
          <div className={style.errorBox}>
            <p className={style.errorText}>{error}</p>
            <button type="button" className={style.retryButton} onClick={onRetry}>
              다시 시도
            </button>
          </div>
        ) : rooms.length === 0 ? (
          <p className={style.emptyState}>아직 대화가 없어요.</p>
        ) : (
          <>
            <ul className={style.list}>
              {rooms.map((room) => (
                <ChatRoomItem
                  key={room.chatId}
                  room={room}
                  isActive={room.chatId === activeChatId}
                  onSelect={onSelectRoom}
                />
              ))}
            </ul>

            <button type="button" className={style.moreButton}>
              더 보기
            </button>
          </>
        )}
      </section>

      <div className={style.divider} />

      <button type="button" className={style.user}>
        <span className={style.avatar}>
          <User size={18} />
        </span>
        <span className={style.userText}>
          <span className={style.userName}>{user?.name ?? "게스트"}</span>
          <span className={style.userStatus}>계좌 연결됨</span>
        </span>
        <ChevronRight className={style.userChevron} size={16} />
      </button>
    </aside>
  );
}
