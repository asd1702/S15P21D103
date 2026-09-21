# Agent Server runtime configuration

`prod.config.env` is the tracked, non-secret production desired state. It
uses the internal MCP Service endpoint `http://mcp-server:8000/mcp`; localhost
is only valid for local development.

`prod.secret.env` is ignored. In GitLab, create the File variable
`AGENT_PROD_SECRET_ENV` containing `GMS_API_KEY`. CI treats the variable value
as a temporary file path, materializes it only under the selected overlay's
`.generated/` directory, renders a hashed Secret, then removes the inputs and
rendered manifest.

The `low-cost` and `ha` overlays share this configuration source while keeping
their existing replica counts (1 and 3). The service remains internal-only;
there is no Ingress.
