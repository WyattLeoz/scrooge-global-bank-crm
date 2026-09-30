# Feature 5 — worktree plan

How the ten phases in `feature-05-build-plan.md` map onto parallel Claude Code
sessions, and the rules that stop them colliding.

## The honest summary

The phases are a dependency chain, not independent work. Phase 2 defines the
entities every later phase imports; Phase 4 cannot select context before Phase 3
decides how access is checked; Phase 7 wires services that do not exist until
3–6 land. **The critical path is serial either way:**

```
0 → 1 → 2 → 3 → 4 → 5 → 7 → 10
```

Worktrees buy roughly two phases of wall-clock, not ten. Use them for the two
tracks that genuinely do not touch the spine.

## Tracks

| Track | Branch | Phases | Starts after | Touches |
| --- | --- | --- | --- | --- |
| **spine** | `microservice/meeting-copilot` | 0,1,2 → 3,4,5 → 7 → 10 | — | everything |
| **review** | `microservice/meeting-copilot-review` | 6 | Phase 2 merged | `domain/review`, `domain/generation` enums only |
| **events** | `microservice/meeting-copilot-events` | 8 | Phase 2 merged | `domain/audit`, its own migrations |
| **connectors** | `microservice/meeting-copilot-connectors` | 9 | Phase 4's ports frozen | `infrastructure/mcp` only |

Run **at most two** side tracks at once. The bottleneck is review bandwidth, not
compute — a plan you did not read properly is worse than a phase you did later.

## Migration range allocation — read this before starting any track

Flyway checksums applied migrations, so a version collision cannot be fixed by
renumbering afterwards. Ranges are allocated up front and **never** reused:

| Track | Reserved versions |
| --- | --- |
| spine | `V1` – `V5` (all five now used — `V5` added `meeting_conversation`/`conversation_message` for the chatbot conversion) |
| events | `V6` – `V7` (`V6` used by `add_citation_metadata` for chat source citations; `V7` still free) |
| connectors | `V8` – `V9` |
| later / unallocated | `V10+`, ask before taking |

A track that needs a version outside its range stops and asks. It does not
borrow.

## Shared files that conflict on every merge

Touch these **only from the spine** unless the track genuinely cannot proceed:

- `pom.xml` — every track wants to add a dependency. Batch them into the spine.
- `ArchitectureTest.java` — every track wants to add a rule. Collect them, apply on the spine.
- `application.yml` — spine only.
- `openapi/meeting-copilot-v1.yaml` — Phase 7, spine only.

A side track that needs one of these writes a note in its final commit body
saying what the spine must add, and does not edit the file itself.

## Worktree mechanics

`worktree.baseRef` is set to `"head"` in `.claude/settings.json`. This matters:
the default is `"fresh"`, which branches from `origin/main` and would give a
worktree **none** of the Phase 1–2 work.

`.worktreeinclude` copies `.env`, `CLAUDE.local.md` and
`.claude/settings.local.json` into each new worktree, since a worktree is a
fresh checkout and gitignored files are otherwise absent.

`.claude/worktrees/` is gitignored.

```bash
# create and enter
claude --worktree review

# or with git directly, for an explicit branch name
git worktree add .claude/worktrees/review -b microservice/meeting-copilot-review
cd .claude/worktrees/review && claude

# list / remove
git worktree list
git worktree remove .claude/worktrees/review
```

## Merging back

Merge each side track into the spine **as soon as its phase is green**, not at
the end. The longer a track runs unmerged, the more it is written against a
version of the domain that no longer exists.

Order: `events` → `review` → `connectors`, then Phase 7 on the spine.

```bash
git switch microservice/meeting-copilot
git merge --no-ff microservice/meeting-copilot-review
# resolve, then:
mvn verify
```

Use `--no-ff` so each track keeps a visible merge commit. Merge commits follow
git's default message (`Merge branch '<name>'`) — that is what the commit
convention specifies, so do not rewrite it into a Conventional Commit.

After the merge: `mvn verify` on the spine before starting the next phase. A
track that merges clean but fails verify is not done.
