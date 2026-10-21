CREATE TABLE iam_user (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  username VARCHAR(64) NOT NULL UNIQUE CHECK (username = lower(username)),
  password_hash VARCHAR(100) NOT NULL,
  display_name VARCHAR(80) NOT NULL,
  enabled BOOLEAN NOT NULL DEFAULT true,
  department_code VARCHAR(32),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE iam_role (code VARCHAR(40) PRIMARY KEY, name VARCHAR(80) NOT NULL);
CREATE TABLE iam_permission (code VARCHAR(80) PRIMARY KEY, description VARCHAR(160) NOT NULL);
CREATE TABLE iam_user_role (
  user_id BIGINT REFERENCES iam_user(id) ON DELETE CASCADE,
  role_code VARCHAR(40) REFERENCES iam_role(code),
  PRIMARY KEY(user_id, role_code)
);
CREATE TABLE iam_role_permission (
  role_code VARCHAR(40) REFERENCES iam_role(code),
  permission_code VARCHAR(80) REFERENCES iam_permission(code),
  PRIMARY KEY(role_code, permission_code)
);
CREATE TABLE iam_login_audit (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  account_key CHAR(64) NOT NULL,
  success BOOLEAN NOT NULL,
  request_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX iam_login_audit_account_time ON iam_login_audit(account_key, created_at);
