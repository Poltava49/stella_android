# S83-ASM v0.5: сквозной сценарий Саманты в приложении

**PROPOSED DELTA / NOT ACCEPTED / NO CODE OR RUN GRANT.** Writer/architect:
policy12_writer, выбор объёма — ROOT. База документа — main
`498e43b4ab409133f9b7b4cee5b1d93fd534833e`. Следующие роли — отдельный tester и
независимый reviewer. Это один контракт сборки, а не принятие всех модулей или ASUS.

## Источники и действительная готовность

| Зависимость | Проверенный источник | Статус и использование |
| --- | --- | --- |
| S81 | `docs/specs/081-wake-service-session.md`; `core/.../WakeServiceSessionPolicy.kt`; CENTRAL/81-formal-integrate.json | Pure policy интегрирована; Android service не реализован. `handle(Event)`/`claim(Effect)` и `Effect.session`; у Transition нет session. |
| S83 | [Подлинный draft](../../specs/083-wake-service-android.md), импорт из `5036b394003bfc87016f7f81c60db5e9e74a0655`, SHA256 `61c995fb3870e2f7b7fa56c3847924da4e4bece873f143e8bfd8562399d70a1a` | DRAFT, не accepted. Исторический independent scope review подтверждал B1/B2/B3, а не software acceptance. Его запреты меняются только предложенным delta ниже. |
| Invocation069 | `docs/specs/069-wake-invocation.md`; `core/.../WakeInvocationPolicy.kt` | Pure primitive интегрирован; старый scope прямо исключал app wiring. Новый adapter здесь proposed. |
| Route85/95 | `docs/specs/085-selected-audio-route.md`; `core/.../RouteSelection.kt`, `SelectedRouteVerifier.kt`; main498e43b4/PR96 | Часть A интегрирована. `REPORTED_ROUTE_CONSISTENT` — software evidence; physicalPairing остаётся UNKNOWN. Часть B Android не принята целиком. |
| Runtime86 | S86 и shared-generation addendum в `samantha-86-execution-worktree`; candidate `a617df048fc489b3de516dbd874f50a23e95d9d1` | Принятые интерфейсы частично реализованы, whole86 OPEN. App singleton `RuntimeAdmission.authority` и `RuntimePublicationLane` существуют в этой ветке, не объявляются main acceptance. |
| Capture97 | S/P1.2 в `samantha-97-execution-worktree`; baseline `73bfae54594dd28df3a2fe59a0e0f3fc4972ed4a` | `CaptureRouteBackend`, `CaptureRecorder`, Android backend существуют; Dictation CaptureDelegate не streaming wake. Использовать low-level backend, не выдавать его coordinator за wake coordinator. Приёмка97 частична. |
| Stream99 | S3.2 `ca3844ca2ad75166c08db6b54fc4316778861056`; `WakeStreamContracts.kt`, `OwnedWakeStreamFactory.kt`, queue/guard/observations в99WT | Standalone managed boundary; точный code candidate выбирается интегратором после его S/P/review. B1/B2/full83 не приняты автоматически. |
| Parser84 | `core/.../WakeResultParser.kt`, exact API `parse(String): Result`, `Parsed(text)`/`Rejected(reason)` | Существующий bounded parser; late/untrusted output не authority. |
| Voice/search/memory/TTS | `app/.../VoiceInputActivity.kt`, `DictationCoordinator.kt`, `VoiceMemoryActions.kt`, `VoiceSearchActions.kt`, `WebSearchCoordinator.kt`, `WebSearchSpeechBinding.kt`, `SpeechCoordinator.kt` | UI и guards существуют; wake entry отсутствует. `VoiceInputActivity.begin()` private; `bindSession()` не авторизует запуск. Existing confirmation остаётся. |

Здесь `core/...` означает `core/src/main/kotlin/com/samantha/core/`, `app/...` —
`app/src/main/java/com/samantha/assistant/`. Draft labels внутри старых документов не
заменяют внешние receipts; единой whole83 software acceptance не найдено.

## Явно предлагаемые изменения границ S83/S69/S99

1. S83 пока запрещает код до решения B1/B2/B3 и исключает command/Invocation/search/TTS.
   Предлагается принять отдельный software assembly scope с точными adapters и negative
   runtime guards. Он включает downstream существующих функций; прежние hardware AC
   не удаляются, не считаются PASS и не заменяются injected evidence.
2. Для software B1 принять явный INPUT+OUTPUT выбор через actual RouteSelectionAuthority
   и проверку собственных Android route/configuration reports. Unknown/mismatch/revoked
   selection запрещает decoder PCM/Ready. Совпадение address/type само по себе недостаточно,
   speaker/phone fallback отсутствует. Physical pairing/акустика остаются UNKNOWN.
   Это отдельное принятие значения software Ready, а не заявление физического no-phone-PCM proof.
3. B2 закрывается для assembly только после source/runtime проверки всех entrypoints на
   единой RuntimeAdmission.authority, REQUESTED/COMMITTED denial и retained cleanup.
   B3 — exact принятие подключаемого99 candidate и actual parser, не предположение о RAM.
4. Pure069 ограничение «не подключать primitive к app» расширяется только этим adapter.
   S99 standalone scope расширяется отдельной сборкой coordinator, не переписыванием99.
   До независимого принятия всего этого delta и P зависимый код запрещён.

ASUS hardware не является предусловием написания, компиляции или software приёмки этого
scope после принятия S/P. Граница теста всегда помечена: controlled fake reports,
real Android reports, либо hardware NOT_CHECKED. Неподтверждённые production facts
запрещают действие во время работы; они не заменяются build-time true или debug bypass.

## Минимальная вертикаль и новые файлы

