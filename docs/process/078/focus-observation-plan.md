# FP78v1: независимый план наблюдения focus

DRAFT_FOR_PRECODE_REVIEW, diagnostic only; code/build/run grant false.
Tester `unified89_tester`, прочитаны AGENTS.md и tester INSTRUCTIONS.md/TOOLS.md.
База `2b5ea6f6c15479523d9ed8a576fcef565a02b309`, отдельный worktree/ветка.
Вход [F78v1](focus-observation-protocol.md), writer commit
`14ebad6be77c409cd5b32eae7afcb433f7a9ef73`, SHA-256
`6e123b1b425cbd463d7adeecf7d2bfbbc19de870cbe8f8f3b649aab0297a5e25`.
Root уточнил metadata: numeric thread ID без Thread.name, lifecycle identity/time
only, BEFORE/AFTER id0 без Activity inspection, INSIDE peekDecorView.
Уточнения подлежат review вместе с планом, не молчаливое изменение протокола.

## Цель и исходные факты

Наблюдать существующий hostfocus путь одного
`fontTwoServedImeAndReviewButtonsKeepPrivateVoiceStateOutOfSavedPayloads`.
Исходный build и две отдельно разрешённые runtime попытки исчерпаны. Старые
raw negatives не переписываются. Production APK — exact7d опубликованный,
**не принятый по V26**; diagnostic ветка не accepted product candidate.
Formal78BLOCKED14 остаётся. Отдельный новый бюджет1testAPKbuild+1targetedtest
только после exact independent precode и source grants; сейчас NOT_RUN.

Raw interactive log SHA `b4c6a6b9c2d5521cb04408f0d4095e7d1653486aafff485f6b5e73ba143da042`:
Activity recreation после launch доказана, causal role UNKNOWN. Пропущенный ранее
systemwindowbc6b63 ImmersiveModeConfirmation имеет direct hasFocus=true event40.181;
это не permissiondialog. Correction addendum SHA
`f8f996ccde74cbb7a01f77614fb0e18195d48071dff43acabed4a1ea14896786` сохранён.
Почему overlay появился/объясняет ли весь failure — UNKNOWN. Observer не dismiss/
ack overlay и не меняет среду, focus, layout, waits или requires.

## Матрица и строгие проверки

| AC | Кейсы | Ожидаемое доказательство |
| --- | --- | --- |
| F-01 | O01 | Only opt-in metadata, unchanged original predicate/5s/2b5draw/privacy assertions; no behavior fix. |
| F-02 | O02–O04 | Closed metadata, paired timestamps/thread IDs/actual instances, bounded127ordinary+reservedsummary, lifecycle cleanup. |
| F-03 | O05 | Original validation/draw/private-state/resource cleanup untouched; no false PASS from observer error. |
| F-04 | O06 | Exact APKs/owned5580/full raw pre/post artifacts, no budget extension. |
| F-05 | O07 | Classification separates observations/unknowns, preserves negatives, no merge/acceptance grant. |

**O01 source gate before build.** Diff only permitted new test observer path;
fontTwo opt-in, other host callers unchanged. Existing ActivityScenario.launch and
focus poll kept; each existing onActivity invocation exactly one original
hasWindowFocus read determining boolean. Instrumentation does not add callback,
poll, sleep, stability condition, invalidate/requestlayout/recreation, timeout or
swallow original failure. webEventually5s measured after condition return is NOT
hardwall5s across blocked onActivity. No new ViewTree/OnDraw/focus listeners.
Existing2b5 overlay/drawlogs/oracles remain unchanged, not new frame observations.
Old45 testfiles/product/native sources untouched. Unchanged native compilation as
build dependency is not permission for new native experiment.

**O02 metadata schema/source gate.** Tag SyntheticFocus78; only LAUNCH_BEFORE/
LAUNCH_AFTER/FOCUS_CALL_BEFORE/INSIDE/AFTER/PRE_CREATE/RESUME/PAUSE/DESTROY/SUMMARY.
Numeric seq/counters/threadID/elapsedRealtime only; no Thread.name/private data.
BEFORE/AFTER instrumentation records id0, no Activity/View snapshot. INSIDE uses
actual callback instance identityHashCode, start/end timestamps, own fontScale,
peekDecorView attachment/layout/dimensions and ORIGINAL focus boolean. No .decorView
creation for metadata; no second hasWindowFocus call; absent decor explicit missing,
not auto-created or assumed ready. Lifecycle only identity/time/threadID; PRE_CREATE
must not read/create decor or call focus. No Bundle/Intent/text/windowcontent/PCM/
credentials/modelstrings/Throwablemessage/stack in observer. Error AFTER redacted.

