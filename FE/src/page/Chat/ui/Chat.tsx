import { useState } from "react";
import { PanelLeftOpen } from "lucide-react";
import ChatSidebar from "../components/ChatSidebar/ChatSidebar";
import style from "../css/Chat.module.css";

export default function Chat() {
  const [isSidebarOpen, setIsSidebarOpen] = useState(true);

  return (
    <div className={style.page}>
      {isSidebarOpen ? (
        <ChatSidebar onCollapse={() => setIsSidebarOpen(false)} />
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

      {/* TODO: S15P21D103-20 채팅 본문이 이 자리에 들어갑니다. */}
      <main className={style.main}>
        <p className={style.placeholder}>무엇을 도와드릴까요?</p>
      </main>
    </div>
  );
}