Добавить `WakeListeningActivity.kt` (выбор двух портов, scope consent, Start/Stop/status),
`WakeListeningService.kt` (non-exported microphone FGS, START_NOT_STICKY),
`WakeCoordinator.kt` (process singleton, S81, immutable own-operation ledger),
`WakeCaptureAdapter.kt` (97 low-level backend →99 queue),
`WakeInvocationBridge.kt` (069/собственная foreground navigation).
В `MainActivity.kt` добавить отдельный пункт ожидания; старые экраны/ids/flows не менять.
Manifest — только объявление своего service/activity и применимые microphone FGS права;
никаких BOOT/restart/background-start обходов, IPC или публичного Binder.

Обязательные узкие API delta до кода:

- В actual AudioKind и InferenceKind добавить VOICE_ACTIVATION: сейчас в99 baseline их
  нет. Старые виды и допустимые вызовы сохраняются. Новых authorities или owner namespaces нет.
- Proposed internal entry `VoiceInputActivity.beginFromWake(invocation: WakeInvocationPolicy.Invocation)`
  принимает только process-issued объект через bridge lookup; это **не существующий API**.
  Refactor private begin в общий guarded body сохраняет manual begin и его положительные AC.
- Proposed bridge хранит только одну текущую in-memory identity invocation/target/request,
  без публичного issuer, Parcelable/Serializable, persistence и очереди tickets. Intent содержит
  только одноразовый lookup-id; объект authority берётся из своего process registry.
  Generation exhaustion/replay/foreign lookup — отказ без записи/чужого отзыва.

## Линии исполнения, Start и LISTENING

Control — отдельный сериализованный HandlerThread; AudioRuntime.handler — единственный
владелец recorder/route/focus; decoder HandlerThread — единственный владелец99 worker и
Vosk handles; main — Activity/notification-facing publication и069 bridge. Control и
watchdog не стоят за native вызовом или blocking read. Никаких callbacks под authority lock.

UI Start возможен только resumed/unlocked/interactive с явным consent и актуальной
RouteSelection. Main передаёт transient request в singleton; control собирает свежие
facts elapsedRealtime (возраст0…1000ms), вызывает81 Start. Session берётся из START_WAKE
Effect.session; generation — из snapshot. Claim → actual startForegroundService без
очереди/yield на вызывающей lane. В Intent только lookup-id. Service заново проверяет
in-process identity/deadline и делает startForeground до capture; promotion≤3000ms.

Используются shared actual ownership instances, связанные с RuntimeAdmission.authority.
Inference VOICE_ACTIVATION приобретается первым, audio owner вторым; nextOwner возвращает
OwnerAllocation, Denied не превращается в Long/успех. Отказ второго освобождает первый
без native. REQUESTED/COMMITTED quarantine запрещает оба и любое downstream действие.

Native worker создаётся через99 factory.reserveWorker; factory получает SAME identity,
fence, guard, observations, checks. Audio adapter резервирует bounded buffers только через
99 queue. До81 LISTENING route-probe PCM немедленно wipe, decoder0. Fresh selected reports
включают actual own recording configuration/not-silenced/routedInput/communicationOutput;
callback — повод переснять факты, не разрешение. После FGS, model/recognizer, audio route и
fresh READY observer —81 Started(startEffect). Любой stale/late Ready inert с own cleanup.

PCM16 mono16kHz, block≤3200bytes, four own arrays=12800bytes managed. Два pending,
один decoding, один capture; overflow/invalid/read/access loss → revoke и Stop, без PCM
history/файлов. Только actual accept=true →actual result→WakeResultParser.parse.
Только Parsed.text.trim().lowercase(Locale.ROOT)==«саманта» при current LISTENING/fence/
owner и fresh RESULT/PUBLICATION допускает81 Match; добавочные слова/partial/EOF/late/rejected
не дают match. Проверка не записывает текст wake в logs/UI/Intent.

## Match → cleanup → foreground Invocation → команда

Main069 bridge заранее beginGeneration(g) для текущего принятого wake generation.
Valid current match передаётся с exact g один раз; recordMatch(g,ceiling,listening=true).
Ceiling FOREGROUND_AUTO_CAPTURE выбирается только по fresh resumed/unlocked/interactive
собственного UI в момент match; иначе NOTIFICATION_ONLY, без дальнейшего upgrade.
Затем81 Match отзывает PCM/fence и получает STOP_WAKE; cleanup начинается до handoff.

Success для069 cleanupConfirmed требует явных audio+decoder acknowledgements, отсутствия
in-flight acquisition/use, timely cleanup, обоих освобождённых leases и отсутствия unknown.
OFF snapshot/пустой service/отсутствие процесса не доказательство. false →нет Invocation.
Для background/lock match вертикаль заканчивается Stop без запуска UI/команды/auto-rearm.
NotificationOffer60s не входит в этот узкий срез. Прежний S52 AC-05/manual notification fallback остаётся OPEN до своей реализации и проверки; отсутствие offer не выдаётся за полную совместимость или закрытие S52.

Только ISSUED(invocation) с foreground ceiling позволяет bridge выполнить собственный
переход в VoiceInputActivity. Свой target ack до истечения1000ms после навигации (now<ackDeadline): resumed+focused+
unlocked+interactive+permissions+headset+fresh own target identity; внешняя навигация,
rotation/recreation, потеря фокуса или lock отзывает pending token. Исключение source pause
ограничено этой собственной переходной identity и не переживает посторонний lifecycle.
Consume/authorizeBegin выполняются сериализованно main bridge с заново собранными FreshFacts;
now<expiry, original069 TTL5000ms не продлевается. Между authorizeBegin AUTHORIZED и actual
общим guarded capture begin нет post/очереди/yield. begin повторно проверяет старые Android
guards; даже его отказ тратит Invocation. Intent boolean/token number не заменяет capability.

