# Memory service: literal API 0.2

DRAFT, SOURCE CONTRACT ONLY. Writer `search92_semantic_contract`; architect ROOT. Основа `1228ed8d435cc8db152c2c4ae9f10d9956b1e13e`, S0.2 [memory addendum](service-voice-memory-addendum-draft.md), SHA256 `25dc9132e60ad55aaaf629d30f5afa4480fc7c8a4f9f0af9d98d6c33e175d707`. Принятые S/P0.2 неизменны; этот artifact требует отдельного tester/reviewer до кода. Версия0.2 уточняет только MEMORY_READ route/mode/commit plumbing относительно `8698d773cb77b72bec1ed99c5bba79bf266bf7de`. Шесть AC, все caps/guards/consents сохраняются. Kotlin ниже — signatures, не implementation/stubs.

## Один owner и минимальные additions

COMMAND после known108 cleanup сохраняет фактический CommandIntent.SaveNote/SearchMemory в private Request текущего ServiceVoiceCycleCoordinator. SearchWeb сохраняет прежний путь. Добавляются только memory phases REVIEW, IO, RESULTS, READ и Kind MEMORY_UI/MEMORY_IO/MEMORY_READ к тому же private Current/records ledger; Session/Turn/FGS не создаются заново. Existing clock/selection/parent deadlines используются без продления.

Следующие declarations находятся в `com.samantha.assistant` рядом с существующими ServiceVoiceCycleContracts. Private implementations Request/Access принадлежат только coordinator; UIAction/Selection/ReadBinding — только production UI adapter; Completion/Result — только production memory adapter. Sealed type сам не подтверждает происхождение: каждый reader ниже сверяет reference identity с retained private own record. Нет constructors/copy/reset/serializer/exported Intent issuer и fallback success.

```kotlin
internal enum class ServiceMemoryOperation { SAVE, SEARCH }
internal sealed interface ServiceMemoryRequest {
    val operation: ServiceMemoryOperation
    fun readArgument(): String?
}
internal sealed interface ServiceMemoryAccess : com.samantha.core.MemoryEffectGuard
internal sealed interface ServiceMemoryUiAction
internal sealed interface ServiceMemorySelection
internal sealed interface ServiceMemoryCompletion
internal sealed interface ServiceMemoryResult {
    val result: com.samantha.core.MemoryCommandResult?
    val cleanup: ServiceVoiceIoSettlement
}
internal enum class ServiceMemoryUiDecision { EXECUTE, SELECT_NOTE, CANCEL }
internal sealed interface ServiceMemoryUiRead {
    val decision: ServiceMemoryUiDecision
    val selection: ServiceMemorySelection?
}
internal sealed interface ServiceMemoryReadConsent
internal sealed interface ServiceMemoryReadBinding {
    fun confirmed(consent: ServiceMemoryReadConsent)
}
internal interface ServiceMemoryObserver {
    fun uiAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction)
    fun memorySettled(registration: ServiceVoiceRegistration, completion: ServiceMemoryCompletion)
    fun readSettled(registration: ServiceVoiceRegistration)
}
internal sealed interface ServiceMemoryReadAccess {
    val mode: ServiceVoiceOutputModeBinding
    fun isCurrent(): Boolean
    fun beforeSpeak(
        session: com.samantha.core.FullSpeechSession,
        chunk: String,
        utteranceId: String,
    ): Boolean
}
internal interface ServiceMemoryUiPort {
    fun present(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest)
    fun takeAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction): ServiceMemoryUiRead?
    fun showResult(registration: ServiceVoiceRegistration, result: ServiceMemoryResult)
    fun readSelection(registration: ServiceVoiceRegistration): ServiceMemorySelection?
    fun offerRead(
        registration: ServiceVoiceRegistration,
        selection: ServiceMemorySelection,
        access: ServiceMemoryReadAccess,
    )
    fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation?
    fun takeReadCleanup(registration: ServiceVoiceRegistration): ServiceVoiceOutputResult?
    fun stop(registration: ServiceVoiceRegistration)
}
internal interface ServiceMemoryAdapter {
    fun start(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest, access: ServiceMemoryAccess)
    fun takeOutcome(registration: ServiceVoiceRegistration, completion: ServiceMemoryCompletion): ServiceMemoryResult?
    fun stop(registration: ServiceVoiceRegistration)
}
```

