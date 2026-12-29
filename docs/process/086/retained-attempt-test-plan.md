# #86: independent retained publication plan P86v2.1

DRAFT_FOR_INDEPENDENT_PRECODE_REVIEW / NOT EXECUTED / NO AUTHORIZATION.
Normative [S86v2.0](../../specs/086-shared-runtime-admission.md), writer commit
`6b73de1e5cceadf4230cd2ed86060cc2527e2b1a`, SHA256
`5116c2a65c5cb2517d17d238178f03d576c666f63d3017118ae0063a460ff989`.
Full S supersedes proposal scheduling: NO new coalescing/drop/queue limit.
Tester `unified89_tester`; AGENTS and tester INSTRUCTIONS/TOOLS read.
Proposal [retained-attempt-proposal.md](retained-attempt-proposal.md) v2.0,
writer commit `4fd2c89a66b41c7ea90f36dbbe2d2bc8e85a5c1b`, SHA256
`77b09d068babd519be0ff5e3da11d301d1763094d9350c05b1e42749d947809a`.
Source base `7a263d6cf9b8e352313abfca554318aa9335e009`.
Old unaccepted S86v1.1 commit `0490e0a46b473686b2067ec32f36866df00f4b25`;
R86-01/R86-02 personally read in `86-independent-precode-scope-review.json`.
Original eight AC/F01..F12 remain obligations, not inherited PASS.

## Independent evidence and acceptance boundary

Use controlled fake resources, main/worker barriers and exact identity assertions;
no native/ASR/model experiment, private Android hooks or callback under monitor.
Each trace records synthetic identities/stages/counts, never PCM/query/text/reasons
from exceptions. Hold/release in finally; attempt-all cleanup preserves primary
Throwable and suppresses secondary errors. Unknown physical settlement retains owned
resources and quarantine; no forced acknowledgement, timeout increase or test reset.
Runtime feasibility requires final accepted APIs/ports. Source proof covers lock
edges, field ownership and private buffer wipe; it cannot substitute mandatory
controlled runtime scheduling. Immutable String erasure is never claimed.

| Proposal / AC | Controlled schedule and exact expected result | Evidence |
| --- | --- | --- |
| RP01 / AC01,03,07 | Admit A then preempt before physical callback entry; other thread requests quarantine. Request returns pending receipt, acquire/beginUse/publication denied immediately. Resume previously admitted A: it may enter/finish BEFORE commit. After depth0 commit acknowledgement, no new callback starts. Also request-before-admission gives callback0. Repeated request returns same receipt/first reason. | Both literal traces plus main-lane source proof. Never assert callback0 after mere request return. |
| RP02 / AC03,07 | A callback requests quarantine reentrantly: pending receipt, no synchronous wait/commit. Nested event-loop attempt cannot enter B callback or commit until A exits; finally depth0 then commit. Repeat with RuntimeException and Fatal: original identity propagates, depth released. | Actual controlled main delivery after accepted ports; source no external callback/clock/I/O under leaf or coordinator monitor, no reverse lock edge. |
| RP03 / AC03,04 | Hold A callback/lane at barrier after entry; request returns without joining it. Snapshot REQUESTED, execution denied, COMMITTED absent while held. Release barrier then own finally permits commit. Separate held worker/close remains physically busy/unknown until real settlement. | Independent request/commit/resource counters, bounded barrier, no claim of permanently hung cleanup success. |
| RP04 / AC03,04,07 | Hold generation operation slot; queue cumulative A, AB, ABC while main held. Operation remains owned; stream admission uses receipt, not second operation beginUse. Every previously queued delivery retains its original snapshot/order: A then AB then ABC when old guards allow, no replacement of queued records. Nested dispatch defers, never discards/coalesces. Terminal is immutable/once and absent before workerDone+pendingCloses0. | Controlled queue traces plus original-stream compatibility inventory below. No append, queue growth or silent data truncation. |
| RP05 / AC04,07 | A summary settles and releases inference while final held; accept different-owner B, deliver A once Generated with same A String while B active. Same-owner accepted answer/install/delete/summary suppress A; each rejected attempt leaves A deliverable. Model delete after physical release does not itself revoke A. Cancel pending A leaves B identity/status/epochs/cancel count unchanged. | Existing P92/P05/P06 fixtures mandatory; add new receipt/latch assertions without changing their oracles. Summary stream callback0. |
| RP06 / AC03,04,07 | Dispatch refused, unsubscribe/old silent discard/same-owner supersession discard own slot/bytes once. Matched cancel/source loss clears private payload immediately; when old P92/P06 requires redacted Finished after settlement, retain sole original OPEN receipt ONLY for that lifecycle event at CLEAR with original event-specific guards. No new receipt or private grant; REQUESTED/COMMITTED before admission discards even redacted terminal, listener0. Exact phase matrix below mandatory. Duplicate/foreign ack cannot release another receipt/resource. RuntimeException/Fatal listener normal/final paths ack in finally exactly once with primary identity retained. Listener reentry B then A failure cannot discard B. Quarantine drops queued slots, waits running callback finally before COMMITTED. | Existing #92 exact production Runnable/main/Fatal independent tests retained; private wipe/failed private dispatch paths source-only where original contract permits. No fake Fatal runtime PASS. |
| RP07 / AC01,02,05,06 | Preserve all original raw/cached acquire, owner0/negative/foreign/replay, pending cleanup and local complete(false) tables. Local false does NOT become global request. Pure MAX−1→MAX once, then EXHAUSTED once, REQUESTED, subsequent QUARANTINED/first reason; no wrap. Old/new cached gates both deny after global request across allowed local reset/recreation. | Old unchanged core/runtime tests; F08 composition requires pure finite MAX + all3 actual common Denied callers + exact no-reason-branch source proof. No Android MAX/reflection/reset bypass. |
| RP08 / AC06,07,08 | Inventory all5 acquisition callers and all outgoing private UI stream/terminal boundaries; no bypass of one publication lane. Every external operation finish in finally addresses own attempt, cleanup remains usable after request. All old permission/consent/focus/lock/source/session guards remain conjuncts. | Exact-source callchain/lock graph plus controlled integration each caller. Pure authority tests cannot close app wiring or whole86. |