VoiceInputActivity получает actual DictationSession из DictationCoordinator.reserve и
существующий AudioDiagnosticService; wake leases к этому моменту освобождены. Proposal
проходит прежний CommandParser/authorized(session). «Запомни…»/«Найди в памяти…» используют
VoiceMemoryActions; web — VoiceSearchActions→existing search import/panel. Существующие
review/confirm, query validation, бесплатная квота и отдельный speech consent сохраняются.
Не вводить скрытое автосохранение, платный запрос или произвольный model tool execution.
TTS идёт через existing SpeechControls/WebSearchSpeechBinding/SpeechCoordinator с выбранным
headset и actual ownership/publication guards. Stop/navigation/lock отзывает текущие действия.
Это проверяемая wake→voice→existing-confirmed-action вертикаль; полностью hands-free исполнение
действий без прежнего подтверждения этим контрактом не заявляется.

## Сроки и cleanup

Сохраняются startup30000ms, route5000ms, LISTENING600000ms, cleanup5000ms;
stream call stall5000ms, poll≤250ms, boundary inclusive now>=deadline. Suspension не даёт
wall-clock обещания: при возобновлении Tick/facts раньше новых действий. Checked arithmetic.
Stop UI/notification, destruction, permission/route/call loss, low-memory и deadline сначала
логически отзывают identity/fence/PCM, потом claim STOP_WAKE. Отдельно attempt-all audio
stop/release/unregister/focus/route/wakelock и actual99worker.cleanup. Поздний handle только
в старый ledger и cleanup на его worker; чужой owner не освобождается. Unknown/in-flight/stall
сразу RuntimeAdmission.requestQuarantineUnknown и main commit through actual publication lane;
новый запуск/Activity/service instance latch не снимает. Никаких reset/test-only обходов.
Оба barriers и own leases release нужны до Cleanup(RELEASED). Fatal Error после quarantine и
attempt-all пробрасывается тем же объектом. Ошибка/unknown не показывается как успешный OFF.

## AC software assembly и отдельная аппаратная приёмка

| AC | Программный результат | Независимая проверка после принятия P |
| --- | --- | --- |
| ASM-01 | Собирается APK с доступным wake экраном и настоящим non-exported microphone FGS; старые экраны сохранены. | compile/lint/manifest audit; controlled API33 launch/notification/Stop и UI route selection; не private state mutation. |
| ASM-02 | UI consent+fresh facts+claim единственные разрешения Start; replay/null/stale/lock/missing permissions/UNKNOWN route →effects0. | Каждый negative fact отдельно, expiry1000/1001, STARTING vs LISTENING; реальные/injected facts размечены. |
| ASM-03 | Actual backend→queue→worker→parser→exact match с единым ledger и bounded buffers. | Deterministic fake ports через assembly constructor; same production coordinator, без второго алгоритма теста; valid/partial/rejected/stale и overflow. Native ASR trial отдельно не разрешён. |
| ASM-04 | Match прежде handoff подтверждённо освобождает wake; unknown не выдаёт069 Invocation. | Paired audio/decoder barriers, blocked read/native return, failure в каждом cleanup, retained errors и quarantine REQUESTED/COMMITTED. |
| ASM-05 | Foreground current Invocation запускает ровно один actual command-capture; lock/background/late target ack/foreign/replay →begin0. | Оpaque объект от actual069, target acknowledgement999/1000/1001 и TTL4999/5000/5001, no-yield final-gate→actual-begin trace. Принятая граница истечения now>=deadline сохраняется; tester проверяет все три точки без увеличения срока. |
| ASM-06 | Actual session связывает wake с существующими memory/search/TTS guards и подтверждениями. | Production Activity сценарий с controlled decoder/search/speech ports, input command →existing confirm→actual repository/search/controller callback→TTS/Stop. Нет fake prefilled UI или платного/live provider. |
| ASM-07 | Все shared entrypoints блокируют unknown; старые manual/052/069/78 положительные и отрицательные AC сохранены. | Exact source inventory all callers, независимые regressions и process recreation; никаких новых requires старым API. |
| ASM-H | ASUS/гарнитура/физическая пара/lock/OEM/calls/ASR accuracy/battery/RAM/нагрев. | OPEN/NOT_CHECKED до отдельного согласованного аппаратного протокола после software; emulator не заменяет результат. |

## Порядок реализации, evidence и откат

После отдельного P и independent exact S/P acceptance — один assembly issue/PR;
независимые source worktrees: UI/service; coordinator+capture wiring; Invocation bridge+target
entry; отдельные tester/reviewer. Не новая реализация уже принятых модулей. Интегратор
фиксирует exact принимаемые dependency SHAs; непроверенный обязательный software AC блокирует
merge assembly, аппаратный ASM-H остаётся отдельным открытым gate полного MVP. Software
fixture не подтверждает акустический/нативный результат. #92 качество ответа и #59 ASR сбой
не закрываются сборкой; существующие FAIL сохраняются, новые native runs требуют своего grant.

Сначала одна достаточная запись по exact candidate: AC→actual evidence→review/CI; не цикл
переписывания отчётов. Rollback: Stop и подтверждённый cleanup; при unknown завершение процесса
для физического снятия sticky state без заявления гарантированного native release, затем
revert assembly. Нет persisted enabled state, миграций заметок или автоматического rearm.

## v0.2: literal composition и тестовая граница до кода

Promotion — отдельный elapsed limit: 0…3000ms включительно допустимы, >3000ms — отказ. Это сохраняет исходное ≤3s, не меняет S81 phase deadlines now>=deadline и не продлевает startup30000ms. Ack допускается только now<ackDeadline1000ms; возраст свежих facts допускает 0…1000ms включительно.

ROOT делегировал writer выбор этого нового proposed API; он требует отдельного P и
independent acceptance. Все ниже NEW, кроме явно названных existing типов. Это один
composition seam, без нового общего framework, authority или второго алгоритма теста.

