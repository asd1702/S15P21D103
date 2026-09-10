import { useState } from "react";
import { ArrowRight, Mic, PanelLeftOpen, Plus, SendHorizontal } from "lucide-react";
import logo from "../../../assets/logo.svg";
import ChatSidebar from "../components/ChatSidebar/ChatSidebar";
import { useChatRooms } from "../hooks/useChatRooms";
import style from "../css/Chat.module.css";

const SUGGESTIONS = [
  "오늘 국내 시장 분위기 알려줘",
  "삼성전자 차트 분석해줘",
  "내 포트폴리오 위험도 분석해줘",
  "삼성전자 5주 매수 준비해줘",
];

export default function Chat() {
  const [isSidebarOpen, setIsSidebarOpen] = useState(
    () => !window.matchMedia("(max-width: 768px)").matches,
  );
  const [activeChatId, setActiveChatId] = useState<number | null>(null);
  const [draft, setDraft] = useState("");

  const { rooms, isLoading, error, retry } = useChatRooms();

  const startNewChat = () => {
    setActiveChatId(null);
    setDraft("");
  };

  return (
    <div className={style.page}>
      {isSidebarOpen ? (
        <ChatSidebar
          rooms={rooms}
          isLoading={isLoading}
          error={error}
          onRetry={retry}
          activeChatId={activeChatId}
          onSelectRoom={setActiveChatId}
          onNewChat={startNewChat}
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
        {activeChatId === null ? (
          <div className={style.newChat}>
            <img className={style.logo} src={logo} alt="" />
            <h1 className={style.headline}>무엇을 도와드릴까요?</h1>
            <p className={style.subCopy}>
              궁금한 시장 이야기부터 주문 준비까지, 편하게 말해보세요.
            </p>

            <div className={style.composer}>
              <button type="button" className={style.composerIcon} aria-label="첨부">
                <Plus size={20} />
              </button>
              <span className={style.composerDivider} />
              <input
                className={style.composerInput}
                value={draft}
                onChange={(event) => setDraft(event.target.value)}
                placeholder="사달라에게 투자 관련 요청을 말해보세요"
                aria-label="투자 관련 요청 입력"
              />
              <button type="button" className={style.composerIcon} aria-label="음성 입력">
                <Mic size={20} />
              </button>
              <button
                type="button"
                className={style.sendButton}
                aria-label="전송"
                disabled={draft.trim() === ""}
              >
                <SendHorizontal size={18} />
              </button>
            </div>

            <p className={style.notice}>주문은 최종 확인 후 전송돼요.</p>

            <ul className={style.suggestions}>
              {SUGGESTIONS.map((suggestion) => (
                <li key={suggestion}>
                  <button
                    type="button"
                    className={style.suggestion}
                    onClick={() => setDraft(suggestion)}
                  >
                    <span className={style.suggestionText}>{suggestion}</span>
                    <ArrowRight className={style.suggestionArrow} size={16} />
                  </button>
                </li>
              ))}
            </ul>

            <p className={style.footerNote}>
              사달라는 투자 판단을 돕는 정보와 준비를 제공해요.
            </p>
          </div>
        ) : (
          <p className={style.placeholder}>대화 화면은 준비 중이에요.</p>
        )}
      </main>
    </div>
  );
}
