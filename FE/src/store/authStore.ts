import { create } from "zustand";

/** 로그인 세션에 담기는 사용자 정보. 마이페이지 등 두 번째 사용처가 생기면 src/types/User.ts로 승격합니다. */
export interface AuthUser {
  name: string;
  profileImage: string;
}

interface AuthState {
  accessToken: string | null;
  user: AuthUser | null;
  setAuth: (accessToken: string, user: AuthUser) => void;
  clearAuth: () => void;
}

export const useAuthStore = create<AuthState>((set) => ({
  accessToken: null,
  user: null,
  setAuth: (accessToken, user) => set({ accessToken, user }),
  clearAuth: () => set({ accessToken: null, user: null }),
}));
