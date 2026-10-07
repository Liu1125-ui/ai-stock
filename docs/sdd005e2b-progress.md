# SDD ledger — plan: docs/superpowers/plans/2026-10-07-sdd005e2b-prediction-reference-plan.md
User approved spec and plan; inline execution, BASE03339da, fixed existing branch, no remote.
Ruling: existing project and tracked ledger/PowerShell wrappers used as in E2a; no Bash wrapper fabricated. Isolated tests sequential.
Pre-flight Task1→2: Reference includes immutable record/current verification; combine returns existing AnalysisFacts.Facts. Task2→3: nullable predictionId in input, receipt and context; original request must survive selection changes. Task3→4: only affected services rebuilt, production volume retained.
Ruling: source MySQL test lives in modelcatalog to reuse package-private ModelDatabaseFixture; no production test hook.
Task1: tests written; RED pending.

Task1: compile RED observed missing AnalysisPredictionSource/AnalysisPredictionFacts; implementations now written, GREEN pending.
Task1 fixture correction: FAILED/RUNNING must have null snapshot under existing CHECK; Jackson withObject uses JSON Pointer. Initial GREEN failed due fixture, corrected without changing production constraints.
Task1: complete — three focused tests GREEN, runtime/e2b-task1-green.log. Source candidates filter before pagination; distinct origin/sequence and zero-sample facts covered.
Task2: initial compile RED (six-field input/new source constructor); current focus GREEN. Added full HTTP candidate/nullable legacy/selection success/hidden replay tests before final task gate.
Task2: complete — focus GREEN including actual HTTP selection, candidate ownership, legacy five fields and hidden-record original replay; profile and missing-ref regression passed. No real provider calls.
Task3: UI RED4/9 missing selector and gateway RED404 observed. UI58 focus GREEN. Ruling: original-prediction link requires HistoryPage deep-link support; added UUID-only query opening via existing owned endpoint, RED1/4 observed. No new privilege.
Task3: complete — UI60 GREEN, type/build pass; gateway2 GREEN. Deep-link valid/invalid and stale selection guards tested. Final whole-branch review and full regression pending.
Task4: one fresh read-only reviewer prediction_reference_final_review dispatched for BASE03339da..e5e2f72 per executing-plans/requesting-code-review. Full backend regression running serially; saved before snapshot hashes of original forecast/model/E2a analysis. No deployment yet.
Final review Critical0/Important1/Minor1. One fix pass RED3/12 (version change, lost current market, candidate paging). Preserve pending on version-only changes; allow fixed original recovery independent of current market; retain seen eligible candidate IDs across pages, backend rechecks on new request. UI full GREEN pending. Full backend completed BUILD SUCCESS before UI-only fix.
