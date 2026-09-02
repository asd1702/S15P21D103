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

    # --- Redis ---
    # 토큰은 Java가 쓰고 MCP는 읽기만 한다. 드래프트(order:draft:*)만 MCP가 쓴다.
    redis_url: str = "redis://localhost:6379/0"

    # --- 거래 안전장치 (AI_MCP_안전장치_런북.md) ---
    # 기본값은 전부 "막는" 쪽이다. 켜는 건 명시적으로.
    trading_enabled: bool = False
    dev_mode: bool = True
    dev_symbol_whitelist: str = "005930"
    dev_max_qty: int = 1
    dev_max_amount: int = 10_000
    dev_daily_order_limit: int = 20

    @property
    def whitelist(self) -> frozenset[str]:
        return frozenset(s.strip() for s in self.dev_symbol_whitelist.split(",") if s.strip())


settings = Settings()
