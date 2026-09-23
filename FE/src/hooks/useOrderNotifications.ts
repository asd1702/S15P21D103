import { useCallback } from "react";
import { SERVER_EVENT } from "../api/eventStream";
import { parseOrderUpdate, type OrderUpdate } from "../page/Chat/api/chatEvents";
import {
  useNotificationStore,
  type AppNotification,
} from "../store/notificationStore";
import { useServerEvent } from "./useServerEvent";

type NewNotification = Omit<AppNotification, "createdAt" | "read">;

const won = (value: number) => `${value.toLocaleString("ko-KR")}원`;

const withStock = (update: OrderUpdate, text: string) =>
  update.stockName ? `${update.stockName} ${text}` : text;

const fillDetail = (update: OrderUpdate): string | null => {
  if (update.filledQty === null || update.filledQty <= 0) {
    return null;
  }
  const quantity = `${update.filledQty}주`;
  return update.filledPrice === null
    ? `${quantity} 체결`
    : `${quantity} · 평균 ${won(update.filledPrice)}`;
};

/**
 * 주문 변경을 사용자에게 보여 줄 한 줄로 옮긴다.
 *
 * <p>접수 단계(SUBMITTED)는 사용자가 방금 버튼을 눌러 이미 알고 있는 사실이라
 * 알리지 않는다. 결과가 정해졌을 때만 알린다.</p>
 */
const toNotification = (update: OrderUpdate): NewNotification | null => {
  const path = `/chat/${update.chatId}`;
  const id = `order:${update.approvalId}:${update.status}:${update.filledQty ?? ""}`;

  switch (update.status) {
    case "FILLED":
      return {
        id,
        title: withStock(update, "주문이 체결되었어요"),
        body: fillDetail(update),
        tone: "success",
        path,
      };
    case "PARTIALLY_FILLED":
      return {
        id,
        title: withStock(update, "주문이 일부 체결되었어요"),
        body: fillDetail(update),
        tone: "info",
        path,
      };
    case "CANCELED":
      return {
        id,
        title: withStock(update, "주문이 취소되었어요"),
        body: fillDetail(update) ?? "체결되지 않은 채 마감되었어요.",
        tone: "warning",
        path,
      };
    case "REJECTED":
      return {
        id,
        title: withStock(update, "주문이 거부되었어요"),
        body: update.reason,
        tone: "error",
        path,
      };
    case "UNKNOWN":
      return {
        id,
        title: withStock(update, "주문 결과를 확인하지 못했어요"),
        body: "주문·체결 내역에서 확인해 주세요.",
        tone: "warning",
        path: "/orders",
      };
    default:
      return null;
  }
};

/**
 * 체결 결과를 알림으로 받는다.
 *
 * <p>어느 화면에 있든 받아야 하므로 페이지가 아니라 앱 한 곳에서만 부른다.
 * 두 곳에서 부르면 같은 알림이 두 번 쌓인다.</p>
 */
export const useOrderNotifications = () => {
  const add = useNotificationStore((state) => state.add);

  const receive = useCallback(
    (data: unknown) => {
      const update = parseOrderUpdate(data);
      if (update === null) {
        return;
      }
      const notification = toNotification(update);
      if (notification !== null) {
        add(notification);
      }
    },
    [add],
  );

  useServerEvent(SERVER_EVENT.ORDER_UPDATED, receive);
};
