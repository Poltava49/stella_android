# #86: общий допуск аудио и inference — S86 v2.0

**DRAFT_FOR_INDEPENDENT_PRECODE_REVIEW / NOT ACCEPTED / NO CODE GRANT.**
Technical writer summary92_ui_developer; архитектурный выбор ROOT:
REQUESTED→COMMITTED main publication lane, separate PublicationReceipt.
Source база `7a263d6cf9b8e352313abfca554318aa9335e009`.
Предшественник S86v1.1 commit `0490e0a46b473686b2067ec32f36866df00f4b25`;
[proposal](../process/086/retained-attempt-proposal.md) commit
`4fd2c89a66b41c7ea90f36dbbe2d2bc8e85a5c1b` — только архитектурный вход.
R86-01/R86-02/R86-03 не объявляются закрытыми до независимого решения по exact S/P.
Revision R86-03 различает отзыв private payload и process publication identity;
восемь AC и версия projection2 сохраняются, exact document hash обновляется.

Цель — shared process admission, checked owner namespace и публикация без новых
callbacks после completed quarantine, сохраняя физические cleanup barriers.
Вне scope: native/ASR/wake service/модели/новыеpermissions/provider/CI/бюджеты,
переписывание #89, ослабление privacy/consent/old oracles. Все восемь исходных AC86
сохраняются. Принятые [S92](092-grounded-search-summary.md) и
[P92](../process/092/test-plan.md), включая P05, не переопределяются.
Точный отдельный план и роли ROOT закрепит до authorize; этот doc не formalreceipt.

## API, состояния и первая линеаризация

Все перечисленные типы закрыты; private constructor/reference identity у lease,
UseAttempt, PublicationReceipt, PublicationAttempt и QuarantineReceipt. Нет issuer,
seed/reset/replay по данным Intent/JSON, string reason либо private payload в snapshot.

| API | Точный результат |
| --- | --- |
| `ProcessQuarantinePhase` | CLEAR, REQUESTED, COMMITTED. |
| `ProcessQuarantineReason` | UNKNOWN_CROSS_RESOURCE, OWNER_NAMESPACE_EXHAUSTED; первая причина неизменна. |
| `ProcessAdmissionSnapshot(phase, reason)` | CLEAR/null либо REQUESTED/COMMITTED с первой причиной; `quarantined` вычисляется как phase!=CLEAR. |
| `RuntimeAdmissionAuthority()` | Clear authority, private counter0; production immutable singleton. |
| `snapshot` | Линеаризованное чтение под leaf monitor. |
| `requestQuarantineUnknown(): QuarantineReceipt` | CLEAR→REQUESTED, причина UNKNOWN_CROSS_RESOURCE; повтор возвращает тот же process receipt, в том числе после COMMITTED. Не ждёт callback/native/main и не обещает completed latch. |
| `commitQuarantine(receipt): Boolean` | Только main publication lane: свой receipt в REQUESTED и нет active PublicationAttempt → COMMITTED/true; иначе false без изменения. Повтор COMMITTED/foreign → false. |
| `nextOwner(): OwnerAllocation` | Granted(положительный Long) либо Denied(QUARANTINED/EXHAUSTED) по прежней MAX таблице. |
| `beginPublication(receipt): PublicationAttempt?` | Только main lane: своя OPEN receipt, phase=CLEAR, нет active publication → один privately-issued attempt; иначе null/0 callback. Не требует живого resource lease. |
| `finishPublication(attempt): Boolean` | Только main lane после выхода user callback: снимает только свой active attempt один раз; foreign/replay false. Не освобождает resource и не подтверждает cleanup. |
| `revokePublication(receipt): Boolean` | Своя OPEN→REVOKED/true; иначе false. Не снимает active attempt и не ждёт callback. |
| `closePublication(receipt): Boolean` | Своя OPEN/REVOKED при отсутствии её active attempt → CLOSED/true; иначе false. Foreign/replay/CLOSED false. Не исполняет listener. |

Gate constructors сохраняют default autonomous authority для старых pure tests;
production AudioOwnership и все поколения InferenceOwnership получают общую authority.
Новые gate методы: `canExecute(owner:Long / lease:InferenceLease):Boolean`,
`beginUse(owner / lease):UseAttempt?`, `finishUse(attempt):UseCompletion`,
`publication(owner / lease):PublicationReceipt?`. Последний выдаёт receipt только
для своего текущего grant при clear local/global, не более одной receipt на grant;
повтор возвращает ту же OPEN receipt, после revoke/close не выдаёт новую.
Она не хранит текст; job/owner/epoch/source binding контролирует прежний coordinator.

