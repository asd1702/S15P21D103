FROM python:3.14-slim AS builder

ENV PIP_DISABLE_PIP_VERSION_CHECK=1 \
    PYTHONDONTWRITEBYTECODE=1

WORKDIR /build

RUN python -m venv /opt/venv

ENV PATH="/opt/venv/bin:${PATH}"

# Build context는 AI/
COPY mcp-server/pyproject.toml ./pyproject.toml
COPY mcp-server/app ./app

RUN --mount=type=cache,target=/root/.cache/pip \
    python -m pip install --upgrade pip && \
    python -m pip install .

FROM python:3.14-slim AS runtime

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PATH="/opt/venv/bin:${PATH}" \
    PYTHONPATH=/app \
    HOME=/tmp \
    HOST=0.0.0.0 \
    PORT=8000

WORKDIR /app

COPY --from=builder /opt/venv /opt/venv

COPY mcp-server/app ./app
COPY contracts ./contracts

USER 10001:10001

EXPOSE 8000

CMD ["python", "-m", "app"]