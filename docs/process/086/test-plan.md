# #86: независимый план общего допуска

## Версия и независимость

P86v1.1, tester `admission86_tester`. **PLAN READY / NOT ACCEPTED / NOT EXECUTED**.
Issue [#86](https://github.com/Poltava49/stella_android/issues/86), parent #83/B2.
База приложения `1496cd46401cfaba02ca0171614cfdade2d5c7c4`.
Входной коммит спецификации `c52ac81fd0c455b9a99fa9ba83b26f2b8d25b970`.
[S86v1.0](../../specs/086-shared-runtime-admission.md) SHA-256
`37019826b614e20dabab1869aa88d8389048dfa7fa9db826d2bff21dc80d36ec`;
[source notes](spec-notes.md) SHA-256
`8a9b1442b6a8cdaf3888cfa0791c935e66852fae632e1ee81386c85011a62c63`.
Точные SHA плана и итогового коммита фиксирует интегратор вне принимаемого дерева.

Прочитаны AGENTS.md, tester INSTRUCTIONS/TOOLS, общие команды и шаблон плана.
Tester не пишет реализацию и не принимает собственный план. S86 остаётся proposal;
до кода отдельный reviewer принимает точные S86/P86 и формальную проекцию, если она создана.
[Заметки тестировщика](tester-notes.md) фиксируют узкую проверку исходников и границы передачи.

## Матрица до реализации

| AC | Нормальный oracle | Отказ, граница, отмена | Группа, среда, доказательство |
| --- | --- | --- | --- |
| AC-01 | Общая authority допускает acquire только до latch | Stale clear snapshot не разрешает acquire после latch | F01/F02, JVM controlled barriers, exact grants/snapshots |
| AC-02 | Legacy standalone return/ownership/local quarantine прежние | Нет auto-global от local false, foreign/stale inert | F03, unchanged core tests и старый Android multi-branch test |
| AC-03 | Current grant получает один opaque attempt и CURRENT | Latch before begin даёт null; late finish REVOKED; replay/foreign IGNORED | F04/F05, JVM/fake driver counters и identity |
| AC-04 | Пока attempt pending, early true не освобождает grant | Local false сохраняет slot; позднее завершение не снимает quarantine | F06, полная таблица обоих gates, bounded worker joins |
| AC-05 | Checked namespace выдаёт положительные уникальные owner | MAX один раз, EXHAUSTED затем QUARANTINED; все3 callers отказаны до side effect | F07/F08, pure MAX fixture + actual Android QUARANTINED + shared Denied branch source proof |
| AC-06 | Одна process authority у cached и новых gates | Lifecycle и legacy local reset не снимают global latch | F09, source inventory и isolated instrumentation process |
| AC-07 | Все5 production admission/dispatch/delivery paths проверяют общую authority | Cancel/privacy/session guards и адресный cleanup сохраняются | F10/F11, controlled integration fakes, raw XML и source audit |
| AC-08 | Exact принятые docs/candidate имеют independent evidence и собственный CI | Skip, чужой SHA, открытый обязательный software AC запрещают PASS | F12, serial local gates, matching CI, reviewer decision; hardware OPEN |

## Правила будущих fixtures

Все F01–F12 обязательны. Пока это expected values, а не результаты исполнения.
Каждая запись содержит exact SHA, case/test ID, установленный порядок событий, полный return,
snapshot, identity и счётчики фактических factory/capture/delivery/cleanup calls.
Не ограничиваться «не упало» или итоговым busy. Oracle берётся из S86 и literal MAX,
а не из production constants/сгенерированного самоотчёта.

Конкуренцию задают latch/barrier/future и контролируемая очередь, без sleep и гонки по времени.
Проверить оба явно установленных порядка, затем конечный interleaving нескольких callers;
не объявлять scheduler stress доказательством всех расписаний. Bounded await — защита от зависания,
не performance oracle. В finally отпустить fake worker и join; не оставлять живые потоки.
Никаких native/ASR экспериментов для этих synthetic admission fixtures.

### F01 — Начальное состояние и первая причина (AC-01)

Новая authority: snapshot(false,null); quarantineUnknown первый раз true,
далее false, snapshot(true,UNKNOWN_CROSS_RESOURCE) неизменен. При общей authority
Audio/Inference snapshots quarantined=true и busy presentation даже без owner/kind.
До latch free gates допускают по одному grant; занятый gate сохраняет прежний отказ.
Все AudioKind и InferenceKind проходят тот же общий запрет, новых kinds не появляется.
Отдельные default-constructed gates остаются автономными, не получают чужой process latch.

### F02 — Acquire против latch и stale snapshot (AC-01)

Для обоих gates и cached reference установить: прочитан clear snapshot → другой worker
завершил quarantineUnknown → raw acquire. Audio false, Inference null, нового grant нет.
Другой порядок: acquire полностью завершён → latch. Grant исторически выдан, owns своего Audio
остаётся адресным cleanup predicate; canExecute/beginUse после latch не дают execution.
Уже выделенный положительный owner number не обходит отказ позднего acquire.
Одновременный запуск без установленного порядка допускает только эти два результата;
после завершения latch ни raw, ни cached old gate не выдаёт следующий grant.
Source audit подтверждает один monitor для проверки global/local и изменения local owner/lease,
без промежутка clear-check→raw acquire и без обратного lock edge.

### F03 — Неизменные legacy результаты (AC-02)

Без новых attempt API повторить unchanged AudioOwnershipTest/InferenceOwnershipTest и их
foreign/duplicate cleanup сценарии. Audio принимает opaque owner0 и negative, owns остаётся true
для собственного local-quarantined owner; late true/release не снимают local quarantine.
Inference matching complete(false) без pending возвращает false, active очищен, local quarantine true.
Общая authority при этом clear: другой resource gate не получает автоматический global запрет.
Foreign/stale complete/release не меняют owner, slot или quarantine и не latch-ят процесс.
Explicit quarantineUnknown отдельно запрещает оба gates. Successful own cleanup после global latch
может освободить ещё не local-quarantined grant, но общий latch остаётся.

Старый VoiceAdmissionTraceTest.sendBranchesUseActualButtonListener выполняется без изменения:
в одном test ветви quarantine → resetForTests → modal → accepted остаются достижимыми.
Сохранить прежние exact rejection reasons/counters и accepted duplicate-send oracle.
Нельзя вместо этого reset-ить global authority, разбивать/ослаблять старый test или auto-promote false.

### F04 — Attempt identity, slot и завершение (AC-03)

Для current clear grant beginUse выдаёт opaque reference; повторный beginUse до finish даёт null.
Foreign owner/lease, свободный gate и local/global quarantine дают null, external-call counter0.
На clear current grant finish своего pending возвращает CURRENT один раз; replay IGNORED.
Foreign attempt от другого gate, другого grant или authority → IGNORED, собственный slot сохранён:
новый beginUse всё ещё null, затем finish своего attempt даёт ожидаемый CURRENT/REVOKED.
После CURRENT следующий non-cleanup шаг получает новый attempt, не переиспользует прежний.
Старый attempt после cleanup/reacquire не снимает slot нового owner; identity сравнивается по reference.
API/source audit: нет public issuer/reset/seed, payload/истории/callback registry.

### F05 — Latch вокруг использования и поздняя доставка (AC-03)

Порядок A: latch → beginUse/queued operation. Null и0 factory/native-fake/PCM/Ready/result calls.
Порядок B: beginUse → вход в fake blocked call → latch. Пока call не вернулся, attempt pending;
watchdog не finish-ит его за worker, новый beginUse/acquire запрещён. После отпускания fake call
finish в finally → REVOKED,0 Ready/PCM/proposal/LLM-result delivery; поздний ресурс остаётся
в ledger старой операции и очищается только её cleanup. Snapshot не объявляет resource released.
Проверить также latch после CURRENT, но до отдельного queued delivery: нужен новый допуск;
старый CURRENT не разрешает доставку. Прежние fresh session/privacy checks дополнительно действуют.

Отдельно рассмотреть beginUse → latch до physical call. Проверить caller fence и отсутствие
произвольного yield между fence и call, но не обещать атомарный physical start/force-preemption.
Допущенный до latch call может вернуть ресурс позже; oracle требует revoked delivery и адресный
cleanup, а не невозможного «любой side effect после latch равен0».
Source audit: monitor не удерживается во время fake/platform/native call, callback/clock/I/O/join.

**Precode OPEN question — delivery linearization.** У S86 остаётся точная граница между
допуском delivery и физическим callback вне monitor. F05 устанавливает0 новых delivery calls,
если latch предшествует beginUse данного queued delivery шага; late finish REVOKED также
не выдаёт новую authority. Но begin/fence/CURRENT, полученные до latch, не доказывают
универсальный0 физических callbacks после latch. Reviewer должен определить допустимый
stream/terminal delivery oracle для уже допущенного шага и необходимость S86vnext до кода.
Этот план не ослабляет S86 и не объявляет вопрос закрытым runtime/source proof.

### F06 — Полная pending cleanup таблица (AC-04)

Для каждого случая начать с собственного grant+pending attempt и сохранить exact identity.

| Вызов до finishUse | Точный expected |
| --- | --- |
| Audio release(owner) | false, owner и pending сохранены |
| Audio completeCleanup(owner,true) | false, owner и pending сохранены |
| Audio completeCleanup(owner,false) | false, local quarantine=true, owner/pending сохранены |
| Inference complete(lease,true) | false, lease/pending сохранены |
| Inference complete(lease,false) | false, local quarantine=true, lease/pending до реального finish |
| Повторный false quarantined grant | Инертен; slot и первая причина не меняются |

После Audio local false finish своего attempt → REVOKED; quarantined Audio owner остаётся
адресным владельцем. После Inference local false finish → REVOKED, active очищен,
local quarantine остаётся. Late true/replay/foreign не снимают local/global latch.
После early true при clear current grant finish → CURRENT; затем обычный успешный cleanup
может освободить grant. Снятие attempt slot само не считается cleanup ресурса.
Повторить с explicit global latch, foreign owner/lease и attempt другого gate.
При fake blocked call control может latch-ить процесс и вернуться до освобождения worker;
не ожидать завершения native под общим monitor и не подменять unknown успешным release.

### F07 — Checked owner namespace (AC-05)

Новая authority выдаёт1,2,… без повторов; конечный interleaving двух allocators даёт ровно
число успешных уникальных положительных owner. Private finite fixture задаёт counter=MAX−1
только в отдельном pure test: следующий Granted(Long.MAX_VALUE), следующий Denied(EXHAUSTED),
latch reason OWNER_NAMESPACE_EXHAUSTED, counter не меняется. Затем Denied(QUARANTINED),
без wrap в Long.MIN_VALUE/0 и без throw/fallback. Два concurrent allocators при MAX−1 получают
ровно один MAX и один EXHAUSTED, дальнейшие QUARANTINED.
quarantineUnknown после exhaustion возвращает false и не меняет первую причину;
если unknown latch был первым, nextOwner сразу QUARANTINED без increment/EXHAUSTED.
Старое число MAX не разрешает новый acquire после exhaustion.
Нет production seed/reset/small configured maximum; точное private поле fixture сверяется после кода.

### F08 — Все три Denied callers (AC-05)

Предложенный root способ доказательства до кода, **AWAITING INDEPENDENT REVIEW**:
pure F07 доказывает typed Denied(EXHAUSTED) и sticky first reason; каждый Android caller
получает реальный process-global Denied(QUARANTINED) в отдельном instrumentation process.
Независимый source oracle требует один общий is-Denied handler для обоих OwnerDenial:
никаких reason-specific bypass, fallback owner или отдельного успешного пути EXHAUSTED.
Это композиционное доказательство, не фактический Android MAX run и не уже полученный PASS.

При фактическом QUARANTINED проверить:
SpeechCoordinator.start и FullSpeechCoordinator.start → null,0 session/factory/dispatch/acquire calls.
AudioDiagnosticService не создаёт CaptureRequestDispatcher/capture/route и не продвигает новый
запрос в FGS без owner. Pending dictation получает typed CAPTURE_ERROR, не queued/acquired;
UI snapshot generic, service stopSelf/START_NOT_STICKY. Исключения/owner0 не обходят отказ.
Never-acquired onDestroy не latch-ит unknown и не очищает чужой owner.
Существующая service instance с выданным owner сохраняет Stop/cleanup; foreign/stale Stop
не затрагивает нового owner. Для Android process-global fixtures отдельный instrumentation process.
Никаких Android MAX reflection, production seed/reset/finite-MAX hook либо инкрементов до MAX.

Принятие F08 потребует одновременно: runtime F07 на pure MAX, runtime QUARANTINED для всех3
callers с перечисленными нулевыми side effects и личный source proof общего Denied handler
на exact candidate. Только их совокупность покрывает EXHAUSTED caller path композиционно;
source audit отдельно не заменяет эти runtime проверки. Если реализация разделяет обработчики
по reason или имеет reason-specific bypass, композиционный oracle неприменим: EXHAUSTED
ветвь остаётся OPEN до отдельно принятого изменения контракта/плана. Reviewer должен явно
принять этот способ доказательства S86/P86 до кода; root предложение не является code grant.

### F09 — Shared wiring, cached reference и legacy reset (AC-06)

Лично проследить production singleton RuntimeAdmission.authority до AudioRuntime и всех
поколений InferenceRuntime.ownership, включая constructor-cached LocalLlmCoordinator reference.
После global latch cached old и freshly obtained gates оба отказывают acquire/beginUse.
Activity/service/coordinator recreation не создаёт новую authority и не очищает latch.
В отдельном instrumentation process: legacy local quarantine → допустимый resetForTests создаёт
новый local gate с той же authority; global clear остаётся clear. Отдельно global latch → допустимый
local gate replacement → old/new gates DENIED. Pending attempt/active non-quarantined работа не
должны терять свой gate/lease при reset; source+fixture проверяют запрет такого replacement.
Никакой branch hook не очищает global latch и не публикуется как production recovery.
Старый multi-branch oracle F03 выполняется неизменным, новые irreversible cases не загрязняют его process.

### F10 — Production boundary inventory (AC-07)

Для каждой строки установить controlled schedule queued-before-admission и blocked-after-admission
из F05, записать exact call/delivery/cleanup counters и состояние старого owner.

| Caller | Обязательные границы и oracle |
| --- | --- |
| AudioDiagnosticService | Allocator/acquire, setup/capture/read; finish в finally; revoked PCM zeroed и не передано decoder, own cleanup сохраняется |
| SpeechCoordinator | Factory/initialize/route/probe/speak и callbacks; revoked callbacks не создают новую речь, session/route guards прежние |
| FullSpeechCoordinator | Те же границы, queued speakText/cached authorization; прежний fullSpeech consent не расширен |
| DictationCoordinator | reserve gate, queued decode attempt/finally, executable cancellation; revoked text не становится proposal, PCM очищается |
| LocalLlmCoordinator | Cached gate.acquire и общий start/job path для answer/install/delete; queued operation/finally, stream+terminal delivery после latch запрещены |

Source inventory через rg сверяет все acquire/allocator/dispatch/delivery sites, не только названные
UI presentation checks. Старые coordinator cancellation/source-close/worker-exit barriers сохраняют
lease до known cleanup; finishUse не освобождает его преждевременно. Fake failures на setup/operation
и отмена до/во время/после operation не пропускают finally; cleanup не требует execution attempt.
Generic boolean не доказывает physical/native cleanup и не снимает explicit global latch.

### F11 — Guards, presentation и composite ordering (AC-07)

До UI click snapshot может быть clear, затем latch: authoritative gate всё равно отклоняет
action. Home/Assist/VoiceInput/VoiceQuestion/LocalAnswer/speech controls показывают OR busy/quarantine;
не заменяют unlock/permissions/consent/session freshness/target validation. Generic restart text
не раскрывает namespace/token/exception/PCM/question/answer. Нет автоматического restart/recovery.
Повторить старые private/lock/Stop/unsubscribe/epoch/owner-cancel/late-callback fixtures без изменения.
Новый admission не даёт authority69, нового согласия либо права на background microphone.

Для будущего composite wake проверить pure orchestration/fake: inference grant сначала,
audio grant вторым; отказ audio освобождает только собственный неиспользованный inference lease,
без native calls. Foreign/new owner's lease не трогается; global latch сохраняется.
Не создавать wake service как fixture для #86 и не объявлять отсутствующего future83 caller готовым.

### F12 — Gates, evidence и приёмка (AC-08)

На exact candidate root запускает тяжёлые проверки последовательно: make android-check
(JDK17/SDK36/build-tools35.0.0: core tests/JaCoCo branch≥70%, lint, Debug/AndroidTest/Release),
затем make check (format/Ruff/mypy/docs/process tests/coverage/diff/audit). Отдельно обычный
неизменённый matching CI со всеми обязательными jobs и новым instrumentation inventory.
Tester лично сопоставляет raw XML IDs/returns/failures/errors/skipped с accepted plan и source;
подтверждает process isolation global fixtures, сохранив старые tests/guards/oracles/CI/deps/models.
Reviewer принимает тот же exact SHA по полному evidence; интегратор отдельно проверяет права,
защиту main, merge SHA и последующие обязательные main checks. Чужой GREEN не подменяет этот CI.

Источник каждого лог/артефакта, SHA-256, command/exit/run/job/attempt сохраняются отдельно от
subject commit. Пропущенный обязательный subcase — OPEN, не PASS; AC06/07/весь86 нельзя закрыть
только pure core tests. Возможный split требует отдельного принятого контракта до кода.
Никаких дополнительных ASR/native/аудио экспериментов или бесцельных unchanged reruns.
Hardware/ASUS/acoustic/physical route/full83/fullMVP остаются OPEN/NOT_CHECKED.

## Среда, риски, результаты и откат

Synthetic owners/leases/PCM/text, fake drivers/clock/queues, не данные пользователя.
Глобальный latch необратим внутри процесса; чистоту fixtures обеспечивает отдельный процесс,
а не global reset. Blocking native физически не отменяется core monitor; resource ledger и
адресная поздняя очистка сохраняются. Реальные Android/native/ASUS результаты UNKNOWN.
Все8AC сейчас OPEN; исполняемые fixtures и проверки не создавались/не запускались.
Новая feature не требует искусственного RED отсутствующего API; конкретный legacy regression
при обнаружении сохраняется с исходным SHA/actual, исправление получает новый candidate/evidence.
Изменение spec/существенного плана возвращает precode review. При несоответствии oracle
не менять: передать контрпример root/разработчику. Docs rollback — revert новых документов;
feature rollback требует confirmed cleanup либо завершения процесса при unknown и regressions.
Следующий адресат root, затем отдельный независимый reviewer точных S86/P86 до кода.
