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

const forceLogin = () => {
  useAuthStore.getState().logout();
  window.location.replace("/login");
};

export const authorizedRequest = async <T>(
  path: string,
  init: RequestInit = {},
): Promise<T> => {
  const { accessToken } = useAuthStore.getState();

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
