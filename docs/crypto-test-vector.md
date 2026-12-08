# Exam package crypto test vector

Fixed, non-secret values for the Android unit test that proves Kotlin and
Django produce and consume the same package format.

Regenerate at any time with:

```bash
cd backend && source venv/bin/activate
python manage.py crypto_test_vector
```

## Vector

```
KEY_B64=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=
NONCE_B64=Dw4NDAsKCQgHBgUE
PLAINTEXT_B64=eyJleGFtX2lkIjoxLCJtZXNzYWdlIjoibWF5ZXNvZ28gY3J5cHRvIHRlc3QgdmVjdG9yIn0=
PACKAGE_B64=Dw4NDAsKCQgHBgUE3xLUJDq68MeP/YtuFLjkZBoVfgeqe8tGOyjXmkFl10Uk6bE5Wz0UrlTQX5mzek1mY2+HcxUNm/4wmv/46zq+vYM/Lf3s
```

Decoded:

| Item | Bytes |
| --- | --- |
| Key | `00 01 02 ... 1e 1f` (32 bytes) |
| Nonce | `0f 0e 0d 0c 0b 0a 09 08 07 06 05 04` (12 bytes) |
| Plaintext | `{"exam_id":1,"message":"mayesogo crypto test vector"}` |

## Format

- Package = `nonce (12 bytes) || AES-256-GCM ciphertext || tag (16 bytes)`.
- No associated data.
- Encryption key is 32 bytes.
- The Android test should decrypt `PACKAGE_B64` with the key and compare the
  result to `PLAINTEXT_B64`.

## Per-exam key derivation

Publishing uses HKDF-SHA256:

```
master  = EXAM_MASTER_KEY                # 32 random bytes, server only
salt    = bytes.fromhex(exam.key_salt)   # 32-byte salt stored per exam
info    = b"mayesogo-exam-v1:" + str(exam.id).encode("ascii")
key     = HKDF(SHA-256, length=32, salt=salt, info=info).derive(master)
```

The salt is generated with `secrets.token_hex(32)` at publish time. Neither the
master key nor the derived key is ever stored on the phone or sent in an API
response; the key reaches the phone only through the staff-only invigilator QR
page during the start window.
