-- Organizer registrations. One current (non-removed) registration per Keycloak subject and per
-- document; removal keeps the row because events and audit records reference it.
CREATE TABLE iam_organizers (
 id uuid PRIMARY KEY,
 subject_id text NOT NULL,
 username text NOT NULL,
 display_name text NOT NULL CHECK (length(display_name) BETWEEN 2 AND 120),
 document text NOT NULL CHECK (document ~ '^([0-9]{11}|[0-9]{14})$'),
 contact_email text NOT NULL,
 phone text,
 status text NOT NULL CHECK (status IN ('ACTIVE','SUSPENDED','REMOVED')),
 status_reason text,
 version bigint NOT NULL CHECK (version > 0),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 created_by text NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_by text NOT NULL
);
CREATE UNIQUE INDEX iam_organizers_current_subject ON iam_organizers(subject_id) WHERE status <> 'REMOVED';
CREATE UNIQUE INDEX iam_organizers_current_document ON iam_organizers(document) WHERE status <> 'REMOVED';
CREATE INDEX iam_organizers_listing ON iam_organizers(status, lower(display_name));

-- Account decisions taken by the Admin; Keycloak enforces them through iam_provider_sync.
CREATE TABLE iam_accounts (
 subject_id text PRIMARY KEY,
 username text NOT NULL,
 blocked boolean NOT NULL,
 reason text,
 version bigint NOT NULL CHECK (version >= 0),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_by text NOT NULL
);

-- Desired identity-provider state. The worker applies the latest version outside SQL
-- transactions; applied_version records which decision already reached Keycloak.
CREATE TABLE iam_provider_sync (
 subject_id text NOT NULL,
 attribute text NOT NULL CHECK (attribute IN ('ROLE_ORGANIZADOR','ENABLED')),
 desired boolean NOT NULL,
 version bigint NOT NULL CHECK (version > 0),
 applied_version bigint NOT NULL DEFAULT 0 CHECK (applied_version >= 0),
 attempts int NOT NULL DEFAULT 0,
 next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 lease_until timestamptz,
 last_error text,
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY (subject_id, attribute)
);
CREATE INDEX iam_provider_sync_due ON iam_provider_sync(next_attempt_at) WHERE applied_version < version;

-- Credential and governance audit: append-only, each row sealed with HMAC-SHA256 over the
-- previous seal. The key stays in IAM configuration, never in the database.
CREATE TABLE iam_audit (
 seq bigserial PRIMARY KEY,
 id uuid NOT NULL UNIQUE,
 occurred_at timestamptz NOT NULL,
 recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 source text NOT NULL CHECK (source IN ('IAM','KEYCLOAK')),
 action text NOT NULL,
 outcome text NOT NULL CHECK (outcome IN ('SUCCESS','FAILURE')),
 actor_id text,
 actor_name text,
 subject_id text,
 subject_name text,
 target_type text,
 target_id text,
 ip_address text,
 user_agent text,
 reason text,
 details text NOT NULL,
 source_event_id text UNIQUE,
 previous_hash text NOT NULL CHECK (previous_hash ~ '^[0-9a-f]{64}$'),
 hash text NOT NULL UNIQUE CHECK (hash ~ '^[0-9a-f]{64}$')
);
CREATE INDEX iam_audit_recent ON iam_audit(occurred_at DESC, seq DESC);
CREATE INDEX iam_audit_subject ON iam_audit(subject_id, occurred_at DESC);
CREATE INDEX iam_audit_actor ON iam_audit(actor_id, occurred_at DESC);
CREATE INDEX iam_audit_action ON iam_audit(action, occurred_at DESC);

CREATE TABLE iam_audit_head (
 id smallint PRIMARY KEY CHECK (id = 1),
 last_seq bigint NOT NULL,
 last_hash text NOT NULL CHECK (last_hash ~ '^[0-9a-f]{64}$')
);
INSERT INTO iam_audit_head(id, last_seq, last_hash) VALUES (1, 0, repeat('0', 64));

CREATE FUNCTION iam_audit_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'iam_audit aceita somente inclusão (% recusado)', TG_OP
    USING ERRCODE = 'insufficient_privilege';
END
$$;
CREATE TRIGGER iam_audit_no_update_delete BEFORE UPDATE OR DELETE ON iam_audit
 FOR EACH ROW EXECUTE FUNCTION iam_audit_append_only();
CREATE TRIGGER iam_audit_no_truncate BEFORE TRUNCATE ON iam_audit
 FOR EACH STATEMENT EXECUTE FUNCTION iam_audit_append_only();

-- Progress of the Keycloak event import (epoch milliseconds of the newest imported event).
CREATE TABLE iam_audit_import (
 source text PRIMARY KEY,
 last_event_time bigint NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
