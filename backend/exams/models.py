import uuid
from django.conf import settings
from django.db import models
from academics.models import Course


class Question(models.Model):
    class Type(models.TextChoices):
        MCQ = "MCQ"
        TRUE_FALSE = "TF"
        SHORT = "SHORT"
        ESSAY = "ESSAY"

    course = models.ForeignKey(Course, on_delete=models.CASCADE, related_name="questions")
    created_by = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.PROTECT)
    qtype = models.CharField(max_length=6, choices=Type.choices)
    text = models.TextField()
    marks = models.DecimalField(max_digits=5, decimal_places=2, default=1)
    topic = models.CharField(max_length=100, blank=True)
    difficulty = models.PositiveSmallIntegerField(default=2)  # 1 easy .. 3 hard


class Option(models.Model):
    question = models.ForeignKey(Question, on_delete=models.CASCADE, related_name="options")
    text = models.TextField()
    is_correct = models.BooleanField(default=False)  # NEVER sent to the device
    position = models.PositiveSmallIntegerField(default=0)


class Exam(models.Model):
    class LocationMode(models.TextChoices):
        NONE = "NONE"
        GEOFENCE = "GEOFENCE"
        GEOFENCE_QR = "GEOFENCE_QR"

    class Status(models.TextChoices):
        DRAFT = "DRAFT"
        PUBLISHED = "PUBLISHED"
        CLOSED = "CLOSED"

    course = models.ForeignKey(Course, on_delete=models.CASCADE, related_name="exams")
    title = models.CharField(max_length=200)
    start_at = models.DateTimeField()
    end_at = models.DateTimeField()
    duration_minutes = models.PositiveIntegerField()
    location_mode = models.CharField(max_length=12, choices=LocationMode.choices,
                                     default=LocationMode.GEOFENCE_QR)
    center_lat = models.FloatField(null=True, blank=True)
    center_lng = models.FloatField(null=True, blank=True)
    radius_m = models.PositiveIntegerField(default=150)
    wifi_name = models.CharField(max_length=60, blank=True)
    unlock_key = models.CharField(max_length=64)   # shown as QR by invigilator; decrypts the package
    randomize = models.BooleanField(default=True)
    status = models.CharField(max_length=10, choices=Status.choices, default=Status.DRAFT)


class ExamQuestion(models.Model):
    exam = models.ForeignKey(Exam, on_delete=models.CASCADE, related_name="exam_questions")
    question = models.ForeignKey(Question, on_delete=models.PROTECT)
    position = models.PositiveSmallIntegerField()
    marks = models.DecimalField(max_digits=5, decimal_places=2)

    class Meta:
        unique_together = ("exam", "question")


class ExamSession(models.Model):
    class Status(models.TextChoices):
        IN_PROGRESS = "IN_PROGRESS"
        SUBMITTED = "SUBMITTED"
        AUTO_SUBMITTED = "AUTO_SUBMITTED"

    id = models.UUIDField(primary_key=True, default=uuid.uuid4)  # generated on the phone
    exam = models.ForeignKey(Exam, on_delete=models.CASCADE, related_name="sessions")
    student = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE)
    device_id = models.CharField(max_length=100)
    started_at = models.DateTimeField()
    submitted_at = models.DateTimeField(null=True, blank=True)
    synced_at = models.DateTimeField(null=True, blank=True)  # server time of upload
    status = models.CharField(max_length=14, choices=Status.choices, default=Status.IN_PROGRESS)
    start_lat = models.FloatField(null=True, blank=True)
    start_lng = models.FloatField(null=True, blank=True)

    class Meta:
        unique_together = ("exam", "student")  # single attempt


class Answer(models.Model):
    session = models.ForeignKey(ExamSession, on_delete=models.CASCADE, related_name="answers")
    question = models.ForeignKey(Question, on_delete=models.PROTECT)
    response = models.TextField(blank=True)       # option id(s) or free text
    saved_at = models.DateTimeField()
    marks_awarded = models.DecimalField(max_digits=5, decimal_places=2, null=True, blank=True)

    class Meta:
        unique_together = ("session", "question")


class SessionEvent(models.Model):
    class Type(models.TextChoices):
        LOCATION_CHECK = "LOCATION_CHECK"
        QR_SCANNED = "QR_SCANNED"
        APP_BACKGROUND = "APP_BACKGROUND"
        APP_FOREGROUND = "APP_FOREGROUND"
        LEFT_AREA = "LEFT_AREA"
        MOCK_LOCATION = "MOCK_LOCATION"

    session = models.ForeignKey(ExamSession, on_delete=models.CASCADE, related_name="events")
    event_type = models.CharField(max_length=16, choices=Type.choices)
    lat = models.FloatField(null=True, blank=True)
    lng = models.FloatField(null=True, blank=True)
    accuracy_m = models.FloatField(null=True, blank=True)
    is_mock = models.BooleanField(default=False)
    inside_area = models.BooleanField(null=True, blank=True)
    occurred_at = models.DateTimeField()


class Result(models.Model):
    session = models.OneToOneField(ExamSession, on_delete=models.CASCADE, related_name="result")
    score = models.DecimalField(max_digits=6, decimal_places=2)
    total = models.DecimalField(max_digits=6, decimal_places=2)
    needs_manual_marking = models.BooleanField(default=False)
    released = models.BooleanField(default=False)
