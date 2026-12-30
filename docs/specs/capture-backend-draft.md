# #97: Capture backend extraction · S-CAP v1.0

Child issue: [#97](https://github.com/Poltava49/stella_android/issues/97). **DRAFT / NOT ACCEPTED / NO CODE GRANT**.
Роль писателя: summary92_ui_developer; архитектор/интегратор: root.
База proposal `6771b0664e493fdf412b15d524ae73c066d092c4`; source reference
`98067eeb182371cff26f9a31445b3cb585505d6c`, `AudioDiagnosticService.kt:102–173,299–470`.
Прочитаны writer INSTRUCTIONS/TOOLS и handoff template. Точные S/P и независимое
принятие обязательны до кода. Этот документ не меняет S85A/P95 и S86.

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

Delegate constructor принимает factory, context и существующий AudioRuntime.handler;
остальные host callbacks/ownership dependencies передаются instance references той же
service incarnation. Точные callback signatures переноса фиксирует precode P/source
handoff; они не являются новыми внешними API или способом создать authority.
Independent tests создают тот же production delegate с controlled factory и свежими
local ownership/admission instances. Это проверка delegate+actual worker, а не
Activity/Service lifecycle proof. Реальный Service всегда использует production root;
подмены root через Intent, reflection, instrumentation globals/новый manifest runner нет.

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
