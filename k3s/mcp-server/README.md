# MCP Server runtime configuration

`prod.config.env` is the tracked, non-secret production desired state. The
first deployment stays in `MCP_MODE=mock` with `TRADING_ENABLED=false` and
`DEV_MODE=true`, so it does not require fake KIS, database, Redis, or AES
credentials merely to start.

`prod.secret.env` is ignored. In GitLab, create the File variable
`MCP_PROD_SECRET_ENV`. It may contain no entries while mock mode is active.
For a future `live` mode it must contain `DATABASE_URL`, `REDIS_URL`, and one
or more `APPKEY_ENC_KEY_V<n>` values; the direct `KIS_APPKEY`,
`KIS_APPSECRET`, and `KIS_CANO` settings are local `kis_smoke.py` inputs, not
the server runtime credential path.

CI materializes the file only under the selected overlay's `.generated/`
directory, renders hashed ConfigMap/Secret names, and removes sensitive
temporary files on every outcome. The Service is ClusterIP-only and no Ingress
is created.
