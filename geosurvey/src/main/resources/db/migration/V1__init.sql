-- GeoSurvey schema v1. Uses standard PostgreSQL types only.

CREATE TABLE users (
    username       TEXT PRIMARY KEY,
    password_hash  TEXT NOT NULL,
    role           TEXT NOT NULL CHECK (role IN ('VIEWER', 'SURVEYOR', 'ADMIN'))
);

CREATE TABLE surveys (
    id              UUID PRIMARY KEY,
    name            TEXT NOT NULL,
    project         TEXT NOT NULL,
    crs_epsg        INT  NOT NULL,
    rules           TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL CHECK (status IN ('PROCESSING', 'READY', 'FAILED')),
    created_at      TIMESTAMPTZ NOT NULL,
    created_by      TEXT NOT NULL,
    point_count     INT  NOT NULL DEFAULT 0,
    rejected_count  INT  NOT NULL DEFAULT 0,
    message         TEXT
);
CREATE INDEX surveys_created_idx ON surveys (created_at DESC);

CREATE TABLE survey_points (
    id         BIGSERIAL PRIMARY KEY,
    survey_id  UUID NOT NULL REFERENCES surveys (id) ON DELETE CASCADE,
    point_id   TEXT NOT NULL,
    code       TEXT NOT NULL,
    fix        TEXT NOT NULL,
    hrms       DOUBLE PRECISION,
    easting    DOUBLE PRECISION NOT NULL,
    northing   DOUBLE PRECISION NOT NULL,
    elevation  DOUBLE PRECISION NOT NULL
);
CREATE INDEX survey_points_survey_idx ON survey_points (survey_id, id);

CREATE TABLE validation_issues (
    id         BIGSERIAL PRIMARY KEY,
    survey_id  UUID NOT NULL REFERENCES surveys (id) ON DELETE CASCADE,
    point_id   TEXT NOT NULL,
    severity   TEXT NOT NULL CHECK (severity IN ('WARNING', 'ERROR')),
    rule       TEXT NOT NULL,
    message    TEXT NOT NULL
);
CREATE INDEX validation_issues_survey_idx ON validation_issues (survey_id, id);
