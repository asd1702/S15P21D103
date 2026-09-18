import { useEffect, useRef } from "react";
import { Link } from "react-router-dom";
import { X } from "lucide-react";
import { dialogContent, type MyPageDialog as DialogType } from "../hook/useMyPage";
import style from "../css/MyPage.module.css";

interface Props {
  kind: DialogType;
  onClose: () => void;
  onLogout: () => Promise<void>;
  isLoggingOut: boolean;
}

export default function MyPageDialog({ kind, onClose, onLogout, isLoggingOut }: Props) {
  const ref = useRef<HTMLDialogElement>(null);
  const content = dialogContent[kind];

  useEffect(() => {
    const dialog = ref.current;
    dialog?.showModal();
    return () => dialog?.close();
  }, []);

  return (
    <dialog ref={ref} className={style.dialog} onCancel={onClose} aria-labelledby="mypage-dialog-title">
      <button type="button" className={style.closeButton} onClick={onClose} aria-label="닫기"><X size={22} /></button>
      <h2 id="mypage-dialog-title">{content.title}</h2>
      <p>{content.description}</p>
      <div className={style.dialogActions}>
        <button type="button" className={style.outlineButton} onClick={onClose}>닫기</button>
        {kind === "broker" && <Link className={style.primaryButton} to="/company">연결 화면으로</Link>}
        {kind === "security" && <a className={style.primaryButton} href="https://myaccount.google.com/security" target="_blank" rel="noreferrer">Google 계정 관리</a>}
        {kind === "logout" && <button type="button" className={style.primaryButton} disabled={isLoggingOut} onClick={() => void onLogout()}>{isLoggingOut ? "로그아웃 중…" : "로그아웃"}</button>}
      </div>
    </dialog>
  );
}
