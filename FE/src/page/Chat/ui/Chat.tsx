import { useCallback, useState } from "react";
import { ArrowRight, Ellipsis, PanelLeftOpen, Share } from "lucide-react";
import logo from "../../../assets/logo.svg";
import { useLogout } from "../../../hooks/useLogout";
import ChatComposer from "../components/ChatComposer/ChatComposer";
import ChatMessageItem from "../components/ChatMessageItem/ChatMessageItem";
import ChatRoomMenu from "../components/ChatRoomMenu/ChatRoomMenu";
import DeleteChatDialog from "../components/DeleteChatDialog/DeleteChatDialog";
import ChatSidebar from "../components/ChatSidebar/ChatSidebar";
import type { ChatRoom } from "../api/chatApi";
import { useChatMessages } from "../hooks/useChatMessages";
import { useChatRooms } from "../hooks/useChatRooms";
import { useDeleteChatRoom } from "../hooks/useDeleteChatRoom";
import { useCreateChatRoom } from "../hooks/useCreateChatRoom";
import { useSidebarWidth } from "../hooks/useSidebarWidth";
import style from "../css/Chat.module.css";

const SUGGESTIONS = [
  "오늘 국내 시장 분위기 알려줘",
  "삼성전자 차트 분석해줘",
  "내 포트폴리오 위험도 분석해줘",
  "삼성전자 5주 매수 준비해줘",
];

const formatDateLabel = (isoString: string) => {
  const date = new Date(isoString);

  if (date.toDateString() === new Date().toDateString()) {
    return "오늘";
  }

  return date.toLocaleDateString("ko-KR", { month: "long", day: "numeric" });
};

