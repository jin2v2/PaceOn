-- AI comment persistence schema. Applied after the canonical public schema.

CREATE TABLE run_report_comments (
    run_session_id      BIGINT       PRIMARY KEY,
    status              VARCHAR(20)  NOT NULL,
    comment_json        JSONB,
    -- 어느 리포트를 근거로 만들었는지. run_results.processed_at 과 다르면 다시 만든다.
    source_processed_at TIMESTAMPTZ  NOT NULL,
    model               VARCHAR(100),
    prompt_version      VARCHAR(50),
    attempt_count       INTEGER      NOT NULL DEFAULT 0,
    failure_reason      VARCHAR(500),
    created_at          TIMESTAMPTZ  NOT NULL,
    updated_at          TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_run_report_comments_run_session
        FOREIGN KEY (run_session_id) REFERENCES run_sessions (id)
);

CREATE TABLE user_next_suggestions (
    user_id               INTEGER      PRIMARY KEY,
    -- 존과 시간은 룰이 정하고 문장만 LLM 이 쓴다. 같은 행에 둬야 값과 문장이 어긋나지 않는다.
    zone_label            VARCHAR(20)  NOT NULL,
    minutes               INTEGER      NOT NULL,
    reason                VARCHAR(200),
    action                VARCHAR(300) NOT NULL,
    source_run_session_id BIGINT,
    model                 VARCHAR(100),
    prompt_version        VARCHAR(50),
    generated_at          TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_user_next_suggestions_user
        FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_user_next_suggestions_source_run_session
        FOREIGN KEY (source_run_session_id) REFERENCES run_sessions (id)
);
