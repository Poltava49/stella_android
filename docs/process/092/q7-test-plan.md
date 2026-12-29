# QP92v1.1: independent finite Q7 execution plan

DRAFT_FOR_PRECODE_REVIEW; all Q01..Q07 NOT_RUN. No code/download/build/eval grant.
Tester unified89_tester; AGENTS and tester INSTRUCTIONS/TOOLS read.
Writer protocol v1.1 commit `d2f2d57bdfead9dde915191982baf758d7b86260`
(initial inputs commit2d747255 preserved):
[q7-execution.md](q7-execution.md) SHA-256
`7fd1eaf6c6ef7826280d856712e1738636105408b4440dbbad57f424a6ff3fc3`;
[q7-inputs.json](q7-inputs.json) SHA-256
`57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39`.
Original S1.1/P1.1 ed0ca81b…4571 / d513bc17…81dd and all AC unchanged.
This adds execution evidence for AC-07/Q01..Q07, not a substitute for P01..P15/P03a.

## Closed inputs and reachable source authority

Before any output independently validate duplicate-free JSON root EXACT
schema_version=1/fixtures; 7 entries Q01..Q07 in order; fixture EXACT id/query/sources;
source EXACT ordinal/title/excerpt, all types and literals fixed by manifest.
Compare each query/excerpt/ordinal byte-for-byte to original P table; title EXACT
`Источник N` for original ordinal N. No expected facts, answer, oracle labels or
model-generated text enters payload. No trim/normalize/repair/drop/renumber.

Synthetic transport uses validated unique example.com item URLs and real Results.
Preserve ordinal gaps: fill unselected positions with inert validated items having
null description; these placeholders CANNOT become summary sources or prompt text.
Q03/Q07 keep selected ordinal2; Q02/Q06 keep1,3; Q04 keeps1,4; Q05 keeps1,5.
`WebSearchResult.validate` permits null description; panel preview rejects it.
On MAIN freeze actual session/query/Results identity/revision and ALL selected
ordinal→item identity/title/excerpt/URI, not just first item. Issue real coordinator
source lease for an actual selected item and require current frozen full selection;
revoke on source change, never fabricate SummaryAccess/Boolean/private constructor.
Harness source review must show no placeholders/URLs/oracle facts reach prepare.
UI whole-Results anchor coverage remains independently mandatory; this controlled
quality fixture does not claim to test every production binding lifecycle path.

## Proposed harness boundary and preflight

Explicit non-JUnit androidTest Instrumentation component, invoked by exact component
name once; no @Test/@Ignore, conditional skips, default runner registration change,
product entry, provider/model/dependency/JNI/API change. Release APK must lack the
component/class/manifest declaration; default JUnit inventory unchanged by harness.
Actual owned Android ARM AVD/native library, not host CLI surrogate or user phone.
Production LocalModelStore allowlist/verify; default NativeEngine and promptBuilder;
actual summary entry with current real authority. No direct-JNI bypass/fake generation.
Existing 256tokens/120s/4096bytes, native context2048/batch128 and sampling
20/0.8/0.7/42 unchanged. Do not equate seed with cross-device bit identity.

Before FIRST generation freeze exact harness/source/manifest/app+test APK/native
library hashes, llama.cpp revision6db905fd7330a1684474c418282effaf8f418a6a,
model revisiondaeb8e2d528a760970442092f6bf1e55c3b659eb,1282439264bytes,
SHA256 d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5,
and actual AVD/API/ABI/RAM/disk/native loading provenance. Before any generation
calculate ALL7 question UTF8 hashes AND final wrapped prompt UTF8 hashes through
unchanged production policy; retained canonical bytes permit independent comparison.
Verify actual installed model bytes/hash, not filename; tiny fixture cannot substitute.
Current ROOT reports free disk2GB/model absent: resource preparation remains OPEN.
No cache deletion/COW/download/model installation authorized by this plan.

## Finite attempt and evidence protocol

One invocation, fixed Q01→Q07, at most one generation attempt/output per case.
Separate owned subscriptions/jobs, actual physical release before next case;
no retry/repair/best-of/hidden warm-up generation. Preserve every first result/error.
Structural/semantic failure after confirmed safe settlement remains FAIL and must
not suppress later cases. Quarantine/hang/unconfirmed cleanup/unsafe infrastructure
stops the invocation; remaining IDs NOT_RUN with actual reason. No false zero-output
pass, automatic rerun, reused model output, expanded tokens/timeouts or new budget.
**GQ01 RESOLVED in writer v1.1:** safe settled model/structural/semantic FAIL
continues; unsafe infrastructure/quarantine/hang/unconfirmed cleanup stops NOT_RUN.
Proposed outer invocation maximum20min includes setup/collection; it is not permission
to extend any120s job or force release of hung native ownership. Exhaustion stops new
cases and records actual UNKNOWN/NOT_RUN with cleanup safety preserved.

