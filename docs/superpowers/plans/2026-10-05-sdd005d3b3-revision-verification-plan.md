# D3B3 Revision Verification Implementation Plan

> Inline superpowers:executing-plans; ONE fresh whole-slice readonly reviewer at end.

Goal: durable RAW-head events trigger bounded rechecks, with controlled sameRAW-factor rechecks.
Architecture: MS02 V8 own-DB publication event journal; MS03 affected forecasts; MS04 V4 CAS event cursor and existing typed tasks.
Tech Stack: Java17 Spring Boot/MySQL8/Jdbc/HTTP and Docker Compose.
Spec: docs/superpowers/specs/2026-10-05-sdd005d3b3-revision-verification-design.md
Base: fdbe261; fixed existing codex workspace.

## Global Constraints
No future fabricated values, no cross-DB joins, append-only evidence; service identity before body/params; max50/page/128KiB/2sconnect/10sread; existing120sverify lease. Independent flag false until deployed. No secrets/remote/push.

## Review Focus
Event commit ordering and rollback; completed/hidden affected forecasts; event replay and RAW return-to-old-head; network failure/restart/CAS cannot advance skipped page; controlled recheck idempotency and no public route.

### Task 1: Event journal and affected forecasts
Files: market V8, MarketVersionRepository, RevisionEventRepository/Controller, MarketDatabaseFixture/RevisionEventMysqlTest; prediction VerificationDueRepository/Controller and RevisionAffectedMysqlTest.
Interfaces: event page items eventId(long),instrumentId,rawVersionId; affected reuses DuePage(cutoffDate,items,nextCursor).
- [ ] RED publish dedup/revision/rollback/event order/bounds tests; complete+hidden/stock/date filtered affected tests.
- [ ] Implement migration backfill, transactional global sequence and authenticated own-DB queries.
- [ ] GREEN focused tests, README and commit.

### Task 2: Persistent event plan and controlled recheck
Files: scheduler V4, RevisionClient/HttpRevisionClient/RevisionScanRepository/RevisionVerificationPlan; TaskController/Configuration and config compose .env.example; RevisionScanMysqlTest/RevisionClientTest/security+wiring tests.
Interfaces: one pending active event with fixed cutoff; affected Page; existing createVerification,receipt recovery.
- [ ] RED CAS/atomic/restart/partial failure/invalidpage/replay and HTTP contract plus recheck tests.
- [ ] Implement bounded client/event cursor/plan, service-only recheck key and independent flag.
- [ ] GREEN all scheduler; README/commit.

### Task 3: Verify, review, deploy
- [ ] Full backend cleanverify; unchanged frontend test/build evidence retained; one final reviewer, ONE Critical/Important TDD fix pass.
- [ ] Enable real revision flag, deploy market/prediction/scheduler; check V8/V4 health/auth/public404, backfilled real events empty affected, controlled sameRAW SKIPPED/replay/restart/unchanged versions/snapshot/models.
- [ ] Evidence, ledger/status documents and local commit. Real due-day accuracy remains open.
