"""Exam package encryption.

Layout on the wire and on the phone: a 12-byte nonce followed by the AES-256-GCM
ciphertext with its 16-byte tag appended. This is exactly what Android's
``Cipher`` produces for AES/GCM/NoPadding, so the phone can decrypt it directly.

Keys are never logged and never included in exceptions.
"""

import os
import secrets

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from django.conf import settings
from django.core.exceptions import ImproperlyConfigured

KEY_SIZE = 32
NONCE_SIZE = 12
TAG_SIZE = 16
MIN_SALT_SIZE = 16
INFO_PREFIX = b"mayesogo-exam-v1"


class CryptoError(Exception):
    """Base class for package crypto failures."""


class PackageDecryptionError(CryptoError):
    """The package could not be authenticated or decrypted."""


def generate_key_salt() -> str:
    """Return a fresh hex-encoded salt for ``Exam.key_salt``."""
    return secrets.token_hex(32)


def _master_key() -> bytes:
    master = getattr(settings, "EXAM_MASTER_KEY", None)
    if not isinstance(master, (bytes, bytearray)) or len(master) != KEY_SIZE:
        raise ImproperlyConfigured(
            "EXAM_MASTER_KEY must be present and decode to exactly 32 bytes."
        )
    return bytes(master)


def _salt_bytes(exam) -> bytes:
    salt_hex = (exam.key_salt or "").strip()
    if not salt_hex:
        raise ValueError("Exam has no key_salt; generate one at publish time.")
    try:
        salt = bytes.fromhex(salt_hex)
    except ValueError as exc:
        raise ValueError("Exam key_salt must be hex-encoded.") from exc
    if len(salt) < MIN_SALT_SIZE:
        raise ValueError(
            f"Exam key_salt must be at least {MIN_SALT_SIZE} bytes."
        )
    return salt


def _validate_key(key: bytes) -> None:
    if not isinstance(key, (bytes, bytearray)) or len(key) != KEY_SIZE:
        raise ValueError("An AES-256-GCM key must be exactly 32 bytes.")


def derive_exam_key(exam) -> bytes:
    """Derive the per-exam key: HKDF-SHA256(master, key_salt, info + exam id)."""
    if exam.pk is None:
        raise ValueError("The exam must be saved before its key can be derived.")
    info = INFO_PREFIX + b":" + str(exam.pk).encode("ascii")
    return HKDF(
        algorithm=hashes.SHA256(),
        length=KEY_SIZE,
        salt=_salt_bytes(exam),
        info=info,
    ).derive(_master_key())


def encrypt_package(plaintext: bytes, key: bytes, nonce: bytes | None = None) -> bytes:
    """Encrypt with AES-256-GCM and return ``nonce + ciphertext + tag``.

    ``nonce`` is for deterministic test vectors only; production callers must
    leave it unset so a fresh random nonce is generated for every package.
    """
    _validate_key(key)
    if not isinstance(plaintext, (bytes, bytearray)):
        raise TypeError("plaintext must be bytes")
    if nonce is None:
        nonce = os.urandom(NONCE_SIZE)
    if len(nonce) != NONCE_SIZE:
        raise ValueError(f"nonce must be exactly {NONCE_SIZE} bytes")
    ciphertext_and_tag = AESGCM(bytes(key)).encrypt(nonce, bytes(plaintext), None)
    return nonce + ciphertext_and_tag


def decrypt_package(blob: bytes, key: bytes) -> bytes:
    """Reverse :func:`encrypt_package`; raises PackageDecryptionError on failure."""
    _validate_key(key)
    if not isinstance(blob, (bytes, bytearray)):
        raise TypeError("blob must be bytes")
    if len(blob) < NONCE_SIZE + TAG_SIZE:
        raise PackageDecryptionError(
            "Package is too short to contain a nonce and authentication tag."
        )
    nonce = bytes(blob[:NONCE_SIZE])
    ciphertext_and_tag = bytes(blob[NONCE_SIZE:])
    try:
        return AESGCM(bytes(key)).decrypt(nonce, ciphertext_and_tag, None)
    except InvalidTag as exc:
        raise PackageDecryptionError(
            "Package could not be decrypted: wrong key or tampered data."
        ) from exc