## Old streaming and #92 compatibility before code

### R86-03 literal cancellation/event matrix (RP06, AC03/04/07)

| Schedule | Exact outcome, original P92/P06 event guards unchanged |
| --- | --- |
| Active A matched first cancel then duplicate/foreign | First true, duplicate/foreign false; private refs/queued private text cleared immediately, no Generated. Old WithdrawalRequested lifecycle only where previously required, no new event. sole OPEN receipt not a private/source grant; physical busy persists until actual worker/close settlement. |
| CleanupPending A matched cancel | Same Boolean/withdrawal semantics as old phases; no fake Finished/release before physical settlement. Finally settled at CLEAR gives exactly old own redacted Finished/priority, never private content. |
| SettledUndelivered A, B different-owner active, matched cancel A | First true; own redacted Finished once at CLEAR through same original receipt/main attempt/depth. B lease/status/epoch/engine cancel unaffected; repeat/foreign false; no new receipt and no source-current stronger requires on redacted event. |
| Source loss after private revoke while old lifecycle event remains eligible | Private callbacks0; only original mandatory redacted terminal at CLEAR after settlement with old event-specific guards. No new private access or invented callback if old behavior was silent. |
| Unsubscribe/same-owner accepted supersession/old silent discard | Clear/discard/ack own refs once, revoke/close receipt; listener0 as old contract. Same-owner rejected keeps original eligibility; different-owner B does not revoke A. |
| REQUESTED/COMMITTED BEFORE any new redacted admission | Even old mandatory redacted Finished discarded/acked, listener0. No bypass or second receipt. Already admitted callback may finish BEFORE commit only under unchanged R01 schedule. Global state never reset by cancellation. |

All rows NOT_RUN; active/cancel phase outcomes/priority additionally obey original
P92/P06–P10; event-specific lifecycle checks do not inherit private-source access
as a stronger requires. Receipt closure/ack never extends resource busy. Runtime
identity checks plus source chain prove private permission separated from sole
publication identity; private wipe remains qualified source evidence.


