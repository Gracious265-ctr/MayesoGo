import uuid

from django.conf import settings
from django.db import models

from academics.models import Course


class Question(models.Model):
    class Type(models.TextChoices):
        MCQ = "MCQ", "Multiple choice"
        TRUE_FALSE = "TF", "True / false"
        SHORT = "SHORT", "Short answer"
        ESSAY = "ESSAY", "Essay"

    course = models.ForeignKey(Course, on_delete=models.CASCADE, related_name="questions")
    created_by = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.PROTECT)
    qtype = models.CharField(max_length=6, choices=Type.choices)
    text = models.TextField()
    marks = models.DecimalField(max_digits=5, decimal_places=2, default=1)
    topic = models.CharField(max_length=100, blank=True)
    difficulty = models.PositiveSmallIntegerField(default=2)  # 1 easy .. 3 hard

    def __str__(self):
        return self.text[:60]


class Option(models.Model):
    question = models.ForeignKey(
        Question, on_delete=models.CASCADE, related_name="options"
    )
    text = models.TextField()
    is_correct = models.BooleanField(default=False)  # NEVER sent to the device
    position = models.PositiveSmallIntegerField(default=0)

    class Meta:
        ordering = ["position", "id"]

    def __str__(self):
        return self.text[:60]


class Venue(models.Model):
    """A reusable exam location. Exams reference one venue."""

    name = models.CharField(max_length=150)
    latitude = models.FloatField()
    longitude = models.FloatField()
    radius_m = models.PositiveIntegerField(default=150)
    wifi_name = models.CharField(max_length=60, blank=True)
    is_active = models.BooleanField(default=True)

    def __str__(self):
        return self.name


class Exam(models.Model):
    class LocationMode(models.TextChoices):
        NONE = "NONE", "No location check"
        GEOFENCE = "GEOFENCE", "Geofence only"
        GEOFENCE_QR = "GEOFENCE_QR", "Geofence and QR code"

    class Status(models.TextChoices):
        DRAFT = "DRAFT", "Draft"
        PUBLISHED = "PUBLISHED", "Published"
        CLOSED = "CLOSED", "Closed"

    course = models.ForeignKey(Course, on_delete=models.CASCADE, related_name="exams")
    title = models.CharField(max_length=200)
    start_at = models.DateTimeField()
    end_at = models.DateTimeField()
    duration_minutes = models.PositiveIntegerField()
    venue = models.ForeignKey(
        Venue, on_delete=models.PROTECT, related_name="exams", null=True, blank=True
    )
    location_mode = models.CharField(
        max_length=12,
        choices=LocationMode.choices,
        default=LocationMode.GEOFENCE_QR,
    )
    # Derived per exam at publish time; only the salt is stored.
    key_salt = models.CharField(max_length=64, blank=True)
    package_version = models.PositiveIntegerField(default=0)
    package_sha256 = models.CharField(max_length=64, blank=True)
    published_at = models.DateTimeField(null=True, blank=True)
    grace_minutes = models.PositiveIntegerField(default=10)
    results_release_at = models.DateTimeField(null=True, blank=True)
    randomize = models.BooleanField(default=True)
    instructions = models.TextField(blank=True)
    status = models.CharField(
        max_length=10, choices=Status.choices, default=Status.DRAFT
    )

    class Meta:
        indexes = [models.Index(fields=["start_at"], name="idx_exam_start")]

    def __str__(self):
        return f"{self.course.code}: {self.title}"


class ExamQuestion(models.Model):
    exam = models.ForeignKey(Exam, on_delete=models.CASCADE, related_name="exam_questions")
    question = models.ForeignKey(Question, on_delete=models.PROTECT)
    position = models.PositiveSmallIntegerField()
    marks = models.DecimalField(max_digits=5, decimal_places=2)

    class Meta:
        ordering = ["position"]
        constraints = [
            models.UniqueConstraint(
                fields=["exam", "question"], name="uniq_exam_question"
            )
        ]

    def __str__(self):
        return f"{self.exam} / Q{self.position}"


class ExamSnapshot(models.Model):
    """Frozen exam content. Created at publish and never edited.

    Marking reads correctness flags from here, never from the live question
    bank, so later edits cannot change a published exam.
    """

    exam = models.ForeignKey(Exam, on_delete=models.CASCADE, related_name="snapshots")
    package_version = models.PositiveIntegerField()
    snapshot = models.JSONField()
    # The encrypted bytes handed to the app. Kept so the SHA-256 advertised at
    # publish time always matches what is served, even though AES-GCM uses a
    # fresh random nonce for every package.
    package = models.BinaryField(default=b"")
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        ordering = ["-created_at"]
        constraints = [
            models.UniqueConstraint(
                fields=["exam", "package_version"], name="uniq_snapshot_version"
            )
        ]
        indexes = [models.Index(fields=["exam"], name="idx_snapshot_exam")]

    def __str__(self):
        return f"{self.exam} v{self.package_version}"


class ExamInvigilator(models.Model):
    """Who may open the QR page for a given exam."""

    exam = models.ForeignKey(Exam, on_delete=models.CASCADE, related_name="invigilators")
    user = models.ForeignKey(
        settings.AUTH_USER_MODEL, on_delete=models.CASCADE, related_name="invigilated_exams"
    )
    venue = models.ForeignKey(
        Venue, on_delete=models.PROTECT, related_name="invigilations"
    )

    class Meta:
        constraints = [
            models.UniqueConstraint(
                fields=["exam", "user"], name="uniq_invigilator_per_exam"
            )
        ]

    def __str__(self):
        return f"{self.user} at {self.exam}"


