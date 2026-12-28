# #86: общий допуск аудио и inference

## Статус и область

Версия1.0, **PROPOSAL / NOT ACCEPTED**. Issue #86, parent #83/B2.
База `1496cd46401cfaba02ca0171614cfdade2d5c7c4`.
Writer admission86_designer; окончательный архитектор root. До кода нужны отдельный план
тестировщика и независимое precode-принятие. [Source notes](../process/086/spec-notes.md).

Цель — один process-lifetime допуск для audio/inference gates, необратимого общего quarantine
и checked namespace AudioRuntime. Общий monitor закрывает check-clear→latch→raw acquire race,
включая cached old gate. Старый адресный cleanup сохраняется. Здесь нет wake-сервиса,
микрофона, native streaming, новой модели, VOICE_ACTIVATION kinds или новых разрешений.
052/069/081, private consent и аппаратные/fullMVPAC не переопределяются. Future83 composite
ledger будет отправителем нового unknown-сигнала; этого caller ещё нет в базе.

## API и состояние

| Новый core API | Точный смысл |
| --- | --- |
| `RuntimeAdmissionAuthority()` | Clear authority, private counter0. В production ровно одна immutable process instance. |
| `ProcessQuarantineReason` | UNKNOWN_CROSS_RESOURCE, OWNER_NAMESPACE_EXHAUSTED. |
| `ProcessAdmissionSnapshot(quarantined, reason)` | Clear=false/null; latch=true/первая причина. Без owner history, строк, private payload или callbacks. |
| `authority.snapshot` | Линеаризованное чтение под общим monitor. |
| `authority.quarantineUnknown(): Boolean` | Trusted composite ledger/watchdog сообщает неизвестный cross-resource/in-flight исход. Первый вызов latch=true/UNKNOWN_CROSS_RESOURCE и true; повторы false, первый reason не меняется. Не принимает owner/Intent facts. |
| `authority.nextOwner(): OwnerAllocation` | Checked выдача положительного Long по таблице ниже. |
| `OwnerAllocation` | Закрытый result: Granted(owner:Long) или Denied(reason:OwnerDenial). Число namespace, не platform capability. |
| `OwnerDenial` | QUARANTINED, EXHAUSTED. |
| `UseAttempt` | Непрозрачный privately-issued объект одной попытки конкретного gate+owner/lease; reference identity. Public issuer/reset/seed нет. |
| `UseCompletion` | CURRENT, REVOKED, IGNORED; наблюдение в точке завершения, не согласие на частное действие. |

`AudioOwnership(authority: RuntimeAdmissionAuthority = RuntimeAdmissionAuthority())` и
`InferenceOwnership(authority: RuntimeAdmissionAuthority = RuntimeAdmissionAuthority())`
сохраняют старые сигнатуры методов и kinds. Default даёт автономный gate для прежних pure tests.
Production передаёт одну общую authority. Новые методы:

- Audio: `canExecute(owner:Long):Boolean`, `beginUse(owner:Long):UseAttempt?`.
- Inference: `canExecute(lease:InferenceLease):Boolean`, `beginUse(lease:InferenceLease):UseAttempt?`.
- Каждый gate: `finishUse(attempt:UseAttempt):UseCompletion`.

Gate хранит прежний local owner/lease/local quarantine и не больше одного pending attempt.
Authority хранит только monitor/latch/reason/counter. Нет истории, global callback registry
или списка прежних grants. Foreign/stale/replayed attempt не снимает чужой pending slot.
Все операции gates/authority используют один authority monitor без вложенного gate monitor.
Под ним запрещены Android/native/driver, ожидание worker, join, пользовательский callback/clock
или I/O. Callers могут входить из coordinator lock в leaf monitor; обратного ребра нет.

## Две линеаризации и совместимость

Первая: acquire проверяет global latch и прежнюю local занятость/quarantine, затем выдаёт
owner/lease в одном critical section. После latch raw/cached old gate с той же authority не
выдаёт новый grant. Выдача owner number и acquire — отдельные операции: старое число не
обходит новый отказ acquire. Gaps допустимы, повторное использование запрещено.

Сохраняются старые standalone результаты и guards:

- Audio acquire не получает requires(owner>0): прежние0/negative opaque owners допустимы.
  Положительность относится к allocator, не к произвольному caller Long.
- `owns(owner)` по-прежнему проверяет адресное владение и true для своего local-quarantined
  owner. Не заменять его execution guard: cleanup должен оставаться доступен.
- Foreign/stale/duplicate completion не latch-ит глобальный процесс и не трогает новый owner.
- Без нового pending attempt старые release/completeCleanup/complete имеют прежние return
  и local-state semantics. Local failed cleanup остаётся local quarantine.