Current `LocalLlmCoordinator.publish` lines650–658 posts each update and checks
latestJob/cancel under lock before external subscriber calls. S86v2.0 preserves
this dispatch and every cumulative record; proposal coalescing is superseded.
Freeze exact source/test inventory including LocalLlmCoordinatorTest,
LocalAnswerUiTest, LlmTerminalObserverTest, VoiceQuestionRuntimeTest, original
LocalAnswerPolicy/core Unicode tests and any other actual stream consumers.
Classify each actual oracle: replacement cumulative prefix/final exactness;
owner-specific visibility; cancelled/stale PRIVATE callback suppression and old mandatory redacted lifecycle; status/error;
every intermediate callback/count/order. Every assertion remains unchanged.
A→AB→ABC means cumulative replacement of display content, never concatenation or
coalescing of queued dispatch. Incompatible implementation blocks the candidate,
not the old test. Source inventory is not runtime PASS or a claim that all old
stream consumers are already exhaustively audited.

SummaryRuntimeAuthorTest.cumulativeCallbacksAreReplacedAndBorrowedBytesNeverBecomePublicStorage
checks summary native cumulative replacement, not answer-stream delivery count.
Do not use it to prove old answer coalescing compatibility. `completeIfSettled`
lines506–528 releases inference after workerDone/pendingCloses0 BEFORE enqueueing
summary final. Preserve this order: receipt must not retain physical busy merely
until listener acknowledgement. All accepted P92/P05–P10/F01–F08 owner/epoch,
source authority, terminal priority, final-only, Fatal and default-null obligations
remain mandatory. Different-owner acceptance does not revoke A, same-owner rejected
B does not revoke A, accepted B does; latestJob is not summary authority.

## Readiness and future exact gates

R86-01 proposal explicitly permits pre-request-admitted callback before COMMITTED;
R86-02 separates operation/resource lifetime from retained publication identity.
These are reviewable resolutions, NOT reviewer acceptance or implemented fixes.
The full typed S86v2.0 is the oracle; no extra return semantics or test hooks
are invented. Each pure fixture creates an independent authority; Android global
quarantine fixtures run in a separate instrumentation process, never resetting the
production latch or poisoning later old tests. Existing controlled barriers/main
ports are preferred; unavailable observability is OPEN, not fabricated runtime.
ROOT canonical read_journal revision0/spec_draft/headNone/noentries is writer-reported,
not independently executed here. ROOT alone owns formal storage operations. Separate
writer/tester/reviewer, closed projection and exact precode review precede start.
This plan grants no prepare_checks/authorize/code/runtime stage.

## Literal typed API matrix supplement

| Scope | Required independent positive/negative outcomes |
| --- | --- |
| Process | New snapshot CLEAR/null/quarantined=false; requestUnknown gives same receipt on repeats REQUESTED/COMMITTED with sticky first reason, quarantined=true. Own pending commit at depth0 true→COMMITTED; wrong authority/active/replay false unchanged. Exhaustion first reason survives later unknown request and converse. |
| Publication | Gate publication current clear grant issues one OPEN receipt; repeated OPEN same identity. After own release receipt still usable; after revoke/close no replacement from grant. beginPublication OPEN+clear+noactive issues one attempt; foreign/revoked/closed/REQUESTED/COMMITTED/active null. finish own once true, replay/foreign false; no resource release. |
| Receipt end | revoke OPEN true→REVOKED, repeat/foreign false; running attempt stays active. close OPEN or REVOKED with no own active true→CLOSED; active/replay/foreign false unchanged. After active finishes deferred close succeeds once. Neither API invokes listener or acknowledges someone else's callback. |
| Operation | beginUse current clear/localclear/empty slot succeeds once; occupied/foreign/global/local quarantine null. finish own once CURRENT only stillcurrent clear, otherwise REVOKED; foreign/replay IGNORED. Run both Audio and Inference exact cleanup table rows, slot retained during pending; finish does not falsely confirm physical settlement. |
| Adapter | Actual main-only publication/commit checks precede callback; wrong-lane gives no callback/commit, generic failure+own cleanup. Pure deterministic lane proof does not stand for actual Looper proof. No callback/clock/I/O/join under monitor, no reverse edge, no busy-loop commit. |

After authorized implementation: preserve first RED, new exact candidate controlled
runtime, all original tests/full make check + make android-check + own exact CI/raw
XML inventory/release/source audit and independent review. No skip accepted. Exact
commands depend on final approved scope; mandatory existing suites are not narrowed.
All rows NOT_RUN; hardware/ASUS/live/#59/full MVP remain OPEN. No new budget granted.
