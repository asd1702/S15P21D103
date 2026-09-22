import {
  ChartPie,
  ChevronRight,
  CircleUserRound,
  Landmark,
  LogOut,
  RotateCcw,
  ShieldCheck,
  Trash2,
} from "lucide-react";
import PortfolioDonut from "../components/PortfolioDonut";
import { toPortfolioSlices } from "../components/portfolioSlices";
import PortfolioDialog from "./PortfolioDialog";
import { Link } from "react-router-dom";
import logo from "../../../assets/logo.svg";
import { useHomePath } from "../../../hooks/useHomePath";
import useMyPage from "../hook/useMyPage";
import MyPageDialog from "./MyPageDialog";
import ProfileEditDialog from "./ProfileEditDialog";
import style from "../css/MyPage.module.css";

export default function MyPageDesktop() {
  const {
    profile,
    isProfileLoading,
    profileError,
    retryProfile,
    applyProfile,
    account,
    accountStatus,
    accountError,
    balance,
    positions,
    isBalanceLoading,
    balanceError,
    retryAccount,
    dialog,
    setDialog,
    logout,
    isLoggingOut,
    withdraw,
    isWithdrawing,
    withdrawError,
  } = useMyPage();
  const homePath = useHomePath();

  const signedRate = (rate: number) =>
    `${rate > 0 ? "+" : ""}${rate.toFixed(2)}%`;

  return (
    <div className={style.page}>
      <header className={style.header}>
        <Link to={homePath} className={style.logo}>
          <img src={logo} alt="" />
          <span>사달라</span>
        </Link>
      </header>

      <main className={style.content}>
        <div className={style.heading}>
          <h1>내 정보</h1>
          <p>계정과 연결된 투자 정보를 관리하세요.</p>
        </div>

        <section
          className={style.profile}
          aria-label="프로필"
          aria-busy={isProfileLoading}
        >
          {profile.profileImg ? (
            <img
              className={style.profileImage}
              src={profile.profileImg}
              alt=""
              referrerPolicy="no-referrer"
            />
          ) : (
            <CircleUserRound
              className={style.profileIcon}
              size={80}
              strokeWidth={1}
              aria-hidden="true"
            />
          )}
          <div className={style.profileCopy}>
            <h2>{profile.name || "내 계정"}</h2>
            <p>
              {profile.email ||
                (isProfileLoading
                  ? "내 정보를 불러오는 중이에요…"
                  : "로그인한 계정 정보가 표시됩니다.")}
            </p>
            {profileError && (
              <p className={style.profileError} role="status">
                <span>{profileError}</span>
                <button
                  type="button"
                  className={style.retryButton}
                  onClick={retryProfile}
                >
                  <RotateCcw size={13} aria-hidden="true" />
                  다시 시도
                </button>
              </p>
            )}
          </div>
          <button
            type="button"
            className={style.outlineButton}
            onClick={() => setDialog("profile")}
          >
            프로필 수정
          </button>
        </section>

        <div className={style.cards}>
          <section className={style.section} aria-labelledby="account-heading">
            <div className={style.sectionHeader}>
              <h2 id="account-heading">연결된 계좌</h2>
              <span className={style.roundIcon}>
                <Landmark size={38} strokeWidth={1.4} />
              </span>
            </div>
            {accountStatus === "loading" && (
              <p className={style.accountState}>
                계좌 정보를 불러오는 중이에요…
              </p>
            )}

            {accountStatus === "error" && (
              <div className={style.accountState} role="alert">
                <p className={style.stateError}>{accountError}</p>
                <button
                  type="button"
                  className={style.retryButton}
                  onClick={retryAccount}
                >
                  <RotateCcw size={13} aria-hidden="true" />
                  다시 시도
                </button>
              </div>
            )}

            {accountStatus === "disconnected" && (
              <div className={style.accountState}>
                <p>아직 연결된 증권사 계좌가 없어요.</p>
                <p className={style.note}>
                  계좌를 연결하면 보유 자산과 수익률을 여기에서 확인할 수
                  있어요.
                </p>
                <Link className={style.actionLink} to="/company">
                  계좌 연결하러 가기
                  <ChevronRight />
                </Link>
              </div>
            )}

            {accountStatus === "connected" && account && (
              <>
                <div className={style.accountTitle}>
                  <h3>{account.ibName}</h3>
                  <span className={style.accountNumber}>
                    {account.maskedAccountNumber}
                  </span>
                  <span className={style.badge}>
                    {account.tradingEnvironment === "demo"
                      ? "모의투자"
                      : "연결됨"}
                  </span>
                </div>

                {balance ? (
                  <dl className={style.assets}>
                    <div>
                      <dt>보유 자산</dt>
                      <dd>
                        {balance.totalAsset.toLocaleString("ko-KR")}
                        <small>원</small>
                      </dd>
                    </div>
                    <div>
                      <dt>총 수익률</dt>
                      <dd
                        className={
                          balance.totalProfitLossRate < 0
                            ? style.negative
                            : style.positive
                        }
                      >
                        {signedRate(balance.totalProfitLossRate)}
                      </dd>
                    </div>
                  </dl>
                ) : (
                  <div
                    className={style.accountState}
                    role={balanceError ? "alert" : undefined}
                  >
                    {isBalanceLoading && <p>자산 정보를 불러오는 중이에요…</p>}
                    {balanceError && (
                      <>
                        <p className={style.stateError}>{balanceError}</p>
                        <button
                          type="button"
                          className={style.retryButton}
                          onClick={retryAccount}
                        >
                          <RotateCcw size={13} aria-hidden="true" />
                          다시 시도
                        </button>
                      </>
                    )}
                  </div>
                )}

                <p className={style.note}>
                  증권사를 변경하면 기존 연결이 해제되고 새 연결을 진행해요.
                </p>
                <button
                  type="button"
                  className={style.actionLink}
                  onClick={() => setDialog("broker")}
                >
                  증권사 변경
                  <ChevronRight />
                </button>
              </>
            )}
          </section>

          <section
            className={style.section}
            aria-labelledby="portfolio-heading"
          >
            <div className={style.sectionHeader}>
              <h2 id="portfolio-heading">포트폴리오</h2>
              <span className={style.roundIcon}>
                <ChartPie size={28} strokeWidth={1.5} />
              </span>
            </div>

            {balance &&
            positions.length + (balance.cashRatio > 0 ? 1 : 0) > 0 ? (
              <>
                {/* 미리보기는 비율만 전한다. 숫자는 옆에 두고, 조각 라벨은 겹치기 쉬워 끈다. */}
                <div className={style.portfolioPreview}>
                  <PortfolioDonut
                    slices={toPortfolioSlices(balance, positions)}
                    centerValue={`${balance.totalQty}주`}
                    centerLabel="Total"
                    size={124}
                    showLabels={false}
                  />
                  <dl className={style.portfolioFacts}>
                    <div>
                      <dt>보유 종목</dt>
                      <dd>{balance.positionCount}개</dd>
                    </div>
                    <div>
                      <dt>현금 비중</dt>
                      <dd>{balance.cashRatio.toFixed(1)}%</dd>
                    </div>
                  </dl>
                </div>
                <p className={style.note}>
                  보유 종목과 현금 비중을 한눈에 확인할 수 있어요.
                </p>
              </>
            ) : (
              <p className={style.accountState}>
                {accountStatus === "connected"
                  ? "표시할 보유 내역이 없어요."
                  : "계좌를 연결하면 포트폴리오가 보여요."}
              </p>
            )}

            <button
              type="button"
              className={style.actionLink}
              disabled={!balance}
              onClick={() => setDialog("portfolio")}
            >
              포트폴리오 보기
              <ChevronRight />
            </button>
          </section>
        </div>

        <section
          className={style.settingsSection}
          aria-labelledby="settings-heading"
        >
          <h2 id="settings-heading">계정 관리</h2>
          <nav className={style.settings} aria-label="계정 설정">
            <button type="button" onClick={() => setDialog("security")}>
              <ShieldCheck />
              <span>계정 보안</span>
              <ChevronRight />
            </button>
            <button
              type="button"
              onClick={() => setDialog("logout")}
              disabled={isLoggingOut}
            >
              <LogOut />
              <span>{isLoggingOut ? "로그아웃 중…" : "로그아웃"}</span>
              <ChevronRight />
            </button>
            <button
              type="button"
              className={style.danger}
              onClick={() => setDialog("withdraw")}
            >
              <Trash2 />
              <span>회원 탈퇴</span>
              <ChevronRight />
            </button>
          </nav>
        </section>
        <p className={style.footerNote}>
          증권사 변경 또는 회원 탈퇴 시 기존 연동 정보가 삭제됩니다.
        </p>
      </main>
      {dialog === "portfolio" && balance && (
        <PortfolioDialog
          summary={balance}
          positions={positions}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog === "profile" && (
        <ProfileEditDialog
          initial={{ name: profile.name, profileImg: profile.profileImg }}
          onUpdated={applyProfile}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog && dialog !== "profile" && dialog !== "portfolio" && (
        <MyPageDialog
          kind={dialog}
          onClose={() => setDialog(null)}
          onLogout={logout}
          isLoggingOut={isLoggingOut}
          onWithdraw={withdraw}
          isWithdrawing={isWithdrawing}
          withdrawError={withdrawError}
        />
      )}
    </div>
  );
}
