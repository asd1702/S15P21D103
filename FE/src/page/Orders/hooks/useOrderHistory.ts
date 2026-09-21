import { useCallback, useEffect, useState } from "react";
import { ApiError } from "../../../api/apiClient";
import {
  getOrderHistory,
  type OrderHistoryFilter,
  type OrderHistoryItem,
} from "../api/ordersApi";

const LOAD_FAILED_MESSAGE = "주문·체결 내역을 불러오지 못했어요.";

export const useOrderHistory = (days: number, status: OrderHistoryFilter) => {
  const [reloadKey, setReloadKey] = useState(0);
  const requestKey = `${days}-${status}-${reloadKey}`;
  const [result, setResult] = useState<{
    requestKey: string;
    orders: OrderHistoryItem[];
    error: string;
  }>({ requestKey: "", orders: [], error: "" });

  const retry = useCallback(() => setReloadKey((key) => key + 1), []);

  useEffect(() => {
    let isStale = false;

    getOrderHistory(days, status)
      .then((response) => {
        if (!isStale) {
          setResult({ requestKey, orders: response.orders, error: "" });
        }
      })
      .catch((caught: unknown) => {
        if (isStale) return;
        setResult({
          requestKey,
          orders: [],
          error:
            caught instanceof ApiError ? caught.message : LOAD_FAILED_MESSAGE,
        });
      });

    return () => {
      isStale = true;
    };
  }, [days, status, requestKey]);

  const isCurrent = result.requestKey === requestKey;

  return {
    orders: isCurrent ? result.orders : [],
    isLoading: !isCurrent,
    error: isCurrent ? result.error : "",
    retry,
  };
};
