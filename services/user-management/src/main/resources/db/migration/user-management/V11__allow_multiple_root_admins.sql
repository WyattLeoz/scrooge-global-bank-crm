-- More than one Root Admin may now exist. Roots are still created only by the private root
-- bootstrap task from the configured email list, never through invitation or promotion, and
-- one root still cannot administer another (UserPermissionPolicy). Email uniqueness remains
-- enforced, so the same address can never become two roots.
DROP INDEX IF EXISTS uq_crm_user_single_root;
