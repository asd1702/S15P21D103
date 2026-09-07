import { useAuthStore } from "../store/authStore";

const BASE_URL = import.meta.env.VITE_BASE_URL;

export class ApiError extends Error {
  status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = "ApiError";
    this.status = status;
  }
}

/** 세션을 비우고 로그인 화면으로 되돌립니다. 라우터 밖에서도 불리므로 하드 이동을 씁니다. */
const forceLogin = () => {
  useAuthStore.getState().logout();
  window.location.replace("/login");
};

/**
 * 액세스 토큰을 실어 보내는 공통 요청 함수.
 *
 * TODO: 재발급 엔드포인트가 생기면 401에서 바로 로그아웃하지 말고
 * 재발급 → 원요청 재시도 → 그래도 실패할 때만 로그아웃으로 바꿔야 합니다.
 * 현재 백엔드에는 POST /api/v1/auth/google 하나뿐이라 재발급이 불가능합니다.
 */
export const authorizedRequest = async <T>(
  path: string,
  init: RequestInit = {},
): Promise<T> => {
  const { accessToken } = useAuthStore.getState();

  // 토큰이 없으면 요청을 보내봐야 401이므로 곧장 로그인으로 보냅니다.
  if (!accessToken) {
    forceLogin();
    throw new ApiError("로그인이 필요합니다.", 401);
  }

  const response = await fetch(`${BASE_URL}${path}`, {
    credentials: "include",
    ...init,
    headers: {
      ...(init.body ? { "Content-Type": "application/json" } : {}),
      Authorization: `Bearer ${accessToken}`,
      ...init.headers,
    },
  });

  if (response.status === 401) {
    forceLogin();
    throw new ApiError("세션이 만료되었습니다. 다시 로그인해주세요.", 401);
  }

  if (!response.ok) {
    throw new ApiError("요청을 처리하지 못했습니다.", response.status);
  }

  if (response.status === 204) {
    return undefined as T;
  }

  return response.json();
};
