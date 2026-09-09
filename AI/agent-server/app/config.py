"""애플리케이션 설정.

환경변수(.env)를 읽어 들인다. 키가 없어도 import 자체는 실패하지 않아야 한다.
테스트가 실제 LLM 호출 없이 그래프를 컴파일할 수 있어야 하기 때문이다.
실제 호출 시점의 검증은 `require_gms_credentials()`가 담당한다.
"""

from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    # GMS (OpenAI 호환 게이트웨이) — 값이 없으면 빈 문자열로 두고 호출 시점에 검증한다.
    gms_base_url: str = ""
    gms_api_key: str = ""

    # MCP Streamable HTTP endpoint. 로컬에서는 MCP 서버를 8000번 포트에 띄운다.
    mcp_server_url: str = "http://127.0.0.1:8000/mcp"

    # 노드별 모델. 크레딧 제약으로 mini/nano에서 시작하며, 승급은 이 값만 바꾸면 된다.
    llm_model_agent: str = "5.4-mini"
    llm_model_utility: str = "5.4-nano"

    llm_temperature: float = 0.0

    # 루프 폭주로 크레딧이 소진되는 것을 막는 상한.
    max_iterations: int = 5
    # router + (agent -> tool -> 선택적 후처리) 반복 + 최종 응답을 수용한다.
    recursion_limit: int = 18

    # 타임아웃 예산: Java 20s > agent 15s > MCP 8s > KIS 2.5s
    # (AI_MCP_Tool명세_v1.0 §8 미결 3 - 09-03 확정)
    agent_timeout_seconds: float = 15.0
    mcp_timeout_seconds: float = 8.0


@lru_cache
def get_settings() -> Settings:
    return Settings()


def require_gms_credentials(settings: Settings) -> None:
    """GMS 호출 직전에 필수 값이 채워졌는지 확인한다."""
    required = (
        ("GMS_BASE_URL", settings.gms_base_url),
        ("GMS_API_KEY", settings.gms_api_key),
    )
    missing = [name for name, value in required if not value]
    if missing:
        raise RuntimeError(
            f".env에 {', '.join(missing)} 값이 필요합니다. .env.example을 참고하세요."
        )