```kotlin
internal data class WakeAccessFacts(
    val observedAtMs: Long,
    val foreground: WakeServiceSessionPolicy.Foreground,
    val lock: WakeServiceSessionPolicy.Lock,
    val screen: WakeServiceSessionPolicy.Screen,
    val permissions: WakeServiceSessionPolicy.Permissions,
    val notifications: WakeServiceSessionPolicy.Notifications,
    val interruption: WakeServiceSessionPolicy.Interruption
)
internal interface WakePlatformPort {
    fun accessFacts(): WakeAccessFacts
    fun routes(): RouteEnumeration
    fun startService(requestId: Long)
}
internal interface WakeServiceHost {
    fun promote(stopId: Long)
    fun stopForegroundAndSelf()
}
internal interface WakeModelPort {
    fun prepare(isCancelled: () -> Boolean): File
}
internal interface WakeNavigationPort {
    fun openVoiceInput(lookupId: Long)
}
internal data class WakeLanes(
    val main: Handler, val control: Handler,
    val audio: Handler, val decoder: Handler
)
internal data class WakeAssemblyPorts(
    val clock: () -> Long,
    val platform: WakePlatformPort,
    val model: WakeModelPort,
    val capture: CaptureBackendFactory,
    val native: WakeNativeDriver,
    val navigation: WakeNavigationPort
)
internal enum class WakeEnableResult { REQUESTED, DENIED, BUSY }
internal class WakeCoordinator(
    context: Context, lanes: WakeLanes,
    ports: WakeAssemblyPorts, selections: RouteSelectionAuthority
) {
    fun routes(): RouteEnumeration
    fun select(inputId: Int, outputId: Int): RouteSelectionResult
    fun enableFromVisibleUi(selection: RouteSelection, consentAccepted: Boolean): WakeEnableResult
    fun stopFromUi(expectedGeneration: Long)
    fun serviceStarted(requestId: Long, host: WakeServiceHost)
    fun serviceStop(stopId: Long, host: WakeServiceHost)
    fun serviceDestroyed(host: WakeServiceHost)
    fun tick()
    fun snapshot(): WakeServiceSessionPolicy.Snapshot
}
internal class WakeInvocationBridge(
    main: Handler, clock: () -> Long,
    platform: WakePlatformPort, navigation: WakeNavigationPort
) {
    fun beginGeneration(generation: Long)
    fun recordMatch(generation: Long, ceiling: WakeInvocationPolicy.Ceiling, selection: RouteSelection)
    fun cleanupConfirmed(generation: Long, success: Boolean)
    fun targetResumed(lookupId: Long, target: VoiceInputActivity)
    fun targetLost(target: VoiceInputActivity)
    fun authorizeBegin(invocation: WakeInvocationPolicy.Invocation, target: VoiceInputActivity,
        begin: (RouteSelection) -> Unit): Boolean
    fun revoke(generation: Long)
    fun tick()
}
```

Constructor references immutable; context используется как applicationContext. Clock,
platform/capture/native/navigation ports не выдают resource grants. Координатор сам
создаёт81 facts: action/consent только из явного UI entry, resources только из actual
process gates, headset только из своей current selection и собственных route observations.
Null/unknown access не подставляется true: platform обязан вернуть missing/non-resumed
либо бросить; Throwable и ошибочный timestamp fail closed. Route enumerate/select только
main в OFF; refresh не меняет активную selection. `select` использует собственные owner и
epoch RouteSelectionAuthority; forged/foreign/stale selection проверяется через isCurrent.
Конкретные typed rejected reasons берутся из existing SelectionReason, не новые строки.

Все UI/service входы и snapshot читаются main; обработка81 и resource ledger — control.
Snapshot — последнее immutable значение, без чтения mutable native stage с main.
REQUESTED означает только принятую постановку admission, не FGS/Ready/согласие системы.
Control выполняет fresh facts/claim→actual ports.platform.startService непосредственно,
без post между claim и вызовом. Android implementation startService вызывает настоящий
startForegroundService; serviceStarted с actual host reference валидирует lookup и
incarnation до promote. Неверный requestId не вызывает promote/capture; stale host не
останавливает другой service owner. Host identity сравнивается по reference, stopId
сопоставляется с той же generation/incarnation. При ошибке любой постановки — revoke,
UNKNOWN при неизвестном physical outcome, без implicit retry.

`tick()` вызывается только control scheduler; реальные callbacks инициируют control
наблюдение через coordinator-owned closures, не public Ready/Match setter. Main bridge
получает только проверенные current coordinator observations, сериализованные на main.
recordMatch требует своего generation после81 current LISTENING match; он не принимает
listening Boolean снаружи. ceiling не повышается. Cleanup success задаёт только own
coordinator после обоих barriers и gates, не Intent/service-host arbitrary success.
Bridge сам строит FreshFacts, хранит actual069 invocation и single pending lookup.
Target callback получает только lookup-id, через in-process bridge находит invocation;
после trusted ack и consume bridge вызывает proposed beginFromWake(originalInvocation).
Внутри этого entry actual069 authorizeBegin выполняется bridge на том же main и сразу
в общем capture begin body. Entry никогда не принимает callback `allowed=true`, raw token
или самостоятельно созданный Invocation. TargetLost отзывает только свою pending identity;
другой Activity не получает token. Ошибка navigation/clock/ack закрывает попытку.

Production ports: AndroidWakePlatformPort читает actual lifecycle/keyguard/power/permissions/
notification/call reports и вызывает framework startForegroundService;
AndroidCaptureBackendFactory остаётся actual97; WakeModelPort делегирует
ModelAssets(context).prepare; новый VoskWakeNativeDriver оборачивает pinned org.vosk.Model/
Recognizer в existing WakeNativeDriver handles, без изменения batch VoskOfflineDecoder.
Sample rate/accept/result/close строго по99; никаких partial/final aliases и native retries.
WakeListeningService сам реализует WakeServiceHost через настоящий Android Service.
AndroidWakeNavigationPort делает explicit startActivity собственного non-exported target.

