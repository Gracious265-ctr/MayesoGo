"""API middleware."""

from django.conf import settings
from django.core.exceptions import RequestDataTooBig
from django.http import JsonResponse

DETAIL_TOO_LARGE = "Request body is too large."


class _LimitedStream:
    """Wrap a request stream and raise once more than ``limit`` bytes are read."""

    def __init__(self, stream, limit):
        self._stream = stream
        self._remaining = limit

    def read(self, size=-1):
        if size is None or size < 0:
            chunks = []
            while True:
                chunk = self.read(64 * 1024)
                if not chunk:
                    return b"".join(chunks)
                chunks.append(chunk)
        if size == 0:
            return b""
        data = self._stream.read(min(size, self._remaining + 1))
        if len(data) > self._remaining:
            raise RequestDataTooBig(DETAIL_TOO_LARGE)
        self._remaining -= len(data)
        return data

    def readline(self, size=-1):
        if size is None or size < 0:
            size = self._remaining + 1
        return self.read(min(size, self._remaining + 1))

    def readinto(self, buffer):
        data = self.read(len(buffer))
        buffer[: len(data)] = data
        return len(data)

    def __iter__(self):
        return iter(self.readline, b"")

    def __getattr__(self, name):
        return getattr(self._stream, name)


class ApiRequestBodyLimitMiddleware:
    """Apply a hard body-size limit to API requests before parsing.

    The declared Content-Length is checked first so oversized requests are
    rejected without reading them. A limited stream wrapper also covers
    understated or missing lengths when a parser reads the body.
    """

    def __init__(self, get_response):
        self.get_response = get_response

    def __call__(self, request):
        if not request.path.startswith("/api/"):
            return self.get_response(request)

        limit = settings.MAX_API_REQUEST_BYTES
        content_length = request.META.get("CONTENT_LENGTH")
        if content_length not in (None, ""):
            try:
                length = int(content_length)
            except (TypeError, ValueError):
                return JsonResponse(
                    {"detail": "Invalid Content-Length header."}, status=400
                )
            if length > limit:
                return JsonResponse({"detail": DETAIL_TOO_LARGE}, status=413)

        stream = getattr(request, "_stream", None)
        if stream is not None:
            request._stream = _LimitedStream(stream, limit)
        try:
            return self.get_response(request)
        except RequestDataTooBig:
            return JsonResponse({"detail": DETAIL_TOO_LARGE}, status=413)
