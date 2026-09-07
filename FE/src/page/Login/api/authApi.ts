import type { User } from "../../../types/User";

const BASE_URL = import.meta.env.VITE_BASE_URL;
const GOOGLE_CLIENT_ID = import.meta.env.VITE_GOOGLE_CLIENT_ID;

/** 구글 인증 페이지 주소. 엔드포인트 문자열은 api/ 안에만 둡니다. */
const GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";

/** 이메일·프로필 최소 범위만 요청합니다. */
const GOOGLE_SCOPE = "openid email profile";

export interface GoogleAuthUrlParams {
  state: string;
  redirectUri: string;
}

export interface SocialLoginRequest {
  code: string;
}

// 리프레시 토큰은 서버가 보관하므로 프런트로 내려오지 않습니다.
export interface SocialLoginResponse {
  accessToken: string;
  user: User;
}

export const getGoogleAuthUrl = ({ state, redirectUri }: GoogleAuthUrlParams): string => {
  const params = new URLSearchParams({
    client_id: GOOGLE_CLIENT_ID,
    redirect_uri: redirectUri,
    response_type: "code",
    scope: GOOGLE_SCOPE,
    state,
  });

  return `${GOOGLE_AUTH_URL}?${params.toString()}`;
};

export const googleLogin = async (
  payload: SocialLoginRequest,
): Promise<SocialLoginResponse> => {
  const response = await fetch(`${BASE_URL}/v1/auth/google`, {
    method: "POST",
    // 서버가 리프레시 토큰을 httpOnly 쿠키로 내려주므로 쿠키를 받도록 열어둡니다.
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });

  if (!response.ok) {
    throw new Error("구글 로그인에 실패했습니다.");
  }

  return response.json();
};