Authority содержит monitor, phase/reason/counter, один process quarantine receipt,
один active PublicationAttempt, но не историю jobs/callbacks/text. Receipt содержит
authority identity и своё OPEN/REVOKED/CLOSED; resource release не меняет её статус.
Глобальный запрет проверяется по общей authority без registry/обхода receipts.
Gate содержит прежние local owner/lease/quarantine и один operation UseAttempt.
Никакие external callbacks/Android/native/I/O/clock/join не выполняются под monitor.
Разрешено coordinator lock→leaf; обратного ребра нет. Main-only методы проверяются
Android adapter по actual main Looper; pure tests используют детерминированную lane.
Неверная lane — caller defect: app adapter не вызывает callback/commit, сохраняет
generic failure и адресный cleanup; не переносит исполнение на произвольный поток.

Acquire и beginUse атомарно проверяют phase=CLEAR и прежний local state. После
REQUESTED raw/cached old gate DENIED. Выданное owner число не обходит отказ acquire.
Audio0/negative opaque owners остаются допустимыми. owns(owner) сохраняет адресную
cleanup authority даже в quarantine; это не execution guard. Foreign/replay scoped
cleanup не трогает новый owner и не инициирует process quarantine.
Legacy local complete(false) не становится автоматически global request. Successful
own cleanup может освободить собственный не-local-quarantined grant при global deny,
но не очищает phase/reason. resetForTests не заменяет shared authority; прежний
local-quarantine→reset→modal→accepted fixture сохраняется без global auto-promotion.

## Operation attempts и реальные ресурсы

UseCompletion = CURRENT, REVOKED, IGNORED. beginUse выдаёт один attempt при current
grant, CLEAR/local clear и пустом slot. Перед каждым новым external operation нужен
новый beginUse; canExecute/snapshot не заменяют его. Resource operation вне monitor.
Request после beginUse может застать физически ещё не начавшийся/заблокированный
call. Он может вернуть ресурс позднее; finishUse даёт REVOKED, ресурс очищается
старым own ledger. Мгновенное force-preemption native не обещается.

finishUse своего attempt снимает slot один раз; CURRENT только при current grant и
local/global clear, иначе REVOKED. Foreign/replay IGNORED. Это не physical cleanup
и не grant на последующее действие. Watchdog не finish-ит attempt вместо worker.

| Cleanup при outstanding operation attempt | Результат |
| --- | --- |
| Audio release / completeCleanup(true) | false, owner и slot сохранены. |
| Audio completeCleanup(false) | false, local quarantine true, owner/slot сохранены. |
| Inference complete(true) | false, lease/slot сохранены. |
| Inference complete(false) | false, local quarantine true, lease до finishUse; finish очищает active, оставляет quarantine и возвращает REVOKED. |
| Повторный false / поздний true | Не снимает quarantine и не завершает чужой slot. |

Без attempt старые cleanup return/state остаются буквально прежними. Повторный
false local-quarantined grant инертен. Cleanup/stop/release/close разрешены при
REQUESTED/COMMITTED без нового beginUse, но остаются адресными и подтверждаемыми.

## R86-01: request не равен завершённому latch

Это явное изменение непринятого S86v1.1 API: sync quarantineUnknown:Boolean заменён
request receipt + отдельный commit. REQUESTED немедленно закрывает новые admissions,
но не объявляет границу «после latch0 физических app-owned callbacks». Эта граница —
только успешный commitQuarantine на общей main publication lane.

Lane не выполняет два app-owned private callbacks одновременно. beginPublication
создаёт active attempt до вызова listener вне всех coordinator/authority locks.
Nested main loop видит active attempt: dispatch откладывается до outer callback
exit, не discard/coalesce. Main adapter сохраняет прежний порядок queued deliveries.
commit при active attempt возвращает false; один commit task остаётся pending до
finishPublication, без busy-loop и без увеличения budget. При REQUESTED ещё не
допущенные queued publications адресно discard/ack, listener0.

Контрпример R01 получает точный разрешённый исход: beginPublication→вытеснение→
request→физический callback→finally finish→main commit. Callback до commit разрешён,
после COMMITTED новый physical callback запрещён. Нельзя называть возврат request
завершённым latch. Callback reentrant request получает pending receipt и выходит;
commit после его возврата. Если callback/lane не возвращается, остаётся REQUESTED,
новые jobs запрещены, COMMITTED/cleanup success не выдумываются. Синхронно ждать
receipt под coordinator lock/native/в callback запрещено. User callback никогда
не оказывается под leaf monitor. Входящие события Android/native не controllable
publication: app-owned выдача их private content всё равно проходит этот протокол.
Все прежние event-specific source/unlock/resume/consent/cancel checks сохраняются
перед delivery; private payload guards не подменяют разрешённый старым контрактом
redacted lifecycle terminal после отзыва payload (R86-03 ниже).

