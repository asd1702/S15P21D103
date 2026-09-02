import { Route, Routes } from "react-router-dom";
import Layout from "./layout/Layout";
import Main from "./page/Main/ui/Main";

function App() {
  return (
    <>
      <Routes>
        <Route path="/" element={<Layout />}>
          <Route index element={<Main />} />
        </Route>
      </Routes>
    </>
  );
}

export default App;
