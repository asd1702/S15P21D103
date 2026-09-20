import { Link } from "react-router-dom";
import BottomSheet from "../../../mobile/components/BottomSheet/BottomSheet";
import { dialogContent, type InfoDialog } from "../hook/useMyPage";
import style from "../css/MyPage.mobile.module.css";

interface Props {
  kind: InfoDialog;
  onClose: () => void;
  onLogout: () => Promise<void>;
  isLoggingOut: boolean;
}

/** 데스크톱의 안내 다이얼로그를 모바일에서는 바텀 시트로 띄운다. */
export default function MyPageInfoSheet({ kind, onClose, onLogout, isLoggingOut }: Props) {
  const content = dialogContent[kind];

  return (
    <BottomSheet
      open
      title={content.title}
      onClose={onClose}
      footer={
        <>
          <button type="button" className={style.sheetGhostButton} onClick={onClose}>
            닫기
          </button>
          {kind === "broker" && (
            <Link className={style.sheetPrimaryLink} to="/company" onClick={onClose}>
              연결 화면으로
            </Link>
          )}
          {kind === "security" && (
            <a
              className={style.sheetPrimaryLink}
              href="https://myaccount.google.com/security"
              target="_blank"
              rel="noreferrer"
            >
              Google 계정 관리
            </a>
          )}
          {kind === "logout" && (
            <button
              type="button"
              className={style.sheetDangerButton}
              disabled={isLoggingOut}
              onClick={() => void onLogout()}
            >
              {isLoggingOut ? "로그아웃 중…" : "로그아웃"}
            </button>
          )}
        </>
      }
    >
      <p className={style.sheetBody}>{content.description}</p>
    </BottomSheet>
  );
}
