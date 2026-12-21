# Online Bookstore — Architectural Discovery

Assessment date: 2026-12-17  
Document version: 1.0  
Git branch: `develop`  
HEAD commit: `d37b33c7ae14401fa9fcc345ac8a150674e90e53`

This directory is a source-verified discovery of the working tree. It is not a future-state design. HEAD does not contain the notification, retry, or several security changes that are present as uncommitted files. Findings describe the files on disk at assessment time.

Existing documents under `docs/` (`architecture.md`, `monitoring.md`, `production-checklist.md`, `docker-schema.md`, `load-testing.md`, `aws-restore-runbook.md`) were compared with code and are not treated as authoritative where they disagree.

## How to read this set

| File | Contents |
|---|---|
| [00-executive-summary.md](00-executive-summary.md) | Style, boundaries, maturity, strengths, limits |
| [01-repository-structure.md](01-repository-structure.md) | Tree, package roles, unused modules |
| [02-business-capabilities.md](02-business-capabilities.md) | Capability inventory with evidence |
| [03-end-to-end-workflows.md](03-end-to-end-workflows.md) | Journeys and sequence diagrams |
| [04-domain-and-database.md](04-domain-and-database.md) | Entities, Flyway, state machines |
| [05-transactions-and-consistency.md](05-transactions-and-consistency.md) | Transaction matrix |
| [06-security-and-identity.md](06-security-and-identity.md) | JWT, RBAC, gaps, identity readiness |
| [07-api-inventory.md](07-api-inventory.md) | Endpoint catalogue |
| [08-external-integrations.md](08-external-integrations.md) | MySQL, Redis, Paystack, unused integrations |
| [09-resilience-boundary-matrix.md](09-resilience-boundary-matrix.md) | Operation-level resilience |
| [10-event-driven-architecture.md](10-event-driven-architecture.md) | Events, executors, saturation |
| [11-monitoring-and-itsm.md](11-monitoring-and-itsm.md) | Metrics, blind spots, proposed escalation |
| [12-infrastructure-and-deployment.md](12-infrastructure-and-deployment.md) | Compose, Terraform, CI |
| [13-testing-and-quality.md](13-testing-and-quality.md) | Test inventory and known results |
| [14-non-functional-requirements.md](14-non-functional-requirements.md) | NFR gaps; no fabricated SLOs |
| [15-architectural-decisions.md](15-architectural-decisions.md) | Decisions already in the code |
| [16-current-state-diagrams.md](16-current-state-diagrams.md) | Current-state Mermaid |
| [17-future-state-diagrams.md](17-future-state-diagrams.md) | Proposed diagrams only |
| [18-gap-analysis.md](18-gap-analysis.md) | Prioritized gap register |
| [19-implementation-roadmap.md](19-implementation-roadmap.md) | Dependency-aware phases |
| [20-open-questions.md](20-open-questions.md) | Unresolved questions |
| [21-source-evidence-index.md](21-source-evidence-index.md) | File index |

The consolidated copy is [BOOKSTORE_COMPLETE_ARCHITECTURAL_ASSESSMENT.md](BOOKSTORE_COMPLETE_ARCHITECTURAL_ASSESSMENT.md) at the repository root of this documentation set's parent `docs/` folder: `docs/BOOKSTORE_COMPLETE_ARCHITECTURAL_ASSESSMENT.md`.

## Rules applied

- No application code, schema, or secret values were changed for this assessment.
- Environment variable names are cited. Secret values are not.
- A Maven dependency is not treated as an implemented feature.
- A test is cited only when a test class exists. The last full `./mvnw test` observed in this workspace (2026-12-17) ran 301 tests: 299 passed, 2 failed, 0 skipped. That run predates one later `ResilienceConfigTest` method. See [13-testing-and-quality.md](13-testing-and-quality.md).
