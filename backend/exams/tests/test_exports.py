import uuid
from datetime import timedelta
from decimal import Decimal
from io import BytesIO

from django.test import TestCase
from django.urls import reverse
from django.utils import timezone
from openpyxl import load_workbook

from academics.models import Course
from accounts.models import User
from exams.models import (
    Exam,
    ExamSession,
    Result,
    SessionEvent,
    Venue,
)
from exams.services.exports import (
    ACTIVITY_HEADERS,
    RESULT_HEADERS,
    activity_export_rows,
    build_activity_excel,
    build_results_excel,
    build_results_pdf,
    format_datetime,
    result_export_rows,
)


class ExportServiceTests(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", password="x", role=User.Role.LECTURER
        )
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
        self.alice = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            first_name="Alice",
            last_name="Banda",
            role=User.Role.STUDENT,
        )
        self.bob = User.objects.create_user(
            username="student_S002",
            student_id="S002",
            first_name="Bob",
            last_name="Phiri",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
        )
        self.now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=self.now - timedelta(hours=3),
            end_at=self.now + timedelta(hours=1),
            duration_minutes=60,
            venue=self.venue,
        )
        self.other_exam = Exam.objects.create(
            course=self.course,
            title="Final",
            start_at=self.now + timedelta(days=1),
            end_at=self.now + timedelta(days=1, hours=2),
            duration_minutes=60,
            venue=self.venue,
        )

        self.alice_session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.exam,
            student=self.alice,
            device_id="device-1",
            started_at=self.now - timedelta(hours=2),
            submitted_at=self.now - timedelta(hours=1),
            synced_at=self.now - timedelta(minutes=55),
            status=ExamSession.Status.SUBMITTED,
            late=True,
            time_anomaly=False,
        )
        self.bob_session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.exam,
            student=self.bob,
            device_id="device-2",
            started_at=self.now - timedelta(hours=3),
            status=ExamSession.Status.AUTO_SUBMITTED,
            late=False,
            time_anomaly=True,
        )
        self.alice_result = Result.objects.create(
            session=self.alice_session,
            score=Decimal("5.00"),
            total=Decimal("10.00"),
        )
        self.bob_result = Result.objects.create(
            session=self.bob_session,
            score=Decimal("3.00"),
            total=Decimal("4.00"),
        )

        event_types = [
            SessionEvent.Type.LEFT_AREA,
            SessionEvent.Type.LEFT_AREA,
            SessionEvent.Type.APP_BACKGROUND,
            SessionEvent.Type.MOCK_LOCATION,
            SessionEvent.Type.LOCATION_OVERRIDE,
            SessionEvent.Type.NO_FIX,
            SessionEvent.Type.LOCATION_CHECK,
            SessionEvent.Type.QR_SCANNED,
        ]
        for seq, event_type in enumerate(event_types, start=1):
            SessionEvent.objects.create(
                session=self.alice_session,
                seq=seq,
                event_type=event_type,
                occurred_at=self.now,
            )

        other_session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.other_exam,
            student=self.alice,
            device_id="device-1",
            started_at=self.now,
            status=ExamSession.Status.SUBMITTED,
        )
        SessionEvent.objects.create(
            session=other_session,
            seq=1,
            event_type=SessionEvent.Type.LEFT_AREA,
            occurred_at=self.now,
        )

    def test_result_rows_are_ordered_and_include_percentage_and_flags(self):
        rows = result_export_rows(self.exam)

        self.assertEqual(len(rows), 2)
        self.assertEqual(rows[0][0], "S001")
        self.assertEqual(rows[0][1], "Alice Banda")
        self.assertEqual(rows[0][2:5], [5.0, 10.0, 50.0])
        self.assertEqual(rows[0][5], "Submitted")
        self.assertEqual(rows[0][6], "Yes")
        self.assertEqual(rows[1][0], "S002")
        self.assertEqual(rows[1][1], "Bob Phiri")
        self.assertEqual(rows[1][2:5], [3.0, 4.0, 75.0])
        self.assertEqual(rows[1][5], "Auto submitted")
        self.assertEqual(rows[1][6], "No")

    def test_results_excel_has_header_and_one_row_per_result(self):
        workbook = load_workbook(BytesIO(build_results_excel(self.exam)))
        worksheet = workbook.active

        self.assertEqual(worksheet.max_row, 3)
        self.assertEqual(
            [cell.value for cell in worksheet[1]], list(RESULT_HEADERS)
        )
        self.assertEqual(worksheet["A2"].value, "S001")
        self.assertEqual(worksheet["C2"].value, 5.0)
        self.assertEqual(worksheet["E2"].value, 50.0)
        self.assertEqual(worksheet["G2"].value, "Yes")
        self.assertEqual(worksheet["A3"].value, "S002")
        self.assertEqual(worksheet["E3"].value, 75.0)

    def test_results_pdf_is_generated(self):
        content = build_results_pdf(self.exam)

        self.assertTrue(content.startswith(b"%PDF"))
        self.assertGreater(len(content), 1000)

    def test_activity_rows_count_requested_events_for_the_exam(self):
        rows = activity_export_rows(self.exam)

        self.assertEqual(len(rows), 2)
        alice = dict(zip(ACTIVITY_HEADERS, rows[0]))
        bob = dict(zip(ACTIVITY_HEADERS, rows[1]))

        self.assertEqual(alice["Student ID"], "S001")
        self.assertEqual(alice["Student name"], "Alice Banda")
        self.assertEqual(
            alice["Start time"], format_datetime(self.alice_session.started_at)
        )
        self.assertEqual(
            alice["Submit time"],
            format_datetime(self.alice_session.submitted_at),
        )
        self.assertEqual(
            alice["Synced at"], format_datetime(self.alice_session.synced_at)
        )
        self.assertEqual(alice["Late"], "Yes")
        self.assertEqual(alice["Time anomaly"], "No")
        self.assertEqual(alice["LEFT_AREA"], 2)
        self.assertEqual(alice["APP_BACKGROUND"], 1)
        self.assertEqual(alice["MOCK_LOCATION"], 1)
        self.assertEqual(alice["LOCATION_OVERRIDE"], 1)
        self.assertEqual(alice["NO_FIX"], 1)
        self.assertNotIn("LOCATION_CHECK", alice)

        self.assertEqual(bob["Student ID"], "S002")
        self.assertEqual(bob["Submit time"], "")
        self.assertEqual(bob["Synced at"], "")
        self.assertEqual(bob["Time anomaly"], "Yes")
        for column in (
            "LEFT_AREA",
            "APP_BACKGROUND",
            "MOCK_LOCATION",
            "LOCATION_OVERRIDE",
            "NO_FIX",
        ):
            self.assertEqual(bob[column], 0)

    def test_activity_excel_has_header_and_one_row_per_student(self):
        workbook = load_workbook(BytesIO(build_activity_excel(self.exam)))
        worksheet = workbook.active

        self.assertEqual(worksheet.max_row, 3)
        self.assertEqual(
            [cell.value for cell in worksheet[1]], list(ACTIVITY_HEADERS)
        )
        values = {
            header: worksheet.cell(row=2, column=column).value
            for column, header in enumerate(ACTIVITY_HEADERS, start=1)
        }
        self.assertEqual(values["LEFT_AREA"], 2)
        self.assertEqual(values["APP_BACKGROUND"], 1)
        self.assertEqual(values["MOCK_LOCATION"], 1)
        self.assertEqual(values["LOCATION_OVERRIDE"], 1)
        self.assertEqual(values["NO_FIX"], 1)

    def run_export_action(self, action, exams, *, follow=False):
        return self.client.post(
            reverse("admin:exams_exam_changelist"),
            {
                "action": action,
                "_selected_action": [str(exam.pk) for exam in exams],
            },
            follow=follow,
        )

    def test_admin_exports_results_excel(self):
        self.client.force_login(self.admin)

        response = self.run_export_action("export_results_excel", [self.exam])

        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            response["Content-Type"],
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        )
        self.assertIn(".xlsx", response["Content-Disposition"])
        workbook = load_workbook(BytesIO(response.content))
        self.assertEqual(workbook.active.max_row, 3)

    def test_admin_exports_results_pdf(self):
        self.client.force_login(self.admin)

        response = self.run_export_action("export_results_pdf", [self.exam])

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response["Content-Type"], "application/pdf")
        self.assertIn(".pdf", response["Content-Disposition"])
        self.assertTrue(response.content.startswith(b"%PDF"))

    def test_admin_exports_activity_excel(self):
        self.client.force_login(self.admin)

        response = self.run_export_action("export_activity_excel", [self.exam])

        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            response["Content-Type"],
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        )
        self.assertIn("activity", response["Content-Disposition"])
        workbook = load_workbook(BytesIO(response.content))
        self.assertEqual(workbook.active.max_row, 3)
        self.assertEqual(workbook.active["H2"].value, 2)

    def test_admin_export_requires_exactly_one_exam(self):
        self.client.force_login(self.admin)

        response = self.run_export_action(
            "export_results_excel",
            [self.exam, self.other_exam],
            follow=True,
        )

        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "Select exactly one exam to export.")
