import { Navigate, Outlet } from "react-router-dom";
import PageLoader from "../PageLoader/PageLoader";
import { useSessionStatus } from "../../hooks/useSessionStatus";

export default function RequireAuth() {
  const status = useSessionStatus();

  if (status === "restoring") {
    return <PageLoader message="로그인 상태를 확인하고 있어요..." />;
  }

  if (status === "unauthenticated") {
    return <Navigate to="/login" replace />;
  }

  return <Outlet />;
}
