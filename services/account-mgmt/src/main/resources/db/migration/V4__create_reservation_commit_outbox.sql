CREATE TABLE reservation_commit_outbox (
  command_id UUID CONSTRAINT pk_reservation_commit_outbox PRIMARY KEY,
  reservation_id UUID NOT NULL,
  correlation_id VARCHAR(128) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  completed_at TIMESTAMPTZ,
  attempts INTEGER NOT NULL DEFAULT 0,
  CONSTRAINT uq_reservation_commit_outbox_reservation UNIQUE(reservation_id)
);

CREATE INDEX ix_reservation_commit_outbox_pending
  ON reservation_commit_outbox(created_at)
  WHERE completed_at IS NULL;
