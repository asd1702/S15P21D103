import { create } from "zustand";
import { persist } from "zustand/middleware";

/** 로그인 세션에 담기는 사용자 정보. 마이페이지 등 두 번째 사용처가 생기면 src/types/User.ts로 승격합니다. */
export interface AuthUser {
  name: string;
  profileImage: string;
}

interface AuthState {
  user: AuthUser | null;
  login: (user: AuthUser) => void;
  logout: () => void;
  isLogin: () => boolean;
}

/**
 * 액세스 토큰은 서버가 httpOnly 쿠키로 관리하므로 여기에 두지 않습니다.
 * localStorage는 스크립트가 읽을 수 있어, 토큰을 저장하면 XSS에 그대로 노출됩니다.
 */
export const useAuthStore = create<AuthState>()(
  persist(
    (set, get) => ({
      user: null,

      login: (user) => set({ user }),

      // httpOnly 쿠키는 JS로 지울 수 없습니다. 로그아웃 화면을 붙일 때 서버 로그아웃 요청을 함께 호출해야 합니다.
      logout: () => {
        set({ user: null });
        useAuthStore.persist.clearStorage();
      },

      isLogin: () => get().user !== null,
    }),
    {
      name: "auth-storage",
    },
  ),
);
