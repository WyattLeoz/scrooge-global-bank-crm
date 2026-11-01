-- A repeat merged into an earlier case stays, rejected, pointing at the case that carries on; its emails, attachments and
-- meeting notes move there. The previous release ignores the column.
ALTER TABLE request_case ADD COLUMN merged_into_id UUID;
ALTER TABLE request_case
    ADD CONSTRAINT fk_request_case_merged_into FOREIGN KEY (merged_into_id) REFERENCES request_case (id);

-- Later mail in a merged case's thread follows it to the case it was merged into.
CREATE INDEX ix_request_case_merged_thread ON request_case (assigned_user_id, source_thread_id)
    WHERE merged_into_id IS NOT NULL;

-- An agent said a case is not a repeat of another, so that one is not suggested again.
CREATE TABLE case_repeat_dismissal (
    id            UUID PRIMARY KEY,
    case_id       UUID         NOT NULL,
    other_case_id UUID         NOT NULL,
    dismissed_by  VARCHAR(128) NOT NULL,
    dismissed_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_case_repeat_dismissal UNIQUE (case_id, other_case_id),
    CONSTRAINT fk_case_repeat_dismissal_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT fk_case_repeat_dismissal_other FOREIGN KEY (other_case_id) REFERENCES request_case (id)
);
