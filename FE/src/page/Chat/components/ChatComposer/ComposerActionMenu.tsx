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
type PanelPlacement = "below" | "above";

const ACCOUNT_NOT_FOUND_STATUS = 404;
const PANEL_GAP = 14;
const PANEL_ESTIMATED_HEIGHT = 330;

interface ComposerActionMenuProps {
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  triggerClassName: string;
  maxLength?: number;
}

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

    setHoldingsState("loading");
    setHoldingsError("");
    try {
      const balance = await getAccountBalance();
      setHoldings(balance.positions);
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

  const openHoldings = () => {
    setView("holdings");
    setError("");
    if (holdingsState === "idle" || holdingsState === "error") {
      void loadHoldings();
    }
  };

  const addDraft = (addition: string) => {
    onChange(joinDraft(value, addition, maxLength));
    close();
  };

  const addHolding = (holding: BalancePosition) => {
    addDraft(
      `${holding.name}(${holding.symbol}) 보유 ${holding.qty.toLocaleString("ko-KR")}주를 기준으로 현재 상태와 앞으로 확인할 점을 분석해줘`,
    );
  };

  const addOrder = () => {
    const name = orderStock.trim();
    const parsedQuantity = Number(quantity);
    const parsedPrice = Number(price);

    if (!name) {
      setError("주문할 종목을 입력해 주세요.");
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
              <p>전체 투자 현황이 아닌, 지금 이야기할 종목 하나를 골라요.</p>

              {holdingsState === "loading" && (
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

              {holdingsState === "ready" && holdings.length > 0 && (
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
