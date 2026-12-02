CREATE TABLE notification_quota_policy (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    user_daily_email_limit INTEGER NOT NULL CHECK (user_daily_email_limit BETWEEN 0 AND 100),
    user_daily_in_app_limit INTEGER NOT NULL CHECK (user_daily_in_app_limit BETWEEN 0 AND 1000),
    global_daily_email_limit INTEGER NOT NULL CHECK (global_daily_email_limit BETWEEN 0 AND 1000000)
);

INSERT INTO notification_quota_policy VALUES (1, 3, 10, 1000);

CREATE TABLE notification_user_quota_usage (
    quota_day DATE NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    in_app_count INTEGER NOT NULL DEFAULT 0 CHECK (in_app_count >= 0),
    email_count INTEGER NOT NULL DEFAULT 0 CHECK (email_count >= 0),
    PRIMARY KEY (quota_day, user_id)
);

CREATE TABLE notification_global_email_usage (
    quota_day DATE PRIMARY KEY,
    email_count INTEGER NOT NULL CHECK (email_count >= 0)
);

ALTER TABLE notification_deliveries ADD COLUMN dispatch_started BOOLEAN NOT NULL DEFAULT FALSE;