ServiceVoiceCyclePorts получает только `memory: ServiceMemoryAdapter` и `memoryUi: ServiceMemoryUiPort`. Production factory создаёт их один раз с actual ServiceMemoryObserver coordinator; observer — уведомление, не cleanup authority. Не вводится новый application memory owner, worker pool или Activity intent с текстом/permit. Private Adapter использует существующий единичный bounded memory worker и shared AndroidMemoryStorage repository lock; прежние UI operations и новый branch не занимают два независимых process slots. Guarded core API — ровно S0.2, без нового write/delete API.

Единственное извлечение из private companion VoiceMemoryActions — тот же busy CAS и тот же single-thread executor в `internal object MemoryCommandWorker` с signatures `fun isBusy(): Boolean` и `fun enqueueIfIdle(task: Runnable, afterRelease: () -> Unit): Boolean`. Не создаётся второй executor. false означает только «не поставлено в очередь», не успешную работу/cleanup; refusal не вызывает task. Успешный dispatch выполняет task, затем в actual finally освобождает busy и вызывает afterRelease ровно один раз; thread Throwable/Error не поглощается. Enqueue rejection синхронно освобождает захваченный busy перед возвратом false. Actual memory adapter выпускает Completion только из своего afterRelease либо из доказанного rejection unwind; manual VoiceMemoryActions использует тот же объект и сохраняет старую публичную isWorkerBusy делегацию. Callback не заменяет проверку собственного dispatched record; никаких public executor/reset/release методов.

`Request.readArgument()` возвращает точный immutable parser argument только пока current registration/host access разрешены; после revoke возвращает null. Служебный request не позволяет UI выполнять repository напрямую. Private Access реализует S0.2 fresh checks после blocking work, а не превращает Request/наличие UI в разрешение. Public core MemoryCommandResult копируется как данные; принимать результат можно только через actual adapter takeOutcome, не через внешний constructor.

## Actual UI binding, без запуска Activity

Production UI port связывается с уже существующим экраном голосового цикла: конкретный resumed Activity сохраняется через явный main-thread `attachVisible(activity: Activity)`/`detachVisible(activity: Activity)` actual UI adapter. Это instance methods, не static/global hooks и не дополнительные методы публичного порта. Attach не начинает цикл/IO; coordinator перед present независимо проверяет actual activity identity/focus/interactive/unlocked и текущую session. Detach/wrong Activity отзывает старый binding. `present` при отсутствии этого actual host завершает branch нейтрально, без Activity launch. Нельзя вызвать существующий VoiceMemoryActions.present с чужим/фиктивным DictationSession.

Adapter использует существующее поведение review Save/Search и отображения/выбора MemoryActivity, но не открывает MemoryActivity из фона и не наследует её gate по Boolean. Новый UI binding рисует те же bounded поля/кнопки в текущем host. Смена Activity не переносит pending command/consent. Старые manual Activity/VoiceMemoryActions работают без нового binding и без новых requires.

Action выдаётся private UI implementation только actual listener нужной кнопки. `EXECUTE` допустим ровно один раз для exact shown Request; `SELECT_NOTE` — только actual tap на конкретной записи из последнего own `Results`; `CANCEL` — actual Cancel/Back. `takeAction` одноразов, связывает registration + request/result revision + instance host + current UI phase. Чужой/повторный action возвращает null без эффекта. ServiceMemorySelection private содержит exact immutable id/time/text из этого render, не индекс из Intent/LLM. `showResult` принимает только сохранённый результат actual memory adapter, проходящий current PUBLISH guard; text/list из внешнего MemoryCommandResult не создаёт selection. Выбор первой записи автоматически запрещён; каждый actual selection заменяет старое offer и отзывает его.

После EXECUTE coordinator регистрирует отдельный MEMORY_IO record до adapter.start; pending outcome допускается до возврата start. UI registration удерживается как parent association, но не становится вторым current turn. После known result он снова адресует RESULTS той же UI instance. `offerRead` регистрируется как отдельный MEMORY_READ до любых049 callbacks; result/selection остаются от того же единственного cycle, не создаётся новый Session.

## MEMORY_READ → actual route/context: точный wire 0.2

До offerRead coordinator сохраняет private MEMORY_READ Registration, selected-record association и private ReadAccess в своём records ledger. Только private cycle implementation `ReadAccess` реализует ServiceMemoryReadAccess; внутри него private ModeBinding реализует существующий ServiceVoiceOutputModeBinding с `registration === r` и `selection === r.owner.selection` — той же actual RouteSelection object, не реконструкцией из headset id. Он передаётся третьим аргументом offerRead. UI adapter не извлекает private Registration, не делает собственный cycle mode/issuer и не получает новый selection authority.

