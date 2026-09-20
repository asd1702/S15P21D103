import { isMobile } from "react-device-detect";
import { useEffect, type ReactNode } from "react";
import { useLocation } from "react-router-dom";
import BottomNav from "./components/BottomNav/BottomNav";
import ToastProvider from "./components/Toast/ToastProvider";
import { useVisualViewport } from "./hooks/useVisualViewport";

/**
 * 탭바를 띄우는 화면.
 *
 * <p>계좌 연결(/company)은 한 번 끝내고 마는 설정 절차라 탭에 두지 않는다.
 * 랜딩·로그인·404 도 몰입을 깨지 않도록 제외한다.</p>
 */
const TABBED_ROUTES = ["/chat", "/mypage"];

/**
 * 모바일 전용 셸.
 *
 * <p>토스트·탭바·키보드 대응처럼 화면마다 반복될 것들을 한 군데로 모은다.
 * 데스크톱에서는 토스트만 남기고 나머지는 렌더하지 않는다.</p>
 */
export default function MobileShell({ children }: { children: ReactNode }) {
  const { pathname } = useLocation();
  const showTabs = isMobile && TABBED_ROUTES.some((route) => pathname.startsWith(route));

  useVisualViewport();

  // 탭바가 깔린 화면에서는 본문이 그만큼 아래를 비워야 마지막 줄이 가려지지 않는다.
  useEffect(() => {
    const root = document.documentElement;
    root.style.setProperty("--tabbar-space", showTabs ? "var(--bottom-nav-space)" : "0px");
    return () => root.style.setProperty("--tabbar-space", "0px");
  }, [showTabs]);

  return (
    <ToastProvider>
      {children}
      {showTabs && <BottomNav />}
    </ToastProvider>
  );
}
