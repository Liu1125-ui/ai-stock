CREATE TABLE quick_comparison (
 owner_id CHAR(36) NOT NULL,
 ticket CHAR(36) NOT NULL,
 created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 snapshot JSON NOT NULL,
 ai_state VARCHAR(16) NOT NULL DEFAULT 'NONE',
 ai_started TIMESTAMP(3) NULL,
 explanation JSON NULL,
 model VARCHAR(160) NULL,
 PRIMARY KEY(owner_id,ticket),
 INDEX quick_history(owner_id,created_at,ticket)
);
