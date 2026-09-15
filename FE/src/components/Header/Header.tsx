import style from "./Header.module.css";
import logo from "../../assets/logo.svg";

export default function Header() {
  return (
    <header className={style.header}>
      <div className={style.container}>
        <div className={style.logoContainer}>
          <img src={logo} alt="Logo" className={style.logo} />
          <span>사달라</span>
        </div>
      </div>
    </header>
  );
}
