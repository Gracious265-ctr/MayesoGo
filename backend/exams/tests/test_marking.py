import uuid
from datetime import timedelta
from decimal import Decimal

from django.test import TestCase
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import (
    Answer,
    Exam,
    ExamQuestion,
    ExamSession,
    Option,
    Question,
    Result,
    Venue,
)
from exams.services.marking import MarkingError, mark_session, written_answers
from exams.services.publishing import publish_exam


class MarkingTestCase(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now - timedelta(hours=1),
            end_at=now + timedelta(hours=1),
            duration_minutes=30,
            grace_minutes=5,
            venue=self.venue,
        )

        self.mcq = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="2 + 2 = ?",
        )
        self.mcq_correct = Option.objects.create(
            question=self.mcq, text="4", is_correct=True, position=0
        )
        self.mcq_wrong = Option.objects.create(
            question=self.mcq, text="5", is_correct=False, position=1
        )
        self.tf = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.TRUE_FALSE,
            text="The sky is blue.",
        )
        self.tf_true = Option.objects.create(
            question=self.tf, text="True", is_correct=True, position=0
        )
        self.tf_false = Option.objects.create(
            question=self.tf, text="False", is_correct=False, position=1
        )
        self.multi = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="Pick the even numbers.",
        )
        self.multi_a = Option.objects.create(
            question=self.multi, text="2", is_correct=True, position=0
        )
        self.multi_b = Option.objects.create(
            question=self.multi, text="4", is_correct=True, position=1
        )
        self.multi_c = Option.objects.create(
            question=self.multi, text="5", is_correct=False, position=2
        )
        self.short = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.SHORT,
            text="Explain mitosis.",
        )
        self.essay = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.ESSAY,
            text="Discuss the water cycle.",
        )

        for position, (question, marks) in enumerate(
            (
                (self.mcq, "2.00"),
                (self.tf, "1.00"),
                (self.multi, "3.00"),
                (self.short, "4.00"),
                (self.essay, "5.00"),
            ),
            start=1,
        ):
            ExamQuestion.objects.create(
                exam=self.exam,
                question=question,
                position=position,
                marks=marks,
            )

        publish_exam(self.exam, actor=self.lecturer)
        self.exam.refresh_from_db()
        self.session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.exam,
            student=self.student,
            device_id="device-1",
            package_version=self.exam.package_version,
            started_at=now,
            submitted_at=now,
            status=ExamSession.Status.SUBMITTED,
        )

    def answer(self, question, *, selection=None, text="", revision=1):
        return Answer.objects.create(
            session=self.session,
            question=question,
            selection=selection or [],
            text=text,
            revision=revision,
        )

    def mark(self, **kwargs):
        return mark_session(self.session, **kwargs)


class ObjectiveMarkingTests(MarkingTestCase):
    def test_all_objective_answers_correct(self):
        self.answer(self.mcq, selection=[self.mcq_correct.pk])
        self.answer(self.tf, selection=[self.tf_true.pk])
        self.answer(self.multi, selection=[self.multi_a.pk, self.multi_b.pk])

        result = self.mark()

        self.assertEqual(result.score, Decimal("6.00"))
        self.assertEqual(result.total, Decimal("15.00"))
        self.assertFalse(result.needs_manual_marking)
        self.assertEqual(
            Answer.objects.get(question=self.mcq).marks_awarded,
            Decimal("2.00"),
        )
        self.assertEqual(
            Answer.objects.get(question=self.multi).marks_awarded,
            Decimal("3.00"),
        )

    def test_all_objective_answers_wrong(self):
        self.answer(self.mcq, selection=[self.mcq_wrong.pk])
        self.answer(self.tf, selection=[self.tf_false.pk])
        self.answer(self.multi, selection=[self.multi_c.pk])

        result = self.mark()

        self.assertEqual(result.score, Decimal("0.00"))
        for question in (self.mcq, self.tf, self.multi):
            self.assertEqual(
                Answer.objects.get(question=question).marks_awarded,
                Decimal("0.00"),
            )

    def test_multi_select_is_exact_match_only(self):
        answer = self.answer(self.multi, selection=[self.multi_a.pk])
        result = self.mark()
        self.assertEqual(result.score, Decimal("0.00"))
        answer.refresh_from_db()
        self.assertEqual(answer.marks_awarded, Decimal("0.00"))

        answer.selection = [self.multi_a.pk, self.multi_b.pk]
        answer.save(update_fields=["selection"])
        result = self.mark()
        self.assertEqual(result.score, Decimal("3.00"))

        answer.selection = [self.multi_a.pk, self.multi_b.pk, self.multi_c.pk]
        answer.save(update_fields=["selection"])
        result = self.mark()
        self.assertEqual(result.score, Decimal("0.00"))

    def test_unanswered_questions_score_zero(self):
        result = self.mark()

        self.assertEqual(result.score, Decimal("0.00"))
        self.assertEqual(result.total, Decimal("15.00"))
        self.assertFalse(result.needs_manual_marking)
        self.assertFalse(Answer.objects.exists())

    def test_marking_reads_the_snapshot_not_the_live_bank(self):
        self.answer(self.mcq, selection=[self.mcq_correct.pk])
        self.mcq_correct.is_correct = False
        self.mcq_correct.save(update_fields=["is_correct"])
        self.mcq_wrong.is_correct = True
        self.mcq_wrong.save(update_fields=["is_correct"])

        result = self.mark()

        self.assertEqual(result.score, Decimal("2.00"))

    def test_total_comes_from_the_snapshot_marks(self):
        ExamQuestion.objects.filter(exam=self.exam).update(marks="100.00")

        result = self.mark()

        self.assertEqual(result.total, Decimal("15.00"))


