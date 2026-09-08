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

      isLogin: () => get().user !== null,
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
