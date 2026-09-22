import { Link } from "react-router-dom";
import { useHomePath } from "../../hooks/useHomePath";
import style from "./Header.module.css";
import logo from "../../assets/logo.svg";

export default function Header() {
  const homePath = useHomePath();

  return (
    <header className={style.header}>
      <div className={style.container}>
        {/* 로그인한 사용자는 랜딩이 아니라 대화 화면으로 간다. */}
        <Link to={homePath} className={style.logoContainer} aria-label="사달라 홈으로">
          <img src={logo} alt="" className={style.logo} />
          <span>사달라</span>
        </Link>
      </div>
    </header>
  );
}
