# #97: Capture backend extraction · S-CAP v1.2

Child issue: [#97](https://github.com/Poltava49/stella_android/issues/97). **DRAFT / NOT ACCEPTED / NO CODE GRANT**.
Роль писателя v1.2: wake83_contract; архитектор/интегратор: root.
База proposal `6771b0664e493fdf412b15d524ae73c066d092c4`; source reference
`98067eeb182371cff26f9a31445b3cb585505d6c`, `AudioDiagnosticService.kt:102–173,299–470`.
Прочитаны writer INSTRUCTIONS/TOOLS и handoff template. Точные S/P и независимое
принятие обязательны до кода. Этот документ не меняет S85A/P95 и S86.
S1.2 source baseline `8a57b1a22b5755be5ed0a320980a645b47c9979b`; отдельный план и
независимое принятие новой версии обязательны до зависимого compatibility fix.
Основание — переданное ROOT actual CI evidence
`CENTRAL97-bac23237-ci52705970589-ui-first-audit.json`: два отказа UI run404,
P01 oracle и legacy ServiceCleanupFailureTest NoSuchFieldException voice.
Writer не запускал CI; это ссылка на исходное evidence, не новый PASS.
P01 относится к отдельно reviewed narrow plan; S1.2 его не переопределяет.

## Цель и исключения

Выделить production adapter записи/маршрута и instance injection. Управляемый backend
должен позволить проверить service capture orchestration без AudioRecord/native/ASR.
Старые APIs, DEVICE_ID/output-only Intent, VoiceInput.begin, AudioSession boolean,
route predicate, permissions, format/deadlines/PCM limits, UI/consent и admission
oracles сохраняются. Новые INPUT selector/UX, S85B gating и preferInput не входят
в extraction. Physical pairing, S83/B1, hardware и все parent86 all5/F08 остаются OPEN.
Нет новых моделей/providers, глобальных test hooks или расширения бюджета запусков.

## Literal instance API

Все типы internal Android module. DTO immutable final; поля legacy metadata нужны
только прежнему predicate/UI, не новому proof и не логам. Коллекции adapter возвращает
как defensive copied unmodifiable snapshots, без AudioDeviceInfo в orchestration.
Нет сохранения DTO/PCM в Bundle/файлы/retained evidence.

```kotlin
data class CapturePort(val id: Int, val type: Int, val source: Boolean,
    val sink: Boolean, val address: String, val label: String)
data class CaptureConfiguration(val sessionId: Int, val input: CapturePort?,
    val silenced: Boolean)
enum class CaptureRelease { CONFIRMED, UNKNOWN }
interface CaptureRecorder {
    fun construct(bufferBytes: Int)
    fun initialized(): Boolean
    fun sessionId(): Int
    fun recording(): Boolean
    fun start()
    fun read(destination: ShortArray, offset: Int, count: Int): Int
    fun routedInput(): CapturePort?
    fun ownConfiguration(): CaptureConfiguration?
    fun release(): CaptureRelease
}
interface RecorderDriver {
    fun construct(bufferBytes: Int)
    fun hasHandle(): Boolean
    fun initialized(): Boolean
    fun sessionId(): Int
    fun recording(): Boolean
    fun start()
    fun read(destination: ShortArray, offset: Int, count: Int): Int
    fun routedInput(): CapturePort?
    fun ownConfiguration(): CaptureConfiguration?
    fun stop()
    fun release()
}
class OwnedCaptureRecorder(worker: Handler, driver: RecorderDriver) : CaptureRecorder
interface CaptureRouteBackend {
    fun communicationOutputs(): List<CapturePort>
    fun communicationOutput(): CapturePort?
    fun activeConfigurations(): List<CaptureConfiguration>
    fun mode(): Int
    fun setMode(mode: Int)
    fun requestFocus(onChange: (Int) -> Unit): Boolean
    fun abandonFocus(): Boolean
    fun registerDevices(onRemoved: (List<Int>) -> Unit)
    fun unregisterDevices()
    fun registerCommunication(onChanged: (CapturePort?) -> Unit)
    fun unregisterCommunication()
    fun selectOutput(output: CapturePort): Boolean
    fun clearOutput()
    fun minimumBufferBytes(): Int
    fun reserveRecorder(): CaptureRecorder
}
interface CaptureBackendFactory {
    fun create(context: Context, worker: Handler): CaptureRouteBackend
}
```

`OwnedCaptureRecorder` — production facade, одинаковая в приложении и CAP04 tests.
reserve выделяет facade и instance driver до любых platform audio resources; controlled
тесты подставляют только RecorderDriver, не fake CaptureRecorder вместо facade.
AndroidRecorderDriver.construct выполняет build и немедленно сохраняет raw handle в
своём worker-local ledger до return/callback/дальнейшей allocation. После build нет
создания handle wrappers. hasHandle читает только этот ledger, без platform I/O.
Driver не имеет authority/lease и не является вторым владельцем: принадлежит facade.
Facade отмечает CONSTRUCTING до driver.construct и CREATED только после успешного
возврата. Driver не управляет authority state. Construct throw сохраняет исходный
Throwable identity и sticky UNKNOWN. При driver.hasHandle()==true cleanup всё равно
пытается stop/release собственного handle; false не превращает UNKNOWN в zero proof.
Factory injection/composition root прежние, mutable global hooks не добавляются.

Factory/create/reserve не получают AudioRecord/focus/route/listener/mode/wake lock.
Factory только связывает context/worker и локальный ledger. IOException/error не
маскируется как пустой список/нулевой PCM; nullable API возвращает null только там,
где платформа сообщает null. Исключения платформы пробрасываются без wrappers и
смены identity. RuntimeException и Fatal обрабатываются существующим service policy.

Recorder format фиксирован PCM16 mono16kHz, VOICE_COMMUNICATION. minimumBufferBytes
сохраняет AudioRecord.getMinBufferSize; construct получает прежний
maxOf(minimum,1600*2). initialized соответствует STATE_INITIALIZED; recording —
RECORDSTATE_RECORDING; read вызывает READ_NON_BLOCKING с теми же offset/count.
0 и отрицательные platform error codes возвращаются буквально; ShortArray не
сохраняется backend и не передаётся другому потоку. Existing caller bounds остаются
0<=offset,0<=count,offset+count<=size с безопасной арифметикой; новые requires нет.

communicationOutputs соответствует прежнему availableCommunicationDevices без
скрытого нового фильтра: service сохраняет свой isHeadset allowlist. Port при action
разрешается по id в текущем platform enumeration; отсутствующий даёт прежний отказ,
не выбор первого похожего. Копии сохраняют source/sink/type/address/label буквально.
activeConfigurations сохраняет прежний общий список и client session id. Legacy
silencing predicate не заменяется ownConfiguration. ownConfiguration — additive
обёртка собственного recorder.activeRecordingConfiguration, может быть null; это не
доказательство выбранного input и не меняет текущий route gate.

## Composition root и потоки

`SamanthaApplication` получает неизменяемое instance property
`internal val captureBackendFactory: CaptureBackendFactory`, production значение —
Android adapter factory. Не mutable/companion/global setForTests. Service.onCreate
один раз передаёт этот factory своему instance capture delegate. Existing capture
state/start/poll/operation/cleanup переносятся в этот delegate без изменения policy;
UI/FGS/notification/lifecycle bridge остаётся service. Разрешено только перемещение
необходимого capture orchestration, не общий redesign coordinator.

Delegate получает следующие literal instance bindings. Типы internal; они не
являются новыми внешними API или способом создать authority. Production adapter
CaptureCoordinator forwarding использует тот же DictationCoordinator, не новую сессию.

```kotlin
class CaptureState {
    @Volatile var destroyed: Boolean = false
    @Volatile var handedOff: Boolean = false
    @Volatile var voice: DictationSession? = null
    @Volatile var captureQueued: Boolean = false
    val captureAcknowledged: AtomicBoolean = AtomicBoolean(false)
    @Volatile var captureResourcesAcquired: Boolean = false
    fun acknowledgeCaptureCleanup(owner: Long?, success: Boolean, coordinator: CaptureCoordinator): Unit
}
interface CaptureWakeLock {
    fun acquire(timeoutMillis: Long)
    fun isHeld(): Boolean
    fun release()
}
interface CaptureHost {
    fun permissionsGranted(): Boolean
    fun locked(): Boolean
    fun newWakeLock(): CaptureWakeLock
    fun publish(snapshot: AudioDiagnosticService.Snapshot)
    fun snapshotRunning(): Boolean
    fun stopForegroundAndSelf()
    fun stopSelf()
}
interface CaptureCoordinator {
    fun find(token: Long): DictationSession?
    fun reject(token: Long, error: DictationError)
    fun discard(session: DictationSession)
    fun captureCleanupComplete(token: Long, owner: Long, success: Boolean): Boolean
    fun decode(context: Context, session: DictationSession, pcm: CapturedPcm)
}
class CaptureDelegate(
    context: Context, worker: Handler, factory: CaptureBackendFactory,
    owner: Long?, ownership: AudioOwnership, session: AudioSession,
    state: CaptureState, coordinator: CaptureCoordinator, host: CaptureHost
) {
    fun start(deviceId: Int)
    fun finish(message: String)
    fun finishVoiceCapture()
    fun acknowledgeCaptureCleanup(success: Boolean)
    fun cleanupAndAcknowledge(): Boolean
    fun stopSessionAndPublishStoppedIfRunning()
    fun clearSamples()
}
```

Service создаёт ровно один CaptureState и delegate на incarnation.
S1.2: Service также владеет ровно одним immutable per-instance CaptureCoordinator,
созданным при construction до onCreate, без platform effects. onCreate передаёт
delegate именно этот reference; новый coordinator в onCreate не создаётся. owner — уже
полученный captureOwner?.owner, ownership — тот же AudioRuntime.ownership, session —
тот же существующий AudioSession; constructor не получает новый owner/lease и не
создаёт session. Переданный worker — прежний AudioRuntime.handler, context — application
context. CaptureDelegate хранит references, не копии этих объектов. Coordinator
forwarder не меняет tokens/Boolean/result/throwables и не вызывает callbacks сам.

permissionsGranted читает прежние RECORD_AUDIO/BLUETOOTH_CONNECT/POST_NOTIFICATIONS
на момент вызова; locked читает прежний KeyguardManager.isDeviceLocked. newWakeLock
возвращает instance CaptureWakeLock facade для прежнего PARTIAL_WAKE_LOCK/tag.
Production instance adapter буквально делегирует acquire/isHeld/release прежнему
Android WakeLock; controlled tests используют instance без platform wake effects,
reflection или global hooks. Facade сохраняется в delegate ledger до acquire;
acquire610000ms выполняется отдельной operation на том же worker с публикацией
ledger до finishUse. Production mapping подтверждается source audit, а controlled
acquire/isHeld/release failures — CAP06 tests; fake не доказывает OS wake effects. publish записывает
тот же volatile companion snapshot непосредственно, без main post/новой очереди;
snapshotRunning читает snapshot.running. stopForegroundAndSelf выполняет в порядке
stopForeground(STOP_FOREGROUND_REMOVE), stopSelf; stopSelf — только прежний service
вызов. Host методы не добавляют guards, не глотают ошибки и не создают новую authority.

start/finish/finishVoiceCapture/cleanupAndAcknowledge/stopSessionAndPublishStoppedIfRunning
worker-only. Последний метод вызывает session.stop, затем публикует «Остановлено»
только если snapshotRunning, как source onDestroy. clearSamples только заполняет
собственный PCM массив нулями; допускается main только в прежней ветке owner==null,
где не было worker capture. acknowledgeCaptureCleanup допускается с main или worker;
owner/voice/captureQueued predicates и captured owner/token references сохраняются.
Единственная намеренная семантическая delta относительно legacy baseline — AtomicBoolean/CAS
claim попытки ACK v1.1, определённый ниже; S1.2 уточняет совместимый lifecycle binding;
переноса coordinator callback на другую очередь или дополнительного gate monitor нет.

Independent tests создают этот же production delegate с controlled factory и
local ownership/admission, state/session/host/coordinator instances. Это проверка
delegate+actual worker, а не Activity/Service lifecycle proof. Реальный Service всегда
использует production root; подмены root через Intent, reflection, instrumentation
globals/новый manifest runner нет.

| Source980 поле/метод | Владелец после extraction / binding |
| --- | --- |
| captureOwner, dispatcher, notificationId, activeInstance, intent parsing/onStartCommand/onBind | Service; allocation/promotion/enqueue/STOP dispatch порядок прежний. |
| destroyed/handedOff/voice/captureQueued/captureResourcesAcquired | Единственный CaptureState; прежние volatile reads/writes сохранены, дублирующих service/delegate копий нет. |
| captureAcknowledged | Единственный val AtomicBoolean(false) в CaptureState, до любых resource acquisitions; CAS claim по delta v1.1 ниже. |
| session, ownership, handler | Тот же instance reference передан constructor; не создаётся второй lifecycle/resource owner. |
| recorder/headset/previousMode/focus/callback flags/wakeLock/samples/poll | Delegate own ledger; backend хранит только свои platform handles/request/callback objects. |
| devicesCallback/communicationListener | Backend wrapper передаёт событие delegate на том же worker; прежние destroyed/session/headset проверки остаются delegate. |
| operation/start/poll/cleanup/cleanupAndAcknowledge/finish/finishVoiceCapture | Delegate, прежний порядок/условия/primary propagation; terminal host calls через точные методы выше. |
| acknowledgeCaptureCleanup | Единственный алгоритм в CaptureState; delegate forwarding и service rejected-destroy-post вызывают тот же helper с тем же coordinator reference. |
| permissions/Keyguard/PowerManager/snapshot/stopForeground/stopSelf | CaptureHost forwarding на исходный service/system operation, без policy changes. |
| find/reject/discard/captureCleanupComplete/decode из вынесенных методов | CaptureCoordinator forwarding на прежний singleton; сама DictationSession остаётся тем же state.voice. |
| onDestroy | Service синхронно state.destroyed=true и activeInstance clear; прежний cancel той же voice при !handedOff; post delegate cleanup+session stop; rejected post ack(false); super порядок прежний. |

Service onStartCommand по-прежнему ассоциирует voice/request/owner и captureEnqueued
до enqueue, теперь записывая те же флаги в state. Worker lambda сохраняет destroyed,
find identity, acquire и locked проверки; acquired flag пишется до delegate.start.
Не moving dispatcher/FGS на worker и не delaying foreground promotion behind cleanup.
Static cancelDictation/finishDictation сохраняют post, activeInstance/destroyed/token
checks и вызовы на той же state.voice; finishCapture остаётся перед finishVoiceCapture.
Service исключительные ветки и rejected post сохраняют predicates. Только
onDestroy rejected-post fallback в S1.2 вызывает state helper напрямую; остальные
ветви сохраняют текущий delegate forwarding. Наличие owner==null не создаёт synthetic delegate owner.
Это точная extraction boundary, не новая cancellation/publication semantics.

Все backend/recorder методы, включая reserve/cleanup, worker-only: проверка
Looper.myLooper===worker.looper до действия; violation IllegalStateException, ноль
platform effects. Callback delivery тоже worker-only, сохраняет порядок платформенных
events; поздняя delivery сначала проверяет service incarnation/current ownership.
Main выполняет только прежние access/UI/revoke/commands, не ждёт worker. API не делает
callback под authority/ownership monitor. Factory не хранит Activity context.

## S86: ledger и переходы reservation

Service/delegate остаётся единственным владельцем shared lease/capture owner/ack.
Backend не вызывает beginUse/finishUse/completeCleanup. Каждое acquisition/read/getter
сохраняет отдельную существующую operation: beginUse → action + ledger publication →
finishUse. Если beginUse denied, effect вообще не вызывается. Никаких grouping,
нового permits/автоматического повторного acquire после revoke.

Сначала operation присваивает reserveRecorder() в собственный recorder ledger до
finishUse. Только отдельная следующая operation вызывает recorder.construct.
Reservation существует до любого platform construct. Сервис сохраняет handle даже
если finishUse вернул revoked; finally всегда пытается addressed cleanup. Wake lock
остаётся service ledger. Focus request и callback objects сохраняются в backend
instance до platform call; service flags остаются conservative до потенциального
частичного действия, как source980. Никогда не «throw значит ничего не приобретено».

| Состояние / действие | Следующее состояние и обязательный исход |
| --- | --- |
| NOT_STARTED / construct | До build отметить CONSTRUCTING, выполнить build ровно один раз. |
| CONSTRUCTING / driver.construct вернул | Raw handle уже сохранён внутри driver; facade отмечает CREATED, даже при уже отозванном service owner. |
| CONSTRUCTING / build бросил | Сохранить UNKNOWN resource outcome, пробросить тот же Throwable; facade остаётся в service ledger. |
| CREATED/CONSTRUCTING/закрыта / повторный construct | IllegalStateException без нового acquisition; прежний ledger сохранён. |
| NOT_STARTED / release | Закрыть, sticky CONFIRMED: platform resource не создавался. |
| CREATED / release | Закрыть, attempt recording check/stop, затем release своего handle независимо от stop failure; outcome по правилам ниже. |
| CONSTRUCTING после throw / release | Закрыть со sticky UNKNOWN; при driver.hasHandle true попытаться own stop/release, при false не заявлять zero resources. |
| Закрыта / release | Тот же outcome, без повторных platform effects. |

Construct/release на одном worker не выполняются одновременно. Held construct может
вернуться после revoke с другого потока; cleanup стоит на worker и не считает ресурс
освобождённым до завершения construct. При отсутствии settlement не публиковать
CONFIRMED/ack success и не разрешать новый owner. Это не новый watchdog или timeout.

release в CREATED: прежние IllegalStateException/SecurityException stop/check при
отключении не отменяют обязательный platform release. Остальные RuntimeException
помечают UNKNOWN; любой failure самого platform release — UNKNOWN. Fatal сохраняет
identity, перед пробросом фиксируется UNKNOWN; remaining service cleanup всё равно
attempt-all. В норме при подтверждённом release возвращается CONFIRMED. Закрытое
UNKNOWN не повышается до CONFIRMED. Никаких exception wrapper allocation после Fatal.
Service cleanup преобразует reservation UNKNOWN в released=false, старую sticky
quarantine и captureCleanupComplete(false), включая случай construct бросил. Это
верно и после успешной очистки handle, обнаруженного после construct throw:
исходный UNKNOWN не повышается до CONFIRMED.

У остальных действий cleanup те же адресованные собственные unregister/clear/mode/
abandon/wake release; один отказ не пропускает остальные. Правило source980 сохраняется: RuntimeException cleanup помечает released=false,
но не пробрасывается автоматически и не добавляется suppressed к outer primary.
Только Fatal cleanup участвует в прежней primary/suppressed композиции с защитой
self-suppression; исходный construct Throwable сохраняет identity. Backend.release не
освобождает shared lease; service completeCleanup и acknowledgement остаются прежними
idempotent операциями. Cleanup не требует нового beginUse, запрещённого quarantine.

## Миграция и обязательные проверки

Source980 integration map: 126–142 read/route/config;299–310 unchanged operation;
317–368 acquisition через backend + ledger reserve/construct;383–440 addressed cleanup;
443–470 unchanged ack/failure composition. RequestFocus сохраняет GAIN_TRANSIENT,
USAGE_VOICE_COMMUNICATION/CONTENT_TYPE_SPEECH и прежние focus-change правила.
Mode/clear route/callback registration order и poll100ms, route5s/session10min прежние.
Все legacy success/error states и внешний service Snapshot остаются совместимыми.
Новый backend не является positive route proof и не скрывает старый wildcard defect.

| AC | Независимая проверка exact candidate, включая negative cases |
| --- | --- |
| CAP-01 | Production adapter literal legacy mapping и old oracles неизменны: source comparison + existing controlled legacy tests; нет новых INPUT requires/auto-selection. |
| CAP-02 | Factory instance injection и actual worker: wrong-thread zero effects, два delegates не делят backend/ledger, stale callbacks не меняют новый owner; ни global hooks, ни Intent provider. |
| CAP-03 | Reserve-before-construct: deterministic barriers revoke после reserve/до construct/во время held construct; denied beginUse ноль effects, returned late handle остаётся в ledger, construct replay ноль acquisitions. |
| CAP-04 | Та же production OwnedCaptureRecorder с controlled RecorderDriver: полная transition table, NOT_STARTED confirm, construct RuntimeException/Fatal identity, throw с/без сохранённого handle, attempt-all own stop/release, sticky UNKNOWN и replay без acquisition. Проверяется facade, а Android mapping/native effects отдельно source/hardware, не fake PASS. |
| CAP-05 | Held read/late callback/cancel: actual production delegate+local S86 gates, PCM wipe/no stale append, cleanup не освобождает чужой owner; REQUESTED/COMMITTED не обходятся новым port. |
| CAP-06 | Cleanup attempt-all, RuntimeException→released=false без rethrow/suppressed, только Fatal primary/suppressed как source980, own completeCleanup и ack once, UNKNOWN→quarantine/ackfalse; каждый failure отдельно и комбинации. |
| CAP-07 | Проверка границ scope: unchanged old APIs/UI/permissions/CI/provider/models; ни #85B, ни S83/physical claim, software/hardware evidence раздельно. |

Fake seam делает исполнимыми controlled acquisition/held-read/callback/cleanup tests
на production orchestration, прежде невозможные без реального AudioRecord. Для CAP03–06
нужны реальные bounded barriers/latches и фактические результаты; наличие fake API
само не закрывает ни один parent86 scenario. Все parent86 all5/F08 остаются OPEN до
отдельного tester evidence/review exact integration SHA. Fake подтверждает программный
протокол, не platform constructor/native освобождение/ASUS. Старые достаточные
проверки не повторяются без новой причины; новые затронутые AC проверяются по P.

Откат — revert отдельного extraction commit и instance root wiring; нет миграции
persistent данных и смены старых intent keys. До реализации reviewer принимает эту
S и независимый P. Последующее S85B изменение требует своего принятого UX/S/P и
отдельных input observations/gating; включать его «заодно» запрещено.

### Узкая delta S-CAP1.1: один ACK attempt при concurrent API

G04 — контрактный counterexample нового разрешённого main/worker API и CAP06 ≤1
forwarded ACK. Это не наблюдённый штатный legacy/ASR runtime defect. Решение v1.0 и
review needs_revision сохраняются как история; эта версия не переоценивает их PASS.
Исключение из требования literal legacy refactor относится только к claim попытки ACK;
старые serialized outcomes и остальные volatile flags/snapshots/throwable identity
не меняются. Запрещены stronger requires «caller обязан сериализовать ACK» и
ослабление CAP06 once oracle.

Контрпример v1.0: owner O, одна voice S/token T, queued=true, acknowledged=false.
Main читает acknowledged=false; worker читает false; main записывает true и forward
(O,T,successM); worker записывает true и forward (O,T,successW). Два forwarded ACK
допустимы volatile check/set, хотя новый API/план требуют не более одного. Из этого
не следует, что schedule реально наблюдался в старом приложении.

CaptureState создаёт ровно один val AtomicBoolean(false) до любых acquisitions.
Точный алгоритм acknowledge (owner — constructor reference того же incarnation):

```kotlin
val own = owner ?: return
val dictation = state.voice ?: return
if (!state.captureQueued) return
if (!state.captureAcknowledged.compareAndSet(false, true)) return
coordinator.captureCleanupComplete(dictation.token, own, success)
```

Owner/voice/queued проверяются до CAS, captured references используются до конца
вызова без повторного resolve/смены token. Только winner CAS вызывает coordinator;
вызов выполняется вне CAS и любого authority/ownership gate monitor на потоке winner.
Claim означает одну попытку forwarding, а не cleanup success, publication permission
или resource release. success argument winner передаётся буквально; проигравший не
повышает false до true и не перезаписывает результат. Если coordinator бросил,
исходный Throwable сохраняется, acknowledged остаётся true, retry/reset запрещены.
Новая session не переиспользует этот CaptureState/AtomicBoolean.

Обязательства P97: детерминированные два вызова M/W с барьерами до CAS, оба порядка
победителя, forwarded trace ровно [(O,T,successWinner)] и никакого второй попытки;
оба success values/combination, coordinator RuntimeException/Fatal и repeated call
после ошибки, missing owner/voice/queued без claim. Source proof: единственный
AtomicBoolean, только false→true CAS, отсутствие set(false)/reset и coordinator
вне monitor. Это конечные controlled schedules + source composition, не доказательство
всех OS/native schedules. Остальная CAP06 cleanup/ack identity oracle не ослабляется.

### Узкое уточнение S-CAP1.2: ACK до onCreate и legacy fixture binding

Source counterexample: legacy ServiceCleanupFailureTest создаёт production
AudioDiagnosticService конструктором, без onCreate. После extraction три поля
voice/captureQueued/captureResourcesAcquired перемещены в единственный CaptureState;
старый lookup voice бросает NoSuchFieldException. Простая миграция lookup недостаточна:
после quit worker post отвергается, а onDestroy обращается к lateinit delegate, который
в этом construction-only сценарии ещё не инициализирован. Это несовместимость binding,
не основание ослабить fail-closed oracle, восстановить дубли flags или изменить бюджет.

Literal reusable API принадлежит CaptureState:

```kotlin
fun acknowledgeCaptureCleanup(owner: Long?, success: Boolean, coordinator: CaptureCoordinator): Unit {
    val own = owner ?: return
    val dictation = voice ?: return
    if (!captureQueued) return
    if (!captureAcknowledged.compareAndSet(false, true)) return
    coordinator.captureCleanupComplete(dictation.token, own, success)
}
```

Delegate сохраняет сигнатуру `fun acknowledgeCaptureCleanup(success: Boolean)` и
буквально forwards `state.acknowledgeCaptureCleanup(owner, success, coordinator)`.
Другой ACK алгоритм, дублирующий Boolean, monitor, queue, reset или повторный lookup token запрещён.
Helper может вызываться main или worker, coordinator forward выполняется на том же
caller thread вне CAS/любого ownership gate. Unit не объявляет success: coordinator
Boolean игнорируется ровно как прежде, Throwable пробрасывается тем же объектом;
CAS остаётся claimed после throw, retry нет. Missing owner/voice/queued не делает CAS.
Все v1.1 race schedules/once/Fatal/identity обязательства сохраняются.

В Service поле `private val coordinator: CaptureCoordinator` — immutable instance
forwarder прежнего DictationCoordinator, созданный до onCreate. Его constructor только
сохраняет forwarding implementation: без platform calls, leases/acquisition, callback,
публикации, post или нового session. Каждый метод forwarding сохраняет прежние
аргументы, Boolean, return, Throwable identity и caller thread. В onCreate этот же
coordinator передаётся CaptureDelegate; factory/host/state/session bindings прежние.
Нет mutable global, factory/provider hook, root replacement или reflective injection.

Только ветка `onDestroy` при `handler.post` == false меняет вызов на:

```kotlin
state.acknowledgeCaptureCleanup(captureOwner?.owner, false, coordinator)
```

Она не читает lateinit delegate. destroyed/activeInstance, прежний cancel voice,
posted lambda cleanup+session stop, owner==null branch и super.onDestroy порядок
остаются текущими. Уточнение не создаёт общего обещания, что все методы/все ветви
construction-only Service допустимы; это прежний конкретный rejected-post owner case.
Не ловить UninitializedPropertyAccessException и не превращать её в успех. Не добавлять
второй ACK путь с другими predicates и не использовать captureResourcesAcquired как
основание true: acquisition→flag publication race по-прежнему требует false/quarantine.

Узкое исключение к L08 из отдельного P разрешает будущему разработчику изменить только
binding в existing `ServiceCleanupFailureTest.rejectedDestroyCleanupCannotAcknowledgeAnUnobservedAudioAcquisition`:

- Сохранить существующий private captureOwner/owner reflection без изменений.
- Вместо трёх удалённых service field lookups получить один actual private Service
  `state` через `AudioDiagnosticService::class.java.getDeclaredField("state")` и cast
  в production `CaptureState`. Это lookup состояния, не нового composition root.
- Вместо voiceField.set/queuedField.setBoolean писать только `state.voice = session`
  и `state.captureQueued = true`; вместо acquiredField.getBoolean(service) читать
  `state.captureResourcesAcquired` в том же прежнем assertFalse. Изменение bytes внутри
  этого assertion разрешено только для указанного выражения доступа к полю.
- Остальные assertions, их порядок/messages/oracles, ownership/DictationCoordinator
  production root, service construction и service.onDestroy, ресурсы, quit/post rejection,
  try/finally cleanup и бюджеты сохранить byte-identical. Не вызывать onCreate, не
  вводить fake root/delegate, не удалять или игнорировать тест. Прочие legacy fixture
  bytes остаются под исходным L08 без исключения.

Отдельный тестировщик в P1.2 задаёт exact whitelist diff L08, проверку одинакового
coordinator reference, helper forwarding/CAS trace и construction-only production
Service rejected-post path. Ожидается прежний fail-closed oracle: inference quarantine
и busy, audio ownership сохраняется, новый reserve запрещён. Это ожидание, не результат.
CAP01/CAP06 и старые legacy serialized outcomes не ослабляются. Atomic claim v1.1
остаётся единственной намеренной семантической delta; S1.2 не меняет access, permission,
resource budgets, capture format, deadlines, UI или runtime authority.

Этап S1.2 — SPEC_ONLY DRAFT. Изменён только этот документ, без кода/fixtures/плана,
build/runtime/network/CI. После S нужен отдельный P и независимое exact S/P review до
зависимого кода. Откат — revert этого изменения документа; старое evidence сохраняется.
