import { useEffect, useRef, useState } from "react";
import CursorBinaryBackground from "../components/CursorBinaryBackground";
import HeroVideo from "../components/HeroVideo";
import style from "../css/Main.module.css";
import { useNavigate } from "react-router-dom";

const examples = [
  {
    question: "삼성전자 차트 분석해줘",
    category: "차트",
    title: "삼성전자의 흐름을 살펴봤어요",
    description:
      "최근 가격 흐름과 거래량을 함께 확인하고, 투자 판단에 필요한 정보를 살펴보세요.",
  },
  {
    question: "내 포트폴리오 위험도 알려줘",
    category: "포트폴리오",
    title: "내 투자를 한눈에 확인해요",
    description:
      "계좌 연결 후 보유 종목의 비중과 분산 정도를 바탕으로 포트폴리오를 확인할 수 있어요.",
  },
  {
    question: "오늘 국내 시장 분위기 어때?",
    category: "시장",
    title: "오늘 시장은 이렇게 움직이고 있어요",
    description: "반도체와 자동차 업종 중심으로 매수세가 이어지고 있어요.",
  },
  {
    question: "삼성전자 5주 매수 준비해줘",
    category: "주문",
    title: "주문 전에 내용을 먼저 확인해요",
    description:
      "삼성전자 · 5주 매수 · 예상 361,500원. 실제 주문은 최종 확인 후에만 진행돼요.",
  },
];

const faqs = [
  {
    question: "계좌는 어떻게 연결하나요?",
    answer:
      "서비스 시작 후 계좌 연결 안내에 따라 진행해 주세요. 이 페이지는 사용 흐름을 보여주는 데모로, 실제 계좌 연결은 진행되지 않아요.",
  },
  {
    question: "주문은 언제 전송되나요?",
    answer:
      "요청만으로 주문이 전송되지는 않아요. 종목, 수량, 예상 금액을 살펴보고 마지막으로 확인하는 단계가 필요해요. 현재 데모에서는 실제 주문이 전송되지 않아요.",
  },
  {
    question: "내 정보는 어떻게 관리되나요?",
    answer:
      "계좌 연결 전 개인정보 처리방침에서 수집 항목과 이용 목적을 확인해 주세요. 이 데모에서는 계좌 정보나 API Key를 입력받거나 저장하지 않아요.",
  },
];