export default function Chat() {
  const [isSidebarOpen, setIsSidebarOpen] = useState(
    () => !window.matchMedia("(max-width: 768px)").matches,
  );
  const [activeChatId, setActiveChatId] = useState<number | null>(null);
  const [draft, setDraft] = useState("");
  const [menuTarget, setMenuTarget] = useState<{
    room: ChatRoom;
    anchor: HTMLElement;
  } | null>(null);
  const [roomToDelete, setRoomToDelete] = useState<ChatRoom | null>(null);

  const {
    rooms,
    isLoading,
    error,
    retry,
    addRoom,
    removeRoom,
    hasNext,
    isLoadingMore,
    loadMoreError,
    loadMore,
  } = useChatRooms();
  const {
    createRoom,
    isCreating,
    error: createError,
    clearError,
  } = useCreateChatRoom();
  const {
    deleteRoom,
    isDeleting,
    error: deleteError,
    clearError: clearDeleteError,
  } = useDeleteChatRoom();
  const { messages, addMessage } = useChatMessages(activeChatId);
  const { logout, isLoggingOut } = useLogout();
  const {
    width,
    isResizing,
    startResize,
    handleKeyDown,
    MIN_WIDTH,
    MAX_WIDTH,
  } = useSidebarWidth();

  const activeRoom = rooms.find((room) => room.chatId === activeChatId);
  const isAwaitingReply = messages[messages.length - 1]?.role === "user";

  const openRoomMenu = useCallback((room: ChatRoom, anchor: HTMLElement) => {
    setMenuTarget({ room, anchor });
  }, []);

  const closeRoomMenu = useCallback(() => {
    setMenuTarget(null);
  }, []);

  const requestDelete = useCallback((room: ChatRoom) => {
    setMenuTarget(null);
    setRoomToDelete(room);
  }, []);

  const confirmDelete = useCallback(async () => {
    if (!roomToDelete) {
      return;
    }

    const { chatId } = roomToDelete;
    const deleted = await deleteRoom(chatId);

    if (!deleted) {
      return;
    }

    removeRoom(chatId);
    setActiveChatId((current) => (current === chatId ? null : current));
    setRoomToDelete(null);
  }, [roomToDelete, deleteRoom, removeRoom]);

  const closeDeleteDialog = useCallback(() => {
    setRoomToDelete(null);
    clearDeleteError();
  }, [clearDeleteError]);

  const startNewChat = () => {
    setActiveChatId(null);
    setDraft("");
    clearError();
  };

  const submitNewChat = async () => {
    const message = draft.trim();
    const room = await createRoom(message);

    if (!room) {
      return;
    }

    addRoom({
      chatId: room.chatId,
      chatTitle: room.chatTitle,
      createdAt: room.createdAt,
    });
    addMessage(room.chatId, {
      role: "user",
      content: message,
      createdAt: new Date().toISOString(),
    });
    setActiveChatId(room.chatId);
    setDraft("");
  };

  return (
    <div
      className={`${style.page} ${isResizing ? style.resizing : ""} ${
        isSidebarOpen ? "" : style.sidebarClosed
      }`}
    >
      {isSidebarOpen ? (
        <ChatSidebar
          rooms={rooms}
          isLoading={isLoading}
          error={error}
          onRetry={retry}
          hasNext={hasNext}
          isLoadingMore={isLoadingMore}
          loadMoreError={loadMoreError}
          onLoadMore={loadMore}
          activeChatId={activeChatId}
          openMenuChatId={menuTarget?.room.chatId ?? null}
          onOpenRoomMenu={openRoomMenu}
          onCloseRoomMenu={closeRoomMenu}
          onSelectRoom={setActiveChatId}
          onNewChat={startNewChat}
          onCollapse={() => setIsSidebarOpen(false)}
          onLogout={logout}
          isLoggingOut={isLoggingOut}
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

      <main
        className={`${style.main} ${
          activeChatId === null ? "" : style.mainConversation
        }`}
      >
        {activeChatId === null ? (
          <div className={style.newChat}>
            <img className={style.logo} src={logo} alt="" />
            <h1 className={style.headline}>무엇을 도와드릴까요?</h1>
            <p className={style.subCopy}>
              궁금한 시장 이야기부터 주문 준비까지, 편하게 말해보세요.
            </p>

            <ChatComposer
              className={style.newChatComposer}
              value={draft}
              onChange={setDraft}
              onSubmit={submitNewChat}
              placeholder="사달라에게 투자 관련 요청을 말해보세요"
              isSubmitting={isCreating}
            />

            {createError && (
              <p className={style.errorText} role="alert">
                {createError}
              </p>
            )}

            <ul className={style.suggestions}>
              {SUGGESTIONS.map((suggestion) => (
                <li key={suggestion}>
                  <button
                    type="button"
                    className={style.suggestion}
                    onClick={() => setDraft(suggestion)}
                    disabled={isCreating}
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
          <section className={style.conversation}>
            <header className={style.conversationHeader}>
              <h1 className={style.conversationTitle}>
                {activeRoom?.chatTitle}
              </h1>
              <div className={style.conversationActions}>
                <button type="button" className={style.shareButton}>
                  <Share size={18} />
                  공유
                </button>
                <button
                  type="button"
                  className={style.moreButton}
                  aria-label="더보기"
                >
                  <Ellipsis size={20} />
                </button>
              </div>
            </header>

            <div className={style.messages}>
              <div className={style.messagesInner}>
                {messages.length === 0 ? (
                  <p className={style.emptyConversation}>
                    아직 대화 내용이 없어요.
                  </p>
                ) : (
                  <>
                    <p className={style.dateDivider}>
                      {formatDateLabel(messages[0].createdAt)}
                    </p>
                    <ul className={style.messageList}>
                      {messages.map((message) => (
                        <ChatMessageItem key={message.id} message={message} />
                      ))}
                    </ul>
                    {isAwaitingReply && (
                      <div className={style.pending} role="status">
                        <img className={style.pendingLogo} src={logo} alt="" />
                        <span className={style.pendingDots} aria-hidden="true">
                          <span />
                          <span />
                          <span />
                        </span>
                        <span className={style.pendingText}>
                          답변을 준비하고 있어요
                        </span>
                      </div>
                    )}
                  </>
                )}
              </div>
            </div>

            <div className={style.conversationFooter}>
              <div className={style.conversationFooterInner}>
                <ChatComposer
                  value=""
                  onChange={() => {}}
                  onSubmit={() => {}}
                  placeholder="추가로 궁금한 점을 말해보세요"
                  disabled
                />
                <p className={style.conversationNote}>
                  사달라는 투자 정보와 주식 매매를 돕는 서비스입니다. 매매를
                  권유하거나 강요하지 않으며, 투자 판단과 책임은 본인에게
                  있습니다.
                </p>
              </div>
            </div>
          </section>
        )}
      </main>

      {menuTarget && (
        <ChatRoomMenu
          room={menuTarget.room}
          anchor={menuTarget.anchor}
          onDelete={requestDelete}
          onClose={closeRoomMenu}
        />
      )}

      <DeleteChatDialog
        room={roomToDelete}
        isDeleting={isDeleting}
        error={deleteError}
        onConfirm={confirmDelete}
        onCancel={closeDeleteDialog}
      />
    </div>
  );
}
