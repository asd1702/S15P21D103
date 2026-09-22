import { useCallback, useEffect, useState } from "react";
import { ApiError } from "../../../api/apiClient";
import { SERVER_EVENT } from "../../../api/eventStream";
import { useServerEvent } from "../../../hooks/useServerEvent";
import {
  getOrderHistory,
  type OrderHistoryFilter,
  type OrderHistoryItem,
} from "../api/ordersApi";

const LOAD_FAILED_MESSAGE = "주문·체결 내역을 불러오지 못했어요.";

interface HistoryResult {
  filterKey: string;
  requestKey: string;
  orders: OrderHistoryItem[];
  error: string;
}

export const useOrderHistory = (days: number, status: OrderHistoryFilter) => {
  const [reloadKey, setReloadKey] = useState(0);
  const filterKey = `${days}-${status}`;
  const requestKey = `${filterKey}-${reloadKey}`;
  const [result, setResult] = useState<HistoryResult>({
    filterKey: "",
    requestKey: "",
    orders: [],
    error: "",
  });

  const retry = useCallback(() => setReloadKey((key) => key + 1), []);

  useServerEvent(SERVER_EVENT.ORDER_UPDATED, retry);
  useServerEvent(SERVER_EVENT.RECONNECTED, retry);

  useEffect(() => {
    let isStale = false;

    getOrderHistory(days, status)
      .then((response) => {
        if (!isStale) {
          setResult({ filterKey, requestKey, orders: response.orders, error: "" });
        }
      })
      .catch((caught: unknown) => {
        if (isStale) return;
        setResult((prev) =>
          prev.filterKey === filterKey && prev.error === ""
            ? { ...prev, requestKey }
            : {
                filterKey,
                requestKey,
                orders: [],
                error:
                  caught instanceof ApiError
                    ? caught.message
                    : LOAD_FAILED_MESSAGE,
              },
        );
      });

    return () => {
      isStale = true;
    };
  }, [days, status, filterKey, requestKey]);

  const isCurrent = result.requestKey === requestKey;
  const keepsPrevious =
    !isCurrent && result.filterKey === filterKey && result.error === "";

  return {
    orders: isCurrent || keepsPrevious ? result.orders : [],
    isLoading: !isCurrent && !keepsPrevious,
    error: isCurrent ? result.error : "",
    retry,
  };
};
