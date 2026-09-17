import { useState } from "react";
import { requestCompanyConnection, type CompanyCredentials } from "../api/companyApi";

export type CompanyStep = "select" | "credentials";

const initialCredentials: CompanyCredentials = {
  appKey: "",
  appSecret: "",
  accountNumber: "",
};

export default function useCompanySetup() {
  const [step, setStep] = useState<CompanyStep>("select");
  const [selectedCompany, setSelectedCompany] = useState("한국투자증권");
  const [credentials, setCredentials] = useState(initialCredentials);
  const [message, setMessage] = useState("");

  const updateCredential = (field: keyof CompanyCredentials, value: string) => {
    setCredentials((current) => ({ ...current, [field]: value }));
    setMessage("");
  };

  const submit = async () => {
    const result = await requestCompanyConnection(credentials);
    setMessage(result.ready
      ? "입력 정보가 확인됐어요. 실제 연동에는 서버 API 연결이 필요해요."
      : "모든 정보를 입력해 주세요.");
  };

  return { step, selectedCompany, credentials, message, setStep, setSelectedCompany, updateCredential, submit };
}
