import { useEffect } from "react";
import { Route, Routes } from "react-router-dom";
import Layout from "./layout/Layout";
import RedirectIfAuthenticated from "./components/RedirectIfAuthenticated/RedirectIfAuthenticated";
import RequireAuth from "./components/RequireAuth/RequireAuth";
import { useAuthStorageSync } from "./hooks/useAuthStorageSync";
import Main from "./page/Main/ui/Main";
import Company from "./page/company/ui/company";
import Login from "./page/Login/ui/Login";
import OAuthCallback from "./page/Login/OAuthCallback/OAuthCallback";
import Chat from "./page/Chat/ui/Chat";
import NotFound from "./page/NotFound/ui/NotFound";
import MyPage from "./page/MyPage/ui/MyPage";

function App() {
  useAuthStorageSync();

  useEffect(() => {
    const root = document.documentElement;
    let draggingScrollbar = false;
    const isNearScrollbar = (clientX: number) =>
      clientX >= document.documentElement.clientWidth - 18;

    const showScrollbar = () => root.classList.add("scrollbar-visible");
    const hideScrollbar = () => root.classList.remove("scrollbar-visible");
    const handlePointerMove = (event: PointerEvent) => {
      if (event.pointerType !== "mouse") return;
      if (draggingScrollbar || isNearScrollbar(event.clientX)) {
        showScrollbar();
      } else {
        hideScrollbar();
      }
    };
    const handlePointerDown = (event: PointerEvent) => {
      draggingScrollbar = isNearScrollbar(event.clientX);
      if (draggingScrollbar) showScrollbar();
    };
    const handlePointerUp = (event: PointerEvent) => {
      draggingScrollbar = false;
      if (!isNearScrollbar(event.clientX)) hideScrollbar();
    };

    window.addEventListener("pointermove", handlePointerMove, {
      passive: true,
    });
    window.addEventListener("pointerdown", handlePointerDown, {
      passive: true,
    });
    window.addEventListener("pointerup", handlePointerUp, { passive: true });
    window.addEventListener("blur", hideScrollbar);

    return () => {
      window.removeEventListener("pointermove", handlePointerMove);
      window.removeEventListener("pointerdown", handlePointerDown);
      window.removeEventListener("pointerup", handlePointerUp);
      window.removeEventListener("blur", hideScrollbar);
      hideScrollbar();
    };
  }, []);

  return (
    <>
      <Routes>
        <Route path="/" element={<Layout />}>
          <Route index element={<Main />} />
          <Route path="company" element={<Company />} />
        </Route>

        <Route element={<RedirectIfAuthenticated />}>
          <Route path="/login" element={<Login />} />
        </Route>
        <Route path="/auth/google/callback" element={<OAuthCallback />} />

        <Route element={<RequireAuth />}>
          <Route path="/mypage" element={<MyPage />} />
          <Route path="/chat" element={<Chat />} />
        </Route>

        <Route path="*" element={<NotFound />} />
      </Routes>
    </>
  );
}

export default App;
