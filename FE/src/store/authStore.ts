import { create } from "zustand";
import { persist } from "zustand/middleware";
import type { User } from "../types/User";
import { isTokenExpired } from "../utils/jwt";

/** 로그인 성공 시 받는 한 벌. 로그인 응답과 모양이 같아 그대로 넘길 수 있습니다. */
export interface AuthSession {
  accessToken: string;
  user: User;
}

interface AuthState {
  accessToken: string | null;
  user: User | null;
  login: (session: AuthSession) => void;
  /** 서버에서 액세스 토큰만 재발급받았을 때 사용합니다. */
  setAccessToken: (accessToken: string) => void;
  logout: () => void;
  isLogin: () => boolean;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set, get) => ({
      accessToken: null,
      user: null,

      login: ({ accessToken, user }) => set({ accessToken, user }),

      setAccessToken: (accessToken) => set({ accessToken }),

      logout: () => {
        set({ accessToken: null, user: null });
        useAuthStore.persist.clearStorage();
      },

      // 화면 표시용 판단입니다. 요청 가능 여부는 accessToken 유무로 따로 확인해야 합니다.
      isLogin: () => get().user !== null,
    }),
    {
      name: "auth-storage",
      /**
       * 새로고침해도 만료 전까지 요청을 이어갈 수 있도록 액세스 토큰까지 저장합니다.
       * 리프레시 토큰은 서버가 httpOnly 쿠키로 보관하므로 프런트에는 존재하지 않습니다.
       *
       * 복원된 토큰은 이미 만료되었을 수 있습니다(발급 후 30분).
       * 요청 전 만료 확인이나 401 처리로 재발급을 태우는 흐름이 함께 필요합니다.
       */
      partialize: (state) => ({
        user: state.user,
        accessToken: state.accessToken,
      }),
      /** 복원한 토큰이 이미 만료됐다면 들고 있어봐야 401만 나므로 버립니다. */
      onRehydrateStorage: () => (state) => {
        if (state?.accessToken && isTokenExpired(state.accessToken)) {
          state.accessToken = null;
        }
      },
    },
  ),
);
