# Documentation conventions

The root README defines product scope and status. Component documentation supplies non-conflicting engineering detail. Verify older material against those sources and actual repository configuration; a plan or recorded result does not establish current functionality.

## Ownership

- `docs/README.md` is the entry point and direct task index.
- `local-start.md` owns shared prerequisites and startup order.
- `architecture/` explains system boundaries, flows and shared design rationale.
- `conventions/` defines contribution, code, commit and migration rules.
- `services/<service-name>/` owns each service's architecture, setup, API, tests and specialised workflows.
- `frontend/` owns setup, cloud build instructions, test commands and design rules.
- `cloud/` owns AWS setup and ongoing operations. Local startup and local migration checks belong in `local-start.md`.

Service READMEs inside `docs/` are substantive overviews. Source-adjacent READMEs are short descriptions linking directly to setup or an overview. The frontend keeps setup, tests and cloud deployment in one page, alongside its design rules. Do not create folders or index pages that only point to another index. Create a separate page only for a substantial topic.

## Reading direction

Use a direct path from an index to an owning guide, then to specific references. A setup guide must contain its own steps and must not send readers back to local start to complete them. Shared prerequisites belong to local start; component-specific prerequisites belong to that component's setup page.

Keep one owner for each subject. Cross-link only for a real dependency, such as a consuming service's API guide linking to User Management's audit contract. Avoid generic related-links lists, repeated hub backlinks and mutually dependent instructions. Do not duplicate commands across conventions, architecture and component testing pages.

Use relative links, lowercase hyphenated page names and explicit working directories for commands. Keep API contracts, migrations, fixtures and runtime assets beside code. Never edit applied migrations merely to update a historical documentation reference; comments affect checksums too.

Preserve useful guidance when reorganising it. Keep design specifications unless explicitly changing their content. Clearly label historical measurements and mocked boundaries; do not publish secrets or sensitive output.