function Arrow() {
  return (
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      aria-hidden="true"
    >
      <path
        d="M5 12h14m-6-6 6 6-6 6"
        stroke="currentColor"
        strokeWidth="1.8"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

export default function MainDesktop() {
  const pageRef = useRef<HTMLElement>(null);
  const demoRef = useRef<HTMLElement>(null);
  const [activeExample, setActiveExample] = useState(2);
  const [orderExpanded, setOrderExpanded] = useState(false);
  const navigate = useNavigate();

  useEffect(() => {
    const elements =
      pageRef.current?.querySelectorAll<HTMLElement>("[data-reveal]");
    if (
      !elements ||
      !window.IntersectionObserver ||
      window.matchMedia("(prefers-reduced-motion: reduce)").matches
    )
      return;

    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            entry.target.classList.remove(style.pending);
            observer.unobserve(entry.target);
          }
        });
      },
      { threshold: 0.12 },
    );

    elements.forEach((element) => {
      element.classList.add(style.pending);
      observer.observe(element);
    });
    return () => {
      observer.disconnect();
      elements.forEach((element) => element.classList.remove(style.pending));
    };
  }, []);

  const navigateToLogin = () => {
    navigate("/login");
  };

  const showDemo = () => {
    demoRef.current?.scrollIntoView({
      behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches
        ? "instant"
        : "smooth",
      block: "center",
    });
    demoRef.current?.focus({ preventScroll: true });
  };

  return (
    <main ref={pageRef} className={style.main}>
      <CursorBinaryBackground />
      <section className={style.hero} aria-labelledby="hero-title">
        <HeroVideo />
        <span className={style.eyebrow}>AI 투자 비서</span>
        <h2 id="hero-title">
          언제 어디서나
          <br />
          한마디로 투자해보세요
        </h2>
        <p className={style.heroDescription}>
          시장 분석부터 포트폴리오 확인,
          <br />
          주문 준비까지 자연어 하나로.
        </p>
        <button
          type="button"
          className={style.primaryButton}
          onClick={navigateToLogin}
        >
          지금 시작하기
        </button>
        <p className={style.heroNote}>
          복잡한 화면 대신, 익숙한 대화로 시작하세요.
        </p>
      </section>

      <section
        className={`${style.orderSection} ${style.reveal}`}
        data-reveal
        aria-label="AI 주문 준비 미리보기"
      >
        <div className={style.orderDemo}>
          <div className={style.demoHeader}>
            <span>사달라 AI</span>
            <span className={style.previewBadge}>미리보기</span>
          </div>
          <button
            type="button"
            className={style.prompt}
            onClick={() => setOrderExpanded((value) => !value)}
            aria-expanded={orderExpanded}
            aria-controls="order-preview"
          >
            <span>삼성전자 최근 흐름 분석하고 5주 매수 준비해줘</span>
            <span className={style.arrow}>
              <Arrow />
            </span>
          </button>
          <div className={style.stockSummary}>
            <strong>삼성전자</strong>
            <strong>72,300원</strong>
            <strong className={style.accent}>+1.82%</strong>
          </div>
          <p className={style.stockDetail}>
            상승 추세 <span>·</span> 5주 매수 <span>·</span> 예상 361,500원
          </p>
          <button
            type="button"
            className={style.outlineButton}
            onClick={() => setOrderExpanded((value) => !value)}
            aria-expanded={orderExpanded}
            aria-controls="order-preview"
          >
            {orderExpanded ? "주문 내용 접기" : "주문 확인하기"}
          </button>
          <div
            id="order-preview"
            hidden={!orderExpanded}
            className={style.orderPreview}
          >
            <strong>삼성전자 5주 매수 준비</strong>
            <p>
              예상 주문 금액 <b>361,500원</b>
            </p>
            <small>
              사용 예시예요. 실제 주문이 전송되거나 계좌가 연결되지 않아요.
            </small>
          </div>
        </div>
      </section>

      <section
        className={`${style.connection} ${style.reveal}`}
        data-reveal
        aria-labelledby="connection-title"
      >
        <div className={style.sectionHeading}>
          <p className={style.eyebrow}>요청부터 준비까지</p>
          <h2 id="connection-title">
            말하면,
            <br />
            다음 행동이 준비돼요.
          </h2>
          <p className={style.sectionDescription}>
            시세와 내 포트폴리오를 함께 살펴보고,
            <br />
            결정에 필요한 정보를 순서대로 준비해요.
          </p>
        </div>
        <ol className={style.timeline}>
          {[
            "계좌 연결됨",
            "시세 확인",
            "포트폴리오 분석",
            "주문 가능 금액 확인",
          ].map((step, index) => (
            <li
              key={step}
              className={index === 0 ? style.currentStep : undefined}
            >
              {step}
            </li>
          ))}
        </ol>
      </section>

      <section
        className={`${style.howTo} ${style.reveal}`}
        data-reveal
        aria-labelledby="how-to-title"
      >
        <p className={style.eyebrow}>간단한 세 단계</p>
        <h2 id="how-to-title">이렇게 사용해 보세요.</h2>
        <ol className={style.steps}>
          {[
            ["말로 요청해요", "원하는 투자 행동을 편하게 말해요"],
            ["필요한 정보를 확인해요", "시장과 계좌 데이터를 차분히 살펴봐요"],
            ["내용을 보고 결정해요", "주문은 마지막 확인 후에만 전송돼요"],
          ].map(([title, description], index) => (
            <li key={title}>
              <div className={style.stepNumber}>
                <span>0{index + 1}</span>
              </div>
              <h3>{title}</h3>
              <p>{description}</p>
            </li>
          ))}
        </ol>
      </section>

      <section
        ref={demoRef}
        tabIndex={-1}
        id="service-demo"
        className={`${style.marketDemo} ${style.reveal}`}
        data-reveal
        aria-labelledby="demo-title"
      >
        <p className={style.eyebrow}>대화로 만나는 투자</p>
        <h2 id="demo-title">
          어려운 투자 화면 대신,
          <br />한 문장으로.
        </h2>
        <div className={style.conversation}>
          <div className={style.demoHeader}>
            <span>사달라 AI</span>
            <span className={style.previewBadge}>대화 예시</span>
          </div>
          <button
            type="button"
            className={style.prompt}
            onClick={() =>
              setActiveExample((value) => (value + 1) % examples.length)
            }
            aria-label="다음 질문 예시 보기"
          >
            <span>
              {activeExample === 2
                ? "오늘 시장 흐름 알려줘"
                : examples[activeExample].question}
            </span>
            <span className={style.arrow}>
              <Arrow />
            </span>
          </button>
          <div className={style.answer} aria-live="polite" aria-atomic="true">
            <div key={activeExample} className={style.answerContent}>
              <h3>{examples[activeExample].title}</h3>
              {activeExample === 2 && (
                <div className={style.indices}>
                  <span>
                    KOSPI <b>2,812.41</b> <em>+1.21%</em>
                  </span>
                  <span className={style.indexDivider} aria-hidden="true">
                    ·
                  </span>
                  <span>
                    KOSDAQ <b>894.23</b> <em>+0.64%</em>
                  </span>
                </div>
              )}
              <p>{examples[activeExample].description}</p>
            </div>
            <small className={style.demoLabel}>
              서비스 이해를 위한 예시이며, 실시간 투자 정보가 아니에요.
            </small>
          </div>
        </div>
      </section>

      <section
        className={`${style.questions} ${style.reveal}`}
        data-reveal
        aria-labelledby="questions-title"
      >
        <p className={style.eyebrow}>나에게 필요한 질문</p>
        <h2 id="questions-title">사달라에게 이렇게 물어보세요.</h2>
        <div className={style.exampleGrid}>
          {examples.map((example, index) => (
            <button
              type="button"
              key={example.category}
              className={style.exampleButton}
              aria-pressed={activeExample === index}
              onClick={() => {
                setActiveExample(index);
                showDemo();
              }}
            >
              <small>{example.category}</small>
              <span>{example.question}</span>
              <span className={style.exampleArrow} aria-hidden="true">
                <Arrow />
              </span>
            </button>
          ))}
        </div>
      </section>

      <section
        className={`${style.faqSection} ${style.reveal}`}
        data-reveal
        aria-labelledby="faq-title"
      >
        <p className={style.eyebrow}>시작하기 전에</p>
        <h2 id="faq-title">자주 묻는 질문</h2>
        <div className={style.faqs}>
          {faqs.map((faq) => (
            <details key={faq.question}>
              <summary>
                {faq.question}
                <svg
                  width="20"
                  height="20"
                  viewBox="0 0 16 16"
                  fill="none"
                  aria-hidden="true"
                >
                  <path
                    d="m3 6 5 5 5-5"
                    stroke="currentColor"
                    strokeWidth="1.5"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                  />
                </svg>
              </summary>
              <p>{faq.answer}</p>
            </details>
          ))}
        </div>
      </section>

      <section
        className={`${style.trust} ${style.reveal}`}
        data-reveal
        aria-labelledby="trust-title"
      >
        <HeroVideo source="videos/outro.mp4" startThreshold={0.28} />
        <div className={style.trustContent}>
          <span className={style.eyebrow}>나만의 AI 투자 비서, 사달라</span>
          <h2 id="trust-title">
            시작은 가볍게,
            <br />
            결정은 신중하게.
          </h2>
          <ul className={style.assurances}>
            <li>계좌 연결 후 이용</li>
            <li>주문 전 최종 확인</li>
            <li>내 정보와 API Key 안전 관리</li>
          </ul>
          <button
            type="button"
            className={style.primaryButton}
            onClick={navigateToLogin}
          >
            사달라 시작하기
          </button>
          <p className={style.disclaimer}>
            투자에는 원금 손실의 가능성이 있으며,
            <br /> 최종 결정과 책임은 사용자에게 있어요.
          </p>
        </div>
      </section>
      <footer className={style.footer}>
        <span>사달라</span>
        <span>투자를, 말 한마디로.</span>
      </footer>
    </main>
  );
}
