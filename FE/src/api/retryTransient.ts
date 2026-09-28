import { ApiError } from "./apiClient";

/**
 * 서버가 일시적으로 답하지 못한 경우만 다시 시도한다.
 *
 * <p>DB 전환·장애 동안 백엔드는 수십 초간 502/503/504 를 주거나 연결이 끊긴다
 * (실험에서 Pod 장애 약 24초). 그 사이 첫 요청이 실제로는 저장됐을 수 있으므로,
 * 이 함수는 같은 요청 식별자(clientMessageId·clientRequestId)를 싣는 멱등 호출에만
 * 쓴다. 식별자 없이 재시도하면 같은 메시지가 두 번 저장된다.</p>
 */
const RETRY_DELAYS_MS = [1000, 2000, 4000, 8000, 15000];

const TRANSIENT_STATUSES = new Set([502, 503, 504]);

export const isTransientFailure = (caught: unknown): boolean => {
  if (caught instanceof ApiError) {
    return TRANSIENT_STATUSES.has(caught.status);
  }
  // fetch 는 연결 자체가 실패하면 TypeError 를 던진다.
  return caught instanceof TypeError;
};

const wait = (ms: number) =>
  new Promise<void>((resolve) => {
    setTimeout(resolve, ms);
  });

export const retryTransient = async <T>(call: () => Promise<T>): Promise<T> => {
  for (let attempt = 0; ; attempt += 1) {
    try {
      return await call();
    } catch (caught) {
      const delay = RETRY_DELAYS_MS[attempt];
      if (delay === undefined || !isTransientFailure(caught)) {
        throw caught;
      }
      await wait(delay);
    }
  }
};
