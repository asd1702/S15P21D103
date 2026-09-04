import { create } from "zustand";
import { persist } from "zustand/middleware";
import type { User } from "../types/User";

/** 로그인 성공 시 받는 한 벌. 로그인 응답과 모양이 같아 그대로 넘길 수 있습니다. */
export interface AuthSession {
  accessToken: string;
  refreshToken: string;
  user: User;
}

interface AuthState {
  accessToken: string | null;
  refreshToken: string | null;
  user: User | null;
  login: (session: AuthSession) => void;
  /** 리프레시 토큰으로 액세스 토큰만 재발급받았을 때 사용합니다. */
  setAccessToken: (accessToken: string) => void;
  logout: () => void;
  isLogin: () => boolean;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set, get) => ({
      accessToken: null,
      refreshToken: null,
      user: null,

      login: ({ accessToken, refreshToken, user }) =>
        set({ accessToken, refreshToken, user }),

      setAccessToken: (accessToken) => set({ accessToken }),

      logout: () => {
        set({ accessToken: null, refreshToken: null, user: null });
        useAuthStore.persist.clearStorage();
      },

      // 화면 표시용 판단입니다. 요청 가능 여부는 accessToken 유무로 따로 확인해야 합니다.
      isLogin: () => get().user !== null,
    }),
    {
      name: "auth-storage",
      /**
       * 액세스 토큰은 30분짜리라 저장 실익이 없어 메모리에만 둡니다.
       * 새로고침 후에는 저장해둔 리프레시 토큰으로 재발급받아 채웁니다.
       *
       * 리프레시 토큰을 응답 바디로 받는 구조라 localStorage에 둘 수밖에 없습니다.
       * 스크립트가 읽을 수 있는 자리이므로, 추후 httpOnly 쿠키 전달로 옮기는 것이 안전합니다.
       */
      partialize: (state) => ({
        user: state.user,
        refreshToken: state.refreshToken,
      }),
    },
  ),
);
