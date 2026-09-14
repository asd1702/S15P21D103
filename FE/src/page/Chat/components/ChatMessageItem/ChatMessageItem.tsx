import { Check } from "lucide-react";
import logo from "../../../../assets/logo.svg";
import type { ChatMessage } from "../../api/chatApi";
import style from "./ChatMessageItem.module.css";

interface ChatMessageItemProps {
  message: ChatMessage;
}

const formatTime = (isoString: string) =>
  new Date(isoString).toLocaleTimeString("ko-KR", {
    hour: "numeric",
    minute: "2-digit",
  });

export default function ChatMessageItem({ message }: ChatMessageItemProps) {
  if (message.role === "assistant") {
    return (
      <li className={style.assistant}>
        <img className={style.logo} src={logo} alt="" />
        <p className={style.assistantContent}>{message.content}</p>
      </li>
    );
  }

  return (
    <li className={style.user}>
      <div className={style.bubble}>
        <p className={style.content}>{message.content}</p>
        <span className={style.meta}>
          <time dateTime={message.createdAt}>
            {formatTime(message.createdAt)}
          </time>
          <Check className={style.check} size={14} />
        </span>
      </div>
    </li>
  );
}
