"""Print a fixed AES-256-GCM test vector for the Android unit test.

The values are constant and contain no project secrets. Paste them into the
Android test that proves Django and Kotlin agree on the package format.
"""

import base64

from django.core.management.base import BaseCommand

from exams.services.crypto import encrypt_package

KEY = bytes.fromhex(
    "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
)
NONCE = bytes.fromhex("0f0e0d0c0b0a090807060504")
PLAINTEXT = b'{"exam_id":1,"message":"mayesogo crypto test vector"}'


class Command(BaseCommand):
    help = "Print the base64 crypto test vector used by the Android unit test."

    def handle(self, *args, **options):
        blob = encrypt_package(PLAINTEXT, KEY, nonce=NONCE)
        self.stdout.write("MayesoGo crypto test vector v1")
        self.stdout.write(f"KEY_B64={base64.b64encode(KEY).decode('ascii')}")
        self.stdout.write(f"NONCE_B64={base64.b64encode(NONCE).decode('ascii')}")
        self.stdout.write(
            f"PLAINTEXT_B64={base64.b64encode(PLAINTEXT).decode('ascii')}"
        )
        self.stdout.write(f"PACKAGE_B64={base64.b64encode(blob).decode('ascii')}")
        self.stdout.write(
            "Layout: 12-byte nonce followed by AES-256-GCM ciphertext and tag."
        )
