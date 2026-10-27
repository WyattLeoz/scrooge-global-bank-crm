# Database migrations

Service-owned SQL stays beside application source under the service's migration directory. Use the existing Flyway version/name convention, such as `V<n>__<description>.sql`; choose the next unused version in that service's history.

Never edit, rename or delete an applied migration, change its checksum, or repair history to conceal a changed file. Add a new migration for a correction.

## Compatibility across releases

Every schema change must support both the new application and the previous release during rolling deployment or container rollback:

1. Expand: add compatible tables/columns/indexes; use nullable columns or safe defaults where existing writes require them.
2. Backfill existing rows through a bounded, restartable process when needed. Preserve existing readers/writers while moving application usage.
3. Contract in a later release only after old readers/writers are retired: tighten constraints, remove obsolete columns or rename through a staged transition.

Avoid immediate destructive drops/renames, incompatible type changes and mandatory columns that break old writes. Review locking, data volume and transactional behaviour; a syntactically additive change can still interrupt service.

## Validation and release

Check fresh installation, upgrade from the previous schema with representative rows, repeat validation and access through restricted application roles. Include evidence that the previous application's reads/writes still work after migration; a fresh-database test alone does not prove compatibility.

Migration and application artifacts must identify the same revision. The target schema must be ready before new application code starts, and application roles must not gain schema-owner privileges.

Container rollback never reverses schema or data changes. Prefer a compatible roll-forward correction; any destructive recovery or restore requires explicit review and approval.
