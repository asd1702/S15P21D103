import { useState, type FormEvent } from "react";
import type { CompanyCredentials } from "../api/companyApi";
import style from "../css/company.module.css";

type CredentialFormProps = {
  credentials: CompanyCredentials;
  message: string;
  onChange: (field: keyof CompanyCredentials, value: string) => void;
  onSubmit: () => Promise<void>;
};

export default function CredentialForm({ credentials, message, onChange, onSubmit }: CredentialFormProps) {
  const [showSecret, setShowSecret] = useState(false);
  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    void onSubmit();
  };

  return (
    <form className={style.form} onSubmit={handleSubmit} noValidate>
      <label className={style.field}>
        <span>App Key</span>
        <input value={credentials.appKey} onChange={(e) => onChange("appKey", e.target.value)} placeholder="발급받은 App Key를 입력해 주세요" autoComplete="off" required />
      </label>
      <label className={style.field}>
        <span>App Secret</span>
        <span className={style.secretField}>
          <input type={showSecret ? "text" : "password"} value={credentials.appSecret} onChange={(e) => onChange("appSecret", e.target.value)} placeholder="발급받은 App Secret을 입력해 주세요" autoComplete="new-password" required />
          <button type="button" className={style.visibilityButton} onClick={() => setShowSecret((visible) => !visible)} aria-label={showSecret ? "App Secret 숨기기" : "App Secret 보기"}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M2.5 12s3.5-6 9.5-6 9.5 6 9.5 6-3.5 6-9.5 6-9.5-6-9.5-6Z" /><circle cx="12" cy="12" r="2.5" /></svg>
          </button>
        </span>
      </label>
      <label className={style.field}>
        <span>계좌번호</span>
        <input value={credentials.accountNumber} onChange={(e) => onChange("accountNumber", e.target.value.replace(/[^0-9-]/g, ""))} placeholder="숫자만 입력해 주세요" inputMode="numeric" autoComplete="off" required />
      </label>
      <a className={style.helpLink} href="https://apiportal.koreainvestment.com" target="_blank" rel="noreferrer">
        App Key 발급 방법 보기 <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m8 5 5 5-5 5" /></svg>
      </a>
      <p className={style.securityNote}>
        <svg viewBox="0 0 20 20" aria-hidden="true"><rect x="4" y="8" width="12" height="9" rx="2" /><path d="M7 8V6a3 3 0 0 1 6 0v2" /></svg>
        입력한 인증 정보는 안전하게 암호화해 보관해요.
      </p>
      <button className={style.primaryButton} type="submit">한국투자증권 연결하기</button>
      {message && <p className={style.formMessage} role="status">{message}</p>}
    </form>
  );
}
