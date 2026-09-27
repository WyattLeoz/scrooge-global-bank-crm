ALTER TABLE promotion_transition
    ADD COLUMN block_active boolean NOT NULL DEFAULT false,
    ADD COLUMN remaining_assignment_count integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_promotion_transition_remaining_assignments_nonnegative
        CHECK (remaining_assignment_count >= 0);