## R86-02: retained identity без продления resource busy

Актуальная база LocalLlmCoordinator completeIfSettled506–528 освобождает inference
после workerDone и pendingCloses0, затем queued summary delivery. Принятый P92/P05
допускает A physically settled→different-owner B accepted→held A final delivered.
Поэтому ресурсный lease **не** удерживается до listener acknowledgement.
Это осознанное отличие от старого непринятого retained-lease направления.

PublicationReceipt выдаётся для accepted job до worker dispatch. Operation slot
и receipt независимы: stream callback не делает второй beginUse того же занятого
generation slot. Resource lease освобождается только по прежним worker/close/cleanup
barriers, а receipt остаётся identity для exact job/owner/epoch/source до последнего
своего delivery или discard. Она не позволяет запускать inference/аудио/другой job.

Координатор учитывает каждую уже предусмотренную прежним dispatch delivery запись
и её единственный ack в finally. Новый stream coalescing/drop/queue limit не вводятся:
существующие cumulative snapshots, очередность и обязательные old oracles неизменны.
Private buffers не копируются в дополнительную историю. Summary имеет0 stream
records и один immutable settled terminal. Для старого answer streaming публикации
идут по прежнему main dispatch; ownership slot operation не блокирует receipt.
Новые численные bounds memory/количества callbacks этим контрактом не утверждаются;
прежние output/time/resource caps остаются, дополнительного payload накопления нет.

После operation return, actual close и terminal creation допускается один terminal
record; delivery/discard ack ровно один раз. Resource completion может предшествовать
этому ack. PublicationReceipt сама не предоставляет permission на private payload.
Private payload и process publication identity имеют разные сроки отзыва.
Matched cancel/source loss немедленно отзывает private payload permission, очищает
private refs/bytes и отменяет queued private delivery с discard ack. Если прежний
контракт требует redacted lifecycle Finished после физического settlement (P92/P06),
единственная исходная receipt остаётся OPEN только для этого события, без частного
текста/источников/нового ресурса. Новая receipt после revoke не выдаётся.

В phase=CLEAR обязательный redacted Finished проходит прежние event-specific
coordinator/job/ticket/epoch guards и main beginPublication/depth/finally ack.
Private-source-current не вводится как новый requires для redacted события там,
где старый P06 разрешает его после source loss; private delivery guards сохраняются
полностью. Удержание identity не восстанавливает private permission и не превращает
cancelled результат в Generated с текстом. После единственного redacted delivery
либо предписанного старым контрактом discard receipt закрывается.

Unsubscribe, supersession или другой исход, для которого старый контракт требует
silent discard, revoke/close-ят receipt, не создавая redacted callback. Если global
REQUESTED/COMMITTED наступил до admission даже обязательного redacted terminal,
beginPublication возвращает null: queued terminal discard/ack без listener. Это
явная новая global-quarantine граница; обычный phase=CLEAR сохраняет P92/P06.
Событие, допущенное до REQUESTED, может закончиться до COMMITTED по R86-01.
Running callback завершается сам; адресный ack в finally после возврата listener.
Failed dispatch также получает discard ack, не fake delivery.
RuntimeException/Fatal не оставляют active attempt: finally завершает учёт;
primary и suppressed cleanup сохраняются, Fatal не swallow. Точное прежнее
поведение propagation не меняется новым wrapper. После всех ack receipt закрывается.
close=false при active attempt не значит cleanup failure: closing отложен до finally.

Different-owner B не suppress A, same-owner accepted B suppress, rejected B не
suppress. B model delete после release не отменяет готовую A; глобальный request
не позволяет A получить новую publication admission. Ack A не complete-ит lease B.
Никаких global lastJob/State.status вместо own identity. Физическое стирание immutable
String не обещается. Old guards отмены, permissions, source leases/epochs, consent
и private-state lifecycle не заменяются new receipt.

## Checked namespace и отказ callers

