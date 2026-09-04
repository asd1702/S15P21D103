import logoUrl from "../../../assets/logo.png";
import style from "../css/Onboarding.module.css";

// 기능명세서 FR-000의 안내 단계입니다.
const GUIDE_STEPS = [
  "한국투자증권 계좌가 있는지 확인",
  "KIS Developers 포털 접속",
  "모의투자 앱 등록 후 앱키·앱시크릿 발급",
  "발급받은 앱키·앱시크릿 입력",
  "잔고 조회로 정상 연동 확인",
];

// TODO: FR-000 온보딩 화면 별도 이슈에서 단계별 가이드·입력 폼·검증으로 교체
export default function Onboarding() {
  return (
    <main className={style.page}>
      <div className={style.intro}>
        <img className={style.logo} src={logoUrl} alt="사달라" />
        <span className={style.headline}>거래를 시작하려면 연동이 필요해요</span>
        <p className={style.subCopy}>
          한국투자증권 앱키와 앱시크릿을 등록하면 말로 주문할 수 있어요.
        </p>
      </div>

      <ol className={style.steps}>
        {GUIDE_STEPS.map((step, index) => (
          <li key={step} className={style.step}>
            <span className={style.stepNumber}>{index + 1}</span>
            <span className={style.stepText}>{step}</span>
          </li>
        ))}
      </ol>

      <p className={style.notice}>연동 화면은 준비 중이에요.</p>
    </main>
  );
}
