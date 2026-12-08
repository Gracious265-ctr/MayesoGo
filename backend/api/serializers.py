from rest_framework import serializers

from accounts.models import User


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
