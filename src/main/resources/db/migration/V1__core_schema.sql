CREATE TABLE users (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  email text NOT NULL,
  password_hash text NOT NULL,
  timezone text NOT NULL,
  is_demo boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX users_email_uq ON users (lower(email));

CREATE TABLE companies (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name text NOT NULL CHECK (length(btrim(name)) > 0),
  domain text,
  website text,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, user_id)
);
CREATE UNIQUE INDEX companies_user_name_uq ON companies (user_id, lower(name));

CREATE TABLE contacts (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  company_id bigint NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
  name text NOT NULL,
  email text,
  role text,
  linkedin_url text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX contacts_company_idx ON contacts (company_id);

CREATE TABLE resumes (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  label text NOT NULL CHECK (length(btrim(label)) > 0),
  file_url text,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, user_id)
);
CREATE UNIQUE INDEX resumes_user_label_uq ON resumes (user_id, lower(label));

CREATE TABLE applications (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  company_id bigint NOT NULL,
  resume_id bigint,
  title text NOT NULL CHECK (length(btrim(title)) > 0),
  job_url text,
  location text,
  found_via text CHECK (found_via IN ('LINKEDIN','INDEED','COMPANY_SITE','REFERRAL','RECRUITER','JOB_BOARD','OTHER')),
  status text NOT NULL CHECK (status IN ('SAVED','APPLIED','OA','INTERVIEW','OFFER','REJECTED','GHOSTED','WITHDRAWN')),
  salary_min integer CHECK (salary_min >= 0),
  salary_max integer CHECK (salary_max >= 0),
  salary_currency text CHECK (salary_currency ~ '^[A-Z]{3}$'),
  salary_period text CHECK (salary_period IN ('YEAR','HOUR')),
  notes text,
  description_snapshot text,
  posting_closed_at timestamptz,
  applied_at timestamptz,
  last_status_change_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version bigint NOT NULL DEFAULT 0,
  search_vector tsvector GENERATED ALWAYS AS (
    to_tsvector('english', coalesce(title,'') || ' ' || coalesce(location,'') || ' ' ||
                           coalesce(notes,'') || ' ' || coalesce(description_snapshot,''))) STORED,
  CONSTRAINT applications_company_fk FOREIGN KEY (company_id, user_id) REFERENCES companies(id, user_id),
  CONSTRAINT applications_resume_fk FOREIGN KEY (resume_id, user_id) REFERENCES resumes(id, user_id)
    ON DELETE SET NULL (resume_id),
  CONSTRAINT applications_salary_range CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max),
  CONSTRAINT applications_user_job_url_uq UNIQUE (user_id, job_url)
);
CREATE INDEX applications_user_status_idx ON applications (user_id, status);
CREATE INDEX applications_search_idx ON applications USING gin (search_vector);

CREATE TABLE interviews (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  application_id bigint NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
  scheduled_at timestamptz NOT NULL,
  type text NOT NULL CHECK (type IN ('PHONE_SCREEN','TECHNICAL','BEHAVIORAL','ONSITE','FINAL','OTHER')),
  notes text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX interviews_application_idx ON interviews (application_id);

CREATE TABLE status_history (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  application_id bigint NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
  old_status text CHECK (old_status IN ('SAVED','APPLIED','OA','INTERVIEW','OFFER','REJECTED','GHOSTED','WITHDRAWN')),
  new_status text NOT NULL CHECK (new_status IN ('SAVED','APPLIED','OA','INTERVIEW','OFFER','REJECTED','GHOSTED','WITHDRAWN')),
  occurred_at timestamptz NOT NULL,
  recorded_at timestamptz NOT NULL DEFAULT now(),
  changed_by text NOT NULL CHECK (changed_by IN ('MANUAL','EMAIL','SCHEDULER','EXTENSION')),
  is_correction boolean NOT NULL DEFAULT false,
  is_undo boolean NOT NULL DEFAULT false,
  reverted_by_id bigint REFERENCES status_history(id),
  inbound_email_id bigint   -- FK added in M2 when inbound_emails exists
);
CREATE INDEX status_history_app_idx ON status_history (application_id, id);
