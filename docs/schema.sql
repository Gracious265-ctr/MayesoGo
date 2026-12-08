-- MayesoGo PostgreSQL reference schema.
--
-- Django generates the real schema from the models; this file mirrors it for
-- review. Apply migrations, never this file. Table and constraint names match
-- Django's defaults so the two can be compared.
--
-- Time zone: store UTC (TIMESTAMPTZ); display Africa/Blantyre.

-- ---------------------------------------------------------------------------
-- accounts
-- ---------------------------------------------------------------------------

CREATE TABLE accounts_user (
  id BIGSERIAL PRIMARY KEY,
  password VARCHAR(128) NOT NULL,
  last_login TIMESTAMPTZ,
  is_superuser BOOLEAN NOT NULL DEFAULT FALSE,
  username VARCHAR(150) NOT NULL UNIQUE,
  first_name VARCHAR(150) NOT NULL DEFAULT '',
  last_name VARCHAR(150) NOT NULL DEFAULT '',
  email VARCHAR(254) NOT NULL DEFAULT '',
  is_staff BOOLEAN NOT NULL DEFAULT FALSE,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  date_joined TIMESTAMPTZ NOT NULL,
  role VARCHAR(10) NOT NULL DEFAULT 'STUDENT'
    CHECK (role IN ('STUDENT', 'LECTURER', 'ADMIN')),
  student_id VARCHAR(30) UNIQUE,
  phone VARCHAR(20) NOT NULL DEFAULT '',
  must_change_password BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE accounts_device (
  id BIGSERIAL PRIMARY KEY,
  user_id BIGINT NOT NULL REFERENCES accounts_user(id) ON DELETE CASCADE,
  device_id VARCHAR(100) NOT NULL,
  label VARCHAR(100) NOT NULL DEFAULT '',
  approved BOOLEAN NOT NULL DEFAULT FALSE,
  first_seen_at TIMESTAMPTZ NOT NULL,
  last_seen_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT uniq_device_per_user UNIQUE (user_id, device_id)
);
CREATE INDEX idx_device_user ON accounts_device (user_id);

CREATE TABLE accounts_auditlog (
  id BIGSERIAL PRIMARY KEY,
  actor_id BIGINT REFERENCES accounts_user(id) ON DELETE SET NULL,
  action VARCHAR(50) NOT NULL,
  target_type VARCHAR(50) NOT NULL,
  target_id VARCHAR(100) NOT NULL DEFAULT '',
  detail JSONB NOT NULL DEFAULT '{}',
  at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_audit_target ON accounts_auditlog (target_type, target_id);
CREATE INDEX idx_audit_at ON accounts_auditlog (at);

-- ---------------------------------------------------------------------------
-- academics
-- ---------------------------------------------------------------------------

CREATE TABLE academics_course (
  id BIGSERIAL PRIMARY KEY,
  code VARCHAR(20) NOT NULL UNIQUE,
  title VARCHAR(200) NOT NULL,
  lecturer_id BIGINT NOT NULL REFERENCES accounts_user(id) ON DELETE RESTRICT
);

CREATE TABLE academics_enrollment (
  id BIGSERIAL PRIMARY KEY,
  student_id BIGINT NOT NULL REFERENCES accounts_user(id) ON DELETE CASCADE,
  course_id BIGINT NOT NULL REFERENCES academics_course(id) ON DELETE CASCADE,
  CONSTRAINT uniq_enrollment_student_course UNIQUE (student_id, course_id)
);

-- ---------------------------------------------------------------------------
-- exams
-- ---------------------------------------------------------------------------

CREATE TABLE exams_question (
  id BIGSERIAL PRIMARY KEY,
  course_id BIGINT NOT NULL REFERENCES academics_course(id) ON DELETE CASCADE,
  created_by_id BIGINT NOT NULL REFERENCES accounts_user(id) ON DELETE RESTRICT,
  qtype VARCHAR(6) NOT NULL CHECK (qtype IN ('MCQ', 'TF', 'SHORT', 'ESSAY')),
  text TEXT NOT NULL,
  marks NUMERIC(5, 2) NOT NULL,
  topic VARCHAR(100) NOT NULL DEFAULT '',
  difficulty SMALLINT NOT NULL DEFAULT 2
);

CREATE TABLE exams_option (
  id BIGSERIAL PRIMARY KEY,
  question_id BIGINT NOT NULL REFERENCES exams_question(id) ON DELETE CASCADE,
  text TEXT NOT NULL,
  is_correct BOOLEAN NOT NULL DEFAULT FALSE,  -- server only; never sent
  position SMALLINT NOT NULL DEFAULT 0
);

CREATE TABLE exams_venue (
  id BIGSERIAL PRIMARY KEY,
  name VARCHAR(150) NOT NULL,
  latitude DOUBLE PRECISION NOT NULL,
  longitude DOUBLE PRECISION NOT NULL,
  radius_m INTEGER NOT NULL DEFAULT 150,
  wifi_name VARCHAR(60) NOT NULL DEFAULT '',
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE exams_exam (
  id BIGSERIAL PRIMARY KEY,
  course_id BIGINT NOT NULL REFERENCES academics_course(id) ON DELETE CASCADE,
  title VARCHAR(200) NOT NULL,
  start_at TIMESTAMPTZ NOT NULL,
  end_at TIMESTAMPTZ NOT NULL,
  duration_minutes INTEGER NOT NULL,
  venue_id BIGINT REFERENCES exams_venue(id) ON DELETE RESTRICT,
  location_mode VARCHAR(12) NOT NULL DEFAULT 'GEOFENCE_QR'
    CHECK (location_mode IN ('NONE', 'GEOFENCE', 'GEOFENCE_QR')),
  key_salt VARCHAR(64) NOT NULL DEFAULT '',
  package_version INTEGER NOT NULL DEFAULT 0,
  package_sha256 VARCHAR(64) NOT NULL DEFAULT '',
  published_at TIMESTAMPTZ,
  grace_minutes INTEGER NOT NULL DEFAULT 10,
  results_release_at TIMESTAMPTZ,
  randomize BOOLEAN NOT NULL DEFAULT TRUE,
  instructions TEXT NOT NULL DEFAULT '',
  status VARCHAR(10) NOT NULL DEFAULT 'DRAFT'
    CHECK (status IN ('DRAFT', 'PUBLISHED', 'CLOSED'))
);
CREATE INDEX idx_exam_start ON exams_exam (start_at);

CREATE TABLE exams_examquestion (
  id BIGSERIAL PRIMARY KEY,
  exam_id BIGINT NOT NULL REFERENCES exams_exam(id) ON DELETE CASCADE,
  question_id BIGINT NOT NULL REFERENCES exams_question(id) ON DELETE RESTRICT,
  position SMALLINT NOT NULL,
  marks NUMERIC(5, 2) NOT NULL,
  CONSTRAINT uniq_exam_question UNIQUE (exam_id, question_id)
);

CREATE TABLE exams_examsnapshot (
  id BIGSERIAL PRIMARY KEY,
  exam_id BIGINT NOT NULL REFERENCES exams_exam(id) ON DELETE CASCADE,
  package_version INTEGER NOT NULL,
  snapshot JSONB NOT NULL,
  package BYTEA NOT NULL,  -- encrypted bytes served to the app
  created_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT uniq_snapshot_version UNIQUE (exam_id, package_version)
);
CREATE INDEX idx_snapshot_exam ON exams_examsnapshot (exam_id);

CREATE TABLE exams_examinvigilator (
  id BIGSERIAL PRIMARY KEY,
  exam_id BIGINT NOT NULL REFERENCES exams_exam(id) ON DELETE CASCADE,
  user_id BIGINT NOT NULL REFERENCES accounts_user(id) ON DELETE CASCADE,
  venue_id BIGINT NOT NULL REFERENCES exams_venue(id) ON DELETE RESTRICT,
  CONSTRAINT uniq_invigilator_per_exam UNIQUE (exam_id, user_id)
);

CREATE TABLE exams_examsession (
  id UUID PRIMARY KEY,
  exam_id BIGINT NOT NULL REFERENCES exams_exam(id) ON DELETE CASCADE,
  student_id BIGINT NOT NULL REFERENCES accounts_user(id) ON DELETE CASCADE,
  device_id VARCHAR(100) NOT NULL,
  seed BIGINT NOT NULL DEFAULT 0,
  app_version VARCHAR(20) NOT NULL DEFAULT '',
  package_version INTEGER NOT NULL DEFAULT 0,
  started_at TIMESTAMPTZ NOT NULL,
  submitted_at TIMESTAMPTZ,
  synced_at TIMESTAMPTZ,
  status VARCHAR(14) NOT NULL DEFAULT 'IN_PROGRESS'
    CHECK (status IN ('IN_PROGRESS', 'SUBMITTED', 'AUTO_SUBMITTED')),
  start_lat DOUBLE PRECISION,
  start_lng DOUBLE PRECISION,
  late BOOLEAN NOT NULL DEFAULT FALSE,
  time_anomaly BOOLEAN NOT NULL DEFAULT FALSE,
  extra_minutes INTEGER NOT NULL DEFAULT 0,
  CONSTRAINT uniq_session_exam_student UNIQUE (exam_id, student_id)
);
CREATE INDEX idx_session_student ON exams_examsession (student_id);

CREATE TABLE exams_answer (
  id BIGSERIAL PRIMARY KEY,
  session_id UUID NOT NULL REFERENCES exams_examsession(id) ON DELETE CASCADE,
  question_id BIGINT NOT NULL REFERENCES exams_question(id) ON DELETE RESTRICT,
  selection JSONB NOT NULL DEFAULT '[]',   -- list of option IDs
  text TEXT NOT NULL DEFAULT '',
  answered_at TIMESTAMPTZ,
  revision INTEGER NOT NULL DEFAULT 0,
  marks_awarded NUMERIC(5, 2),
  CONSTRAINT uniq_answer_session_question UNIQUE (session_id, question_id)
);

CREATE TABLE exams_sessionevent (
  id BIGSERIAL PRIMARY KEY,
  session_id UUID NOT NULL REFERENCES exams_examsession(id) ON DELETE CASCADE,
  seq INTEGER NOT NULL,
  event_type VARCHAR(20) NOT NULL CHECK (event_type IN (
    'LOCATION_CHECK', 'QR_SCANNED', 'APP_BACKGROUND', 'APP_FOREGROUND',
    'LEFT_AREA', 'MOCK_LOCATION', 'NO_FIX', 'LOCATION_OVERRIDE',
    'CLOCK_ANOMALY'
  )),
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  accuracy_m DOUBLE PRECISION,
  is_mock BOOLEAN NOT NULL DEFAULT FALSE,
  inside_area BOOLEAN,
  occurred_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT uniq_event_session_seq UNIQUE (session_id, seq)
);

CREATE TABLE exams_result (
  id BIGSERIAL PRIMARY KEY,
  session_id UUID NOT NULL UNIQUE REFERENCES exams_examsession(id) ON DELETE CASCADE,
  score NUMERIC(6, 2) NOT NULL,
  total NUMERIC(6, 2) NOT NULL,
  needs_manual_marking BOOLEAN NOT NULL DEFAULT FALSE,
  released BOOLEAN NOT NULL DEFAULT FALSE,
  graded_by_id BIGINT REFERENCES accounts_user(id) ON DELETE SET NULL,
  graded_at TIMESTAMPTZ,
  released_at TIMESTAMPTZ
);
