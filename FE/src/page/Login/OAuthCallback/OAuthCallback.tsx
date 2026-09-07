import style from "./OAuthCallback.module.css";
import { useGoogleCallback } from "../hooks/useSocialLogin";

export default function OAuthCallback() {
  useGoogleCallback();

  return (
    <div className={style.page}>
      <span className={style.spinner} aria-hidden="true" />
      <p className={style.message}>로그인 처리 중이에요...</p>
    </div>
  );
}
