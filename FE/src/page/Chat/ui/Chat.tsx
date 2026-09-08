import { useState } from "react";
import { PanelLeftOpen } from "lucide-react";
import { mockChatRooms } from "../../../mocks/ChatMocks";
import ChatSidebar from "../components/ChatSidebar/ChatSidebar";
import style from "../css/Chat.module.css";

export default function Chat() {
  const [isSidebarOpen, setIsSidebarOpen] = useState(true);

  const rooms = mockChatRooms;

  const [activeChatId, setActiveChatId] = useState<number | null>(null);

  return (
    <div className={style.page}>
      {isSidebarOpen ? (
        <ChatSidebar
          rooms={rooms}
          activeChatId={activeChatId}
          onSelectRoom={setActiveChatId}
          onCollapse={() => setIsSidebarOpen(false)}
        />
      ) : (
        <button
          type="button"
          className={style.openButton}
          aria-label="사이드바 열기"
          onClick={() => setIsSidebarOpen(true)}
        >
          <PanelLeftOpen size={18} />
        </button>
      )}

      <main className={style.main}>
        <p className={style.placeholder}>무엇을 도와드릴까요?</p>
      </main>
    </div>
  );
}
