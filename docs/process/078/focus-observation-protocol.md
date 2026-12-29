# F78v1: ограниченное наблюдение host focus
## Статус, pins и бюджет
DRAFT_FOR_PRECODE_REVIEW, diagnostic only, code/run grant false. Writer unified89_writer прочитал AGENTS и technical-writer INSTRUCTIONS/TOOLS. База `2b5ea6f6c15479523d9ed8a576fcef565a02b309`, отдельная ветка
`docs/78-focus-observation`. Architect root; independent tester/reviewer отдельно. Исходный build и две отдельно разрешённые runtime попытки: оба runtime бюджета исчерпаны; оба raw negative сохраняются.
Следующий **отдельный** бюджет максимум1 testAPK build и1 targeted test run только после exact precode и source review grants. Этим документом он не расходуется.
Production APK должен соответствовать опубликованному source, не принятому по V26, `7d023bc3843a090b05d8a9496907303f869b4bf9` и зафиксированному artifact hash.
Gradle может компилировать unchanged native как dependency testAPK build; это не новый native experiment. Production APK не assemble/change. Старые45 Android test files main остаются неизменными. Изменять разрешено только новый
fontTwo test observer в diagnostic branch после принятия документов.
## Цель и предел наблюдения
Получить metadata до существующего host-focus failure: ActivityScenario.launch вернулся или нет; вызов onActivity вошёл/вернулся ли вовремя; на той же Activity
focus был false при responsive callback либо произошёл lifecycle change. Если host прошёл — весь existing2b5 draw oracle выполняется неизменённым.
Никаких исправлений layout/focus/IME, новых условий/таймаутов/ожиданий/retry/
sleep/recreation/stability requirements. Existing5s focus predicate остаётся тем же.
Timestamps — наблюдение, не новый timeout/condition и не причина продления budget.
По **последнему уточнению ROOT** запрещены новые ViewTreeObserver listeners,
OnDraw listener, draw hooks и invalidate/layout requests. Только lifecycle
callbacks и call snapshots. Existing SyntheticViewport78 pre/post draw logs
сохраняются. First actual draw и completed frame новым observer **не доказываются**;
если старый draw path не достигнут, оба UNKNOWN. DRAW_CALLBACK record не вводится.
## Новый подтверждённый системный факт
Tester лично подтвердил rawinteractive: ImmersiveModeConfirmation windowbc6b63
create34.895, recorded FocusEvent(hasFocus=true)40.181, remove46.064/dispose46.424.
Metadata addendum `78-focus-timeline-system-window-addendum.json`, SHA-256
`f8f996ccde74cbb7a01f77614fb0e18195d48071dff43acabed4a1ea14896786`.
Это system overlay, не permission dialog. Почему он появился и является ли причиной
полного failure — UNKNOWN. Observer различает responsive focusfalse и задержку
main callback; не ack/dismiss/remove overlay и не меняет среду, кроме unchanged
readiness. Факт — дополнительный вход, не исправление и не code/run grant.
## Точный opt-in observer и данные
Opt-in только
fontTwoServedImeAndReviewButtonsKeepPrivateVoiceStateOutOfSavedPayloads.
Другие tests и обычный host path получают прежнее поведение без observer.
Одна registration ActivityLifecycleCallbacks в host до launch; unregister в finally.
Callbacks фильтруют только VoiceInputActivity и пишут PRE_CREATE/RESUME/PAUSE/DESTROY;
не читают Intent/Bundle, не меняют Activity/сессию/фокус. Сохраняются только
System.identityHashCode instance как диагностическая identity и elapsedRealtime.
Один callback не считается доказательством identity lifetime за пределами run.
Log tag `SyntheticFocus78`, закрытые event labels:
LAUNCH_BEFORE, LAUNCH_AFTER, FOCUS_CALL_BEFORE, FOCUS_CALL_INSIDE,
FOCUS_CALL_AFTER, PRE_CREATE, RESUME, PAUSE, DESTROY, SUMMARY.
Elapsed monotonic milliseconds берутся из SystemClock.elapsedRealtime; seq/count
bounded integers. LAUNCH_AFTER не подменяет lifecycle proof. При исключении AFTER
записывается с redacted outcome ERROR, без message/stack/private fields.
Для **каждого уже существующего** onActivity вызова host focus predicate:
BEFORE на instrumentation thread перед вызовом; INSIDE непосредственно внутри
того же callback, тот же Activity instance; AFTER после return/finally.
Никаких дополнительных onActivity/predicate invocations и отдельного poll.
INSIDE записывает callback start/end elapsed, instance id, actual fontScale,
decor attached/isLaidOut, width/height и значение существующего hasWindowFocus
predicate. Снимки не участвуют в assert/решении; исходное значение focus и
логика возврата остаются прежними. Callback elapsed — разница monotonic значений,
а не время frame rendering. Observer не создаёт синхронизационный барьер.
Общий cap **128 log records включая зарезервированный SUMMARY**: максимум127
ordinary records, затем только bounded counters (без растущего списка/строк).
После cap не читать snapshots Views/Activity: только bounded dropped/event
counters, без дополнительного UI inspection/timing overhead.
SUMMARY в outer finally содержит terminal PASS/FAIL/UNKNOWN, числа launch/focus
entered/returned/true/false и lifecycle событий, emitted/dropped counts.
При cap drop факт явно фиксируется: отсутствие записи не означает отсутствие события.
Никаких raw query/text/intents/bundle/PCM/credentials/native/model output/window
content в observer. Timestamp fields не заменяют existing deadline/check.
## Cleanup и артефакты
Unregister lifecycle observer в finally даже при primary assertion/launch failure.
Это единственный новый observer resource. Не добавлять других listeners/cleanup
hooks. Attempt-all прежнего cleanup сохранён: font/IME settings, injection/seams,
ActivityScenario/coordinator и instrumentation fixture cleanup выполняются даже
после ошибки unregister. Сохранять primary Throwable; cleanup failures suppressed,
а если primary нет — cleanup failure становится terminal failure, не false PASS.
Новый observer не сбрасывает admission/quarantine/приложение или emulator.
После grant collector использует только существующий owned emulator5580.
До и после единственного targeted run: **полные** dumpsys window и power,
полный logcat, launcher readiness metadata, exact source/APK hashes/команда/exit/
raw result. Не усекать logcat до тега и не собирать только выбранное окно.
Это отдельные raw diagnostic артефакты в локальном хранилище; observer log остаётся
metadata only. На личном телефоне не запускать. Run не делает production/native/
live network/credential операций. Тяжёлый полный CI не входит в этот бюджет.
## Классификация исхода без причинных обещаний
- BEFORE без INSIDE/AFTER либо очень поздний AFTER: незавершённый/долгий onActivity
  или launch path. Если timestamps пересекают исходный5s interval, фиксируется
  crossing; не утверждать автоматически hang/main-thread root cause.
