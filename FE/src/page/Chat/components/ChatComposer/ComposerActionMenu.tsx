import { Plus } from "lucide-react";
import {
  useEffect,
  useId,
  useRef,
  useState,
  type KeyboardEvent,
} from "react";
import { getAccountBalance, type BalancePosition } from "../../../../api/accountApi";
import { ApiError } from "../../../../api/apiClient";
import style from "./ComposerActionMenu.module.css";

type MenuView =
  | "menu"
  | "holdings"
  | "order";
type OrderSide = "BUY" | "SELL";
type OrderType = "MARKET" | "LIMIT";
type HoldingsState = "idle" | "loading" | "ready" | "disconnected" | "error";
/**
 * 고른 종목으로 무엇을 물어볼지.
 *
 * <p>사실을 묻는 것만 둔다. 사고팔지, 계속 들고 갈지 같은 판단은 자격을 갖춘
 * 곳만 할 수 있고, 이 서비스의 AI 프롬프트도 그런 권유를 막고 있다.</p>
 */
type HoldingIntent = "STATUS" | "TREND" | "NEWS";
type PanelPlacement = "below" | "above";

const ACCOUNT_NOT_FOUND_STATUS = 404;
/** 종목코드는 여섯 자리 숫자다. 이보다 짧게 치는 실수가 잦다. */
const SYMBOL_PATTERN = /^\d{6}$/;
/** 이름·코드에 쓰일 수 있는 글자. 이모지나 기호만 남은 입력을 거른다. */
const NAME_PATTERN = /[가-힣a-zA-Z0-9]/;
const PANEL_GAP = 14;
const PANEL_ESTIMATED_HEIGHT = 330;

interface ComposerActionMenuProps {
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  triggerClassName: string;
  maxLength?: number;
}

const HOLDING_INTENTS: { value: HoldingIntent; label: string }[] = [
  { value: "STATUS", label: "현황" },
  { value: "TREND", label: "가격 추세" },
  { value: "NEWS", label: "뉴스" },
];

/**
 * 고른 보유종목을 질문 문장으로 옮긴다.
 *
 * <p>확인할 수 있는 사실만 묻는다. 사고팔지를 묻는 문장은 두지 않는다 —
 * 투자 판단을 권하는 일은 자격을 갖춘 곳의 몫이고, AI 프롬프트도 이를 막고 있다.</p>
 *
 * <p>수량·평균단가를 함께 넣어 AI 가 계좌를 다시 조회하지 않아도 되게 한다.
 * 다만 지금 가치는 넣지 않는다 — 문장을 만든 시점과 답변 시점의 값이 달라진다.</p>
 */
const holdingQuestion = (holding: BalancePosition, intent: HoldingIntent): string => {
  const quantity = `${holding.qty.toLocaleString("ko-KR")}주`;
  const average = `평균 ${holding.avgPrice.toLocaleString("ko-KR")}원`;
  const stock = `${holding.name}(${holding.symbol})`;

  switch (intent) {
    case "TREND":
      return `${stock}의 최근 가격 흐름을 알려줘`;
    case "NEWS":
      return `${stock} 관련 최근 뉴스를 정리해줘`;
    case "STATUS":
      return `${stock} ${quantity}(${average}) 보유 중이야. 현재가와 지금까지의 손익을 알려줘`;
  }
};

const joinDraft = (current: string, addition: string, maxLength?: number) => {
  const next = current.trim() === "" ? addition : `${current.trim()} ${addition}`;
  return maxLength === undefined ? next : next.slice(0, maxLength);
};

