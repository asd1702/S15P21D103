import { create } from "zustand";
import { persist } from "zustand/middleware";
import type { User } from "../types/User";
import { isTokenExpired } from "../utils/jwt";

export interface AuthSession {
  accessToken: string;
  user: User;
}

interface AuthState {
  accessToken: string | null;
  user: User | null;
  login: (session: AuthSession) => void;
  setAccessToken: (accessToken: string) => void;
  updateUser: (patch: Partial<User>) => void;
  logout: () => void;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      accessToken: null,
      user: null,

      login: ({ accessToken, user }) => set({ accessToken, user }),

      setAccessToken: (accessToken) => set({ accessToken }),

      // 프로필을 고치면 사이드바 등 스토어를 보는 화면이 같이 갱신돼야 한다.
      // role 처럼 응답에 없는 필드는 그대로 두려고 부분 병합한다.
      updateUser: (patch) =>
        set((state) => (state.user ? { user: { ...state.user, ...patch } } : {})),

      logout: () => {
        set({ accessToken: null, user: null });
        useAuthStore.persist.clearStorage();
      },
    }),
    {
      name: "auth-storage",
      partialize: (state) => ({
        user: state.user,
        accessToken: state.accessToken,
      }),
      onRehydrateStorage: () => (state) => {
        if (state?.accessToken && isTokenExpired(state.accessToken)) {
          state.accessToken = null;
        }
      },
    },
  ),
);
