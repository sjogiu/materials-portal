CREATE TABLE learning_jobs (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  title VARCHAR(80) NOT NULL,
  status VARCHAR(16) NOT NULL,
  created_at BIGINT NOT NULL,
  started_at BIGINT,
  config LONGTEXT NOT NULL,
  result LONGTEXT,
  error_message VARCHAR(500)
);
CREATE INDEX learning_jobs_owner ON learning_jobs(owner_id, created_at);
CREATE INDEX learning_jobs_queue ON learning_jobs(status, created_at);