- Snapshot.quarantined = OR(local quarantine, authority latch). Inference busy и AudioRuntime.isBusy
  учитывают этот OR даже без owner/kind. Presentation не заменяет authoritative acquire.
- Собственный successful cleanup после global latch может освободить незакарантиненный local
  grant; общий latch не снимается. Это не restart и не cleanup чужого owner.

**Legacy local quarantine не автоматически становится process-wide quarantine.**
Например InferenceOwnership.complete(lease,false) сохраняет прежний local effect. Новый
trusted composite ledger/watchdog вызывает quarantineUnknown явно. Root подтвердил это
разделение: global latch не объявляется исправлением всех исторических manual unknown cases.
Старый VoiceAdmissionTraceTest в одном test проходит quarantine→resetForTests→modal→accepted;
нельзя делать его невозможным auto-promotion, затем менять oracle либо сбрасывать global.

Вторая линеаризация: beginUse регистрирует in-flight попытку перед non-cleanup внешним вызовом
создания/старта/использования ресурса либо принятия результата. Успех только для current grant,
clear global/local и пустого attempt slot. canExecute без регистрации не заменяет beginUse.
Queued work, не получившая attempt до latch, получает null и не вызывает внешний ресурс.

finishUse своего pending attempt снимает slot один раз и возвращает CURRENT, если grant ещё
current и local/global clear, иначе REVOKED. Foreign/replay → IGNORED, без изменения slot.
CURRENT действует в точке завершения: следующий queued шаг получает новый attempt, он не
наследует бессрочную authority. Перед Ready/PCM/result сохраняются прежние fresh session/privacy
проверки. Новая очередь delivery требует нового допуска. Late completion после latch не
получает CURRENT; её ресурс остаётся в ledger старой операции и очищается адресно.

Monitor освобождён до внешнего call. Latch после beginUse может застать физически ещё не
начавшийся либо заблокированный вызов. Caller делает fence check перед call без произвольного
yield, но физическая атомарность, force-preemption native и мгновенное исчезновение ранее
выданного side effect не обещаются. Вызов, допущенный до latch, может вернуть ресурс позже.
Watchdog не вызывает finishUse вместо worker; пока call реально не вернулся, slot занят.
Unknown может latch-ить процесс и запланировать cleanup, но не означает release.
Cleanup/stop/release/close разрешены при latch и не требуют нового beginUse.

Новая область состояний с outstanding attempt имеет точную таблицу:

| Вызов | Результат до finishUse |
| --- | --- |
| Audio release(owner) / completeCleanup(owner,true) | false, owner и slot сохранены. |
| Audio completeCleanup(owner,false) | false, local quarantine true, owner/slot сохранены. |
| Inference complete(lease,true) | false, lease/slot сохранены. |
| Inference complete(lease,false) | false, local quarantine true; lease сохранён до finishUse. При finishUse active очищается, local quarantine остаётся, результат REVOKED. |
| Повторный false для уже local-quarantined grant | Инертен; late true не снимает local/global latch. |

Без pending slot прежний Inference complete(false) сразу очищает active и ставит local quarantine.
Pending protocol — новая область состояний, не усиленное requires для старых вызовов.
Снятие attempt slot не освобождает lease и не означает physical cleanup. Прежний resource ledger
удерживает созданные объекты после возврата отдельного call. Чужой owner не подставляется.

## Checked namespace и отказ callers

При clear и counter<MAX результат Granted(counter+1), counter обновлён под monitor. MAX выдаётся
один раз. Следующая попытка при MAX → Denied(EXHAUSTED), latch OWNER_NAMESPACE_EXHAUSTED,
counter не меняется. После любого latch → Denied(QUARANTINED), без increment. Первый global
reason неизменен. Нет wrap в MIN/0, seed/reset/configured small maximum, fallback owner0 либо
необработанного исключения. Приватный finite reflection MAX fixture допустим только pure test.

AudioRuntime.nextOwner меняет result на OwnerAllocation и делегирует authority. Все три
production caller разбирают Denied до создания session/dispatcher:

| Caller | Denied |
| --- | --- |
| SpeechCoordinator.start | null, без session/driver factory/worker dispatch/acquire. |
| FullSpeechCoordinator.start | null, без session/driver/worker/acquire. |
| AudioDiagnosticService | Нет CaptureRequestDispatcher/capture/route/FGS promotion нового запроса без owner. Pending dictation request отвергается typed CAPTURE_ERROR; не считается queued/acquired. Generic error snapshot, stopSelf/START_NOT_STICKY. Never-acquired onDestroy не latch-ит unknown и не очищает чужой owner. |

Current service instance с уже выданным owner сохраняет Stop/cleanup. Старый/foreign Stop не
влияет на нового owner. UI объясняет restart при quarantine, без namespace/token/exception text.
Автоматического перезапуска либо снятия latch нет.

## Production wiring