`SamanthaApplication` становится open только для composition; NEW
`internal open fun createWakeAssemblyPorts(): WakeAssemblyPorts` вызывается один раз при
создании process wake component. Production body возвращает только Android ports;
component имеет read-only reference, без set/reset/reinstall метода. Actual ownership
всегда AudioRuntime.ownership/InferenceRuntime.ownership/RuntimeAdmission.authority,
не constructor аргументы и не replacement factory. Audio lane ===AudioRuntime.handler;
main ===mainLooper; остальные две lanes различны между собой и всеми остальными.
Неверное binding →IllegalArgumentException до ресурсов/постановок. Одно новое application
не обходит sticky process gates; повтор component запрещён existing application ownership.

Официальная тестовая граница — androidTest-only custom Instrumentation.newApplication,
создающая подкласс SamanthaApplication с override createWakeAssemblyPorts до первого
component access. Это обычная composition того же production coordinator, не mutable
runtime factory hook, Intent mode или test-only trusted result. В actual FGS/UI AC tests
accessFacts/startService/navigation и service promotion используют real Android реализации.
Допускается immutable androidTest decorator WakePlatformPort: accessFacts/startService
делегируются actual Android port, только routes() возвращает controlled enumeration,
согласованную с controlled capture backend. Результат явно маркируется CONTROLLED_ROUTE,
а не реальным headset/hardware PASS. Также подменяются внешние capture/native/model boundary
с маркировкой CONTROLLED. Выдача/отзыв Android permissions,
lifecycle/Focus/lock guards и service promotion не фабрикуются. Model fake возвращает
fixture directory, fake native не читает реальную модель. Synthetic coordinator AC tests
могут внедрять accessFacts/clock и явно считаются только synthetic, не Android/hardware PASS.

Для downstream ASM-06 actual dictation использует существующий
DictationCoordinator.Decoder.recognize(context, pcm, cancelled): String и process decoder
port. В отдельном свежем instrumentation процессе existing decoder задаётся один раз до
первого capture; fake получает фактический CapturedPcm от production path, а не готовую
proposal. Новая narrow composition декларация `internal open val captureBackendFactory:
CaptureBackendFactory` в SamanthaApplication сохраняет production default
AndroidCaptureBackendFactory, разрешая test application выбрать тот же controlled backend
для actual AudioDiagnosticService. Gate/authority/reset hooks не добавляются.

В VoiceInputActivity используются existing instance searchCoordinatorFactory/speechFactory
до onCreate через androidTest Application ActivityLifecycleCallbacks.onActivityPreCreated;
permissionReader и speechHeadsetReader не подменяют реальные guards/выбор UI в actual
FGS/UI AC tests. Controlled search coordinator/speech driver выполняют callbacks через
те же production classes, без live provider. Hooks не меняют private view/session state.
Actual memory сохраняется в test application storage с синтетическим именем заметки и
проверяется через existing repository; пользовательская память не читается. Нельзя считать
ASM-06 пройденным prefilled transcript, готовой proposal или test-only begin bypass.
Native build/runtime grants не следуют из принятия composition API.


### Финитный source slicing

[Manifest](wake-assembly-dependencies.json) хранит проверенные Git blob ids/SHA256 и
исчерпывающие области записи независимых source задач. Это inventory, не разрешение
импортировать непринятые зависимости. Actual pins фиксируются заново до code grant.
UI/service, capture adapter, native driver и Invocation bridge не меняют общие файлы
друг друга. ROOT единолично интегрирует declarations/coordinator/Application/Manifest/
VoiceInputActivity и additive enum изменения. Tester не пишет implementation.
Не выполнять full merge86/97/99 в main: их ancestry несёт unrelated92 и старые route
blobs. В manifest отдельно перечислены differences; stale RouteSelection/Verifier не
заменяют принятые main95, а WebSearchSummaryPolicy не переносится как wake dependency.
Shared runtime caller hunks требуют своей source приёмки и exact integrated CI.


### Проверяемый target без зависимости от наличия гарнитуры в эмуляторе

recordMatch получает от own coordinator ту же actual current RouteSelection и сохраняет
её только в одном pending handoff record с generation/Invocation/lookup. Пока идёт valid
match cleanup/handoff, selection reference сохраняется; native/audio leases при этом
полностью освобождаются. Любой иной Stop, stale enumeration, expiry или revoke делает
handoff inert и закрывает pending selection. Reference не превращается в право записи:
на target ещё обязательны fresh availability/access/route и actual shared guards.

`authorizeBegin(invocation,target,begin)` — единственный final-gate bridge entry для
proposed VoiceInputActivity.beginFromWake. Он main-only, проверяет actual own target,
current invocation/selection и fresh Android guards; вызывает actual069 authorizeBegin.
Только AUTHORIZED синхронно вызывает begin с той же opaque selection без post/yield;
callback возвращается в общий production capture begin body. false/exception не выдаёт
повторную попытку. Identity/facts нельзя подменить callback-returned allowed Boolean.

Target extraction общего begin body допускает selectedOutputId из проверенной opaque
selection bridge вместо legacy spinner AudioDeviceInfo. Legacy manual begin остаётся
со старым spinner и теми же guards; его valid domain не сужается. Для wake entry fresh
selected ports проверяются через тот же immutable composition platform.routes и
selection authority, затем existing capture service получает выбранный output id через
обычный in-process registered dictation session. Intent id не даёт authority. Production
routes читаются из реального Android; только явно CONTROLLED_ROUTE fixture подаёт
синтетические порты. Не нужны reflection, fake AudioDeviceInfo или изменение private
VoiceInputActivity.available. Такой adapter не означает physical pairing и не снимает ASM-H.

## v0.3: ASM-06 actual full speech composition

Узкая DRAFT поправка R83-ASM06-FULL-SPEECH-COMPOSITION; остальные reviewed S0.2
границы и 38 семейств P сохраняются. Generic SpeechControls/status не заменяет
полное чтение заметки или результата поиска. A28 использует actual
FullSpeechControls → FullSpeechConfirmation → FullSpeechCoordinator.