`readSelection(uiRegistration)` — borrowed cached reader actual UI adapter: возвращает только current actual selection, retained в его private render record для этой UI registration. После mutation/clear/host replacement он возвращает null; чужая registration не раскрывает selection. Coordinator запоминает UI registration + полученную selection object при SELECT_NOTE, затем связывает их с отдельной MEMORY_READ registration. UI adapter в offerRead проверяет эту же retained selection по reference и original render/host; у него остаётся доступ к exact selected note text из своего private record. Никакого caller-supplied note id/text→authority преобразования нет.

В ReadAccess.isCurrent private coordinator проверяет own ledger association/current/nonrevoked phase, тот же current UI registration/selection через `ports.memoryUi.readSelection(uiRegistration)`, свежие visible/unlocked/permissions/selection-authority факты и original phase/parent clocks последними после blocking reads. Reader не начинает TTS/storage и не выдаёт success/cleanup. Повторный/чужой access или старый selection инертен. До создания work isCurrent проверяет обычный pre-start admission, не требует ещё несуществующего own-mode observation. При active output нужны actual mode/context проверки113; null observation не становится выдуманным READY.

Production UI adapter сохраняет ReadRecord(registration,selection,access,actualControls,actualControls.coordinator) до offerMemory/dialog/callback. Он использует только `access.mode` в startMemoryRead, с independently verified matching selected headset `id == access.mode.selection.output.id`; device equality/id сами не заменяют current RouteSelectionAuthority. Actual controls positive049 создаёт consent, startMemoryRead вновь проверяет actual Offer/source/device/consent, а adapter объединяет прежний049 source guard с `access.isCurrent()`. Ни один из guards не заменяется другим. FullSpeechCommitHook передаётся как private adapter wrapper: он проверяет свою exact returned actualSession и private Record, then access.isCurrent(), затем `access.beforeSpeak(actualSession,chunk,utteranceId)`. Порядок/точные chunks и utterance identity уже проверены actual FullSpeechCoordinator private Work перед этим hook. Adapter сохраняет callback-before-return pending до retained returnedSession, как в существующем speech adapter; ранний speak до этой association не допускается.

`memoryUi.readMode(r)` — addressed reader actual UI adapter. Он находит только ReadRecord для reference r, вызывает его retained `actualControls.coordinator.readServiceMode(actualSession)` и возвращает existing ServiceVoiceOutputModeObservation только при точном совпадении session, registration и original access.mode.selection. До actual return/retained session readMode возвращает null: callback-before-return pending здесь нужен для cleanup, а не для выдумывания output view. Existing FullSpeechCoordinator service start на main ставит actual Work в свой ledger и откладывает initialization dispatch через main→worker; adapter сохраняет returned session прежде этого dispatch. Этот порядок сохраняется, не заменяется synchronous driver start. Нет reader по supplied session/id/enum. Отсутствие actual work возвращает null. Интерфейс/route report не заменяет реальный FullSpeechWork/AudioRuntime owner.

Literal изменения private coordinator113: `sourceMode` добавляет `Kind.MEMORY_READ -> ports.memoryUi.readMode(r)`; output branch `sameMode` добавляет MEMORY_READ к существующему набору kinds при неизменных resource/session/selection/owner checks. `modeContext` сохраняет фактический session/resource только из этого actual reader; private OwnModeContext.isCurrent повторно вызывает тот же sourceMode и сохраняет actual selection authority/original deadlines. ReadAccess.beforeSpeak получает этот current context, сравнивает переданный session с actual observation.session, private expected record/selected note и свежие UI guards, проверяет clock после всех boundary reads и только затем разрешает данный speak. Это authorization Boolean, не receipt. Тот же classifier/actual output own-mode guard применяется к read work; MEMORY_READ не попадает в unknown обычный service scope и не объявляется OWN по одному kind.

Cleanup остаётся прежним takeReadCleanup → exact retained coordinator/session → takeCleanupResult; readMode и beforeSpeak не выпускают cleanup. Поэтому sourceMode, first-speak gate и terminal receipt адресуют один и тот же actual FullSpeechWork. Ни separate coordinator в adapter, ни cycle-private registration cast, ни новые ready/result Boolean не допустимы.

## Consent049 и настоящий output receipt

Минимальные additions к существующему FullSpeechControls:

