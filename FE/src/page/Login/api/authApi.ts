// 사용자 정보(name, profileImage)가 마이페이지 등 다른 도메인에서도 필요해지면 src/types/User.ts로 승격합니다.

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
  redirectUri: string;
}

// TODO: 백엔드 실제 응답 스펙 확인 필요 — 필드명·타입이 확정되면 이 인터페이스를 맞춰야 합니다.
// 액세스 토큰은 응답 바디가 아니라 서버가 내려주는 httpOnly 쿠키로 받습니다.
export interface SocialLoginResponse {
  name: string;
  profileImage: string;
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
  const response = await fetch(`${BASE_URL}/auth/google`, {
    method: "POST",
    // 서버가 내려주는 세션 쿠키를 받고, 이후 요청에도 실어 보내기 위해 필요합니다.
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });

  if (!response.ok) {
    throw new Error("구글 로그인에 실패했습니다.");
  }

  return response.json();
};
