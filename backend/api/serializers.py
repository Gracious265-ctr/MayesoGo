from rest_framework import serializers

from accounts.models import User
from exams.models import Exam, ExamSession, Result, SessionEvent
from exams.services.sessions import MAX_ANSWERS, MAX_EVENTS


class LoginSerializer(serializers.Serializer):
    student_id = serializers.CharField(
        required=False, allow_blank=False, max_length=30
    )
    username = serializers.CharField(
        required=False, allow_blank=False, max_length=150
    )
    password = serializers.CharField(
        write_only=True, trim_whitespace=False, style={"input_type": "password"}
    )

    def validate(self, attrs):
        has_student_id = bool(attrs.get("student_id"))
        has_username = bool(attrs.get("username"))
        if has_student_id == has_username:
            raise serializers.ValidationError(
                "Provide exactly one of student_id or username."
            )
        return attrs


class UserBriefSerializer(serializers.ModelSerializer):
    class Meta:
        model = User
        fields = ("id", "username", "student_id", "role", "must_change_password")
        read_only_fields = fields


class StudentExamSerializer(serializers.ModelSerializer):
    """Exam metadata for a student. Never includes questions or answers."""

    course = serializers.SerializerMethodField()
    location = serializers.SerializerMethodField()

    class Meta:
        model = Exam
        fields = (
            "id",
            "title",
            "course",
            "start_at",
            "end_at",
            "duration_minutes",
            "grace_minutes",
            "package_version",
            "instructions",
            "location",
        )
        read_only_fields = fields

    def get_course(self, obj):
        return {"code": obj.course.code, "title": obj.course.title}

    def get_location(self, obj):
        venue = obj.venue
        return {
            "mode": obj.location_mode,
            "centre": (
                {"lat": venue.latitude, "lng": venue.longitude}
                if venue is not None
                else None
            ),
            "radius_m": venue.radius_m if venue is not None else None,
            "wifi_name": venue.wifi_name if venue is not None else "",
        }


class StartLocationSerializer(serializers.Serializer):
    lat = serializers.FloatField()
    lng = serializers.FloatField()
    accuracy_m = serializers.FloatField(required=False, allow_null=True)
    is_mock = serializers.BooleanField(default=False)


class AnswerUploadSerializer(serializers.Serializer):
    question_id = serializers.IntegerField()
    selection = serializers.ListField(
        child=serializers.IntegerField(), required=False, default=list
    )
    text = serializers.CharField(required=False, allow_blank=True, default="")
    answered_at = serializers.DateTimeField(required=False, allow_null=True)
    revision = serializers.IntegerField(min_value=0, default=0)


class EventUploadSerializer(serializers.Serializer):
    seq = serializers.IntegerField(min_value=0)
    type = serializers.ChoiceField(choices=SessionEvent.Type.choices)
    at = serializers.DateTimeField()
    lat = serializers.FloatField(required=False, allow_null=True)
    lng = serializers.FloatField(required=False, allow_null=True)
    accuracy_m = serializers.FloatField(required=False, allow_null=True)
    is_mock = serializers.BooleanField(default=False)
    inside_area = serializers.BooleanField(required=False, allow_null=True)


class SessionUploadSerializer(serializers.Serializer):
    exam_id = serializers.IntegerField()
    device_id = serializers.CharField(max_length=100)
    app_version = serializers.CharField(
        required=False, allow_blank=True, max_length=20, default=""
    )
    package_version = serializers.IntegerField(min_value=0)
    seed = serializers.IntegerField()
    started_at = serializers.DateTimeField()
    submitted_at = serializers.DateTimeField(required=False, allow_null=True)
    status = serializers.ChoiceField(choices=ExamSession.Status.choices)
    start_location = StartLocationSerializer(required=False, allow_null=True)
    answers = AnswerUploadSerializer(many=True, required=False, default=list)
    events = EventUploadSerializer(many=True, required=False, default=list)

    def validate(self, attrs):
        submitted_statuses = {
            ExamSession.Status.SUBMITTED,
            ExamSession.Status.AUTO_SUBMITTED,
        }
        if attrs["status"] in submitted_statuses and not attrs.get(
            "submitted_at"
        ):
            raise serializers.ValidationError(
                {"submitted_at": "A submitted session needs a submitted_at time."}
            )
        if len(attrs.get("answers") or []) > MAX_ANSWERS:
            raise serializers.ValidationError(
                {"answers": f"At most {MAX_ANSWERS} answers are allowed."}
            )
        if len(attrs.get("events") or []) > MAX_EVENTS:
            raise serializers.ValidationError(
                {"events": f"At most {MAX_EVENTS} events are allowed."}
            )
        return attrs


class StudentResultSerializer(serializers.ModelSerializer):
    """A released result. Never includes answers or correctness flags."""

    exam = serializers.SerializerMethodField()
    course = serializers.SerializerMethodField()

    class Meta:
        model = Result
        fields = ("id", "exam", "course", "score", "total", "released_at")
        read_only_fields = fields

    def get_exam(self, obj):
        exam = obj.session.exam
        return {"id": exam.pk, "title": exam.title}

    def get_course(self, obj):
        course = obj.session.exam.course
        return {"code": course.code, "title": course.title}