```kotlin
internal fun offerMemory(binding: ServiceMemoryReadBinding, selection: ServiceMemorySelection, text: String)
internal fun startMemoryRead(
    consent: ServiceMemoryReadConsent,
    commit: FullSpeechCommitHook,
    cleanup: FullSpeechCleanupObserver,
    mode: ServiceVoiceOutputModeBinding,
): com.samantha.core.FullSpeechSession?
```

Это instance methods FullSpeechControls; их manual `offer/consent` path остаётся прежним. Private adapter ReadBinding связывает MEMORY_READ registration, actual controls instance, selection и exact text. offerMemory допускается только после adapter own-selection lookup и fresh UI guard, не по интерфейсу/переданному тексту. Controls сохраняет actual private Offer/selected headset и обычные049 guards. Только positive callback существующего049 dialog после его freshAuthorized создаёт private one-use Consent и вызывает именно связанный `ReadBinding.confirmed`. Service branch в этом месте НЕ выполняет старый unobserved manual start дополнительно. Negative/Back/clear не выпускают consent и дают start0.

В confirmed production adapter вызывает `controls.startMemoryRead` с этим consent и существующими actual output mode/commit hooks113. Controls reader проверяет свою reference association consent→Offer→ReadBinding→selected headset, freshAuthorized и неизменный source; только затем consumes consent и вызывает свой настоящий FullSpeechCoordinator.start с commit/cleanup/mode overload. Переданный FullSpeechSession не принимается от UI/tests: adapter удерживает actual returned session; синхронный cleanup callback до return сохраняется pending с проверкой actual source coordinator. FullSpeechControls не выдаёт публичный read-consent factory; read/button callback не считается TTS settlement.

Private adapter commit независимо проверяет current registration/selection/note revision и исходные limits, затем прежний guard первого/следующих speak. Авторизация FullSpeechControls и actual output-mode113 обе сохраняются; нельзя подменить их `authorized={true}` или service-only unlocked exemption. Existing owner-mode context должен читать реальный output work через existing readers113. Cleanup observer только сигнализирует: `takeReadCleanup(reg)` получает один actual `FullSpeechCoordinator.takeCleanupResult(actualSession)` и оборачивает его в existing ServiceVoiceOutputResult. `onDone`, true от beforeSpeak или отсутствие Activity не доказывают cleanup. Нейтральный отказ при отсутствии actual mode/route, без speaker fallback. Те же headset/selection должны совпасть в controls и113, иначе отказ, а не новый route choice.

## MemoryCompletion: issuer только из actual finally

Adapter.start один раз резервирует существующий process memory slot и own job до dispatch, создаёт guarded MemoryCommandSession с Request и private Access. Чужой/повторный start отвергается до job. Тот же private job record хранит queued/running/cancelled, session, slot-release и actual terminal exception/result. `stop(reg)` отзывает session/request, но не освобождает чужой или ещё выполняющийся job и не выдаёт Completion.

Actual worker finally делает attempt-all close/wipe и release только своего process slot; затем фиксирует реальный terminal record и выпускает private Completion, замкнутый на этот record/registration. Только после этого observer.memorySettled уведомляет coordinator. Enqueue rejection выпускает completion из фактического локального unwind с отсутствующим worker; факт no-worker устанавливает сам adapter, не caller Boolean. Throwable/Error сохраняется, bookkeeping выполняется до rethrow; отсутствие finally-proof/held close оставляет ledger незавершённым. Неизвестный cleanup не становится known из факта callback.

`takeOutcome(reg,completion)` проверяет actual job table, completion reference, retained registration, terminal finally и одноразовый taken. Wrong/replayed → null, без извлечения чужого результата. Known cleanup возможен при result.Unknown: это неподтверждённый save, а не ошибка worker settlement. После revoke reader возвращает redacted result=null с фактическим cleanup для завершения собственного ledger; личный результат не публикуется. Table удаляется после known consumed cleanup, но UNKNOWN cleanup остаётся адресованным/quarantined. Отсутствие результата до finally не используется как доказательство OFF.

## Конечная проверка перед реализацией

Независимый P сохраняет шесть AC S0.2; literal vectors: actual visible attach/revoke, Save/Search button twice, wrong action/selection/consent/completion identities, mutation between selection/dialog/speak, before-return callbacks, held worker/finally/cleanup, rejected enqueue и Unknown-save/known-cleanup. Private issuer/readers проверяются через естественную production composition, не через fabricated sealed implementations. Реальное049 output settlement и actual storage fresh-guard placements нужны отдельно от controlled callback tests. Лимиты и неизвестные из S/P не меняются; source-only принятие этого artifact не даёт code/runtime grant.
