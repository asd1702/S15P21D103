import { isMobile } from "react-device-detect";
import ChatDesktop from "./ui/ChatDesktop";
import ChatMobile from "./ui/ChatMobile";

export default function Chat() {
  return isMobile ? <ChatMobile /> : <ChatDesktop />;
}
