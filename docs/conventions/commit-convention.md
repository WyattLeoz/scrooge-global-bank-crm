# Commit convention

Conventional Commits. Team reference: the `commit-convention.md` cheatsheet in
the team doc (qoomon/git-conventional-commits). This is the working subset.

```
<type>(<optional scope>): <description>

<optional body>

<optional footer>
```

## Types

| Type | Use for |
| --- | --- |
| `feat` | adds, adjusts or removes an API or UI feature |
| `fix` | fixes an API or UI bug of a preceding `feat` |
| `refactor` | rewrites or restructures without changing behaviour |
| `perf` | a `refactor` that specifically improves performance |
| `style` | whitespace, formatting — no behaviour change |
| `test` | adds missing tests or corrects existing ones |
| `docs` | documentation only |
| `build` | build tooling, dependencies, project version |
| `ops` | infrastructure, deployment, CI/CD, monitoring, backups |
| `chore` | init, `.gitignore`, housekeeping |

## Rules

- Imperative, present tense — "add", not "added"/"adds". Think *"this commit will…"*.
- **Do not** capitalise the first letter. **Do not** end with a period.
- Scope is optional and project-defined. **Never use an issue identifier as a scope.**
  Feature 5 work uses `meeting-copilot`.
- Breaking change: `!` before the colon (`feat(api)!: remove status endpoint`),
  plus a `BREAKING CHANGE:` footer.
- Footer may reference issues: `Closes #123`.
- One logical change per commit. A commit that both moves files and changes
  behaviour is two commits.
- Nothing that fails `mvn verify` gets committed.

## Special forms

```
chore: init                       ← initial commit
Merge branch '<branch name>'      ← default git merge message
Revert "<reverted subject line>"  ← default git revert message
```

## Examples from this feature

```
feat(meeting-copilot): add context selection policy
fix(meeting-copilot): prevent snapshot build before authorization check
refactor(meeting-copilot): move source references into traceability package
test(meeting-copilot): add deny case for cross-agent client access
docs: record feature 5 api surface
build(meeting-copilot): add archunit layering test
```
