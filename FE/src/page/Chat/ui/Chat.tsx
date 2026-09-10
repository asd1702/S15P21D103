import { useState } from "react";
import {
  ArrowRight,
  Mic,
  PanelLeftOpen,
  Plus,
  SendHorizontal,
} from "lucide-react";
import logo from "../../../assets/logo.svg";
import ChatSidebar from "../components/ChatSidebar/ChatSidebar";
import { useChatRooms } from "../hooks/useChatRooms";
import { useSidebarWidth } from "../hooks/useSidebarWidth";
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
  const {
    width,
    isResizing,
    startResize,
    handleKeyDown,
    MIN_WIDTH,
    MAX_WIDTH,
  } = useSidebarWidth();

  const startNewChat = () => {
    setActiveChatId(null);
    setDraft("");
  };

  return (
    <div className={`${style.page} ${isResizing ? style.resizing : ""}`}>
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
          width={width}
          minWidth={MIN_WIDTH}
          maxWidth={MAX_WIDTH}
          onResizeStart={startResize}
          onResizeKeyDown={handleKeyDown}
        />
      ) : (
        <button
          type="button"
          className={style.openButton}
          aria-label="사이드바 열기"
          onClick={() => setIsSidebarOpen(true)}
        >
          <PanelLeftOpen size={20} />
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
              <button
                type="button"
                className={style.composerIcon}
                aria-label="첨부"
              >
                <Plus size={22} />
              </button>
              <span className={style.composerDivider} />
              <input
                className={style.composerInput}
                value={draft}
                onChange={(event) => setDraft(event.target.value)}
                placeholder="사달라에게 투자 관련 요청을 말해보세요"
                aria-label="투자 관련 요청 입력"
              />
              <button
                type="button"
                className={style.composerIcon}
                aria-label="음성 입력"
              >
                <Mic size={22} />
              </button>
              <button
                type="button"
                className={style.sendButton}
                aria-label="전송"
                disabled={draft.trim() === ""}
              >
                <SendHorizontal size={20} />
              </button>
            </div>

            <ul className={style.suggestions}>
              {SUGGESTIONS.map((suggestion) => (
                <li key={suggestion}>
                  <button
                    type="button"
                    className={style.suggestion}
                    onClick={() => setDraft(suggestion)}
                  >
                    <span className={style.suggestionText}>{suggestion}</span>
                    <ArrowRight className={style.suggestionArrow} size={18} />
                  </button>
                </li>
              ))}
            </ul>

            <p className={style.footerNote}>
              사달라는 투자 정보와 주식 매매를 돕는 서비스입니다.
              <br />
              매매를 권유하거나 강요하지 않으며, 투자 판단과 책임은 본인에게
              있습니다.
            </p>
          </div>
        ) : (
          <p className={style.placeholder}>대화 화면은 준비 중입니다.</p>
        )}
      </main>
    </div>
  );
}
