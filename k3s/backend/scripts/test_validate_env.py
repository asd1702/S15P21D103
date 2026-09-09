"""Offline validation tests; no env files, kubectl calls or real credentials."""

import unittest

from validate_env import validate


CONFIG = (
    b"SPRING_PROFILES_ACTIVE=local\nSECURE=true\n"
    b"SPRING_DATASOURCE_URL=jdbc:postgresql://db/test\n"
    b"GOOGLE_CLIENT_ID=test-client\nGOOGLE_REDIRECT_URI=https://example.invalid/callback\n"
)
SECRET = b"JWT_SECRET=" + b"x" * 32 + b"\nGOOGLE_CLIENT_SECRET=test-only\n"


class ValidationTests(unittest.TestCase):
    def test_valid_and_utf8_boundary(self):
        validate(CONFIG, SECRET)
        validate(CONFIG, SECRET.replace(b"x" * 32, ("가" * 11).encode()))
        with self.assertRaises(ValueError):
            validate(CONFIG, SECRET.replace(b"x" * 32, ("가" * 10).encode()))

    def test_invalid_inputs_without_value_leaks(self):
        cases = {
            "empty": (CONFIG, SECRET.replace(b"test-only", b"")),
            "spaces": (CONFIG, SECRET.replace(b"test-only", b"   ")),
            "placeholder": (CONFIG, SECRET.replace(b"test-only", b"<GOOGLE_CLIENT_SECRET>")),
            "quoted-placeholder": (CONFIG, SECRET.replace(b"test-only", b'"<GOOGLE_CLIENT_SECRET>"')),
            "quoted-value": (CONFIG, SECRET.replace(b"test-only", b'"test-only"')),
            "crlf": (CONFIG.replace(b"\n", b"\r\n"), SECRET),
            "bom": (b"\xef\xbb\xbf" + CONFIG, SECRET),
            "invalid-utf8": (CONFIG, SECRET + b"\xff"),
            "short-jwt": (CONFIG, SECRET.replace(b"x" * 32, b"x" * 31)),
            "duplicate": (CONFIG, SECRET + b"JWT_SECRET=do-not-disclose\n"),
            "secret-in-config": (CONFIG + b"JWT_SECRET=do-not-disclose\n", SECRET),
            "config-in-secret": (CONFIG, SECRET + b"SECURE=true\n"),
            "unknown": (CONFIG, SECRET + b"do-not-disclose=value\n"),
            "missing": (CONFIG, b"JWT_SECRET=" + b"x" * 32),
            "shell-expression": (CONFIG, SECRET.replace(b"test-only", b"$(do-not-disclose)")),
            "invalid-boolean": (CONFIG.replace(b"SECURE=true", b"SECURE=yes"), SECRET),
            "invalid-jdbc": (CONFIG.replace(b"jdbc:postgresql://", b"mysql://"), SECRET),
        }
        for name, (config, secret) in cases.items():
            with self.subTest(name=name):
                with self.assertRaises(ValueError) as caught:
                    validate(config, secret)
                self.assertNotIn("do-not-disclose", str(caught.exception))
                self.assertNotIn("test-only", str(caught.exception))
                self.assertNotIn("x" * 31, str(caught.exception))


if __name__ == "__main__":
    unittest.main()
