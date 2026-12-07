"""Create an API user, or reset its password. The password is stored as a scrypt hash only.

    python scripts/create_user.py                       # SML_USERNAME / SML_PASSWORD from sml.config
    python scripts/create_user.py other@svc.co          # asks for the password
    python scripts/create_user.py --reset-password      # new hash, unlock, revoke sessions
    python scripts/create_user.py --test                # same, in SML_DB_TEST_NAME

Database settings come from ~/.safemate/sml.config (or SML_CONFIG). Never prints the password or hash.
"""

import argparse
import getpass
import sys
from pathlib import Path

import psycopg

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core.config import get_settings
from app.core.db import conninfo
from app.modules.auth.security import hash_password

MIN_PASSWORD_LEN = 8


def _password(username: str) -> str:
    s = get_settings()
    if s.sml_password is not None and s.sml_username and username.lower() == s.sml_username.lower():
        pw = s.sml_password.get_secret_value()
    else:
        pw = getpass.getpass("Password: ")
        if getpass.getpass("Repeat: ") != pw:
            sys.exit("passwords do not match")
    if len(pw) < MIN_PASSWORD_LEN:
        sys.exit(f"password must be at least {MIN_PASSWORD_LEN} characters")
    return pw


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("username", nargs="?", help="default: SML_USERNAME from the config file")
    ap.add_argument("--role", default="service")
    ap.add_argument("--reset-password", action="store_true")
    ap.add_argument("--test", action="store_true", help="use the test database (SML_DB_TEST_NAME)")
    args = ap.parse_args(argv)

    s = get_settings()
    username = args.username or s.sml_username
    if not username:
        sys.exit("no username given and SML_USERNAME is not set")
    pw_hash = hash_password(_password(username))
    with psycopg.connect(conninfo(s, s.sml_db_test_name if args.test else None)) as conn:
        existing = conn.execute("SELECT id::text FROM users WHERE lower(username) = lower(%s)", (username,)).fetchone()
        if existing and not args.reset_password:
            print(f"user exists: {existing[0]} (use --reset-password to change the password)")
            return 1
        if existing:
            conn.execute(
                "UPDATE users SET password_hash = %s, failed_login_count = 0, locked_until = NULL,"
                " password_changed_at = now(), updated_at = now() WHERE id = %s",
                (pw_hash, existing[0]),
            )
            n = conn.execute(
                "UPDATE sessions SET revoked_at = now(), revoke_reason = 'password_reset'"
                " WHERE user_id = %s AND revoked_at IS NULL",
                (existing[0],),
            ).rowcount
            print(f"password reset: {existing[0]} ({n} active sessions revoked)")
            return 0
        row = conn.execute(
            "INSERT INTO users (username, password_hash, role_id)"
            " SELECT %s, %s, id FROM roles WHERE name = %s RETURNING id::text",
            (username, pw_hash, args.role),
        ).fetchone()
        if row is None:
            print(f"unknown role: {args.role}")
            return 1
        print(f"user created: {row[0]} role={args.role}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