- INSIDE/AFTER responsive, focusfalse на той же identity: наблюдён focusfalse,
  не доказана причина потери фокуса.
- PAUSE/DESTROY/смена instance между snapshots: наблюдён lifecycle transition,
  не предположение о причине recreation.
- Existing SyntheticViewport78 draw checkpoints достигнуты: указать конкретные
  старые записи/oracle result. Новый observer не доказывает firstdraw/framecompletion.
- Cap/launch failure/отсутствие нужных записей/плохие артефакты → INCONCLUSIVE,
  без замены сырого отказа зелёной интерпретацией. Возможны несколько наблюдений.
## AC и передача
| AC | Независимая проверка до расхода budget и затем evidence |
| --- | --- |
| F-01 | Source diff: только opt-in metadata observer fontTwo, unchanged launch/focus predicate/5s/все2b5draw assertions, no new waits/listeners/production/old45tests changes. |
| F-02 | Bounded events/timestamps/same-instance snapshots и cap128 с SUMMARY/drops; lifecycle registration1/unregisterfinally. Source review схемы и единственный runtime raw log после grant; observer не влияет на boolean predicate. |
| F-03 | Existing secure/font2/IME/fullrect/exactquery/privacy/cleanup oracle сохранены; primary/suppressed attempt-all, observer failure не даёт false PASS. Source review и raw result, отсутствие пути не объявлять runtime PASS. |
| F-04 | Collector raw pre/post FULLwindow/power/logcat/launcher metadata/source+APK hashes/owned5580/exit сохранены;1build+1targetedrun максимум, без повторного запуска после failure. |
| F-05 | Итог различает blocking-call evidence/focusfalse/lifecycle/draw checkpoint/UNKNOWN без новой причины; оба предыдущих raw negatives и formal78BLOCKED14 остаются. Нет mark_tested/merge/fullMVP grant. |
Writer → independent tester plan → independent precode reviewer → ограниченный
observer implementation → exact source reviewer grant → root bounded collector.
Это не часть принятого product S78 bundle. Откат — изолированный revert/отказ от
новой diagnostic ветки, без изменений production/evidence/settings пользователя.
