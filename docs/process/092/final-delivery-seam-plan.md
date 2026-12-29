# FP92v1.0: independent settled final-delivery seam plan

DRAFT_FOR_PRECODE_REVIEW; code/build/runtime/eval grant NONE.
Tester unified89_tester; AGENTS.md и tester INSTRUCTIONS/TOOLS прочитаны.
Вход [supplement v1.0](final-delivery-seam.md), writer commit
`24bda4fc72399e6c1fcbecef4ef621fedb36779b`, SHA-256
`239c6125f7495717ee237290da71728b826f763cff6f065e0cde76b48b183322`.
База actual source `64730489eaceee40089e0d75563e736d9524ec73`.
Прежние S1.1/P1.1 pins ed0ca81b…4571 / d513bc17…81dd неизменны.
Это дополнение P07, не новая AC/замена P01…P15/P03a/Q7. Всё NOT_RUN.

## Уровни, матрица и неизменные условия

A — controlled actual coordinator/main/issued lease; S — exact source audit.
Только existing fake Engine/store/real issued SourceAuthority, main webMain и
существующие bounded barriers. No native/model/live/reflection/global handler.
Не ловить Fatal внутри production R, не подменять R surrogate delivery.

| Cases | AC / P | Expected evidence |
| --- | --- | --- |
| F01 | AC-03/08, P07 | Posted-main receiver outside locks; defaultnull compatible; A+S. |
| F02–F03 | AC-03, P07 | Actual same R, real Fatal identity, once/final latch and later fresh job; A+S. |
| F04 | AC-03/04, P05–P10 | Held/stale/double/epoch/access/unsubscribe/supersede unchanged; A+S. |
| F05–F06 | AC-03/04, P07 | Receiver throws before/after delivery: exact same request cleanup semantics; S, observability gap below. |
| F07 | AC-03/04, P07 | Inline actual R and listener reentry, then Fatal cannot cancel fresh B; A+S. |
| F08 | AC-03/08, P07 | Wrongthread rejects before callback; attempt-all queue cleanup, private wipe S-only; A+S. |

**F01.** Constructor optional receiver omitted/null: existing callers compile;
source diff leaves stream/progress/deadline/guards/admission/physical ownership
unchanged. Actual settlement under lock posts existing main wrapper, never calls
receiver directly. Source callchain shows wrapper invokes receiver outside both
coordinator/inference locks. Receiver records actual main Looper/thread and stores
exact provided Runnable identity; no UI snapshots/text. Private lock ownership
is source proof, not reflection or timing inference. Queue is not physical release.

**F02.** Capture settled R; source/owner/subscription/epoch valid, busy false and
controlled Engine close completed. Drain SAME R inside webMain with try/catch of
one precreated SyntheticFatal object OUTSIDE R. Listener Finished count1 then throws
that object; observed catch must be same identity. Repeat R callback0, cancel ticket
false after Delivered. Listener RuntimeException counterpart returns without retry;
no raw error string/private text reaches UI/log. Source finally owned.fill remains
mandatory, but caught Fatal does not itself prove a runtime wipe.

**F03.** After F02 catch, use explicit fresh accepted job with valid current access;
assert controlled engine/physical ownership settles and exactly one expected final.
Retain first immutable Generated String across callback/new job/cleanup unchanged.
No automatic restart/replay required; test performs fresh action. Runtime success
of new job demonstrates process/dispatch usability, not physical String erasure.

**F04.** Hold captured R then separately unsubscribe owner, same-owner accepted
replacement, epoch cancellation and whole-source revoke: no stale Generated or
UI/offer restoration; original redacted final/silent suppression matrix unchanged.
Other-owner accepted B does not suppress valid A. Repeated same R final0 after first
run. Source audit confirms old current/epoch/phase/access checks are still inside
production delivery; seam does not short-circuit them or alter old cancellation.

**F05.** Receiver throw-before-R and queue-R-then-throw: exact source wrapper catch
withdraws only same still-current SettledUndelivered request; local access/content
closed, pending owned bytes filled/null. Does not increment epochs, cancel foreign
B, replace status/job, retry/fallback or fabricate Finished. R retained after throw
would drop once withdrawn. Same original Throwable rethrown after cleanup, no masking.
**OBSERVABILITY GAP G01:** receiver executes in private posted wrapper; capturing
only R cannot catch receiver's own outward throw before it reaches Looper. Real
process crash/global handler/new unapproved wrapper port forbidden. No runtime PASS
for these branches. Source-only treatment needs explicit architect/writer acceptance
before dependent code; otherwise these fixtures remain BLOCKED, no invented seam.

**F06.** Receiver runs actual R inline: if listener Fatal exits after Delivered,
wrapper cannot rewrite that Delivered result. For source-current mismatch/Withdrawn/
Delivered no new withdrawal. Same original Throwable identity survives; byte wipe
ordering source proof. Dynamic unsafe wrapper-outward throw shares G01; do not
claim F02's captured-R Fatal also tested the receiver-wrapper exception boundary.

**F07.** Safe runtime receiver captures R. While draining R on main listener sees
A physically settled, explicitly accepts fresh B, then throws precreated Fatal;
catch outside R same identity. B remains owned/active, cancel count unchanged and
settles to its own final after controlled release. Separate source proof covers
inline-receiver wrapper unwind after reentry without cancelling/revoking B (G01).

**F08.** Run captured R from owned non-main test thread: checkMain throws before any
listener, then join boundedly; valid main drain afterwards still follows old state
checks. Cleanup attempts all: release controlled worker/closer, unsubscribe owned
callbacks, shutdown own coordinator, clear ALL captured R, detach issued-source
fixture/delete owned temporary data. Preserve primary; secondary suppressed with
self-suppression protection, no cleanup error labelled PASS. Private detached decode/
owned byte replace/drop/cancel/finally/Fatal wipe paths enumerated by source only.

## Передача и предел

Exact supplement+plan review → ROOT formal invalidate/reaccept/reauthorize → narrow
seam code → independent exactsource review → separate bounded build/runtime grant.
No model/Q7/ASR budget inherited; old assertions/native guards/timeouts unchanged.
G01 requires disposition before implementation. All cases currently NOT_RUN;
no test_report/mark_tested/merge/fullMVP/hardware/live PASS from this document.
