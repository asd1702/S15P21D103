import { authorizedRequest } from "../../../api/apiClient";

export type OrderHistoryFilter = "ALL" | "FILLED" | "PENDING" | "FAILED";
export type OrderHistoryStatus =
  | "PENDING"
  | "PARTIAL"
  | "FILLED"
  | "REJECTED"
  | "CANCELLED";
export type OrderSide = "BUY" | "SELL";
export type OrderType = "MARKET" | "LIMIT";

export interface OrderHistoryItem {
  orderId: string;
  originalOrderId: string | null;
  symbol: string;
  name: string;
  side: OrderSide;
  orderType: OrderType;
  orderQty: number;
  filledQty: number;
  remainQty: number;
  orderPrice: number | null;
  avgFillPrice: number | null;
  filledAmount: number;
  status: OrderHistoryStatus;
  orderedAt: string;
}

interface OrderHistoryResponse {
  orders: OrderHistoryItem[];
}

export const getOrderHistory = (
  days: number,
  status: OrderHistoryFilter,
): Promise<OrderHistoryResponse> => {
  const params = new URLSearchParams({
    days: String(days),
    status,
  });

  return authorizedRequest<OrderHistoryResponse>(`/v1/orders?${params}`);
};
