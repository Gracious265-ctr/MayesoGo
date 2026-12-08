from django.core.exceptions import ValidationError
from django.core.files.uploadedfile import SimpleUploadedFile
from django.test import TestCase

from academics.models import Course, Enrollment
from academics.services.enrollment import enroll_students_from_csv
from accounts.models import User


class EnrollmentServiceTests(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )

    def upload(self, text, name="students.csv"):
        return SimpleUploadedFile(
            name, text.encode("utf-8"), content_type="text/csv"
        )

    def test_creates_students_and_enrollments(self):
        report = enroll_students_from_csv(
            self.course,
            self.upload(
                "student_id,first_name,last_name\n"
                "S001,Ada,Lovelace\n"
                "S002,Alan,Turing\n"
            ),
        )

        self.assertEqual(
            [student.student_id for student in report.created_students],
            ["S001", "S002"],
        )
        self.assertEqual(len(report.enrolled), 0)
        self.assertEqual(report.skipped, [])
        self.assertEqual(Enrollment.objects.filter(course=self.course).count(), 2)

        student = User.objects.get(student_id="S001")
        self.assertEqual(student.first_name, "Ada")
        self.assertEqual(student.role, User.Role.STUDENT)
        self.assertTrue(student.must_change_password)
        self.assertEqual(student.username, "student_S001")

    def test_generated_passwords_are_hashed_and_work(self):
        report = enroll_students_from_csv(
            self.course, self.upload("student_id,first_name,last_name\nS001,Ada,L\n")
        )
        credential = report.created_students[0]
        student = User.objects.get(student_id="S001")

        self.assertNotEqual(student.password, credential.password)
        self.assertTrue(student.check_password(credential.password))

    def test_existing_student_is_enrolled_without_a_password_reset(self):
        student = User.objects.create_user(
            username="old", student_id="S001", password="keep-me"
        )
        report = enroll_students_from_csv(
            self.course, self.upload("student_id,first_name,last_name\nS001,Ada,L\n")
        )

        self.assertEqual(report.created_students, [])
        self.assertEqual(report.enrolled, ["S001"])
        student.refresh_from_db()
        self.assertTrue(student.check_password("keep-me"))
        self.assertTrue(
            Enrollment.objects.filter(student=student, course=self.course).exists()
        )

    def test_running_twice_reports_already_enrolled(self):
        data = "student_id,first_name,last_name\nS001,Ada,L\n"
        enroll_students_from_csv(self.course, self.upload(data))
        report = enroll_students_from_csv(self.course, self.upload(data))

        self.assertEqual(report.created_students, [])
        self.assertEqual(report.skipped, [("S001", "already enrolled")])
        self.assertEqual(Enrollment.objects.count(), 1)

    def test_duplicate_rows_in_one_file_are_skipped(self):
        report = enroll_students_from_csv(
            self.course,
            self.upload(
                "student_id,first_name,last_name\n"
                "S001,Ada,L\n"
                "S001,Ada,L\n"
            ),
        )
        self.assertEqual(len(report.created_students), 1)
        self.assertEqual(report.skipped, [("S001", "already enrolled")])

    def test_non_student_user_is_skipped(self):
        User.objects.create_user(
            username="lect2", student_id="S001", role=User.Role.LECTURER
        )
        report = enroll_students_from_csv(
            self.course, self.upload("student_id,first_name,last_name\nS001,Ada,L\n")
        )
        self.assertEqual(report.created_students, [])
        self.assertEqual(
            report.skipped, [("S001", "existing user is not a student")]
        )

    def test_blank_student_id_is_reported(self):
        report = enroll_students_from_csv(
            self.course, self.upload("student_id,first_name,last_name\n,Ada,L\n")
        )
        self.assertEqual(report.skipped, [("row 2", "missing student_id")])

    def test_missing_columns_are_rejected(self):
        with self.assertRaises(ValidationError):
            enroll_students_from_csv(
                self.course, self.upload("student_id,first_name\nS001,Ada\n")
            )

    def test_non_utf8_file_is_rejected(self):
        upload = SimpleUploadedFile("students.csv", b"\xff\xfe\x00bad")
        with self.assertRaises(ValidationError):
            enroll_students_from_csv(self.course, upload)

    def test_unsafe_characters_are_removed_from_the_username(self):
        enroll_students_from_csv(
            self.course, self.upload("student_id,first_name,last_name\nS 01,Ada,L\n")
        )
        self.assertTrue(User.objects.filter(username="student_S_01").exists())

    def test_bom_and_extra_columns_are_tolerated(self):
        report = enroll_students_from_csv(
            self.course,
            self.upload("\ufeffstudent_id,first_name,last_name,notes\nS001,Ada,L,x\n"),
        )
        self.assertEqual(len(report.created_students), 1)
