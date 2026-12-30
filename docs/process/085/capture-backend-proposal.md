# #85B/#86: production capture backend · proposal1.0

DRAFT, source-only. Writer instructions/tools и handoff template прочитаны.
Документ не разрешает код. База документа S85
`cac1b64112a2c44e63e1918a6c62a4d7a92277c7`; проверенный service source
`98067eeb182371cff26f9a31445b3cb585505d6c` / `AudioDiagnosticService.kt`.
S85A/P95, S86 и старые oracles не меняются. ROOT принимает архитектуру, затем нужны
точные S/P и независимое review до реализации.

## Минимальный следующий блок

Выделить Android-адаптер операций записи/маршрута за production interface. Service
сохраняет orchestration, admission, dispatcher, PCM gating и cleanup acknowledgement.
Backend не распознаёт речь, не вызывает DictationSession и не владеет shared leases.
Production implementation использует AudioManager/AudioRecord. Controlled implementation
возвращает синтетические устройства/PCM через тот же instance interface, без JNI/native.
Это не проверка физического устройства, S83/B1 или реального no-phone-PCM.

Нужны два слоя, а не один `capture(): success`: granular route/resource operations
должны остаться видимыми service ledger до `finishUse`. Предлагаемая поверхность
(Android module, internal; имена/типы должны закрепляться будущим S/P):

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
    fun preferInput(input: CapturePort): Boolean
    fun start()
    fun read(destination: ShortArray, offset: Int, count: Int): Int
    fun routedInput(): CapturePort?
    fun ownConfiguration(): CaptureConfiguration?
    fun stop()
    fun release(): CaptureRelease
}
interface CaptureRouteBackend {
    fun communicationOutputs(): List<CapturePort>
    fun recordingInputs(): List<CapturePort>
    fun communicationOutput(): CapturePort?
    fun activeConfigurations(): List<CaptureConfiguration>
    fun mode(): Int
    fun setMode(mode: Int)
    fun requestFocus(onLoss: () -> Unit): Boolean
    fun abandonFocus(): Boolean
    fun registerDevices(onChanged: () -> Unit)
    fun unregisterDevices()
    fun registerCommunication(onChanged: () -> Unit)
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

Factory production wiring — constructor-injected instance dependency service delegate,
создаваемого application composition root. Android Service остаётся framework-created,
его delegate получает factory при создании. В instrumentation новый service delegate
можно создать с controlled factory и actual worker, либо использовать отдельный owned
application composition root. Не добавлять mutable global `setForTests`, Intent factory,
reflection или возможность выбирать backend из пользовательского запроса. Для actual
Service тестов необходимо заранее принять точный composition-root способ в S/P;
тест delegate не выдавать за Android lifecycle integration test.

Factory/DTO construction не приобретает аудиоресурсы. Все backend/recorder методы,
включая cleanup, выполняются только назначенным audio worker; нарушения affinity
выбрасывают IllegalStateException до платформенного действия. Callback delivery на
этот worker; после owner loss/cleanup callbacks отбрасываются по service identity.
Main выполняет только UI/access/selection revoke и посылает команды, не блокирует
worker и не читает recorder. Массив PCM принадлежит service; backend не сохраняет его,
не логирует/не передаёт; read — nonblocking PCM16 mono16kHz, 0..count либо прежний
отрицательный AudioRecord error. Не вводить silent retries либо synthetic silence
в production. Null observation сохраняется как null, не домысливается из preferred.

## Ownership и cleanup

Каждый новый backend instance принадлежит ровно одному capture incarnation.
Вызовы acquisition/read/observation остаются внутри нынешнего `operation`:
`beginUse → действие + ledger publication → finishUse`. Backend method не делает
beginUse сам. `reserveRecorder` выделяет только facade без AudioRecord/аудиоресурса; service
присваивает её recorder **внутри** action до finishUse. Затем отдельная operation
вызывает facade.construct(bufferBytes). После revoked completion facade остаётся в
service ledger для cleanup; construct после отказа нового beginUse не вызывается.
Mode/focus/route/listener flags предварительно публикуются по прежней conservative
схеме перед потенциальным частичным платформенным действием. requestFocus хранит
сам request в instance ledger до платформенного вызова, чтобы abandon мог очистить
также неизвестный/частичный исход. Регистрация хранит свой callback до platform call.
У backend нет второго resource owner и нет implicit completeCleanup.

Reservation имеет worker-only состояния NOT_STARTED → CONSTRUCTING → CREATED.
construct до вызова AudioRecord.Builder.build помечает CONSTRUCTING; возвращённый
platform handle немедленно сохраняет в facade, затем отмечает CREATED, без очереди/
callback между возвратом и сохранением. Повторный construct никогда не приобретает
новый ресурс: IllegalStateException до платформенного действия, прежний ledger сохранён.
Если build/construct бросает, исходный Throwable пробрасывается по identity; facade
остаётся service-owned. CONSTRUCTING без подтверждённого handle/release означает
UNKNOWN, а не отсутствие ресурса. Не выделять exception-wrapper после Fatal и не
создавать вторую lease authority. Поздно возвращённый handle остаётся в facade для
адресованной очистки, даже если service owner тем временем отозван.

release worker-only, idempotent со sticky outcome: NOT_STARTED подтверждает нулевые
ресурсы и возвращает CONFIRMED; CREATED независимо пытается stop/release собственного
handle, CONFIRMED только при подтверждённом освобождении; CONSTRUCTING без такого
подтверждения возвращает UNKNOWN. Повторный release не приобретает ресурсы и не
превращает UNKNOWN в CONFIRMED. Закрытая reservation запрещает construct. При cleanup
Fatal сохраняется исходная identity и attempt-all остальных service cleanup шагов;
reservation outcome до проброса помечается UNKNOWN. Обычная ошибка stop/release даёт
UNKNOWN. Известные прежние stop-on-disconnect исключения сохраняют старую семантику,
но release всё равно обязателен. Service finally всегда очищает адресованную facade;
UNKNOWN идёт в существующие sticky quarantine и captureCleanupComplete(false), не
подменяется условием «конструктор бросил, значит ресурсов не было».

Cleanup не требует нового beginUse, который уже запрещён quarantine: выполняет
только адресованные собственные release, как source980. Service attempts all шаги,
сохраняет primary/Fatal, вызывает собственные completeCleanup и captureCleanupComplete
ровно по прежнему протоколу. Backend stop/release/unregister не освобождают lease.
Нет одного backend.close(), скрывающего порядок/первичный отказ/partial resources.

## Точки интеграции и совместимость

| Source980 строки | Минимальная замена |
| --- | --- |
| 299–310 | operation/attempt protocol без изменения; каждое платформенное действие остаётся отдельной operation. |
| 317,328–368 | Enumerate/mode/focus/register/route/buffer/reserve/construct/start через instance backend; wakeLock остаётся прежним service ledger. |
| 126–142 | read/routed input/current output/active configurations через backend, без изменения legacy order/predicate. |
| 383–440 | Тот же attempt-all cleanup и flags; backend освобождает лишь собственные request/registrations/recorder. |
| 443–470 | Acknowledgement/idempotency/primary suppression остаются service responsibility. |

Legacy путь сохраняет type+address predicate, `AudioSession.confirmRoute` boolean,
output-only intent и позитивные/негативные fixtures. CapturePort имеет legacy address/
label именно для эквивалентного поведения, не как новый proof. Эти поля не переходят
в S85A DTO/retained evidence и не добавляются в production logs. Производственный
adapter не меняет AudioRecord source/формат/размер/сроки, focus policy и permissions.

Только новый S85B путь вызывает preferInput с явно выбранным INPUT и ownConfiguration;
конфигурация проверяется по sessionId этого recorder. Все nullable поля передаются
S85 verifier без coercion. S85 selection/epoch/live checks и pre/post-read PCM gates
остаются выше backend; legacy path не получает эти новые requires. Новый backend
сам по себе не разрешает B UX delta и не превращает UNKNOWN в physical success.

## Что принять до кода

Нужен узкий отдельный S/P backend extraction: exact API выше, immutable DTO/list copies,
instance factory lifecycle, reservation construct/release states и sticky outcome, callback
race/affinity, per-method ledger/effect table и legacy equivalence. После принятия —
первый implementation block только extraction с неизменными legacy assertions.
Независимый P обязан покрыть controlled acquire-before-revoke/after-revoke, held read,
callback после cleanup, create partial failure, cleanup exceptions/Fatal/ack once и
ровно S86 REQUESTED/COMMITTED guards. Завершение extraction снимает отсутствие capture
port для этих controlled checks, но не закрывает их без фактического исполнения.

Следующий отдельный B block подключает явно выбранные INPUT/OUTPUT к этому API после
принятия UX delta/P85B. Hardware остаётся отдельно OPEN. Нет новых экспериментов,
нового бюджета ASR/native/модели, смены permissions/provider/CI. Owned reservation — выбранное ROOT архитектурное решение для этого proposal,
не принятый новый S/P. Точные composition-root wiring, reservation transitions и
legacy regressions ещё требуют отдельного S/P/review до кода; обход через «ошибка
значит ресурсов нет» запрещён. Откат — revert только extraction, без миграции пользовательских
данных и без изменения старых API. Этот proposal не переписывает принятые контракты.
