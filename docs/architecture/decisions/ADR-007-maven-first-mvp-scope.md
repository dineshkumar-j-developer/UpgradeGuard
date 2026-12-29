# ADR-007: Maven-First MVP Scope and Deferred Technologies

- **Status:** Accepted (Baseline from `UG-PDF-01`, pending team sign-off)
- **Date:** 2026-12-28
- **Owner:** Technical Lead / All Members

## Context
The canonical repo contains an early regex-based `GradleDependencyParser` alongside extensive Maven Model Builder and Maven Resolver infrastructure. Meanwhile, the team has a strict 8-week deadline to deliver a production-oriented, deployed MVP.

## Problem
Should the 8-week MVP attempt to support multiple build ecosystems (Gradle, npm, Python) and microservice decomposition, or focus strictly on a secure Maven-first vertical slice?

## Options Considered
1. **Maven-First MVP Scope (Defer Gradle, npm, Python, Microservices, AI Advice, Org RBAC)**
   - Deliver complete end-to-end Maven discovery, effective POM, transitive graph, upgrade candidates, comparison, impact signatures, Java API/source impact, persistent jobs, PDF report, and React UI.
2. **Multi-Ecosystem MVP (Maven + Gradle)**
   - Doubles parser/resolver/comparison complexity and risks missing P0 quality/security gates within 8 weeks.

## Recommended Decision
Adopt **Option 1 (Maven-First MVP Scope)**:
- **In Scope (P0/P1):** Auth & ownership, GitHub repo connection, Maven discovery & effective model, transitive graph, upgrade candidate discovery, graph comparison, impact signatures & context grouping, Java API compatibility (Revapi/japicmp) & source usage (JavaParser) with explicit `UNKNOWN` handling, persistent jobs/worker, PDF report, React/TypeScript UI, CI/CD, and deployed environment.
- **Conditional:** Isolated Docker build validation (`UG-038`), enabled only if threat tests pass.
- **Explicitly Deferred:** Full Gradle support (beyond existing basic detection/unsupported diagnostic), npm/Python, microservices, organization-level RBAC, AI-generated upgrade advice, enterprise policy engine.

## Advantages and Disadvantages
- **Advantages:** Achievable in 8 weeks by a 3-person team; deep, honest Maven accuracy instead of shallow multi-tool guesses.
- **Disadvantages:** Gradle repositories will receive an explicit `UNSUPPORTED` / partial diagnostic in the MVP.

## Security Implications
- Reduces attack surface by avoiding unverified third-party build tool adapters during the MVP window.

## Implementation Impact
- `DependencyDiscoveryService` explicitly reports non-Maven build files as unsupported for full graph/upgrade analysis rather than failing silently.
- Legacy `UpgradeGuard docs/DEVELOPMENT_ROADMAP.md` is superseded by `UG-PDF-01` (8-Week Master Execution Plan).
