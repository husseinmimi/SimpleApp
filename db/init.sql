-- Schema for the todo API (PostgreSQL 17).
--
-- The three applications do NOT create or migrate this table. It has to exist
-- before they start, otherwise they exit with an error.
--
-- Apply the file once to an empty database, for example:
--
--     psql -h <host> -U <user> -d <database> -f db/init.sql
--
-- It is idempotent: applying it a second time changes nothing.

CREATE TABLE IF NOT EXISTS todos (
    id         BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title      VARCHAR(200) NOT NULL CHECK (btrim(title) <> ''),
    done       BOOLEAN      NOT NULL DEFAULT FALSE,
    created_by VARCHAR(32)  NOT NULL,   -- which implementation wrote the row: python | java | go
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Three seed rows, inserted only while the table is still empty.
INSERT INTO todos (title, created_by)
SELECT seed.title, 'init.sql'
FROM (VALUES
    (1, 'Read the lab README'),
    (2, 'Write a Dockerfile for each service'),
    (3, 'Bring the stack up with Docker Compose')
) AS seed (position, title)
WHERE NOT EXISTS (SELECT 1 FROM todos)
ORDER BY seed.position;