**O03 bounded observer.** Total max128 records INCLUDING terminal SUMMARY:
127 ordinary then counters only. Counters saturate, no growing lists/strings or
unbounded dropped counts. After cap no Activity/View snapshots; only bounded event/
dropped accounting, no extra UI inspection. Verify every eventpath and summary
reservation by source audit before spending run. Summary contains PASS/FAIL/UNKNOWN,
launch/focus entered/returned/true/false/lifecycle/emitted/dropped counts; final cleanup
error cannot be labelled PASS. A dropped record is not proof event absent. Numeric
thread IDs distinguish callback timing, not a new synchronization mechanism.

**O04 paired timeline oracle.** Launch BEFORE/AFTER monotonic; existing focus calls
BEFORE→INSIDE(start/end)→AFTER/finally, with same invocation association in bounded
seq metadata. Exceptions retain ERROR AFTER without raw message. No Activity identity
borrowed for BEFORE/AFTER. Lifecycle ordered by observed callback times, not inferred
firstdraw. Check durations and crossings of existing5s interval; callback blocking
can exceed it without proving persistent responsive focusfalse. Sameinstance/font/
layout snapshots are observations, never new admission/stability predicates.

**O05 resources/original assertions.** Exactly one observer lifecycle registration
beforelaunch, unregister finally on launch/poll/body failure. Registration failure
must not strand registered earlier injection/env overrides. Attempt-all original
font/IME/seam/ActivityScenario/coordinator cleanup even after observer unregister
failure; primary Throwable retained, secondary suppressed. If no primary, cleanup
failure fails. Existing font2/actualIME/fullrect/exactquery/privacy/secure/48dp and
sameeditor/drawgeometry/4pxpixel oracle+readablePNG remain mandatory if reached.
Observer callback is not actual draw, framecompletion or release. No proof for
unreached assertions. Source acceptance tests observer policy; runtime is not
unbounded failure-injection matrix or reason to add new hooks/reflection.

**O06 collector gate.** Root only, after grants:1testAPKbuild+1targetedtest, no retry
on failure. ProductionAPK hash fixed7d; testAPK/source hash fixed new observerSHA;
command/exit/ABI/display/density/time recorded. Existing owned emulator5580 only,
readiness boot/awake/unlocked/launcherfocus documented, without overlaydismiss.
Full pre/post dumpsyswindow/power/logcat retained, not tag/window filtered substitute.
Do not confuse collector snapshots after cleanup with window ownership during poll.
Record allcap/dropped/missingartifact states explicitly. No productionassemble,
native experiment/fullCI/live/physicalphone/model/credentials operations. Tester
reads raw, hashes and source, not author summary alone.

**O07 classification without causal claim.** BEFORE missing INSIDE/AFTER or late
return→call notobserved completed/longcall; no automatic mainhang diagnosis.
ResponsiveINSIDE/AFTER sameidentity+false→observed false, not cause. Changedidentity/
PAUSE/DESTROY→observed recreation/lifecycle, not why. Correlate actualsystemwindow
focus evidence with recorded intervals without claiming permissiondialog or proving
fullfailure. Contextfont2 vs actualActivityfont may be distinguished ONLY from
recorded values; globalconfig2 alone insufficient. Existingdrawcheckpoints reached→
report precise oldoracle outcome; firstdraw/completedframe remain UNKNOWN. Cap,
missingrecords/artifacts/launchfailure→INCONCLUSIVE. Multiple categories may coexist.

## Передача и предел результата

Все O01–O07 NOT_RUN. Лёгкие document/diff checks не runtimePASS. После independent
S/P acceptance автор может реализовать observer, затем независимый exactsource
review, затем root отдельно подтверждает collector grant. До этого code/build/run
запрещены. Это не изменение product S78bundle и не снятие BLOCKED14; no mark_tested,
merge/fullMVP/hardware/live PASS. После единственного run сохранить результат,
не расширять investigation/не увеличивать timeout ради GREEN.
