import { useAuthStore } from "../store/authStore";

const BASE_URL = import.meta.env.VITE_BASE_URL;

const DEFAULT_ERROR_MESSAGE = "요청을 처리하지 못했습니다.";

interface ApiErrorBody {
  code: string;
  message: string;
}

interface ApiResponse<T> {
  success: boolean;
  data: T;
  error: ApiErrorBody | null;
}

export class ApiError extends Error {
  status: number;
  code?: string;

  constructor(message: string, status: number, code?: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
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

  if (response.status === 204) {
    return undefined as T;
  }

  const body = (await response
    .json()
    .catch(() => null)) as ApiResponse<T> | null;

  if (!response.ok || !body?.success) {
    throw new ApiError(
      body?.error?.message ?? DEFAULT_ERROR_MESSAGE,
      response.status,
      body?.error?.code,
    );
  }

  return body.data;
};
