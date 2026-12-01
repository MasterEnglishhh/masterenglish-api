-- AI licenses require an explicit, current source grant.
ALTER TABLE content_sources ADD COLUMN ai_processing_allowed boolean NOT NULL DEFAULT false;
UPDATE feature_flags SET enabled=false, name='AI Tutor', description='Giải thích câu hỏi sau khi nộp bài', updated_at=now() WHERE key='ai_tutor_chat';

CREATE TABLE ai_quota_policies (
 id integer PRIMARY KEY CHECK(id=1),
 user_daily_requests bigint NOT NULL CHECK (user_daily_requests >= 0),
 global_daily_requests bigint NOT NULL CHECK (global_daily_requests >= 0),
 user_daily_tokens bigint NOT NULL CHECK (user_daily_tokens >= 0),
 global_daily_tokens bigint NOT NULL CHECK (global_daily_tokens >= 0),
 user_daily_cost_micros bigint NOT NULL CHECK (user_daily_cost_micros >= 0),
 global_daily_cost_micros bigint NOT NULL CHECK (global_daily_cost_micros >= 0),
 user_concurrency bigint NOT NULL CHECK (user_concurrency >= 0),
 global_concurrency bigint NOT NULL CHECK (global_concurrency >= 0),
 version bigint NOT NULL DEFAULT 1, updated_by uuid REFERENCES users(id), updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO ai_quota_policies(id,user_daily_requests,global_daily_requests,user_daily_tokens,global_daily_tokens,user_daily_cost_micros,global_daily_cost_micros,user_concurrency,global_concurrency)
 VALUES (1,10,100,70000,700000,0,0,1,3);

CREATE TABLE ai_requests (
 id uuid PRIMARY KEY, user_id uuid NOT NULL, attempt_id uuid NOT NULL, snapshot_id uuid NOT NULL,
 idempotency_key uuid NOT NULL, request_hash varchar(64) NOT NULL, context_hash varchar(64) NOT NULL,
 intent varchar(32) NOT NULL, language varchar(8) NOT NULL, status varchar(16) NOT NULL CHECK(status IN ('RESERVED','PROCESSING','SUCCEEDED','FAILED','UNCERTAIN')),
 usage_day date NOT NULL, created_at timestamptz NOT NULL, started_at timestamptz, completed_at timestamptz,
 lease_until timestamptz NOT NULL, provider varchar(100), model varchar(256), prompt_version varchar(64),
 response_schema_version integer NOT NULL DEFAULT 1, response_json jsonb, error_code varchar(64),
 input_tokens integer NOT NULL DEFAULT 0 CHECK(input_tokens>=0), output_tokens integer NOT NULL DEFAULT 0 CHECK(output_tokens>=0),
 reserved_input integer NOT NULL CHECK(reserved_input>=0), reserved_output integer NOT NULL CHECK(reserved_output>=0),
 estimated_cost_micros bigint NOT NULL DEFAULT 0 CHECK(estimated_cost_micros>=0), reserved_cost_micros bigint NOT NULL CHECK(reserved_cost_micros>=0),
 input_price bigint NOT NULL, output_price bigint NOT NULL, price_version varchar(80) NOT NULL, policy_version bigint NOT NULL,
 provider_request_id varchar(256), finish_reason varchar(64), latency_ms bigint, UNIQUE(user_id,idempotency_key), UNIQUE(user_id,id),
 FOREIGN KEY (user_id,attempt_id) REFERENCES attempts(user_id,id),
 FOREIGN KEY (attempt_id,snapshot_id) REFERENCES attempt_answers(attempt_id,snapshot_id),
 CHECK ((status='SUCCEEDED')=(response_json IS NOT NULL))
);
CREATE INDEX ai_requests_daily ON ai_requests(usage_day,user_id);
CREATE INDEX ai_requests_active ON ai_requests(lease_until) WHERE status IN ('RESERVED','PROCESSING');
CREATE TABLE ai_feedback (
 request_id uuid PRIMARY KEY, user_id uuid NOT NULL, helpful boolean NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now(), FOREIGN KEY(user_id,request_id) REFERENCES ai_requests(user_id,id)
);
-- Request rows are the ledger. A view avoids double counting on replay or reconciliation.
CREATE VIEW ai_daily_usage AS
SELECT usage_day, user_id, count(*) requests,
 sum(CASE WHEN status IN ('RESERVED','PROCESSING') THEN reserved_input + reserved_output ELSE 0 END) reserved_tokens,
 sum(input_tokens::bigint + output_tokens) used_tokens,
 sum(CASE WHEN status IN ('RESERVED','PROCESSING') THEN reserved_cost_micros ELSE 0 END) reserved_cost,
 sum(estimated_cost_micros) estimated_cost
FROM ai_requests GROUP BY GROUPING SETS ((usage_day,user_id),(usage_day));