class ExamSession(models.Model):
    class Status(models.TextChoices):
        IN_PROGRESS = "IN_PROGRESS", "In progress"
        SUBMITTED = "SUBMITTED", "Submitted"
        AUTO_SUBMITTED = "AUTO_SUBMITTED", "Auto submitted"

    id = models.UUIDField(primary_key=True, default=uuid.uuid4)  # generated on the phone
    exam = models.ForeignKey(Exam, on_delete=models.CASCADE, related_name="sessions")
    student = models.ForeignKey(
        settings.AUTH_USER_MODEL, on_delete=models.CASCADE, related_name="sessions"
    )
    device_id = models.CharField(max_length=100)
    seed = models.BigIntegerField(default=0)
    app_version = models.CharField(max_length=20, blank=True)
    package_version = models.PositiveIntegerField(default=0)
    started_at = models.DateTimeField()
    submitted_at = models.DateTimeField(null=True, blank=True)
    synced_at = models.DateTimeField(null=True, blank=True)  # server time of upload
    status = models.CharField(
        max_length=14, choices=Status.choices, default=Status.IN_PROGRESS
    )
    start_lat = models.FloatField(null=True, blank=True)
    start_lng = models.FloatField(null=True, blank=True)
    late = models.BooleanField(default=False)
    time_anomaly = models.BooleanField(default=False)
    extra_minutes = models.PositiveIntegerField(default=0)  # audited admin override

    class Meta:
        # One attempt per student per exam. This also indexes exam_id.
        constraints = [
            models.UniqueConstraint(
                fields=["exam", "student"], name="uniq_session_exam_student"
            )
        ]
        indexes = [models.Index(fields=["student"], name="idx_session_student")]

    def __str__(self):
        return f"{self.student} / {self.exam}"


class Answer(models.Model):
    session = models.ForeignKey(
        ExamSession, on_delete=models.CASCADE, related_name="answers"
    )
    question = models.ForeignKey(Question, on_delete=models.PROTECT)
    # Selected option IDs for MCQ/TF; free text lives in `text`.
    selection = models.JSONField(default=list, blank=True)
    text = models.TextField(blank=True)
    answered_at = models.DateTimeField(null=True, blank=True)
    revision = models.PositiveIntegerField(default=0)
    marks_awarded = models.DecimalField(
        max_digits=5, decimal_places=2, null=True, blank=True
    )

    class Meta:
        # Also indexes session_id.
        constraints = [
            models.UniqueConstraint(
                fields=["session", "question"], name="uniq_answer_session_question"
            )
        ]

    def __str__(self):
        return f"{self.session_id} / Q{self.question_id} rev{self.revision}"


class SessionEvent(models.Model):
    class Type(models.TextChoices):
        LOCATION_CHECK = "LOCATION_CHECK", "Location check"
        QR_SCANNED = "QR_SCANNED", "QR scanned"
        APP_BACKGROUND = "APP_BACKGROUND", "App backgrounded"
        APP_FOREGROUND = "APP_FOREGROUND", "App foregrounded"
        LEFT_AREA = "LEFT_AREA", "Left area"
        MOCK_LOCATION = "MOCK_LOCATION", "Mock location"
        NO_FIX = "NO_FIX", "No location fix"
        LOCATION_OVERRIDE = "LOCATION_OVERRIDE", "Location override"
        CLOCK_ANOMALY = "CLOCK_ANOMALY", "Clock anomaly"

    session = models.ForeignKey(
        ExamSession, on_delete=models.CASCADE, related_name="events"
    )
    # Client-assigned counter: UNIQUE(session, seq) makes re-uploads idempotent.
    seq = models.PositiveIntegerField()
    event_type = models.CharField(max_length=20, choices=Type.choices)
    lat = models.FloatField(null=True, blank=True)
    lng = models.FloatField(null=True, blank=True)
    accuracy_m = models.FloatField(null=True, blank=True)
    is_mock = models.BooleanField(default=False)
    inside_area = models.BooleanField(null=True, blank=True)
    occurred_at = models.DateTimeField()

    class Meta:
        # Also indexes session_id.
        constraints = [
            models.UniqueConstraint(
                fields=["session", "seq"], name="uniq_event_session_seq"
            )
        ]
        ordering = ["session", "seq"]

    def __str__(self):
        return f"{self.session_id} #{self.seq} {self.event_type}"


class Result(models.Model):
    session = models.OneToOneField(
        ExamSession, on_delete=models.CASCADE, related_name="result"
    )
    score = models.DecimalField(max_digits=6, decimal_places=2)
    total = models.DecimalField(max_digits=6, decimal_places=2)
    needs_manual_marking = models.BooleanField(default=False)
    released = models.BooleanField(default=False)
    graded_by = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.SET_NULL,
        null=True,
        blank=True,
        related_name="graded_results",
    )
    graded_at = models.DateTimeField(null=True, blank=True)
    released_at = models.DateTimeField(null=True, blank=True)

    def __str__(self):
        return f"{self.session} {self.score}/{self.total}"
