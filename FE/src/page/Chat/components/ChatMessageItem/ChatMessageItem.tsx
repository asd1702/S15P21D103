import { AlertCircle, Check, Clock } from "lucide-react";
import logo from "../../../../assets/logo.svg";
import type {
  ConversationMessage,
  OrderFailure,
} from "../../hooks/useChatMessages";
import MarkdownContent from "../MarkdownContent/MarkdownContent";
import OrderApprovalCard from "../OrderApprovalCard/OrderApprovalCard";
import style from "./ChatMessageItem.module.css";

interface ChatMessageItemProps {
  message: ConversationMessage;
  onResend: (message: ConversationMessage) => void;
  isSubmittingOrder?: boolean;
  orderFailure?: OrderFailure | null;
  onConfirmOrder?: (approvalId: string) => void;
}

const formatTime = (isoString: string) =>
  new Date(isoString).toLocaleTimeString("ko-KR", {
    hour: "numeric",
    minute: "2-digit",
  });

export default function ChatMessageItem({
  message,
  onResend,
  isSubmittingOrder = false,
  orderFailure = null,
  onConfirmOrder,
}: ChatMessageItemProps) {
  if (message.role === "ASSISTANT") {
    return (
      <li className={style.assistant}>
        <img className={style.logo} src={logo} alt="" />
        <div className={style.assistantBody}>
          <div className={style.assistantContent}>
            <MarkdownContent content={message.content} />
          </div>
          {message.approval !== null && onConfirmOrder !== undefined && (
            <OrderApprovalCard
              approval={message.approval}
              isSubmitting={isSubmittingOrder}
              failure={orderFailure}
              onConfirm={onConfirmOrder}
            />
          )}
        </div>
      </li>
    );
  }

  const isSending = message.status === "sending";
  const isFailed = message.status === "failed";

  return (
    <li className={style.user}>
      <div
        className={`${style.bubble} ${isSending ? style.bubbleSending : ""} ${
          isFailed ? style.bubbleFailed : ""
        }`}
      >
        <p className={style.content}>{message.content}</p>
        <span className={style.meta}>
          <time dateTime={message.createdAt}>
            {formatTime(message.createdAt)}
          </time>
          {isSending && (
            <Clock
              className={style.statusIcon}
              size={14}
              role="img"
              aria-label="보내는 중"
            />
          )}
          {message.status === "sent" && (
            <Check
              className={style.check}
              size={14}
              role="img"
              aria-label="전송됨"
            />
          )}
        </span>
      </div>

      {isFailed && (
        <div className={style.failed} role="alert">
          <AlertCircle size={14} aria-hidden="true" />
          <span>전송하지 못했어요.</span>
          <button
            type="button"
            className={style.resendButton}
            onClick={() => onResend(message)}
          >
            다시 보내기
          </button>
        </div>
      )}
    </li>
  );
}
