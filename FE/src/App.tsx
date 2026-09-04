import { Navigate, Route, Routes } from "react-router-dom";
import Login from "./page/Login/ui/Login";
import OAuthCallback from "./page/Login/OAuthCallback/OAuthCallback";
import Onboarding from "./page/Onboarding/ui/Onboarding";

function App() {
  return (
    <Routes>
      <Route path="/" element={<Navigate to="/login" replace />} />
      <Route path="/login" element={<Login />} />
      <Route path="/auth/google/callback" element={<OAuthCallback />} />
      <Route path="/onboarding" element={<Onboarding />} />
    </Routes>
  );
}

export default App;