В app/src/main/java/com/samantha/assistant/FullSpeechControls.kt уже существуют:

```kotlin
internal data class FullSpeechHeadset(val id: Int, val label: String, val bluetooth: Boolean)
internal object FullSpeechEnvironment {
    var factory: ((Activity) -> SpeechDriver)?
    var headsetReader: ((Activity) -> List<FullSpeechHeadset>)?
}
```

Это literal existing seam surface, не новые объявления/замена object. Fields volatile;
существующие permissionReader/unlockedReader/consentObserver не удаляются. Controlled A28
задаёт factory/headsetReader при startup свежего instrumentation процесса до Activity.
Factory получает actual Activity и возвращает controlled SpeechDriver. HeadsetReader
возвращает immutable синтетический catalog≤128, согласованный с явно выбранным OUTPUT
CONTROLLED_ROUTE fixture; текущая availability перечитывается, retired device запрещает
начало. Это CONTROLLED_CATALOG, не physical headset/speech proof. Production null defaults
по-прежнему используют AndroidSpeechDriver и actual AudioManager; новых hooks/reset нет.

FullSpeechEnvironment.permissionReader/unlockedReader остаются null: реальные Android
permissions/Keyguard, resumed/focused source access и current source generation проверяют
прежние классы. Headset выбирается через actual full_speech_headsets; Read и диалог
FullSpeechConfirmation проходят реальными UI действиями. Нет direct coordinator.start,
private selected/source/consent/view mutations, fake proposal или allowed Boolean.
Generic speechFactory/status callbacks не доказательство A28.

Цепочка A28: actual dictation command → existing подтверждение memory/search → actual
результат/заметка → explicit full-read UI selection/consent → FullSpeechCoordinator с
actual shared ownership/publication guards → controlled SpeechDriver callback → actual
UI status/Stop. Factory/speak до разрешённого подтверждения не вызываются; cancel/held
button/permission loss/lock/no headset/revoked source/sticky quarantine дают прежний
refusal либо cancellation после начала. DeviceId согласован с actual UI selection.
Controlled factory/catalog очищаются только после own Stop и quiescent cleanup; unknown
не маскируется reset authority. Каждый новый процесс начинает с production defaults.

Hardware ASM-H, физическое TTS/акустическое качество остаются OPEN. Это только S/P delta,
не разрешение исполнения A28, native/model запуска или whole MVP acceptance.

## v0.4: additive PCM16 byte read без пятого буфера

Подтверждённый source gap: actual97 CaptureRecorder.read принимает ShortArray, а99 queue
владеет четырьмя ByteArray3200. Преобразование через дополнительный ShortArray нарушило бы
managed PCM12800. Это узкий proposed delta до кода, не повышение лимита и не разрешение
native прогона. Остальные S0.3/38 семейства остаются, P уточняет только A10 и regression scope.

В CaptureBackend.kt добавить только независимый literal interface:

```kotlin
internal interface Pcm16ByteReader {
    fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int
}
```

