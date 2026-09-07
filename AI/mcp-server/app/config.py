"""환경 설정.

값은 전부 환경변수 또는 `.env` 에서 온다. 키를 소스에 적지 않는다.
"""

from typing import Literal

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    # --- 서버 ---
    host: str = "127.0.0.1"
    port: int = 8000
    log_level: Literal["DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"] = "INFO"

    # --- 동작 모드 ---
    # mock: KIS를 호출하지 않고 픽스처로 응답한다. 검증 로직은 그대로 동작.
    mcp_mode: Literal["mock", "live"] = "mock"

    # --- KIS ---
    kis_base_url: str = "https://openapi.koreainvestment.com:9443"
    kis_timeout: float = 2.5
    kis_appkey: str = ""
    kis_appsecret: str = ""
    # 계좌번호. KIS Open API는 계좌 목록 조회를 제공하지 않으므로 외부에서 받아야 한다.
    # 개발 중엔 .env, 운영에선 사용자가 온보딩에서 입력한 값을 Java DB에서 읽는다.
    kis_cano: str = ""  # 앞 8자리
    kis_acnt_prdt_cd: str = "01"  # 뒤 2자리

    # --- Redis ---
    # 🔒 MCP 는 Redis 를 **읽기만 한다** (2026-09-07 확정).
    # 토큰과 trading:enabled 를 읽을 뿐이고 쓰는 키는 하나도 없다.
    # 읽기 전용 커넥션으로 열어 쓰기를 구조적으로 차단할 것.
    redis_url: str = "redis://localhost:6379/0"

    # --- 거래 안전장치 (AI_MCP_안전장치_런북.md) ---
    # 기본값은 전부 "막는" 쪽이다. 켜는 건 명시적으로.
    trading_enabled: bool = False
    dev_mode: bool = True
    dev_symbol_whitelist: str = "005930"
    dev_max_qty: int = 1
    dev_max_amount: int = 10_000
    dev_daily_order_limit: int = 20
    # 시장가 허용 (2026-09-03 결정). false 면 지정가만.
    # 시장가는 체결가가 확정되지 않으므로 금액·잔고 검증을 상한가 기준으로 한다.
    allow_market_order: bool = True

    @property
    def whitelist(self) -> frozenset[str]:
        return frozenset(s.strip() for s in self.dev_symbol_whitelist.split(",") if s.strip())


settings = Settings()