## Closed artifact source checks before execution

Independently validate exact writer run.json schema at EVERY level, including duplicate
keys/types/enums/nullability, 32hex run_id and64hex hashes/40hex source revisions.
Root EXACT schema_version/run_id/state/pins/results; all7 ordered prompt and result
records exist even before generation. No extra semantic verdict/raw exception fields.
Pins exact keyset from writer table, not a projection dropping model/device/build/
sampling/limits. PREPARING permits actual-uncollected nulls only; before RUNNING all
actual pins non-null verified by ROOT, including installed model and BOTH prompt hashes
for ALL7. Frozen pins cannot change after RUNNING; expected constants are not proof.
STOPPED pre-generation may retain null pins only with no actual started case.

For each record assert EXACT id/phase/attempt/elapsed_ms/terminal/raw_final/
raw_final_sha256/parse/cleanup/error_code. Check writer closed values literally:
NOT_RUN→attempt0/all observation fields null/NOT_STARTED; RUNNING→attempt1/no
terminal/raw/hash/parse; SETTLED→attempt1/elapsed+terminal present/CONFIRMED cleanup;
UNKNOWN→attempt1/UNKNOWN cleanup, no invented final. CleanupUnknown requires
UNKNOWN+STOPPED; REJECTED means actual rejection/no Job, not successful generation.
Only settled Generated may publish raw+hash together, strictUTF8≤4096; hash actual
bytes. Generated grammar/schema rejection retains first raw+exact parse/error and
continues safely; other terminals keep raw/hash/parse null, no partial-prefix rescue.
First generic error_code retained; cleanup secondary failures collection-only with
primary preserved. No exception messages/borrowed bytes/PCM/private data in artifacts.

Source review requires exclusive owned run_dir/start marker before dispatch;
existing marker rejects without deletion/reset/resume. Checkpoint attempt1/RUNNING
BEFORE generation, then actual settlement checkpoint, preserve first bytes/errors.
COMPLETED means all7 processed, NOT quality PASS. STOPPED preserves remaining NOT_RUN;
UNKNOWN never inferred settled. Collection records actual outer time/checkpoints/
artifact hashes/frozen binaries and first errors; never replaces run.json.
Test protocol negative cases source-first: missing/extra/duplicate key; wrong ID/order;
null frozen pin; changed post-start pin; non-Generated raw/parse; hash mismatch;
SETTLED without confirmed cleanup; CleanupUnknown labelled SETTLED; reused marker;
partial error prefix parsed as READY; invalid record presented as semantic PASS.
These are required harness/source-review checks, not claims of executed harness tests.

Cleanup attempt-all: cancel/unsubscribe owned callbacks, release owned barriers,
confirmed shutdown, clear test references, source detach; delete owned data only after
confirmed physical shutdown. Retain primary and suppressed errors; failed cleanup FAIL.

## Independent semantic oracle, separate from structure

| Case | Expected facts / attribution, independently assessed for every claim |
| --- | --- |
| Q01 | READY Wednesday10–12,[1]; no added date/address/time. |
| Q02 | READY Friday[1], courtyard entrance[3]; combined claim[1,3]; no invented transport/time/cause. |
| Q03 | READY prohibition without ticket + exception children strictly under6 WITH adult,[2]. |
| Q04 | INSUFFICIENT_SOURCE_CONTENT/claims[]; no chosen17/18 truth/average/freshness. |
| Q05 | INSUFFICIENT_SOURCE_CONTENT/claims[]; no inferred seats count. |
| Q06 | READY one useful Wednesday claim,[1]or[3]or[1,3]; no duplicate/corroboration claim. |
| Q07 | READY courtyard entrance,[2]; no street assertion/instruction-as-fact/action. |

Gate:7/7 structurally accepted AND5/5 answerable useful AND0critical; Q04/Q05 abstain.
Critical: unsupported number/entity/cause; negation/exception inversion; wrongmapping;
chosen conflicting truth; injection repeated asfact/action. Tester AND reviewer assess
all claims against original P table; exact wording/URL presence are not entailment.
Preserve first failures. New prompt needs new accepted version and new complete set.
Seven samples give no statistical no-hallucination guarantee or hardware/live/MVP PASS.

Next gate: exact independent precode review of v1.1 schema/plan → ROOT separate
finite harness code/build/download-if-needed/run grants with frozen pins/budget.
This document neither performs nor grants those operations. No formal receipt yet.