export default function ComposerActionMenu({
  value,
  onChange,
  disabled,
  triggerClassName,
  maxLength,
}: ComposerActionMenuProps) {
  const panelId = useId();
  const rootRef = useRef<HTMLDivElement>(null);
  const orderInputRef = useRef<HTMLInputElement>(null);
  const [open, setOpen] = useState(false);
  const [placement, setPlacement] = useState<PanelPlacement>("below");
  const [view, setView] = useState<MenuView>("menu");
  const [holdingsState, setHoldingsState] = useState<HoldingsState>("idle");
  const [holdings, setHoldings] = useState<BalancePosition[]>([]);
  const [holdingsError, setHoldingsError] = useState("");
  /** 목록을 마지막으로 받아 온 시각. 언제 기준인지 알려 주려고 들고 있는다. */
  const [holdingsLoadedAt, setHoldingsLoadedAt] = useState<Date | null>(null);
  const [holdingIntent, setHoldingIntent] = useState<HoldingIntent>("STATUS");
  const [orderStock, setOrderStock] = useState("");
  const [side, setSide] = useState<OrderSide>("BUY");
  const [quantity, setQuantity] = useState("1");
  const [orderType, setOrderType] = useState<OrderType>("MARKET");
  const [price, setPrice] = useState("");
  const [error, setError] = useState("");

  const close = () => {
    setOpen(false);
    setView("menu");
    setError("");
  };

  useEffect(() => {
    if (!open) return;

    const handlePointerDown = (event: PointerEvent) => {
      if (!rootRef.current?.contains(event.target as Node)) close();
    };
    const handleKeyDown = (event: globalThis.KeyboardEvent) => {
      if (event.key === "Escape") close();
    };

    document.addEventListener("pointerdown", handlePointerDown);
    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("pointerdown", handlePointerDown);
      document.removeEventListener("keydown", handleKeyDown);
    };
  }, [open]);

  useEffect(() => {
    if (!open) return;
    if (view === "order") orderInputRef.current?.focus();
  }, [open, view]);

  const loadHoldings = async () => {
    if (holdingsState === "loading") return;

    // 이미 받아 둔 목록이 있으면 지우지 않는다. 갱신하는 동안 화면이 비지 않게 한다.
    setHoldingsState("loading");
    setHoldingsError("");
    try {
      const balance = await getAccountBalance();
      setHoldings(balance.positions);
      setHoldingsLoadedAt(new Date());
      setHoldingsState("ready");
    } catch (caught) {
      if (caught instanceof ApiError && caught.status === ACCOUNT_NOT_FOUND_STATUS) {
        setHoldingsState("disconnected");
        return;
      }
      setHoldingsError(
        caught instanceof ApiError
          ? caught.message
          : "보유종목을 불러오지 못했어요.",
      );
      setHoldingsState("error");
    }
  };

  // 체결이 일어나면 수량이 바뀐다. 열 때마다 새로 받아 오래된 값을 보여 주지 않는다.
  const openHoldings = () => {
    setView("holdings");
    setError("");
    void loadHoldings();
  };

  const addDraft = (addition: string) => {
    onChange(joinDraft(value, addition, maxLength));
    close();
  };

  const addHolding = (holding: BalancePosition) => {
    addDraft(holdingQuestion(holding, holdingIntent));
  };

  const addOrder = () => {
    const name = orderStock.trim();

    if (!name) {
      setError("주문할 종목을 입력해 주세요.");
      return;
    }
    // 종목이 실제로 있는지는 AI 가 찾아봐야 안다. 여기서는 형태만 거른다.
    if (/^\d+$/.test(name) && !SYMBOL_PATTERN.test(name)) {
      setError("종목코드는 여섯 자리 숫자예요. 이름으로 입력해도 괜찮아요.");
      return;
    }
    if (!NAME_PATTERN.test(name) || name.length < 2) {
      setError("종목 이름이나 여섯 자리 종목코드를 입력해 주세요.");
      return;
    }
    if (!Number.isInteger(parsedQuantity) || parsedQuantity < 1) {
      setError("수량은 1 이상의 정수로 입력해 주세요.");
      return;
    }
    if (orderType === "LIMIT" && (!Number.isInteger(parsedPrice) || parsedPrice < 1)) {
      setError("지정가 주문 가격을 입력해 주세요.");
      return;
    }

    const sideLabel = side === "BUY" ? "매수" : "매도";
    const condition =
      orderType === "MARKET"
        ? "시장가로"
        : `${parsedPrice.toLocaleString("ko-KR")}원 지정가로`;

    addDraft(
      `${name} ${parsedQuantity.toLocaleString("ko-KR")}주를 ${condition} ${sideLabel}할 주문 승인안을 만들어줘`,
    );
    setOrderStock("");
    setQuantity("1");
    setPrice("");
  };

  const parsedQuantity = Number(quantity);
  const parsedPrice = Number(price);
  /**
   * 지정가 주문에 들어갈 금액.
   *
   * <p>시장가는 체결가를 알 수 없어 계산하지 않는다. 짐작한 값을 보여 주면
   * 사용자가 그 금액을 믿고 수락하게 된다.</p>
   */
  const limitAmount =
    orderType === "LIMIT" &&
    Number.isInteger(parsedQuantity) &&
    parsedQuantity > 0 &&
    Number.isInteger(parsedPrice) &&
    parsedPrice > 0
      ? parsedQuantity * parsedPrice
      : null;

  const handleEnter = (
    event: KeyboardEvent<HTMLInputElement>,
    submit: () => void,
  ) => {
    if (event.key !== "Enter" || event.nativeEvent.isComposing) return;
    event.preventDefault();
    submit();
  };

  const toggleMenu = () => {
    if (open) {
      close();
      return;
    }

    const trigger = rootRef.current?.getBoundingClientRect();
    const availableBelow = trigger
      ? window.innerHeight - trigger.bottom - PANEL_GAP
      : PANEL_ESTIMATED_HEIGHT;
    setPlacement(
      availableBelow >= PANEL_ESTIMATED_HEIGHT ? "below" : "above",
    );
    setView("menu");
    setError("");
    setOpen(true);
  };

  return (
    <div className={style.root} ref={rootRef}>
      <button
        type="button"
        className={triggerClassName}
        aria-label="대화에 기능 추가"
        aria-expanded={open}
        aria-controls={open ? panelId : undefined}
        disabled={disabled}
        onClick={toggleMenu}
      >
        <Plus className={open ? style.rotated : ""} size={22} />
      </button>

      {open && (
        <section
          id={panelId}
          className={`${style.panel} ${
            placement === "below" ? style.panelBelow : style.panelAbove
          }`}
          role="dialog"
          aria-label="대화에 추가"
        >
          {view === "menu" && (
            <>
              <div className={style.header}>
                <div>
                  <strong>대화에 추가</strong>
                  <span>필요한 정보를 초안에 먼저 담아드려요</span>
                </div>
              </div>
              <div className={style.actionList}>
                <button type="button" onClick={openHoldings}>
                  <span className={style.actionCopy}>
                    <strong>보유종목 선택</strong>
                    <small>현재 대화에서 살펴볼 종목을 골라요</small>
                  </span>
                </button>
                <button type="button" onClick={() => setView("order")}>
                  <span className={style.actionCopy}>
                    <strong>주문 요청 만들기</strong>
                    <small>매수·매도 조건을 빠짐없이 작성해요</small>
                  </span>
                </button>
              </div>
            </>
          )}

          {view === "holdings" && (
            <div className={style.detail}>
              <button
                type="button"
                className={style.backButton}
                aria-label="기능 목록으로 돌아가기"
                onClick={() => {
                  setView("menu");
                  setError("");
                }}
              >
                기능 목록
              </button>
              <h2>보유종목 선택</h2>
              <p>무엇을 물어볼지 고르고, 종목을 누르면 문장이 만들어져요.</p>

              <div className={style.segmentGroup} aria-label="무엇을 물어볼지">
                {HOLDING_INTENTS.map((intent) => (
                  <button
                    key={intent.value}
                    type="button"
                    className={holdingIntent === intent.value ? style.selected : ""}
                    aria-pressed={holdingIntent === intent.value}
                    onClick={() => setHoldingIntent(intent.value)}
                  >
                    {intent.label}
                  </button>
                ))}
              </div>

              {holdingsState === "loading" && holdings.length === 0 && (
                <div className={style.stateBox} role="status">
                  보유종목을 불러오고 있어요…
                </div>
              )}

              {holdingsState === "disconnected" && (
                <div className={style.stateBox}>
                  <strong>연결된 계좌가 없어요.</strong>
                  <span>왼쪽의 내 투자 현황에서 먼저 계좌를 연결해 주세요.</span>
                </div>
              )}

              {holdingsState === "error" && (
                <div className={style.stateBox} role="alert">
                  <strong>{holdingsError}</strong>
                  <button type="button" onClick={() => void loadHoldings()}>
                    다시 불러오기
                  </button>
                </div>
              )}

              {holdingsState === "ready" && holdings.length === 0 && (
                <div className={style.stateBox}>
                  <strong>현재 보유 중인 종목이 없어요.</strong>
                  <span>주문 요청 만들기를 이용해 보세요.</span>
                </div>
              )}

              {holdings.length > 0 && (
                <div className={style.listMeta}>
                  <span>
                    {holdingsState === "loading"
                      ? "최신 수량을 확인하고 있어요…"
                      : holdingsLoadedAt !== null &&
                        `${holdingsLoadedAt.toLocaleTimeString("ko-KR", {
                          hour: "2-digit",
                          minute: "2-digit",
                        })} 기준`}
                  </span>
                  <button
                    type="button"
                    onClick={() => void loadHoldings()}
                    disabled={holdingsState === "loading"}
                  >
                    새로고침
                  </button>
                </div>
              )}

              {holdings.length > 0 && (
                <div className={style.holdingList}>
                  {holdings.map((holding) => (
                    <button
                      type="button"
                      key={holding.symbol}
                      onClick={() => addHolding(holding)}
                    >
                      <span className={style.holdingMain}>
                        <strong>{holding.name}</strong>
                        <small>{holding.symbol} · {holding.qty.toLocaleString("ko-KR")}주</small>
                      </span>
                      <span
                        className={
                          holding.profitLossRate < 0
                            ? style.negative
                            : style.positive
                        }
                      >
                        {holding.profitLossRate > 0 ? "+" : ""}
                        {holding.profitLossRate.toFixed(2)}%
                      </span>
                    </button>
                  ))}
                </div>
              )}
            </div>
          )}

          {view === "order" && (
            <div className={style.detail}>
              <button
                type="button"
                className={style.backButton}
                aria-label="기능 목록으로 돌아가기"
                onClick={() => {
                  setView("menu");
                  setError("");
                }}
              >
                기능 목록
              </button>
              <h2>주문 요청 만들기</h2>
              <p>여기서는 주문을 실행하지 않아요. 확인할 수 있는 초안만 만들어요.</p>

              <label className={style.field}>
                <span>종목</span>
                <input
                  ref={orderInputRef}
                  type="text"
                  value={orderStock}
                  maxLength={30}
                  placeholder="예: 삼성전자 또는 005930"
                  onChange={(event) => {
                    setOrderStock(event.target.value);
                    setError("");
                  }}
                />
              </label>

              <div className={style.segmentGroup} aria-label="매수 또는 매도">
                <button
                  type="button"
                  className={side === "BUY" ? style.selected : ""}
                  aria-pressed={side === "BUY"}
                  onClick={() => setSide("BUY")}
                >
                  매수
                </button>
                <button
                  type="button"
                  className={side === "SELL" ? style.selected : ""}
                  aria-pressed={side === "SELL"}
                  onClick={() => setSide("SELL")}
                >
                  매도
                </button>
              </div>

              <div className={style.fieldRow}>
                <label className={style.field}>
                  <span>수량</span>
                  <div className={style.inputWithUnit}>
                    <input
                      type="number"
                      inputMode="numeric"
                      min="1"
                      step="1"
                      value={quantity}
                      onChange={(event) => {
                        setQuantity(event.target.value);
                        setError("");
                      }}
                    />
                    <span>주</span>
                  </div>
                </label>
                <label className={style.field}>
                  <span>주문 유형</span>
                  <select
                    value={orderType}
                    onChange={(event) => {
                      setOrderType(event.target.value as OrderType);
                      setError("");
                    }}
                  >
                    <option value="MARKET">시장가</option>
                    <option value="LIMIT">지정가</option>
                  </select>
                </label>
              </div>

              {orderType === "LIMIT" && (
                <label className={style.field}>
                  <span>주문 가격</span>
                  <div className={style.inputWithUnit}>
                    <input
                      type="number"
                      inputMode="numeric"
                      min="1"
                      step="1"
                      value={price}
                      placeholder="70000"
                      onChange={(event) => {
                        setPrice(event.target.value);
                        setError("");
                      }}
                      onKeyDown={(event) => handleEnter(event, addOrder)}
                    />
                    <span>원</span>
                  </div>
                </label>
              )}

              {limitAmount !== null && (
                <p className={style.amountNote}>
                  주문금액 {limitAmount.toLocaleString("ko-KR")}원
                  <small>수량 × 주문 가격이에요. 수수료는 포함하지 않아요.</small>
                </p>
              )}
              {orderType === "MARKET" && (
                <p className={style.amountNote}>
                  <small>시장가는 체결가가 정해지지 않아 금액을 미리 알 수 없어요.</small>
                </p>
              )}

              {error && <p className={style.error}>{error}</p>}
              <button type="button" className={style.primaryButton} onClick={addOrder}>
                주문 초안 추가
              </button>
            </div>
          )}

        </section>
      )}
    </div>
  );
}
