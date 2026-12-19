from django.http import Http404, HttpResponse
from django.shortcuts import get_object_or_404
from django.utils import timezone
from rest_framework import generics, status
from rest_framework.permissions import AllowAny
from rest_framework.response import Response
from rest_framework.views import APIView
from rest_framework_simplejwt.tokens import RefreshToken
from rest_framework_simplejwt.views import TokenRefreshView

from api.permissions import IsStudent
from api.serializers import (
    LoginSerializer,
    SessionUploadSerializer,
    StudentExamSerializer,
    StudentResultSerializer,
    UserBriefSerializer,
)
from api.services.authentication import InvalidCredentials, authenticate_user
from api.throttles import LoginRateThrottle, UploadRateThrottle
from exams.models import Exam, Result
from exams.services.sessions import (
    MAX_SESSION_BYTES,
    SessionDataError,
    SessionPermissionError,
    upload_session,
)


class LoginView(APIView):
    authentication_classes = []
    permission_classes = [AllowAny]
    throttle_classes = [LoginRateThrottle]

    def post(self, request):
        serializer = LoginSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)
        data = serializer.validated_data

        try:
            user = authenticate_user(
                student_id=data.get("student_id"),
                username=data.get("username"),
                password=data["password"],
            )
        except InvalidCredentials:
            return Response(
                {"detail": "Invalid credentials."},
                status=status.HTTP_401_UNAUTHORIZED,
            )

        user.last_login = timezone.now()
        user.save(update_fields=["last_login"])

        refresh = RefreshToken.for_user(user)
        return Response(
            {
                "access": str(refresh.access_token),
                "refresh": str(refresh),
                "user": UserBriefSerializer(user).data,
            }
        )


class RefreshView(TokenRefreshView):
    permission_classes = [AllowAny]


def enrolled_published_exams(user):
    """Published exams for courses ``user`` is enrolled in."""
    return (
        Exam.objects.filter(
            status=Exam.Status.PUBLISHED,
            course__enrollments__student=user,
        )
        .select_related("course", "venue")
        .distinct()
    )


class ExamListView(generics.ListAPIView):
    permission_classes = [IsStudent]
    serializer_class = StudentExamSerializer

    def get_queryset(self):
        return enrolled_published_exams(self.request.user).order_by("start_at", "id")


class ExamPackageView(APIView):
    """Serve the encrypted package for one published, enrolled exam."""

    permission_classes = [IsStudent]

    def get(self, request, pk):
        exam = get_object_or_404(enrolled_published_exams(request.user), pk=pk)
        snapshot = exam.snapshots.filter(
            package_version=exam.package_version
        ).first()
        if snapshot is None or not snapshot.package:
            raise Http404("No package has been built for this exam.")

        response = HttpResponse(
            bytes(snapshot.package), content_type="application/octet-stream"
        )
        response["X-Package-Version"] = str(snapshot.package_version)
        response["X-Package-SHA256"] = exam.package_sha256
        response["Content-Disposition"] = (
            f'attachment; filename="exam-{exam.pk}-v{snapshot.package_version}.mgp"'
        )
        return response


class SessionUploadView(APIView):
    """Idempotent PUT of a whole exam session from the phone."""

    permission_classes = [IsStudent]
    throttle_classes = [UploadRateThrottle]

    def put(self, request, pk):
        raw_length = request.META.get("CONTENT_LENGTH")
        if raw_length:
            try:
                length = int(raw_length)
            except (TypeError, ValueError):
                length = 0
            if length > MAX_SESSION_BYTES:
                return Response(
                    {
                        "detail": (
                            "The session payload must be "
                            f"{MAX_SESSION_BYTES} bytes or smaller."
                        )
                    },
                    status=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                )

        serializer = SessionUploadSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)

        try:
            result = upload_session(
                student=request.user,
                session_id=pk,
                data=serializer.validated_data,
            )
        except SessionPermissionError as exc:
            return Response(
                {"detail": str(exc)}, status=status.HTTP_403_FORBIDDEN
            )
        except SessionDataError as exc:
            return Response(
                {"detail": str(exc)}, status=status.HTTP_400_BAD_REQUEST
            )

        return Response(result)


class ResultListView(generics.ListAPIView):
    """Released results for the logged-in student only."""

    permission_classes = [IsStudent]
    serializer_class = StudentResultSerializer

    def get_queryset(self):
        return (
            Result.objects.filter(
                session__student=self.request.user,
                released=True,
            )
            .select_related("session__exam__course")
            .order_by("-released_at", "id")
        )