class WrittenMarkingTests(MarkingTestCase):
    def setUp(self):
        super().setUp()
        self.answer(self.mcq, selection=[self.mcq_correct.pk])
        self.short_answer = self.answer(self.short, text="Cells divide.")
        self.essay_answer = self.answer(self.essay, text="Water evaporates.")

    def test_written_answers_are_left_for_manual_marking(self):
        result = self.mark()

        self.assertEqual(result.score, Decimal("2.00"))
        self.assertTrue(result.needs_manual_marking)
        self.assertIsNone(self.short_answer.marks_awarded)
        self.assertEqual(
            [answer.pk for answer, _ in written_answers(self.session)],
            [self.short_answer.pk, self.essay_answer.pk],
        )

    def test_manual_marks_recalculate_the_result_and_record_the_grader(self):
        self.mark()
        self.short_answer.marks_awarded = Decimal("3.00")
        self.short_answer.save(update_fields=["marks_awarded"])
        self.essay_answer.marks_awarded = Decimal("4.00")
        self.essay_answer.save(update_fields=["marks_awarded"])

        result = self.mark(
            graded_by=self.lecturer, graded_at=timezone.now()
        )

        self.assertEqual(result.score, Decimal("9.00"))
        self.assertFalse(result.needs_manual_marking)
        self.assertEqual(result.graded_by, self.lecturer)
        self.assertIsNotNone(result.graded_at)

    def test_manual_marks_survive_another_automatic_mark(self):
        self.short_answer.marks_awarded = Decimal("3.00")
        self.short_answer.save(update_fields=["marks_awarded"])
        self.mark()
        self.essay_answer.marks_awarded = Decimal("4.00")
        self.essay_answer.save(update_fields=["marks_awarded"])

        result = self.mark()

        self.assertEqual(result.score, Decimal("9.00"))
        self.short_answer.refresh_from_db()
        self.assertEqual(self.short_answer.marks_awarded, Decimal("3.00"))

    def test_unmarked_written_answer_keeps_needs_manual_marking(self):
        self.short_answer.marks_awarded = Decimal("3.00")
        self.short_answer.save(update_fields=["marks_awarded"])

        result = self.mark()

        self.assertTrue(result.needs_manual_marking)
        self.assertEqual(result.score, Decimal("5.00"))

    def test_releasing_is_preserved_when_the_result_is_recalculated(self):
        result = self.mark()
        result.released = True
        result.released_at = timezone.now()
        result.save(update_fields=["released", "released_at"])

        result = self.mark()

        self.assertTrue(result.released)
        self.assertIsNotNone(result.released_at)


class MarkingGuardTests(MarkingTestCase):
    def test_in_progress_sessions_cannot_be_marked(self):
        self.session.status = ExamSession.Status.IN_PROGRESS
        self.session.save(update_fields=["status"])

        with self.assertRaises(MarkingError):
            self.mark()

    def test_missing_snapshot_version_is_rejected(self):
        self.session.package_version = 99
        self.session.save(update_fields=["package_version"])

        with self.assertRaises(MarkingError):
            self.mark()

    def test_marking_creates_one_result_and_updates_it(self):
        self.mark()
        self.mark()

        self.assertEqual(Result.objects.filter(session=self.session).count(), 1)
