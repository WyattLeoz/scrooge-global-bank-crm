-- Why a run failed, kept beside its counts so Admins can see it: the stage (fetching a page from
-- core banking, or saving it), the failure category, a short detail with no record data, and the
-- page it failed on. All nullable: a run that did not fail has none, and the previous release
-- keeps inserting and completing runs without them.
ALTER TABLE import_run
    ADD COLUMN failure_stage VARCHAR(16),
    ADD COLUMN failure_category VARCHAR(64),
    ADD COLUMN failure_detail VARCHAR(500),
    ADD COLUMN failed_page_index INTEGER;

ALTER TABLE import_run
    ADD CONSTRAINT ck_import_run_failure_stage CHECK (
        failure_stage IS NULL OR failure_stage IN ('FETCH', 'SAVE')
    ),
    ADD CONSTRAINT ck_import_run_failed_page_index CHECK (
        failed_page_index IS NULL OR failed_page_index >= 0
    );
