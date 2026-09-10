"""Validate kubectl env files without evaluating shell syntax or exposing values."""

import sys
from pathlib import Path

CONFIG_KEYS = {
    "SPRING_PROFILES_ACTIVE", "SECURE", "SPRING_DATASOURCE_URL",
    "GOOGLE_CLIENT_ID", "GOOGLE_REDIRECT_URI",
}
SECRET_KEYS = {"JWT_SECRET", "GOOGLE_CLIENT_SECRET"}


def parse_env(raw: bytes, allowed: set[str], label: str) -> dict[str, str]:
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError:
        raise ValueError(f"{label}: use UTF-8 encoding.") from None
    # Reject rather than normalize: kubectl must receive exactly what we validate.
    if "\r" in text or text.startswith("\ufeff"):
        raise ValueError(f"{label}: use LF line endings and UTF-8 without BOM.")
    values = {}
    for number, line in enumerate(text.split("\n"), 1):
        if not line.strip() or line.startswith("#"):
            continue
        key, separator, value = line.partition("=")
        location = f"{label}: line {number}"
        if not separator or key not in allowed:
            # Do not print unknown keys: a malformed line can contain a secret.
            raise ValueError(f"{location}: expected an allowed KEY=value entry.")
        if key in values:
            raise ValueError(f"{location}: duplicate {key}.")
        if not value or any(char.isspace() or ord(char) < 32 or ord(char) == 127 for char in value):
            raise ValueError(f"{location}: {key} must be nonempty and contain no whitespace/control characters.")
        if any(char in value for char in "<>\"'`$"):
            raise ValueError(f"{location}: {key} contains a placeholder, quote or shell expression.")
        values[key] = value
    missing = allowed - values.keys()
    if missing:
        raise ValueError(f"{label}: missing keys: {', '.join(sorted(missing))}.")
    return values


def validate(config_raw: bytes, secret_raw: bytes) -> None:
    config = parse_env(config_raw, CONFIG_KEYS, "dev.config.env")
    secret = parse_env(secret_raw, SECRET_KEYS, "dev.secret.env")
    if config["SECURE"] not in {"true", "false"}:
        raise ValueError("SECURE must be true or false.")
    if not config["SPRING_DATASOURCE_URL"].startswith("jdbc:postgresql://"):
        raise ValueError("SPRING_DATASOURCE_URL must use a jdbc:postgresql:// URL.")
    if len(secret["JWT_SECRET"].encode("utf-8")) < 32:
        raise ValueError("JWT_SECRET must be at least 32 UTF-8 bytes.")


def main() -> int:
    if len(sys.argv) != 3:
        print("Usage: validate_env.py CONFIG_FILE SECRET_FILE", file=sys.stderr)
        return 1
    try:
        validate(Path(sys.argv[1]).read_bytes(), Path(sys.argv[2]).read_bytes())
    except OSError:
        print("Cannot read runtime env files; check paths and permissions.", file=sys.stderr)
        return 1
    except ValueError as error:
        print(str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
