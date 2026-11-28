# PersonaOS Project Rules

These rules apply to this repository. Follow host instructions and the user's
requested scope first. `AGENTS.md` defines the project workflow; documents and
plans are technical references, not additional approval gates.

## Context

- Backend: Java 17, Spring Boot 3, Maven, PostgreSQL, Redis, Flyway, and MyBatis-Plus.
- Frontend: React 18, TypeScript, Vite, and npm under `frontend/`.
- The backend listens on `7824`. Local PostgreSQL uses `5433`; Redis uses `6379`.
  `docker compose up -d` starts both services.
- Use `docs/README.md` as an index. Read only the sections and source files that
  are relevant to the task. Do not read every current document by default.
  When documentation conflicts with current code or migrations, verify the code.

## Invariants

- PostgreSQL is the source of task state; Redis queues are scheduling signals.
- Task state changes go through `TaskSnapshotStore` and the transition policy.
  Claims must remain atomic; do not introduce a read-then-write claim path.
- External tool calls go through the MCP security, approval, and audit chain.
  External writes and other high-risk actions remain approval-gated.
- Business code calls `AiRouterService`, not a concrete provider directly.
  Persona configuration is for social replies; other agents use neutral prompts.
- Add database changes as a new Flyway migration. Do not edit an applied
  migration or treat optional pgvector SQL as part of the default startup path.
- Preserve the existing inbound security checks and do not commit secrets.

## Workflow

1. Inspect the requested scope and working tree. Read the files, tests, and
   task-specific references needed to make the change.
2. Make the smallest coherent change. Follow existing interfaces and patterns;
   avoid unrelated refactors or speculative framework work.
3. Update documentation only when an affected fact, command, decision, or
   navigation link changed. Historical plans remain historical references.
4. Review `git diff` and final working-tree status. Do not revert unrelated
   user changes, and do not stage local artifacts such as an untracked `NodeJs/`
   directory.

## Validation

Choose checks from the changed behavior and risk:

- Rules or documentation: inspect the diff and verify affected links, commands,
  and stated facts.
- Isolated backend behavior: run focused Maven tests; broaden to `mvn test` for
  shared contracts, runtime, security, approval, or cross-module changes.
- Database or recovery behavior: run relevant tests and the PostgreSQL
  integration test when Docker is available. Report an environment skip clearly.
- Frontend behavior: run `npm run build` from `frontend/`; inspect affected
  flows and viewports when the change is visual or interactive.
- Dependencies, build configuration, or release behavior: run the complete
  affected build and regression checks.

Add or update a meaningful test for a behavior change when existing coverage is
insufficient, prioritizing runtime, security, approval, and persistence contracts.
Documentation-only or mechanical changes do not require a test.

## Completion

A task is complete when the authorized scope is implemented, applicable checks
have run, affected documentation is current, and the diff has been reviewed.
Report passed checks, skipped checks and their reason, and remaining risk. If an
environment blocks a check, finish independent work and state the blocker; do not
stop early or request confirmation again for an already authorized scope.

Use these commands as needed:

```text
mvn test
mvn clean package -DskipTests
mvn spring-boot:run
cd frontend && npm run build
```