CaptureRecorder/RecorderDriver и их legacy read(ShortArray,Int,Int) не меняются.
AndroidRecorderDriver дополнительно implements Pcm16ByteReader; его byte method на том же
worker вызывает actual own AudioRecord.read(destination,offset,count,READ_NON_BLOCKING)
для уже настроенного PCM_16BIT/mono16000 recorder. Никакого ShortArray, ByteBuffer,
промежуточного ByteArray, unsafe cast, batch decoder или format8bit под видом16bit.
[Официальный AudioRecord API](https://developer.android.com/reference/android/media/AudioRecord)
допускает PCM_16BIT в byte-array read, отмечая такой format usage deprecated. Это явный
совместимый API выбор для данного ограниченного layout, не обещание будущей платформы.
Native-endian16bit bytes должны соответствовать little-endian decoder: на несовместимом
ByteOrder.nativeOrder driver отказывает до read, без молчаливой конверсии/нового буфера.

OwnedCaptureRecorder также implements Pcm16ByteReader. Byte path проверяет свой worker,
state CREATED/not CLOSED, диапазон и driver capability Pcm16ByteReader, затем делегирует
тому же driver instance. Unsupported legacy driver даёт UnsupportedOperationException,
без byte native read; caller выполняет ordinary own cleanup. Это не новый requires для
legacy constructor/Short read и не повод менять их fixtures. Новый byte API проверяет
0<=offset,0<=count<=3200, оба чётные, границы массива без arithmetic overflow; invalid
аргументы дают IllegalArgumentException/native0. Wrong thread/state дают прежний
IllegalStateException/native0; closed recorder не оживает. Count0 допустим и возвращает0
без native read. Положительный результат — число bytes, а не samples; old Short API
по-прежнему возвращает samples и сохраняет прежний valid domain.

WakeCaptureAdapter требует capability только нового wake byte path: reserveRecorder
возвращает actual OwnedCaptureRecorder, либо явно byte-capable controlled recorder.
Нет fallback к Short path или фиктивного route/recording. Перед read адаптер получает
ровно собственный CAPTURE slot99.acquireCapture(identity) и вызывает readPcm16 в SAME
array, offset0/count3200. Вокруг actual read используются actual own audio beginUse /
finishUse и свежие captureAdmission/fence checks; в PROBE read допустим только для route
наблюдения, затем немедленный wipe, decoder0. После read проверяются current identity,
state/permission/route/ownership/fence и число bytes до offer. Только even positive
count<=3200 может попасть в same queue.offer. Zero не порождает decode; negative/odd/
oversized result → wipe own array, failure/Stop и own cleanup без truncation/repair.

Отзыв/Stop/access loss внутри read не публикует PCM после возврата: same array wipe и
адресный releaseCapture ровно один раз после выхода из read. Пока read in-flight, Stop
не возвращает этот slot в другой owner и не подтверждает physical release; retained
cleanup/UNKNOWN quarantine по прежним срокам. Throw path тоже сохраняет own cleanup,
не освобождает чужой owner и не считает native release успешным автоматически.

Managed layout неизменен: максимум четыре собственных3200-byte arrays, никаких PCM
копий/истории/конвертеров. Platform/native/system allocation этим числом не ограничены.
Independent A10 проверяет assertSame queue CAPTURE array→Owned reader→actual driver port,
byte-count границы, PROBE/late loss/odd/error wipe/native-call counts и legacy Short
regressions. Source audit AndroidRecorderDriver подтверждает byte[] overload, формат,
потоки и отсутствие дополнительной PCM allocation; это не physical microphone proof.
Root-only integration scope расширяется CaptureBackend.kt, OwnedCaptureRecorder.kt,
AndroidRecorderDriver.kt; capture developer меняет только WakeCaptureAdapter.kt после
точного S/P acceptance. Другой reviewer принимает delta и новые pins до зависимого кода.

## v0.5: own communication observation и current route handoff

Узкий proposed delta #104 до dependent fix. Семь software AC, 38 семейств, A10,
PCM12800, permissions, deadlines и cleanup guards неизменны. READ_PHONE_STATE нет.
MODE_IN_COMMUNICATION может следовать своему setMode; одно значение не доказывает call.
Snapshot не доказывает отсутствия всех foreign VoIP; отдельно known call остаётся hazard.

### Additive literal API в WakeAssemblyContracts.kt

```kotlin
internal enum class WakeOwnModeStage {
    MODE_SETTING, MODE_CONFIRMED, FOCUS_REQUESTING, CAPTURE_STARTING,
    PROBING, CONFIRMED, FAILED, STOPPING
}
internal data class WakeOwnCommunicationObservation(
    val generation: Long, val owner: Long,
    val identity: StreamIdentity, val fence: StreamFence,
    val selection: RouteSelection, val stage: WakeOwnModeStage,
    val modeSetConfirmed: Boolean, val focusGranted: Boolean,
    val inFlight: UseAttempt?, val capture: WakeCaptureAdapter.Observation?
)
internal data class WakeOwnModeContext(
    val generation: Long, val owner: Long,
    val identity: StreamIdentity, val fence: StreamFence,
    val selection: RouteSelection, val selections: RouteSelectionAuthority,
    val phase: WakeServiceSessionPolicy.Phase, val deadlineMs: Long,
    val observation: WakeOwnCommunicationObservation?,
    val routeObservation: RouteObservation?
)
internal enum class WakeModeClassification {
    NORMAL, OWN_STARTING, OWN_CONFIRMED, KNOWN_CALL, UNKNOWN
}
internal data class WakeModeAccessFacts(val access: WakeAccessFacts, val mode: WakeModeClassification)
internal interface WakeOwnModePlatformPort : WakePlatformPort {
    fun accessFacts(current: WakeOwnModeContext?): WakeModeAccessFacts
}
internal object WakeCommunicationModeClassifier {
    fun classify(mode: Int?, current: WakeOwnModeContext?, nowMs: Long): WakeModeClassification
}
```

AndroidWakePlatformPort implements этот interface и actual classifier с настоящим
AudioManager.mode. No-arg accessFacts вызывает overload с null и возвращает access;
existing WakePlatformPort API/валидный домен не меняется. Coordinator current wake facts
и official test decorator используют mode-aware overload при наличии capability.
Прежние controlled no-arg порты явно synthetic. Classification не выдаёт grant.

WakeCaptureAdapter получает immutable generation:Long в constructor, одна positive
generation на adapter. Additive communicationSnapshot():WakeOwnCommunicationObservation?
возвращает latest immutable собственное наблюдение. Binding поля — immutable constructor
arguments. Audio worker публикует MODE_SETTING с actual beginUse attempt перед actual
setMode, не Boolean из Intent. MODE_CONFIRMED — только после successful own setMode
return и CURRENT finishUse; focusGranted=true — после requestFocus=true и CURRENT
finishUse. FOCUS_REQUESTING — собственный requestFocus operation. Denied/throw/loss
немедленно FAILED и revoke; последующий gain не воскрешает. InFlight — retained actual
own attempt, не вновь выданный token. CAPTURE_STARTING/PROBING — own bounded setup;
Stop/cleanup/fence revoke отзывают proof до следующей доставки.

Current context берётся только из актуального own operation ledger и snapshot того же
adapter instance/incarnation. Late adapter snapshot не перепривязывается к новой
generation. Оба tuples: одинаковые positive generation/owner, SAME identity/fence/selection
refs, fence.identity===identity, не revoked; actual AudioRuntime.ownership owner/kind
VOICE_ACTIVATION и canExecute; RuntimeAdmission CLEAR; actual selections.isCurrent.
Никаких Activity/Intent ownMode flags. deadlineMs берётся из фактической текущей81 phase:
STARTING — min(existing startup deadline, active route deadline когда тот начат);
LISTENING — existing nonrenewed81 listening deadline, установленный timely Started81
на600000ms. Исторические startup/route deadlines не ограничивают LISTENING. Deadline не
считается заново от observation/poll/lock/возврата UI. STOPPING/OFF/ERROR не дают own proof.
Для own-классификации invalid/backwards clock/now>=текущий phase deadline либо failed
binding/gates/selection дают UNKNOWN; known IN_CALL приоритет сохраняется.

### Классификация и устойчивый bootstrap

MODE_IN_CALL всегда KNOWN_CALL→Policy.CALL, даже при полном own snapshot. MODE_NORMAL
даёт NORMAL→CLEAR лишь для этого known mode indicator; иные guards остаются. Null/прочее/
ошибка/FAILED/STOPPING и MODE_IN_COMMUNICATION без own proof дают UNKNOWN→AUDIO_INTERRUPTED,
без оптимистического CLEAR или ложного CALL assertion.

MODE_IN_COMMUNICATION с current tuple и actual setup stage в STARTING даёт OWN_STARTING.
MODE_SETTING требует retained inFlight own setMode operation; MODE_CONFIRMED — successful
own mode settlement; FOCUS_REQUESTING/CAPTURE_STARTING/PROBING следуют тому же successful
mode request без focus denial/loss. Pending focus ещё не proof GRANTED. Это положительно
известная own стадия, не allowance неизвестного foreign mode. Mode-level EnvironmentFacts
могут иметь CLEAR только для продолжения bounded setup/probe; decoder PCM0/Ready0/Match0.
Нельзя объявлять любой null/config error setup: источник actual operation ledger, прежние
startup/route deadlines; known failure сразу UNKNOWN/Stop. Held setup не блокирует control:
Tick, реальные permission/context/call/focus/selection hazards и deadlines обрабатываются.

Full OWN_CONFIRMED требует CONFIRMED, modeSetConfirmed/focusGranted=true и actual fresh
capture: recording=true, positive sessionId, own configuration именно этого sessionId,
not silenced, её input совпадает с routedInput, без конфликтующего own active configuration.
Capture begin<=end<=now, возраст end0…1000ms, без invalid timestamp. Literal
current.routeObservation — immutable actual core RouteObservation, достаточный для
SelectedRouteVerifier.verify(current.selection,routeObservation,now). Его ports — actual
RouteEnumeration из ports.platform.routes(), не catalog, собранный из selected/reported
пары. Coordinator сначала берёт actual capture observation, затем читает routes со
своими begin/end timestamps; только после всех наблюдений читает final now. В combined
RouteObservation beginMs — min(actual capture.beginMs,actual routes-read begin), endMs —
actual routes-read end, без замены старых capture/catalog timestamps на now. Recording/
configuration/input/output — actual соответствующие capture reports; selection/epoch —
та же current opaque selection/epoch, проверенная actual selections.isCurrent.
Null/missing/stale/invalid catalog или verifier UNKNOWN/MISMATCH не дают OWN_CONFIRMED.
OWN_STARTING может ждать полный report только в своих bounded setup стадиях; phase
LISTENING или stage CONFIRMED не превращают missing/stale enumeration в setup allowance.
Core verifier freshness/interval guards и отдельный capture age0…1000 сохраняются;
age1000/1001 проверяются после routes boundary. Authority private ports не читаются через
выдуманный getter. Address/type/preferredDevice отдельно недостаточны. Callback инициирует actual observe, не подставляет
now. В LISTENING OWN_STARTING запрещён. Один setMode success/mode equality/focusGRANTED
без full snapshot не превращаются в OWN_CONFIRMED. Model preparation/creation допускаются
лишь своими прежними guards; pending mode не разрешает decoder PCM, READY, RESULT,
PUBLICATION. Любой separately known interruption остаётся hazard; snapshot его не очищает.
Control poll между setMode и configuration не даёт ложный CALL/Stop лишь из-за own setup.

### Bridge: immutable route authority и freshness после boundary

В WakeInvocationBridge constructor добавить пятый immutable аргумент
selections:RouteSelectionAuthority: actual тот же instance coordinator/UI, не новая
authority и не isCurrent Boolean. Остальная literal signature/методы неизменны.
RecordMatch, cleanup issuance, target acknowledgement/consume и authorizeBegin проверяют
selections.isCurrent сохранённой SAME opaque selection. Same numeric input/output при
чужом/новом/revoked epoch не дают capability. Denial отзывает собственный pending handoff,
не изменяет чужую selection/token.

Bridge собирает accessFacts, затем routes и прочие actual target/ownership/selection
наблюдения; только ПОСЛЕ последней потенциально задерживающей boundary читает now и
проверяет freshness. observedAt<=now, age0…1000ms inclusive; future/negative/backwards
facts не обновляются на now. Нельзя использовать now до routes(). Затем actual069
consume/final authorizeBegin и без post/yield actual begin. Ack<1000ms, TTL<5000ms неизменны.
Контрпример access observedAt0, routes задерживает до1001 при ещё valid TTL — refusal и
begin0; TTL не является freshness allowance.

Fix scope: declarations; AndroidWakePlatformPort classifier; capture-owned snapshot и
generation; coordinator current-context mapping; bridge fifth authority/isCurrent и
post-routes freshness. Tester добавляет случаи к существующим семействам: held own mode/
focus/config setup устойчиво до timeout; полный proof; foreign/stale/fence/selection/
failed setup/IN_CALL/unknown; actual same-port new epoch denial; routes delay1000/1001.
До dependent code отдельный P и independent exact S/P acceptance. Writer себя не принимает.
Build/runtime grant отсутствует; hardware и foreign VoIP detection limits остаются OPEN.

Source slicing S0.5: canonical developer asr59_provenance может подготовить ONLY
app/src/main/java/com/samantha/assistant/WakeCoordinator.kt как implementation helper
в отдельном worktree после independent exact S/P acceptance и ROOT code grant.
ROOT остаётся sole integrator coordinator и владельцем declarations/Application/Manifest/
VoiceInputActivity target seam. Helper не меняет эти файлы и не интегрирует себя; canonical
roles не меняются. Перекрывающий coordinator diff ROOT принимает/интегрирует отдельно.


Narrow correction R104-MODE-PHASE-DEADLINE / R104-MODE-ENUMERATION-INPUT: только
phase-appropriate retained deadline и явный immutable RouteObservation input. P проверяет
OWN_CONFIRMED/LISTENING после прежних5/30s setup deadlines, до actual listening expiry,
exact listening expiry±1; missing/stale/current catalog и post-routes clock boundary.
Остальные reviewed0.5 API, семь AC, 38 семейств и A10 cases не меняются.
