"""Password hashing and token helpers (no database)."""

import pytest

from app.modules.auth.security import (
    dummy_hash,
    hash_password,
    looks_like_token,
    new_token,
    token_hash,
    verify_password,
)


def test_hash_is_one_way_and_salted() -> None:
    a, b = hash_password("example-Passw0rd"), hash_password("example-Passw0rd")
    assert a != b  # random salt
    assert "example-Passw0rd" not in a
    assert a.startswith("scrypt$16384$8$1$")
    assert len(a.split("$")) == 6


def test_verify() -> None:
    h = hash_password("example-Passw0rd")
    assert verify_password("example-Passw0rd", h)
    assert not verify_password("example-Passw0rd!", h)
    assert not verify_password("EXAMPLE-PASSW0RD", h)
    assert not verify_password("", h)


@pytest.mark.parametrize(
    "stored",
    ["", "plain", "bcrypt$x$y$z$a$b", "scrypt$16384$8$1$!!!$!!!", "scrypt$x$8$1$AAAA$AAAA", "scrypt$1$2$3"],
)
def test_malformed_hash_never_matches(stored: str) -> None:
    assert verify_password("anything", stored) is False


def test_dummy_hash_is_cached_and_valid_format() -> None:
    assert dummy_hash() is dummy_hash()
    assert not verify_password("x", dummy_hash())


def test_tokens() -> None:
    t1, t2 = new_token(), new_token()
    assert t1 != t2
    assert t1.startswith("sml_") and len(t1) > 40
    assert looks_like_token(t1)
    assert not looks_like_token("abc")
    assert not looks_like_token("Bearer " + t1)
    assert len(token_hash(t1)) == 32
    assert token_hash(t1) == token_hash(t1) != token_hash(t2)
