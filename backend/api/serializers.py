from rest_framework import serializers

from accounts.models import User
from exams.models import Exam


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