Process singleton `RuntimeAdmission` содержит immutable val authority. AudioRuntime.ownership
и все production поколения InferenceRuntime.ownership используют её. Production не заменяет
authority/gates при Activity/service/coordinator recreation. Cached constructor reference
LocalLlmCoordinator содержит gate с той же authority и не обходит latch.

| Граница | Обязательная узкая интеграция |
| --- | --- |
| AudioDiagnosticService | Allocator/acquire; attempt вокруг non-cleanup setup/capture/read; finish в finally, revoked PCM очищается, own cleanup сохраняется. |
| SpeechCoordinator | Allocator/acquire и factory/initialize/route/probe/speak; late callbacks проходят прежний session guard плюс executable check, cleanup независимо. |
| FullSpeechCoordinator | То же, включая cached/fullSpeechAuthorized callbacks и queued speakText; speech consent не расширяется. |
| DictationCoordinator | reserve gate.acquire; native decode attempt/finally, cancellation supplier учитывает executable; revoked text не превращается в proposal. |
| LocalLlmCoordinator | Cached gate.acquire для всех job paths включая model operations; queued worker attempt перед operation, finish до controlled terminal result; cancel/close barriers/lease retention сохраняются. Stream/terminal delivery не сохраняют authority после latch. |
| Home/Assist/VoiceInput/VoiceQuestion/LocalAnswer/speech controls | OR busy/quarantine snapshots; прежние unlock/consent/permissions/session guards остаются. |

Для composite wake сначала inference grant, потом audio grant. Отказ второго освобождает только
свой неиспользованный inference grant, без native call; rollback не снимает global latch.
InferenceRuntime.resetForTests не заменяет authority. Он может заменить только legacy local gate
после отсутствия pending attempts/active non-quarantined работы; прежние допустимые fixtures
сохраняются. Новый gate с той же authority и cached old gate оба запрещают acquire после global
latch. Hook не публикуется как production recovery и не содержит ветки очистки общего latch.
Новые global-quarantine fixtures используют отдельный instrumentation process.

## Критерии приёмки

Все AC OPEN, это proposal без product code/плана/принятия.

| AC | Given / When / Then | Независимая проверка |
| --- | --- | --- |
| AC-01 | Acquire/latch конкурируют: grant только до latch, после raw/cached gate DENIED. | Controlled barriers обоих порядков, stale presentation clear→latch→acquire, оба resource kinds. |
| AC-02 | Без новых attempt API старые gate return/snapshots/0-negative owners/replay прежние; local false не auto-global. | Unchanged old core oracles плюс local/global distinction и старый multi-branch instrumentation fixture. |
| AC-03 | Latch до beginUse → null/0 external calls; после → pending сохраняется, late finish REVOKED/0 Ready; foreign/replay не снимает slot. | Fake blocked calls обоих gates, CURRENT/new attempt, exact identity; no callbacks под monitor. |
| AC-04 | Early cleanup при outstanding attempt не освобождает grant; false локально quarantines; late finish не снимает latch и не трогает чужой owner. | Все строки таблицы, Audio/Inference true/false/pending/foreign/duplicate; control не ждёт blocked native. |
| AC-05 | MAX−1 → MAX один раз; далее EXHAUSTED/latch и QUARANTINED, старое число не обходит acquire. | Private finite fixture/literal MAX/MIN/0, interleaved allocations, все три Denied callers без factory/capture/throw. |
| AC-06 | Global latch переживает cached gate/local test replacement/lifecycle recreation. | Isolated process global→legacy reset→old/new gate DENIED; constructor/admission inventory, прежний local reset oracle. |
| AC-07 | Все production acquire/dispatch/delivery boundaries wired, старые privacy/cancel guards действуют. | Independent source audit, controlled barrier integration5 coordinators/service, worker cleanup finally, regression inventory. |
| AC-08 | Exact candidate отдельно имеет code/software/runtime/hardware статусы. | Полные local/CI gates после принятого spec+plan; independent tester+reviewer exact SHA. Hardware/ASUS/full83/MVP OPEN. |

## Риски, передача и откат

Generic boolean старого gate не доказывает physical cleanup. Новые attempt states/return table
должны быть приняты до реализации. Если root разделяет core primitive и app wiring, первый
issue не закрывает AC06/07/весь86 без отдельной принятой декомпозиции. Нет новой сети,
persistence, PCM/text logs, native experiments, моделей/deps, paid operations или authority69.
Следующий получатель: root проверяет exact API/scope, отдельный tester готовит каждый AC,
reviewer принимает обе версии до кода. Writer не принимает себя. Docs rollback — revert.
Feature rollback требует confirmed cleanup либо завершения процесса при unknown, затем revert
и regression прежних manual paths. Реальные Android/native/ASUS результаты здесь UNKNOWN.
