"""Excel and PDF exports for exam results and student activity."""

from decimal import Decimal, ROUND_HALF_UP
from io import BytesIO

from django.db.models import Count, Q
from django.utils import timezone
from django.utils.html import escape
from openpyxl import Workbook
from openpyxl.styles import Font, PatternFill
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4, landscape
from reportlab.lib.styles import getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle

from exams.models import ExamSession, Result, SessionEvent

RESULT_HEADERS = (
    "Student ID",
    "Student name",
    "Score",
    "Total",
    "Percentage",
    "Status",
    "Late",
)

ACTIVITY_EVENT_TYPES = (
    SessionEvent.Type.LEFT_AREA,
    SessionEvent.Type.APP_BACKGROUND,
    SessionEvent.Type.MOCK_LOCATION,
    SessionEvent.Type.LOCATION_OVERRIDE,
    SessionEvent.Type.NO_FIX,
)

ACTIVITY_HEADERS = (
    "Student ID",
    "Student name",
    "Start time",
    "Submit time",
    "Synced at",
    "Late",
    "Time anomaly",
    "LEFT_AREA",
    "APP_BACKGROUND",
    "MOCK_LOCATION",
    "LOCATION_OVERRIDE",
    "NO_FIX",
)


def student_identifier(student) -> str:
    return student.student_id or student.username


def student_name(student) -> str:
    return student.get_full_name().strip() or student.username


def percentage(score, total) -> Decimal:
    if not total:
        return Decimal("0.00")
    return (Decimal(score) / Decimal(total) * Decimal("100")).quantize(
        Decimal("0.01"), rounding=ROUND_HALF_UP
    )


def format_datetime(value) -> str:
    if value is None:
        return ""
    return timezone.localtime(value).strftime("%Y-%m-%d %H:%M:%S %Z")


def _yes_no(value) -> str:
    return "Yes" if value else "No"


def result_export_rows(exam) -> list[list]:
    results = (
        Result.objects.filter(session__exam=exam)
        .select_related("session", "session__student")
        .order_by(
            "session__student__student_id",
            "session__student__username",
            "session_id",
        )
    )
    rows = []
    for result in results:
        session = result.session
        student = session.student
        rows.append(
            [
                student_identifier(student),
                student_name(student),
                float(result.score),
                float(result.total),
                float(percentage(result.score, result.total)),
                session.get_status_display(),
                _yes_no(session.late),
            ]
        )
    return rows


def activity_export_rows(exam) -> list[list]:
    event_counts = {
        f"count_{event_type.lower()}": Count(
            "events", filter=Q(events__event_type=event_type)
        )
        for event_type in ACTIVITY_EVENT_TYPES
    }
    sessions = (
        ExamSession.objects.filter(exam=exam)
        .select_related("student")
        .annotate(**event_counts)
        .order_by(
            "student__student_id",
            "student__username",
            "id",
        )
    )
    rows = []
    for session in sessions:
        student = session.student
        rows.append(
            [
                student_identifier(student),
                student_name(student),
                format_datetime(session.started_at),
                format_datetime(session.submitted_at),
                format_datetime(session.synced_at),
                _yes_no(session.late),
                _yes_no(session.time_anomaly),
                getattr(session, "count_left_area"),
                getattr(session, "count_app_background"),
                getattr(session, "count_mock_location"),
                getattr(session, "count_location_override"),
                getattr(session, "count_no_fix"),
            ]
        )
    return rows


def _autosize_columns(worksheet) -> None:
    for column in worksheet.columns:
        max_length = max(
            (len(str(cell.value)) for cell in column if cell.value is not None),
            default=0,
        )
        worksheet.column_dimensions[column[0].column_letter].width = min(
            max(max_length + 2, 12), 40
        )


def _excel_bytes(sheet_title: str, headers, rows) -> bytes:
    workbook = Workbook()
    worksheet = workbook.active
    worksheet.title = sheet_title[:31]
    worksheet.append(list(headers))
    for row in rows:
        worksheet.append(row)

    header_fill = PatternFill("solid", fgColor="D9EAF7")
    for cell in worksheet[1]:
        cell.font = Font(bold=True)
        cell.fill = header_fill
    worksheet.freeze_panes = "A2"
    worksheet.auto_filter.ref = worksheet.dimensions
    _autosize_columns(worksheet)

    buffer = BytesIO()
    workbook.save(buffer)
    return buffer.getvalue()


def build_results_excel(exam) -> bytes:
    return _excel_bytes("Results", RESULT_HEADERS, result_export_rows(exam))


def build_activity_excel(exam) -> bytes:
    return _excel_bytes(
        "Activity", ACTIVITY_HEADERS, activity_export_rows(exam)
    )


def _pdf_bytes(title: str, headers, rows) -> bytes:
    buffer = BytesIO()
    document = SimpleDocTemplate(
        buffer,
        pagesize=landscape(A4),
        leftMargin=12 * mm,
        rightMargin=12 * mm,
        topMargin=12 * mm,
        bottomMargin=12 * mm,
        title=title,
    )
    styles = getSampleStyleSheet()
    story = [
        Paragraph(escape(title), styles["Title"]),
        Spacer(1, 4 * mm),
    ]
    data = [list(headers)] + [[str(value) for value in row] for row in rows]
    table = Table(data, repeatRows=1)
    table.setStyle(
        TableStyle(
            [
                ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#D9EAF7")),
                ("FONTNAME", (0, 0), (-1, 0), "Helvetica-Bold"),
                ("FONTSIZE", (0, 0), (-1, -1), 8),
                ("GRID", (0, 0), (-1, -1), 0.25, colors.grey),
                ("VALIGN", (0, 0), (-1, -1), "TOP"),
                ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, colors.HexColor("#F7F7F7")]),
            ]
        )
    )
    story.append(table)
    document.build(story)
    return buffer.getvalue()


def build_results_pdf(exam) -> bytes:
    title = f"Results: {exam.course.code} - {exam.title}"
    return _pdf_bytes(title, RESULT_HEADERS, result_export_rows(exam))
