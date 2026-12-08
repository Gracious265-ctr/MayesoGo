import base64
import json
from datetime import timedelta
from io import StringIO

from django.core.exceptions import ImproperlyConfigured
from django.core.management import call_command
from django.test import TestCase, override_settings
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import Exam
from exams.services.crypto import (
    PackageDecryptionError,
    decrypt_package,
    derive_exam_key,
    encrypt_package,
    generate_key_salt,
)


class CryptoTestCase(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Crypto exam",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
            key_salt=generate_key_salt(),
        )
        self.key = derive_exam_key(self.exam)
        self.plaintext = b'{"exam_id":1,"questions":[]}'

    def another_exam(self, key_salt=None):
        now = timezone.now()
        return Exam.objects.create(
            course=self.course,
            title="Second exam",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
            key_salt=key_salt or generate_key_salt(),
        )


class KeyDerivationTests(CryptoTestCase):
    def test_key_is_32_bytes(self):
        self.assertEqual(len(self.key), 32)

    def test_key_is_deterministic_per_exam(self):
        self.assertEqual(derive_exam_key(self.exam), self.key)

    def test_key_differs_between_exams(self):
        other = self.another_exam()
        self.assertNotEqual(derive_exam_key(other), self.key)

    def test_key_differs_when_the_salt_changes(self):
        first = derive_exam_key(self.exam)
        self.exam.key_salt = generate_key_salt()
        self.exam.save(update_fields=["key_salt"])
        self.assertNotEqual(derive_exam_key(self.exam), first)

    def test_missing_salt_fails_loudly(self):
        self.exam.key_salt = ""
        self.exam.save(update_fields=["key_salt"])
        with self.assertRaises(ValueError):
            derive_exam_key(self.exam)

    def test_invalid_hex_salt_is_rejected(self):
        self.exam.key_salt = "not-hex"
        self.exam.save(update_fields=["key_salt"])
        with self.assertRaises(ValueError):
            derive_exam_key(self.exam)

    def test_short_salt_is_rejected(self):
        self.exam.key_salt = "00" * 4
        self.exam.save(update_fields=["key_salt"])
        with self.assertRaises(ValueError):
            derive_exam_key(self.exam)

    @override_settings(EXAM_MASTER_KEY=None)
    def test_missing_master_key_fails_loudly(self):
        with self.assertRaises(ImproperlyConfigured):
            derive_exam_key(self.exam)

    @override_settings(EXAM_MASTER_KEY=b"too-short")
    def test_wrong_length_master_key_fails_loudly(self):
        with self.assertRaises(ImproperlyConfigured):
            derive_exam_key(self.exam)


class PackageCryptoTests(CryptoTestCase):
    def test_round_trip(self):
        blob = encrypt_package(self.plaintext, self.key)

        self.assertEqual(len(blob[:12]), 12)
        self.assertEqual(decrypt_package(blob, self.key), self.plaintext)

    def test_each_encryption_uses_a_fresh_nonce(self):
        first = encrypt_package(self.plaintext, self.key)
        second = encrypt_package(self.plaintext, self.key)

        self.assertNotEqual(first[:12], second[:12])
        self.assertNotEqual(first, second)
        self.assertEqual(decrypt_package(first, self.key), self.plaintext)
        self.assertEqual(decrypt_package(second, self.key), self.plaintext)

    def test_fixed_nonce_is_supported_for_test_vectors(self):
        nonce = bytes.fromhex("000102030405060708090a0b")
        blob = encrypt_package(self.plaintext, self.key, nonce=nonce)

        self.assertEqual(blob[:12], nonce)
        self.assertEqual(decrypt_package(blob, self.key), self.plaintext)

    def test_wrong_key_fails(self):
        blob = encrypt_package(self.plaintext, self.key)
        wrong_key = derive_exam_key(self.another_exam())

        with self.assertRaises(PackageDecryptionError):
            decrypt_package(blob, wrong_key)

    def test_tampered_ciphertext_fails(self):
        blob = bytearray(encrypt_package(self.plaintext, self.key))
        blob[12] ^= 0x01

        with self.assertRaises(PackageDecryptionError):
            decrypt_package(bytes(blob), self.key)

    def test_tampered_tag_fails(self):
        blob = bytearray(encrypt_package(self.plaintext, self.key))
        blob[-1] ^= 0x01

        with self.assertRaises(PackageDecryptionError):
            decrypt_package(bytes(blob), self.key)

    def test_tampered_nonce_fails(self):
        blob = bytearray(encrypt_package(self.plaintext, self.key))
        blob[0] ^= 0x01

        with self.assertRaises(PackageDecryptionError):
            decrypt_package(bytes(blob), self.key)

    def test_short_blob_fails(self):
        with self.assertRaises(PackageDecryptionError):
            decrypt_package(b"too short", self.key)

    def test_wrong_key_size_is_rejected(self):
        with self.assertRaises(ValueError):
            encrypt_package(self.plaintext, b"x" * 16)
        with self.assertRaises(ValueError):
            decrypt_package(b"x" * 100, b"x" * 16)

    def test_errors_do_not_leak_the_key(self):
        blob = encrypt_package(self.plaintext, self.key)
        with self.assertRaises(PackageDecryptionError) as caught:
            decrypt_package(blob, b"\x00" * 32)
        self.assertNotIn(self.key.hex(), str(caught.exception))


class CryptoTestVectorCommandTests(TestCase):
    def run_command(self):
        output = StringIO()
        call_command("crypto_test_vector", stdout=output)
        return output.getvalue()

    def parse(self, output):
        return {
            key: value
            for key, value in (
                line.split("=", 1)
                for line in output.splitlines()
                if "=" in line
            )
        }

    def test_command_output_decrypts_to_the_plaintext(self):
        values = self.parse(self.run_command())

        key = base64.b64decode(values["KEY_B64"])
        nonce = base64.b64decode(values["NONCE_B64"])
        plaintext = base64.b64decode(values["PLAINTEXT_B64"])
        blob = base64.b64decode(values["PACKAGE_B64"])

        self.assertEqual(len(key), 32)
        self.assertEqual(blob[:12], nonce)
        self.assertEqual(decrypt_package(blob, key), plaintext)
        self.assertEqual(json.loads(plaintext)["message"], "mayesogo crypto test vector")

    def test_command_is_deterministic(self):
        self.assertEqual(self.run_command(), self.run_command())
