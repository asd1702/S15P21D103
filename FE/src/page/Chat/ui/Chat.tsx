import style from "../css/Chat.module.css";

export default function Chat() {
  return (
    <div className={style.page}>
      {/* TODO: S15P21D103-75 사이드바 UI가 이 자리에 들어갑니다. */}
      <aside className={style.sidebar} />

      <main className={style.main}>
        <p className={style.placeholder}>무엇을 도와드릴까요?</p>
      </main>
    </div>
  );
}
