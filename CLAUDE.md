# CLAUDE.md

Project rules live in [`AGENTS.md`](AGENTS.md). Read that file for the current
workflow, invariants, validation matrix, completion standard, and commands.

Use [`docs/README.md`](docs/README.md) as the documentation index. Its entries
are task references: read the relevant module or decision when the task needs it;
they are not a requirement to read every document before editing.

Current design, implementation status, and source/API references live in
[`system-design.md`](docs/system-design.md),
[`project-status.md`](docs/project-status.md), and
[`code-reference.md`](docs/code-reference.md). Historical plans and reviews are
preserved under `docs/archive/2026-10-25/` and are not current completion claims.

The stable project boundaries are summarized in `AGENTS.md`. Detailed architecture
and environment facts belong in the linked documents so they can be updated in one
place. If an older document disagrees with current code or Flyway migrations, verify
the current files and update only the affected reference.
