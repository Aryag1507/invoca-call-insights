CREATE TABLE campaigns (
  campaign_id VARCHAR(20) PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  channel VARCHAR(30) NOT NULL,
  daily_budget_usd NUMERIC(10,2) NOT NULL
);
CREATE TABLE locations (
  location_id VARCHAR(20) PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  timezone VARCHAR(50) NOT NULL
);
CREATE TABLE call_versions (
  row_seq INT PRIMARY KEY,
  call_id VARCHAR(20) NOT NULL,
  started_at TIMESTAMP WITH TIME ZONE NOT NULL,
  ended_at TIMESTAMP WITH TIME ZONE NOT NULL,
  duration_seconds INT NOT NULL,
  caller_hash VARCHAR(30) NOT NULL,
  tracking_number VARCHAR(30) NOT NULL,
  campaign_id VARCHAR(20) NULL,
  channel VARCHAR(30) NOT NULL,
  location_id VARCHAR(20) NOT NULL,
  answered BOOLEAN NOT NULL,
  outcome VARCHAR(30) NULL,
  revenue NUMERIC(10,2) NULL,
  agent_id VARCHAR(20) NULL,
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
  is_first_version BOOLEAN NOT NULL DEFAULT FALSE,
  is_resolution_version BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_cv_call ON call_versions(call_id, updated_at);
