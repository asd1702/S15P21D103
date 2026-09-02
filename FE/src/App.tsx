import { Navigate, Route, Routes } from "react-router-dom";
import Login from "./page/Login/ui/Login";
import OAuthCallback from "./page/Login/OAuthCallback/OAuthCallback";

function App() {
  return (
    <Routes>
      <Route path="/" element={<Navigate to="/login" replace />} />
      <Route path="/login" element={<Login />} />
      <Route path="/auth/google/callback" element={<OAuthCallback />} />
    </Routes>
  );
}

export default App;
