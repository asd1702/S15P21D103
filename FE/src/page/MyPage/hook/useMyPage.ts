import { useState } from "react";
import { useAuthStore } from "../../../store/authStore";
import { useLogout } from "../../../hooks/useLogout";
import { useConnectedAccount } from "../../../hooks/useConnectedAccount";
import { useUserProfile } from "./useUserProfile";
import { useWithdraw } from "./useWithdraw";

export type MyPageDialog = "profile" | "broker" | "credentials" | "security" | "withdraw" | "logout";

/** "profile" 은 안내문이 아니라 수정 폼(ProfileEditDialog)을 띄운다. */
export type InfoDialog = Exclude<MyPageDialog, "profile">;

export const dialogContent: Record<InfoDialog, { title: string; description: string }> = {
  broker: { title: "증권사 변경", description: "증권사 연결 화면으로 이동할까요? 현재 표시된 계좌는 예시이며, 이 동작으로 실제 계좌 연결이 해제되지는 않습니다." },
  credentials: { title: "연동 정보 관리", description: "연동 정보 관리 기능을 준비하고 있어요. 현재 표시된 키는 예시이며 실제 인증 정보가 아닙니다." },
  security: { title: "계정 보안", description: "Google 계정으로 로그인하고 있어요. 비밀번호와 2단계 인증은 Google 계정의 보안 설정에서 관리할 수 있습니다." },
  withdraw: { title: "회원 탈퇴", description: "탈퇴하면 연결된 증권 계좌와 App Key·App Secret이 함께 삭제되고, 대화 기록도 다시 볼 수 없어요. 이 동작은 되돌릴 수 없습니다." },
  logout: { title: "로그아웃", description: "현재 계정에서 로그아웃할까요? 다시 로그인하면 서비스를 이용할 수 있어요." },
};

export default function useMyPage() {
  const user = useAuthStore((state) => state.user);
  const { profile, isLoading: isProfileLoading, error: profileError, retry: retryProfile, applyProfile } = useUserProfile();
  const { account, status: accountStatus, error: accountError, balance, isBalanceLoading, balanceError, retry: retryAccount } = useConnectedAccount();
  const { logout, isLoggingOut } = useLogout();
  const { withdraw, isWithdrawing, error: withdrawError, clearError: clearWithdrawError } = useWithdraw();
  const [dialog, setDialog] = useState<MyPageDialog | null>(null);

  // 서버 응답을 우선하되, 도착 전까지는 로그인 때 저장해 둔 값을 그대로 보여준다.
  const displayProfile = {
    name: profile?.name ?? user?.name ?? "",
    email: profile?.email ?? user?.email ?? "",
    profileImg: profile?.profileImg ?? user?.profileImg ?? "",
    provider: profile?.provider ?? "",
  };

  return {
    user,
    profile: displayProfile,
    isProfileLoading,
    profileError,
    retryProfile,
    applyProfile,
    account,
    accountStatus,
    accountError,
    balance: balance?.summary ?? null,
    positions: balance?.positions ?? [],
    isBalanceLoading,
    balanceError,
    retryAccount,
    dialog,
    setDialog,
    logout,
    isLoggingOut,
    withdraw,
    isWithdrawing,
    withdrawError,
    clearWithdrawError,
  };
}
