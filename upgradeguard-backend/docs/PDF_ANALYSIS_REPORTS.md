# PDF Analysis Reports

This document describes UpgradeGuard's PDF report generation feature (`com.upgradeguard.analysis.report`).

## Library & Justification

- **Apache PDFBox `3.0.4`** (`org.apache.pdfbox:pdfbox:3.0.4`)
- Apache-2.0 licensed, actively maintained, pure Java (Java 21 compatible), no native binaries, and ships with `Loader` / `PDFTextStripper` for automated text verification in unit tests.

## Report Structure

Every generated A4 PDF includes:
1. Cover banner with repository/project identification, Analysis ID, UTC generation timestamp, and color-coded risk badge.
2. Table of Contents summary box.
3. **Executive Summary** (status, repo, commit SHA, risk category/score/confidence, context count).
4. **Dependency Analysis & Upgrade Proposals** (graph comparison counts & applied proposals).
5. **Build Context Analysis & Reduction** (context counts, truncation flag, reduction summary, pipeline stage timings).
6. **Source-Code & API Compatibility** (status, confirmed/potential/compatible/unresolved/insufficient counts, affected classes/members/source files/line numbers).
7. **Persisted Impact Findings** (dimension, code, risk, confidence, summary).
8. **Docker Validation Results** (validation counts, explicit notice when validation was skipped/unavailable).

## Milestone 4 Reliability Hardening & Remaining Limitations

- `AnalysisPdfReportGenerator` iterates by Unicode code point (preventing double `?` replacement on surrogate-pair emojis), omits soft-hyphen formatting code points (`U+00AD`), and guards against `null` entries inside upgrade, stage, API finding, persisted finding, and diagnostic lists.
- Large lists are capped at `MAX_LIST_ITEMS = 200` (50 for diagnostics) with explicit truncation notices; long tokens are hard-wrapped so text does not clip off the page.
- `GET /api/v1/analyses/{analysisId}/report/pdf` enforces authenticated ownership (`401` unauthenticated, `404` cross-user) and rejects `FAILED` analyses (`400`).
- **Remaining limitation**: Standard Helvetica WinAnsi font renders non-Latin scripts and emojis as `?`; embedding a custom TTF Unicode font is deferred.
9. **Risk Assessment & Evidence** (category, score, contributing factors, unverified areas).
10. **Limitations & Disclaimers** (compatibility disclaimer and diagnostics).
11. Repeating headers (pages 2+), footers, and `Page X of Y` numbering.

## API Endpoints

Both routes enforce authenticated `owner_user_id` isolation and reuse persisted analysis & finding records (analysis is never re-run):

| Method | Path | Response |
|---|---|---|
| `GET` | `/api/v1/analyses/{analysisId}/report/pdf` | `200 OK` (`application/pdf`, safe `Content-Disposition` attachment) |
| `GET` | `/api/analysis/{analysisId}/report/pdf` | Same owner-scoped PDF download |

- Returns `404 Not Found` for missing or another user's analysis ID.
- Returns `400 Bad Request` for `FAILED` analyses.

## Storage Strategy

Reports are generated on demand directly from the persisted `AnalysisResponse` JSONB and persisted `impact_findings` rows into an in-memory byte stream. No temporary files or duplicate report blobs are written to disk or PostgreSQL, eliminating stale-report drift, orphan file cleanup issues, and local filesystem path exposure.

## Security Controls

- Owner-scoped access via `AnalysisPersistenceService.getByAnalysisIdForOwner` and `getFindingsForOwner`.
- Credential/token redaction via `DependencyContextGraphApiService.sanitize(...)` before rendering text.
- Download filename sanitization (`[^A-Za-z0-9._-]` replaced with `_`, capped at 64 chars).
- Bounded list rendering (`MAX_LIST_ITEMS = 200` per list section, `50` diagnostics) to prevent unbounded memory/CPU usage.
- WinAnsi glyph sanitization so unsupported Unicode characters do not fail PDF generation.

## Testing

- `AnalysisPdfReportTest` verifies real PDF byte generation, `PDFTextStripper` text extraction across all 8 sections, multi-page pagination for 160 findings, secret redaction, filename sanitization, owner isolation, and `FAILED` analysis rejection.
- Note: automated text extraction verifies structure and content, not visual pixel rendering across PDF viewers.
