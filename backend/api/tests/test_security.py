import inspect
import json

from django.core.exceptions import ImproperlyConfigured
from django.http import HttpResponse
from django.test import RequestFactory, TestCase, override_settings
from django.urls import reverse
from rest_framework import serializers

from api import serializers as api_serializers
from api.middleware import ApiRequestBodyLimitMiddleware, DETAIL_TOO_LARGE
from config.settings import validate_production_settings


class SerializerSafetyTests(TestCase):
    def serializer_classes(self):
        classes = []
        for _, obj in inspect.getmembers(api_serializers, inspect.isclass):
            if (
                obj.__module__ == api_serializers.__name__
                and issubclass(obj, serializers.BaseSerializer)
            ):
                classes.append(obj)
        return classes

    def test_no_api_serializer_exposes_is_correct(self):
        classes = self.serializer_classes()
        self.assertTrue(classes)

        for serializer_class in classes:
            serializer = serializer_class()
            stack = list(serializer.fields.values())
            while stack:
                field = stack.pop()
                self.assertNotIn("is_correct", field.field_name or "")
                self.assertNotIn("is_correct", str(getattr(field, "source", "")))
                if isinstance(field, serializers.ListSerializer):
                    stack.extend(field.child.fields.values())
                elif isinstance(field, serializers.BaseSerializer):
                    stack.extend(field.fields.values())


class RequestSizeLimitMiddlewareTests(TestCase):
    def test_api_body_over_limit_is_rejected_before_the_view(self):
        calls = []

        def handler(request):
            calls.append(request.path)
            return HttpResponse("ok")

        middleware = ApiRequestBodyLimitMiddleware(handler)
        request = RequestFactory().post(
            "/api/auth/login",
            data=b"x" * 100,
            content_type="application/json",
        )

        with override_settings(MAX_API_REQUEST_BYTES=50):
            response = middleware(request)

        self.assertEqual(response.status_code, 413)
        self.assertEqual(
            json.loads(response.content), {"detail": DETAIL_TOO_LARGE}
        )
        self.assertEqual(calls, [])

    def test_understated_content_length_is_still_limited_when_read(self):
        def handler(request):
            request.body
            return HttpResponse("ok")

        middleware = ApiRequestBodyLimitMiddleware(handler)
        request = RequestFactory().post(
            "/api/auth/login",
            data=b"x" * 100,
            content_type="application/json",
        )
        request.META["CONTENT_LENGTH"] = "10"

        with override_settings(MAX_API_REQUEST_BYTES=50):
            response = middleware(request)

        self.assertEqual(response.status_code, 413)
        self.assertEqual(
            json.loads(response.content), {"detail": DETAIL_TOO_LARGE}
        )

    def test_line_reads_are_still_limited(self):
        def handler(request):
            request.readline()
            return HttpResponse("ok")

        middleware = ApiRequestBodyLimitMiddleware(handler)
        request = RequestFactory().post(
            "/api/auth/login",
            data=b"x" * 100,
            content_type="application/json",
        )
        request.META["CONTENT_LENGTH"] = "10"

        with override_settings(MAX_API_REQUEST_BYTES=50):
            response = middleware(request)

        self.assertEqual(response.status_code, 413)

    def test_invalid_content_length_is_rejected(self):
        middleware = ApiRequestBodyLimitMiddleware(
            lambda request: HttpResponse("ok")
        )
        request = RequestFactory().post(
            "/api/auth/login", data=b"{}", content_type="application/json"
        )
        request.META["CONTENT_LENGTH"] = "not-a-number"

        response = middleware(request)

        self.assertEqual(response.status_code, 400)

    def test_non_api_paths_are_not_limited_by_this_middleware(self):
        middleware = ApiRequestBodyLimitMiddleware(
            lambda request: HttpResponse("ok")
        )
        request = RequestFactory().post(
            "/admin/login/",
            data=b"x" * 100,
            content_type="application/json",
        )

        with override_settings(MAX_API_REQUEST_BYTES=50):
            response = middleware(request)

        self.assertEqual(response.status_code, 200)

    def test_large_api_request_is_rejected_with_413(self):
        with override_settings(MAX_API_REQUEST_BYTES=50):
            response = self.client.post(
                reverse("auth-login"),
                data=b"x" * 100,
                content_type="application/json",
            )

        self.assertEqual(response.status_code, 413)
        self.assertEqual(
            json.loads(response.content), {"detail": DETAIL_TOO_LARGE}
        )


class ProductionSettingsTests(TestCase):
    def test_production_requires_allowed_hosts(self):
        with self.assertRaisesMessage(
            ImproperlyConfigured, "ALLOWED_HOSTS must be set"
        ):
            validate_production_settings(False, [])

    def test_production_rejects_wildcard_hosts(self):
        with self.assertRaisesMessage(
            ImproperlyConfigured, "Wildcard ALLOWED_HOSTS"
        ):
            validate_production_settings(False, ["*"])

    def test_production_accepts_explicit_hosts(self):
        validate_production_settings(False, ["mayesogo.example"])

    def test_debug_allows_local_defaults(self):
        validate_production_settings(True, [])
        validate_production_settings(True, ["*"])
