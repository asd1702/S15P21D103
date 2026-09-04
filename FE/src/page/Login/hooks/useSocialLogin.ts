import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { getGoogleAuthUrl, googleLogin } from "../api/authApi";
import { useAuthStore } from "../../../store/authStore";

const STATE_STORAGE_KEY = "google_oauth_state";
const LOGIN_FAILED_MESSAGE = "로그인에 실패했어요. 다시 시도해주세요.";

/** 구글 콘솔에 등록한 리디렉션 URI. 인증 요청과 토큰 교환에서 값이 같아야 합니다. */
export const getGoogleRedirectUri = () =>
  `${window.location.origin}/auth/google/callback`;

/** 한 번 쓰고 버리는 CSRF 방지용 state. 꺼내는 즉시 제거합니다. */
export const popGoogleState = () => {
  const state = sessionStorage.getItem(STATE_STORAGE_KEY);
  sessionStorage.removeItem(STATE_STORAGE_KEY);
  return state;
};

/** 로그인 화면에서 쓰는 훅. 구글 인증 페이지로 보내고, 콜백이 돌려준 실패 메시지를 노출합니다. */
export const useSocialLogin = () => {
  const location = useLocation();
  const routedError = (location.state as { loginError?: string } | null)?.loginError;

  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState(routedError ?? "");

  const loginWithGoogle = () => {
    setError("");
    setIsLoading(true);

    try {
      const state = crypto.randomUUID();
      sessionStorage.setItem(STATE_STORAGE_KEY, state);

      window.location.href = getGoogleAuthUrl({
        state,
        redirectUri: getGoogleRedirectUri(),
      });
    } catch (caught) {
      console.error(caught);
      setError(LOGIN_FAILED_MESSAGE);
      setIsLoading(false);
    }
  };

  return { isLoading, error, loginWithGoogle };
};

/** 콜백 화면에서 쓰는 훅. 쿼리의 code를 토큰으로 바꾸고 결과에 따라 이동시킵니다. */
export const useGoogleCallback = () => {
  const navigate = useNavigate();
  const location = useLocation();
  const login = useAuthStore((state) => state.login);

  // StrictMode의 이펙트 이중 실행으로 code를 두 번 교환하지 않도록 막습니다.
  const hasRequested = useRef(false);

  useEffect(() => {
    if (hasRequested.current) return;
    hasRequested.current = true;

    const params = new URLSearchParams(location.search);
    const code = params.get("code");
    const state = params.get("state");
    const savedState = popGoogleState();

    const completeLogin = async () => {
      if (!code || !state || state !== savedState) {
        navigate("/login", { replace: true, state: { loginError: LOGIN_FAILED_MESSAGE } });
        return;
      }

      try {
        const data = await googleLogin({ code, redirectUri: getGoogleRedirectUri() });
        login(data);

        // KIS 앱키를 아직 연동하지 않았으면 매매를 할 수 없어 온보딩부터 거칩니다.
        navigate(data.user.hasApiKey ? "/chat" : "/onboarding", { replace: true });
      } catch (caught) {
        console.error(caught);
        navigate("/login", { replace: true, state: { loginError: LOGIN_FAILED_MESSAGE } });
      }
    };

    completeLogin();
  }, [location.search, navigate, login]);
};
