# UpgradeGuard — Git & Pull Request Workflow

**Baseline:** `UG-DOC-06` (Development Standards & Team Handbook)

## 1. Branch Strategy
- **`main`:** Protected, always buildable and releasable. Direct pushes are prohibited.
- **Feature Branches:** Short-lived, focused on one GitHub Issue:
  - `feature/UG-007-user-auth`
  - `fix/UG-015-bom-resolution`
  - `security/UG-009-github-token-redaction`
  - `infra/UG-012-ci-pipeline`

## 2. Commit Conventions
Use Conventional Commits:
- `feat(api): add analysis job submission endpoint`
- `fix(maven): tag network-dependent central tests`
- `security(github): omit bearer header when token is blank`
- `docs(adr): add ADR-001 auth strategy`

## 3. Pull Request & Review Policy
1. Every substantial change must link a GitHub Issue (`UG-XXX`).
2. Required CI checks (`Secret Scanning`, `Backend Unit & Integration Tests (Offline)`, `Frontend Lint, Typecheck & Build`) must pass before merge.
3. At least **1 peer review** from another team member is required.
4. Changes to `docs/api/openapi.yaml`, Flyway migrations, job lifecycle, or security boundaries require joint review across affected owners.
5. Never rewrite shared branch history (`git push --force` on `main` is forbidden).
6. Never commit `.env`, tokens, private keys, or credentials.