При clear и counter<MAX результат Granted(counter+1), counter обновлён под monitor. MAX выдаётся
один раз. Следующая попытка при MAX → Denied(EXHAUSTED), REQUESTED OWNER_NAMESPACE_EXHAUSTED,
counter не меняется. После REQUESTED/COMMITTED → Denied(QUARANTINED), без increment. Первый global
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
| LocalLlmCoordinator | Cached gate.acquire для всех job paths включая model operations; queued worker attempt перед operation, finish до controlled terminal result; cancel/close barriers/lease retention сохраняются. Stream/terminal получают separate receipt admission, REQUESTED запрещает новые calls; completed commit ждёт выхода допущенного callback. Resource lease после physical settlement не продлевается receipt. |
| Home/Assist/VoiceInput/VoiceQuestion/LocalAnswer/speech controls | OR busy/quarantine snapshots; прежние unlock/consent/permissions/session guards остаются. |

Для composite wake сначала inference grant, потом audio grant. Отказ второго освобождает только
свой неиспользованный inference grant, без native call; rollback не снимает global latch.
InferenceRuntime.resetForTests не заменяет authority. Он может заменить только legacy local gate
после отсутствия pending attempts/active non-quarantined работы; прежние допустимые fixtures
сохраняются. Новый gate с той же authority и cached old gate оба запрещают acquire после global
latch. Hook не публикуется как production recovery и не содержит ветки очистки общего latch.
Новые global-quarantine fixtures используют отдельный instrumentation process.

## Критерии приёмки

Все AC OPEN. Product code и принятие отсутствуют. P86vNext отдельного тестировщика должен покрыть точные новые API и все прежние oracles до независимого принятия.

| AC | Given / When / Then | Независимая проверка |
| --- | --- | --- |
| AC-01 | Acquire/latch конкурируют: grant только до latch, после raw/cached gate DENIED. | Controlled barriers обоих порядков, stale presentation clear→latch→acquire, оба resource kinds. |
| AC-02 | Без новых attempt API старые gate return/snapshots/0-negative owners/replay прежние; local false не auto-global. | Unchanged old core oracles плюс local/global distinction и старый multi-branch instrumentation fixture. |
| AC-03 | REQUESTED до beginUse → null/0 external calls; ранее допущенный operation может завершиться revoked; publication отдельно не начинается после COMMITTED; foreign/replay не снимает slot. | Fake blocked calls обоих gates, CURRENT/new attempt, exact identity; no callbacks под monitor. |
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

## Дополнительные обязательные schedules и формальная авторизация

План сохраняет исходные AC01–08 и literal old oracles, добавляя отдельные cases:
R01 preemption между admission/физическим callback; request из другого потока;
reentrant request/nested main loop; зависший callback без ложного COMMITTED;
R02 stream во время operation; final после physical release при B different-owner;
same-owner accepted/rejected; dispatch refusal, unsubscribe/cancel/source loss;
RuntimeException и Fatal с finally/primary preservation; foreign/replayed ack;
matched pending cancel/source loss→sole redacted Finished при CLEAR по P92/P06,
private payload0, без переиздания receipt; unsubscribe→silent discard;
global REQUESTED до redacted admission→discard/ack0listener;
close при active callback; MAX/request/commit и cached gate в обоих состояниях.
Проверяются0 new calls после COMMITTED, невозможность второго concurrent
publication, отсутствие callback/clock/I/O под monitor и отсутствие продления
resource busy до listener ack. Прежняя F08 compositional proof method сохраняется;
pure-only proof не закрывает production caller wiring/весь86/hardware.

ROOT read-only `tools.process.store.read_journal(repoROOT,86)` установил revision0,
stage spec_draft, headNone, entries/orphans/lock отсутствуют. Это текущий canonical
configured storage; старый STATE needs_revision — исторический doc status.
Записей этим заданием не создавалось. #92 journal не трогать и не использовать.
По закрытой схеме [#31](031-process-tools.md) ROOT отдельно собирает Spec/Plan/Bundle,
раздельные roles и exact commit/hashes: prepare_spec→prepare_checks→verified
spec_review→authorize; затем start с exact implementation ancestry. Default CLI
не даёт privileged grant. Независимый reviewer не автор/architect, tester не
developer. Автор не принимает документ; этот коммит не source acceptance.

Спецификация и отдельный план передаются независимому reviewer до кода.
При конфликте нового протокола с любым old oracle сохранить контрпример и вернуть
S/P на принятие, не менять oracle/таймаут/threshold. Docs rollback — отдельный revert;
будущий feature rollback требует подтверждённого physical cleanup либо завершения
процесса при unknown и regression прежних paths. REQUESTED не reset-ится lifecycle.
