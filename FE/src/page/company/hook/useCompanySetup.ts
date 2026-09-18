import { useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { ApiError } from "../../../api/apiClient";
import { requestCompanyConnection, type CompanyCredentials } from "../api/companyApi";

export type CompanyStep = "select" | "credentials";

const initialCredentials: CompanyCredentials = {
  appKey: "",
  appSecret: "",
  accountNumber: "",
};

export default function useCompanySetup() {
  const navigate = useNavigate();
  const [step, setStep] = useState<CompanyStep>("select");
  const [selectedCompany, setSelectedCompany] = useState("한국투자증권");
  const [credentials, setCredentials] = useState(initialCredentials);
  const [message, setMessage] = useState("");
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isConnected, setIsConnected] = useState(false);
  const submitting = useRef(false);

  const updateCredential = <K extends keyof CompanyCredentials>(field: K, value: CompanyCredentials[K]) => {
    setCredentials((current) => ({ ...current, [field]: value }));
    setMessage("");
  };

  const submit = async () => {
    if (submitting.current || isConnected) return;
    const appKey = credentials.appKey.trim();
    const secretKey = credentials.appSecret.trim();
    if (!appKey || !secretKey) {
      setMessage("App Key와 App Secret을 모두 입력해 주세요.");
      return;
    }
    if (appKey.length > 4096 || secretKey.length > 4096) {
      setMessage("App Key와 App Secret은 각각 4096자 이하여야 합니다.");
      return;
    }
    if (!/^\d{8}-\d{2}$/.test(credentials.accountNumber)) {
      setMessage("계좌번호를 12345678-01 형식으로 입력해 주세요.");
      return;
    }

    submitting.current = true;
    setIsSubmitting(true);
    setMessage("");
    try {
      await requestCompanyConnection({
        ibId: 1,
        tradingEnvironment: "real",
        accountNumber: credentials.accountNumber,
        appKey,
        secretKey,
      });
      setIsConnected(true);
      navigate("/chat", { replace: true });
    } catch (error) {
      setMessage(error instanceof ApiError ? error.message : "계좌 연결에 실패했어요. 네트워크 상태를 확인하고 다시 시도해 주세요.");
    } finally {
      submitting.current = false;
      setIsSubmitting(false);
    }
  };

  return { step, selectedCompany, credentials, message, isSubmitting, isConnected, setStep, setSelectedCompany, updateCredential, submit };
}
