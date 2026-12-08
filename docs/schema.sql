-- MayesoGo PostgreSQL schema (Django will generate this from models.py; kept for reference)
CREATE TABLE users (
  id SERIAL PRIMARY KEY, username VARCHAR(150) UNIQUE NOT NULL, password VARCHAR(128) NOT NULL,
  first_name VARCHAR(150), last_name VARCHAR(150), email VARCHAR(254),
  role VARCHAR(10) NOT NULL DEFAULT 'STUDENT' CHECK (role IN ('STUDENT','LECTURER','ADMIN')),
  student_id VARCHAR(30) UNIQUE, phone VARCHAR(20), bound_device_id VARCHAR(100)
);
CREATE TABLE courses (
  id SERIAL PRIMARY KEY, code VARCHAR(20) UNIQUE NOT NULL, title VARCHAR(200) NOT NULL,
  lecturer_id INT NOT NULL REFERENCES users(id)
);
CREATE TABLE enrollments (
  id SERIAL PRIMARY KEY, student_id INT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  course_id INT NOT NULL REFERENCES courses(id) ON DELETE CASCADE, UNIQUE (student_id, course_id)
);
CREATE TABLE questions (
  id SERIAL PRIMARY KEY, course_id INT NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
  created_by_id INT NOT NULL REFERENCES users(id),
  qtype VARCHAR(6) NOT NULL CHECK (qtype IN ('MCQ','TF','SHORT','ESSAY')),
  text TEXT NOT NULL, marks NUMERIC(5,2) DEFAULT 1, topic VARCHAR(100), difficulty SMALLINT DEFAULT 2
);
CREATE TABLE options (
  id SERIAL PRIMARY KEY, question_id INT NOT NULL REFERENCES questions(id) ON DELETE CASCADE,
  text TEXT NOT NULL, is_correct BOOLEAN DEFAULT FALSE, position SMALLINT DEFAULT 0
);
CREATE TABLE exams (
  id SERIAL PRIMARY KEY, course_id INT NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
  title VARCHAR(200) NOT NULL, start_at TIMESTAMPTZ NOT NULL, end_at TIMESTAMPTZ NOT NULL,
  duration_minutes INT NOT NULL,
  location_mode VARCHAR(12) NOT NULL DEFAULT 'GEOFENCE_QR' CHECK (location_mode IN ('NONE','GEOFENCE','GEOFENCE_QR')),
  center_lat DOUBLE PRECISION, center_lng DOUBLE PRECISION, radius_m INT DEFAULT 150, wifi_name VARCHAR(60),
  unlock_key VARCHAR(64) NOT NULL, randomize BOOLEAN DEFAULT TRUE,
  status VARCHAR(10) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','PUBLISHED','CLOSED')),
  CHECK (end_at > start_at)
);
CREATE TABLE exam_questions (
  id SERIAL PRIMARY KEY, exam_id INT NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
  question_id INT NOT NULL REFERENCES questions(id), position SMALLINT NOT NULL,
  marks NUMERIC(5,2) NOT NULL, UNIQUE (exam_id, question_id)
);
CREATE TABLE exam_sessions (
  id UUID PRIMARY KEY, exam_id INT NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
  student_id INT NOT NULL REFERENCES users(id), device_id VARCHAR(100) NOT NULL,
  started_at TIMESTAMPTZ NOT NULL, submitted_at TIMESTAMPTZ, synced_at TIMESTAMPTZ,
  status VARCHAR(14) NOT NULL DEFAULT 'IN_PROGRESS' CHECK (status IN ('IN_PROGRESS','SUBMITTED','AUTO_SUBMITTED')),
  start_lat DOUBLE PRECISION, start_lng DOUBLE PRECISION, UNIQUE (exam_id, student_id)
);
CREATE TABLE answers (
  id SERIAL PRIMARY KEY, session_id UUID NOT NULL REFERENCES exam_sessions(id) ON DELETE CASCADE,
  question_id INT NOT NULL REFERENCES questions(id), response TEXT, saved_at TIMESTAMPTZ NOT NULL,
  marks_awarded NUMERIC(5,2), UNIQUE (session_id, question_id)
);
CREATE TABLE session_events (
  id SERIAL PRIMARY KEY, session_id UUID NOT NULL REFERENCES exam_sessions(id) ON DELETE CASCADE,
  event_type VARCHAR(16) NOT NULL, lat DOUBLE PRECISION, lng DOUBLE PRECISION, accuracy_m REAL,
  is_mock BOOLEAN DEFAULT FALSE, inside_area BOOLEAN, occurred_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE results (
  id SERIAL PRIMARY KEY, session_id UUID UNIQUE NOT NULL REFERENCES exam_sessions(id) ON DELETE CASCADE,
  score NUMERIC(6,2) NOT NULL, total NUMERIC(6,2) NOT NULL,
  needs_manual_marking BOOLEAN DEFAULT FALSE, released BOOLEAN DEFAULT FALSE
);
CREATE INDEX idx_sessions_exam ON exam_sessions(exam_id);
CREATE INDEX idx_events_session ON session_events(session_id);
CREATE INDEX idx_answers_session ON answers(session_id);
