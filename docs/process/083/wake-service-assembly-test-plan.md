# P83-ASM v0.5: независимый план сквозной сборки

## Версия и независимость

**DRAFT_FOR_INDEPENDENT_PRECODE_REVIEW / NOT_EXECUTED / NO_CODE_OR_RUN_GRANT.**
Тестировщик: `/root/mvp_scenario_acceptance`; production assembly и S не писал.
Инструкции `agents/tester/INSTRUCTIONS.md`, `TOOLS.md` и `AGENTS.md` прочитаны.
Номер нового assembly issue в составе #83 фиксирует root; этот P не закрывает
исторические задачи. Независимый reviewer — `/root/stream99_precode_acceptance`.

S: [wake-service-assembly-spec.md](wake-service-assembly-spec.md), S83-ASM v0.5,
коммит `7688ddbde037f60eb597f1fa0cc4c88a72f3ca03`, SHA256
`24d9655d3bcb08daf9438262a5a4f501773e58b8bce372ae4ea861a90d3f73a1`.
Основа narrow WT —54eb8d72, exact S0.5 import a965733b/8c09cc77/7688ddbd; ветка
`test/104-assembly-plan-v05`. Предыдущие exact S/P0.4 и их receipts сохранены.
Полный коммит P и SHA256 связываются внешним reviewer receipt после коммита;
самоприёмки или записи journal здесь нет. Изменение S возвращает P на сверку.

## Объём и точные зависимости

Все ASM-01…07 обязательны. ASM-H остаётся отдельной аппаратной приёмкой полного
MVP; software assembly можно проверять без ASUS после принятия S/P. Hardware
OPEN не превращается в software PASS и не запрещает независимую software работу.
Этот пакет не доказывает физическую пару портов, ASR accuracy, native RAM,
OEM background guarantees или семантическое качество Qwen. FAIL #59/#92 сохраняются.
Новых native/model запусков этот P не разрешает.

До кода root фиксирует manifest: exact main498e43b4 и принимаемые зависимости
#86/#97/#99, исходные S/P и независимые receipts. Таблица S — исходные ссылки,
а не автоматическое принятие последнего HEAD. Отсутствие нужного API в выбранной
зависимости — blocker wiring, не разрешение упростить actual policy в тесте.

Существующие API: `WakeServiceSessionPolicy.handle/claim`, `Effect.session`,
`WakeInvocationPolicy.beginGeneration/recordMatch/cleanupConfirmed/consume/authorizeBegin`,
`RouteSelectionAuthority.select/isCurrent`, `SelectedRouteVerifier.verify`,
`WakeResultParser.parse(String): Result`, actual `RuntimeAdmission.authority`,
`RuntimePublicationLane`, low-level `CaptureRouteBackend` и #99 factory/queue.
Их exact signatures и commit pins проверяются перед зависимым кодом.

Новые surfaces S0.2 — proposed до независимого принятия, не уже существующие API:

| Граница | Literal surface S | Независимое наблюдение |
| --- | --- | --- |
| Composition | `WakeAssemblyPorts(clock, platform, model, capture, native, navigation)`, `WakeCoordinator(context, lanes, ports, selections)` | Тот же production coordinator, actual shared gates не аргументы/не replacement. |
| UI | `routes()`, `select(inputId,outputId)`, `enableFromVisibleUi(selection,consentAccepted)`, `stopFromUi(expectedGeneration)`, `snapshot()` | Реальные UI clicks; selection только actual authority, snapshot на main. |
| Service | `serviceStarted(requestId,host)`, `serviceStop(stopId,host)`, `serviceDestroyed(host)`, `WakeServiceHost.promote/stopForegroundAndSelf` | Actual framework service и reference identity host/incarnation, не supplied success. |
| Platform | `WakePlatformPort.accessFacts/routes/startService`, `WakeNavigationPort.openVoiceInput` | Actual Android access/startService/navigation; только routes() может быть CONTROLLED_ROUTE decorator. |
| Model/capture/native | `WakeModelPort.prepare(isCancelled)`, existing `CaptureBackendFactory`, `WakeNativeDriver` | Controlled external boundaries, actual99 queue/ownership/parser. |
| Bridge | Пятый constructor argument `selections:RouteSelectionAuthority` того же actual immutable instance; `beginGeneration/recordMatch/cleanupConfirmed/targetResumed/targetLost/revoke/tick`, final `authorizeBegin(invocation,target,begin)` | Actual069 и bridge-owned opaque RouteSelection; AUTHORIZED→тот же selection→guarded begin синхронно. |
| Target | `VoiceInputActivity.beginFromWake(invocation)` → общий guarded capture body с selectedOutputId | Не fake AudioDeviceInfo, не мутация private available; manual spinner path сохранён. |
| Startup test composition | androidTest `Instrumentation.newApplication` → subclass `SamanthaApplication.createWakeAssemblyPorts()` и readonly `captureBackendFactory` | Override один раз до component access; нет setter/reset/reinstall runtime. |
| Command/дальнейшие действия | Existing `DictationCoordinator.Decoder.recognize(context,pcm,cancelled)`; Activity instance hooks до onCreate | Decoder один раз до capture в fresh process; получает actual CapturedPcm, не готовую proposal. Permission/lifecycle guards настоящие. |

Main lane/mainLooper, audio lane===AudioRuntime.handler; control/decoder различны
между собой/остальными. Не угадывать дополнительных API; несоответствие exact S
возвращается writer. Test composition не даёт resource authority или hardware proof.

### Узкая поправка A06/A21/A23 по S0.5

Это дополнительные размещения прежних A06/A21/A23, не новые AC или семейства.
7 software AC, 38 строк A01…A38, A10.01…11 и их отрицательные предикаты/сроки
сохраняются. Synthetic classification proof отделён от actual Android access/service/
navigation proof. Own mode не разрешает foreign call/route/access loss и не доказывает
physical pairing.

| Подслучай прежнего семейства | Действия | Ожидаемый результат |
| --- | --- | --- |
| A06.OWN-PENDING | Current actual audio owner; controlled backend удерживает собственный setMode(MODE_IN_COMMUNICATION) после наблюдаемого изменения mode, до normal return. Снять interruption facts/reenter poll в этом промежутке. | OWN_STARTING допускает только setup/probe в bounded current own attempt; no Ready/PCM publication/Match. False foreign-call Stop из одного собственного mode не возникает. Нет собственного current attempt — нет own exemption. |
| A06.OWN-SUCCESS | Отпустить held собственный setMode normal return, затем fresh full current configuration/focus/route reports. Отдельно заменить generation/owner. | OWN_CONFIRMED требует все прежние fresh guards; normal return сам по себе не Ready. Старая попытка новой generation/чужому owner права не передаёт; physical pairing UNKNOWN. |
| A06.OWN-FAILURE | Свой setMode меняет mode и throws; отдельно отказ до изменения mode, known IN_CALL, permission/route/call/owner loss внутри held attempt. | Known IN_CALL всегда CALL; loss/failure не замаскированы own mode. No Ready/PCM publication/команда. Retained cleanup/UNKNOWN quarantine по прежним правилам, original errors сохраняются. Marker не превращает failed/lost operation в успех, не очищает чужой owner. |
| A06.OWN-FOCUS-CONFIG | Собственный setMode confirmed; удержать requestFocus и затем construction/start/route observation по очереди. Для focus проверить true, false, throw и поздний gain после failure. | FOCUS_REQUESTING/CAPTURE_STARTING/PROBING допускают только bounded setup/probe в STARTING. Pending focus не GRANTED; false/throw/loss не оживают от gain. В LISTENING OWN_STARTING запрещён. Control Tick/Stop/access hazards продолжают работать, исходные deadlines не продлены. |
| A06.OWN-TUPLE | Для MODE_IN_COMMUNICATION по одному изменить positive generation/owner, identity/fence/selection reference, fence.identity, revoked fence, actual owner/kind/canExecute, shared admission CLEAR, authority.isCurrent, current adapter incarnation; отдельно FAILED/STOPPING/null snapshot. | Каждая неверная связь даёт UNKNOWN→AUDIO_INTERRUPTED и отказ новой работе. Никакого current=true из fixture/Intent, подставного ownership authority или private ledger mutation. Late snapshot нельзя привязать к следующей generation; denial не освобождает чужие ресурсы. |
| A06.OWN-FULL-FRESH | Full CONFIRMED snapshot с modeSetConfirmed/focusGranted=true; recording, positive sessionId, matching own non-silenced configuration/input/routedInput и current enumeration проходят actual SelectedRouteVerifier. Отдельно каждый mismatch/конфликт и begin>end/end>now, age0/1000/1001, deadline-1/deadline/deadline+1. | Только полное current fresh proof даёт OWN_CONFIRMED. Age0/1000 допустимы,1001 и invalid time запрещены; now>=deadline запрещён. Одни mode equality/success/focus не full proof; callback без нового report не освежает timestamp. Ready/PCM/Match дополнительно требуют все прежние guards, physical pairing UNKNOWN. |
| A06.OWN-PHASE-DEADLINE | Timely actual Started81 устанавливает existing LISTENING deadline. Снимать новые current full observations после прежних route5s/startup30s deadlines, пока actual listening deadline не достигнут. Отдельно actual listening expiry-1/expiry/expiry+1 и повтор poll/observation/UI return. STARTING сохраняет min(existing startup, active route deadline). | LISTENING с full fresh proof остаётся OWN_CONFIRMED после исторических setup deadlines; при expiry-1 допустим только с остальными guards. Exact expiry/expiry+1 дают UNKNOWN/Stop, no new work. Listening deadline тот же nonrenewed600000ms от timely Started81; observation/poll/UI не пересчитывают и не продлевают его. OFF/STOPPING/ERROR own proof не дают. |
| A06.OWN-ACTUAL-CATALOG | Literal current.routeObservation: RouteObservation? получает actual capture reports, actual platform.routes catalog и actual capture/routes begin/end. Positive actual current selection/epoch, full reports и catalog; отдельно null observation/ports, missing selected port, invalid catalog, foreign selection/epoch, verifier UNKNOWN/MISMATCH. Capture begin0, routes read до1000/1001, final now после всех boundaries; отдельно stale capture при свежем catalog. | Только actual SelectedRouteVerifier.verify(...).status == RouteStatus.REPORTED_ROUTE_CONSISTENT с own current authority и прежними full guards даёт OWN_CONFIRMED. Verifier now-begin0/1000 допустим,1001 denied; отдельный capture end age0/1000/1001 сохраняется. Null/missing/stale/foreign/invalid не переименовываются в OWN_STARTING в LISTENING/CONFIRMED; no Ready/PCM/Match. Catalog не собирается из selected/reported пары; нет authority getter, synthetic now или обновления старых timestamps. PhysicalPairing UNKNOWN. |
| A06.MODE-DOMAIN | MODE_NORMAL, MODE_IN_CALL с полным own proof, MODE_IN_COMMUNICATION без own context, null/неизвестный mode, mode-reader/clock error. | NORMAL очищает только собственный mode indicator; MODE_IN_CALL всегда KNOWN_CALL→CALL. Foreign communication/null/unknown/error дают UNKNOWN→AUDIO_INTERRUPTED, не CLEAR и не необоснованный CALL. Другие negative facts прежнего A04/A06 сохраняются. |
| A21.SAME-PORTS-STALE-EPOCH | Actual shared RouteSelectionAuthority выдаёт selection, handoff сохраняет её. Refresh/reselect с теми же numeric INPUT/OUTPUT меняет current epoch/selection; по отдельности проверить actual recordMatch, cleanup issuance, target acknowledgement/consume и final authorizeBegin со старой selection. | isCurrent старого opaque selection=false; begin0 и отказ/отзыв pending identity. Совпадение port IDs/type/address не заменяет authority; новая selection не подставляется в старый handoff. Unchanged-current control сохраняет прежний положительный результат. |
| A23.FINAL-SNAPSHOT-AGES | После timely target ack при valid TTL: access observedAt0, затем routes() удержать/продвинуть final now до1000/1001. Отдельно уже stale access, немедленный routes и final now; age0, future/rollback/error. Final current authority/freshness проверяются после ВСЕХ потенциально задерживающих boundaries непосредственно перед actual069 authorizeBegin и synchronous guarded begin. | Stale/future access отказывает; now до routes() не заменяет final now, timestamp observedAt не переписывается. Задержка routes() не освежает исходные access facts. Age0/1000 только допустимы при остальных guards,1001 запрещён. Между final authorization и begin нет post/queue/yield; TTL/target ack/deadlines не продлеваются, отрицательные facts не заменяются true. |

Literal additive surface S0.5: `WakeOwnModeStage`, `WakeOwnCommunicationObservation`,
`WakeOwnModeContext` с literal `routeObservation:RouteObservation?`,
`WakeModeClassification`, `WakeModeAccessFacts`,
`WakeOwnModePlatformPort.accessFacts(current)` и
`WakeCommunicationModeClassifier.classify(mode,current,nowMs)`; capture constructor
получает immutable generation и exposes `communicationSnapshot()`. No-arg
`WakePlatformPort.accessFacts()`/прежний valid domain сохраняются. Classifier tests
используют actual immutable observations/operation attempts, не копию алгоритма.

Наблюдения: actual begin/capture/native/navigation counters, production snapshot,
opaque identity/isCurrent actual authority и ordered event trace owner/main lanes.
Pending setMode управляется controlled backend boundary, не private marker mutation.
Bridge получает ту же immutable actual authority из production composition, не новый
экземпляр и не supplied Boolean current=true. Синтетический протокол сохраняет источники
fresh timestamps; private audio/text не логируется. Missing proof остаётся OPEN.

### Узкая поправка A28 по S0.3

R83-ASM06-FULL-SPEECH-COMPOSITION проверяется через actual
`FullSpeechControls` → `FullSpeechConfirmation` → `FullSpeechCoordinator`.
Literal existing fields в `FullSpeechEnvironment`:
`factory: ((Activity) -> SpeechDriver)?` и
`headsetReader: ((Activity) -> List<FullSpeechHeadset>)?`;
`FullSpeechHeadset(id: Int,label: String,bluetooth: Boolean)`.
Это существующие volatile seams, не новые production объявления.

В свежем instrumentation процессе до Activity установить только controlled
factory и immutable catalog≤128. Catalog содержит OUTPUT явно выбранного
CONTROLLED_ROUTE fixture; пометка CONTROLLED_CATALOG обязательна. Factory spy
проверяет actual Activity identity и переданный драйверу deviceId против real UI
selection. `permissionReader`/`unlockedReader` остаются null, actual permissions,
Keyguard/resumed/focused/current source generation и shared gates не подменяются.

После реального command result/заметки пройти `full_speech_headsets` → Read →
actual confirmation. До confirm, после Cancel и held старого button factory/speak0.
Fresh confirm читает ровно текущую разрешённую note/search fragment один раз;
retired catalog/no device, потеря permission/lock/source или sticky quarantine
дают отказ до начала либо cancellation после начала по старому контракту.
Проверить controlled driver callback → actual UI status/Stop/own lease cleanup.
Не direct coordinator.start, не private selected/source/consent/view mutation.
Generic `VoiceInputActivity.speechFactory`/status не full-note/search evidence.

Fixture восстанавливает только свои factory/catalog после own Stop и quiescent
cleanup; unknown не выдаёт cleanup success и не снимается authority reset.
Каждый новый процесс стартует с production null defaults. Смена S/P pins и этот
A28 delta не дают runtime/code grant; остальные37семейств и ASM-H OPEN неизменны.

### Узкая поправка A10 по S0.4: bytes без дополнительного PCM буфера

Literal NEW independent capability в `CaptureBackend.kt`:
`Pcm16ByteReader.readPcm16(destination: ByteArray, offset: Int, count: Int): Int`.
Её реализуют actual `OwnedCaptureRecorder` и `AndroidRecorderDriver` дополнительно
к прежним интерфейсам. `CaptureRecorder`/`RecorderDriver.read(ShortArray,Int,Int)`
и их old fixtures/valid domain неизменны. Byte count — bytes, Short result — samples.
Контракт нового byte path не становится requires старого constructor/Short path.

[Dependency manifest](wake-assembly-dependencies.json) exact SHA256
`a9fa2bb2a774a387c475c42628bee5a1d0f72dddde769146c8bb22b6331058ea`.
99 production source pin c4e2e101/новые test-only descendants не дают blanket
acceptance переноса. Новые #99 actual results привязывает root отдельно.
Этот manifest inventory не code/native/run grant и не разрешение заменить main95
старым route blob или перенести unrelated92 policy.

Все подслучаи A10.01…11 обязательны и относятся к одному прежнему A10, не новым
семействам/AC. Вместо конверсии fake driver непосредственно пишет sentinel bytes
в полученный queue array; проверки не требуют production PCM копии/снимка.

| Подслучай | Действия | Ожидаемый результат |
| --- | --- | --- |
| A10.01 | Actual queue.acquireCapture(identity)→adapter→actual OwnedCaptureRecorder→controlled driver с capability; readPcm16 offset0/count3200. | assertSame одна и та же ByteArray reference во всех boundary; own beginUse до actual read, finishUse в finally, потом fresh captureAdmission/fence/permission/route/ownership. Никакого ShortArray/ByteBuffer/intermediate ByteArray/conversion или пятого PCM array. |
| A10.02 | Created byte-capable Owned recorder: valid ranges (0,0),(0,2),(0,3200),(2,3198); отдельно negative offset/count, odd offset/count, count3202/Int.MAX_VALUE, offsetInt.MAX_VALUE/count2, выход за destination.size. | Count0 возвращает0/native0; valid nonzero делегируются тому же driver. Invalid даёт IllegalArgumentException/native0, без overflow при проверке range. Wrong thread/NOT_STARTED/CONSTRUCTING/CLOSED даёт IllegalStateException/native0; closed не оживает. Сочетания нескольких ошибок не вводят новый precedence oracle. |
| A10.03 | Legacy RecorderDriver без byte capability; valid nonzero byte call на actual Owned recorder после construct. Затем прежние Short read scenarios. | UnsupportedOperationException/byte native0 и ordinary own cleanup; никакого fallback Short/conversion. Legacy Short assertions/domain/возвращаемые samples не меняются, existing fakes не обязаны implements новый interface. |
| A10.04 | Byte-capable driver возвращает2/3198/3200 при requested3200; проверить actual offered StreamBlock и decoder input. | ByteCount точно равен returned bytes, не multiplied/divided samples. SAME array queued только при fresh CURRENT, decoder получает этот count; unused tail wiped actual queue, без repair/truncation. |
| A10.05 | Driver вызван с3200 и возвращает0; отдельно current route-probe PROBE с positive even result. | Zero result и PROBE не создают decode/match. Own array wiped целиком и releaseCapture ровно один раз; аргумент count0/native0 из A10.02 не смешивается с native read/result0. |
| A10.06 | Driver возвращает negative (-1,-2,Int.MIN_VALUE), odd (1,3199,3201) и oversized even3202/Int.MAX_VALUE; заполнить own array sentinel. | Wipe всего own array, failure/Stop/own cleanup, decoder0. Никакого clamp, округления/ремонта, преобразования samples или публикации stale bytes. Native/driver call count фиксирует одну actual read attempt, не повтор до valid result. |
| A10.07 | Driver held внутри read; отдельно Stop/fence revoke/permission loss/route change/owner loss/generation change. Затем release read с positive result. | До возврата slot остаётся CAPTURE/in-flight и не переиспользуется другим owner; новый begin не разрешён. После read fresh guard rejects, full-array wipe и адресный releaseCapture ровно один раз после выхода из use. No offer/decode/Ready/match; unknown/stall quarantine по исходным срокам без premature physical ack. |
| A10.08 | Driver throws RuntimeException/SecurityException/Fatal Error после частичной записи; затем late cleanup acknowledgement. | finishUse и wipe/addressed slot cleanup не пропускаются. Original failure retained/Fatal identity как accepted ledger, own cleanup attempt-all; не release чужого owner и не false success native release. Повторный finally не делает double releaseCapture. |
| A10.09 | CURRENT valid offer→QUEUED; отдельно PROBE/REJECTED_WIPED/late denial. | QUEUED переводит CAPTURE→PENDING: caller не вызывает releaseCapture на уже PENDING block. При неqueued caller сохраняет CAPTURE до wipe/release1. Для всех ветвей применяются actual queue/fence/owner states, не отдельный тестовый ownership алгоритм. |
| A10.10 | Source audit actual AndroidRecorderDriver byte overload, PCM_16BIT/mono16000/READ_NON_BLOCKING и ByteOrder.nativeOrder check. | В actual AudioRecord.read передаётся SAME byte[]/offset/count. Не-LE отказывает до read, без тихой конверсии; source proof branch, не искусственная смена системного byte order. PCM16 byte API/deprecation отмечены S; native/system allocation не включается в managed12800 claim. Native mic не запускается этим планом. |
| A10.11 | Исходные Short read/Owned release/wrong-worker/construction-failure/legacy fakes и полный allocation diff нового byte path/adapter. | Старые interfaces/fixtures/assertions не изменены и не получили новых requires. Только actual queue четыре3200-byte arrays,2pending/1decoding/1capture; no PCM history/persistence. Source и последующий runtime evidence различаются; пропуск legacy regression не PASS. |

P0.4 меняет только A10/связанные pins и этот byte scope; остальные37family rows
побайтно сохранены из принятого P0.3, A28 full speech также неизменён.
Independent exact S/P0.4 acceptance требуется до ROOT formal new-issue projection
и dependent byte implementation. Этот текст не ретроактивный grant и не runtime PASS.

## Среда и наблюдения

1. Чистые schedule tests: fake monotonic clock и событийные барьеры. Android:
   API33+ actual Activity/Service/FGS, controlled внешние порты через exact
   constructor S0.2 после принятия документов. Реальные reports, CONTROLLED_ROUTE и source-only
   proof различаются в каждом результате. Без official injection seam тест OPEN.
2. Production control/audio/decoder/main lanes сохраняются; отдельно счётчики
   allocation/use/result/cleanup/publication/command/HTTP/TTS, trace порядка и
   identity владельцев/ошибок. Не логировать PCM/private text/ключи/Invocation.
3. Fake recorder даёт PCM16 mono16kHz, fake decoder JSON; actual99 queue/worker
   boundary и actual parser не подменяются. Controlled transport/TTS не вызывают
   live HTTP, native или AndroidSpeechDriver.
4. Реальные UI переходы — видимыми кнопками после launcher launch. Actual
   framework service стартует production request path. Прямой вызов
   beginFromWake/bindSession/showProposal, seeded note или prefilled result UI
   не считается сквозным wake→команда доказательством ASM-05/06.
5. Sticky quarantine требует нового instrumentation process для следующего
   независимого случая. Нельзя reset authority/gate, заменять singleton для
   снятия запрета, force-release чужой owner или повторять до PASS.
6. ASM-06 с actual repository выполняется только в одноразовой target app среде
   без личных заметок. Не читать пользовательскую память ради initial snapshot.
   Default CI Orchestrator с clearPackageData=true — только disposable CI.
   На текущем эмуляторе с private Qwen запрещены полный Orchestrator, pm clear,
   uninstall/force-stop/model copy/delete/reimport. Root выдаёт отдельный finite
   packet с exact SHA/APK hashes/методами/изоляцией. Здесь запусков нет.

## Матрица до реализации

Все перечисленные параметры обязательны. A01…A38 — семьи проверок, не новые AC.
Их exact method identities связываются с finite run packet до исполнения.

| Семья / AC | Действия и граница | Ожидаемый результат и доказательство |
| --- | --- | --- |
| A01 / ASM-01 | Exact APK/test APK, lint/merged manifest; launcher→Settings/diagnostics→новый wake пункт; старые Home/Memory/Settings/manual Voice. | Новый экран доступен кнопками; старые IDs/handlers сохранены. Non-exported service/activity, microphone FGS, START_NOT_STICKY, без boot/restart/публичного binder/BAL. Пассивное открытие ничего не запускает. |
| A02 / ASM-01/02 | Actual API33 Activity: INPUT+OUTPUT, consent, Start с допустимыми controlled reports; настоящий service promotion/notification Stop. | Настоящий framework lifecycle/FGS, не fake service class. Promotion до capture, elapsed0…3000ms inclusive; >3000denied. Stop отзывает сессию. Без принятого injection seam не мутировать private service fields. |
| A03 / ASM-01/02 | Service Intent: null/missing/foreign/replayed lookup-id или retired request; Activity/service recreation без нового Start. | Нет capture/decoder/команды/auto-rearm; число/boolean не capability. Уже начатый собственный FGS корректно прекращается с cleanup. Отказ не трогает чужую сессию. |
| A04 / ASM-02 | Каждый Start fact отдельно negative: action/consent absent, not resumed, locked, screen off, mic/BT/notifications missing, headset missing, audio/inference busy, quarantine, call/interruption. | Rejected до START_WAKE/backend/decoder/downstream allocation. Проверить каждый predicate отдельно; реальные Android permissions и synthetic facts не смешивать. |
| A05 / ASM-02 | Facts age0/1000/1001ms и future timestamp; stale/foreign/replayed START effect; потеря контекста между handle и claim. |0/1000 допустимы при остальных facts,1001/future denied. Только actual claimed START_WAKE запускает platform call без yield. Session берётся из Effect.session, не Transition. |
| A06 / ASM-02/03 | Actual RouteSelectionAuthority; менять по одному own recording config, silenced, routed input, communication output, epoch/current selection, UNKNOWN/mismatch; callback без свежего report. | Decoder PCM0 и LISTENING0 до fresh consistency. Address/type alone не доказательство; callback только переснимает facts. PhysicalPairing UNKNOWN даже при fake consistency. |
| A07 / ASM-02/07 | Inference acquire denied; отдельно inference acquired/audio denied; current REQUESTED и COMMITTED. | No native/decoder; второй отказ подтверждённо освобождает только первый свой lease. Denied не превращается в Long/0. Единая actual authority, чужой lease не очищается. |
| A08 / ASM-02/03 | Отдельно задержать promotion/model/recognizer/audio route/READY; model missing/invalid и worker construction failure; late Ready после Stop и следующего generation. | STARTING до всех подтверждений; route-probe PCM wipe/decoder0. Только current Started(startEffect); missing/invalid/failure дают Stop/cleanup, не Ready. Late callback inert для нового owner, own cleanup сохраняется. |
| A09 / ASM-02/04 | Fake clock startup29999/30000/30001; route4999/5000/5001; LISTENING599999/600000/600001; promotion до/на/после3000. Suspension→Tick перед новым действием. | S81 startup/route/LISTENING при now>=deadline запрещают новую работу, Stop/cleanup. Отдельный promotion elapsed0…3000ms inclusive,3001denied; это не extension S81deadline. Нет wall-clock promises при suspension. |
| A10 / ASM-03 | Все A10.01…11: additive Pcm16ByteReader на actual Owned/Android driver, SAME queue CAPTURE array offset0/count3200, beginUse/read/finishUse/fresh gates; returned bytes0/partial/even/negative/odd/oversized, PROBE/late loss/throw, legacy Short regression. | Четыре own arrays12800managed без conversion/пятого буфера. Valid CURRENT QUEUED передаёт ownership без caller releaseCapture; noqueued branches full-array wipe/releaseCapture1 после read. Invalid args/native0, unsupported/native0, wrong worker/state/native0; no truncation/repair/fallback, legacy interfaces/domain unchanged. Source Android byte[] overload/order check и actual controlled read evidence раздельно. |
| A11 / ASM-03/04 | Decoder held; два pending и следующий block; отдельно odd/oversize/invalid block/read error/access loss. | Сначала revoke fence/PCM, потом Stop. Не drop/coalesce ради продолжения. In-use buffer не переиспользуется до подтверждённого return. Match0/file0. |
| A12 / ASM-03 | accept=false/partial/EOF; accept=true→result `{"text":"саманта"}`; `{"text":"  САМАНТА  "}`. | Только accept=true→actual result→actual parser→exact trim/lowercase(Locale.ROOT) дают один match при current LISTENING/fresh ownership/fence. Partial/EOF/accept=false не запускают result/match/command. |
| A13 / ASM-03 | Extra words «саманта найди», empty/missing/non-string text, duplicate keys, invalid JSON/Unicode и старые parser84 limit cases. | Extra words/Rejected не match. Не заменить parser substring/regex/rawJSON equality. Повторный valid result не создаёт вторую команду. Старые parser assertions сохраняются. |
| A14 / ASM-03/04 | Result held; revoke selection/fence/owner, change generation или Stop; затем valid JSON. | RESULT/PUBLICATION fresh guards отказывают до81 Match/069 recordMatch. Нет wake text в UI/logs/Intent. Старый result — только own cleanup. Callback под authority monitor запрещён. |
| A15 / ASM-04 | После match удержать поочерёдно audio/decoder ack при другом true; отдельно оба ack есть, но own acquisition/use in-flight. | No cleanupConfirmed(true)/ISSUED/команды до обоих timely barriers, outstanding0 и release обоих own leases. Unknown/in-flight вызывает quarantine по S; OFF/snapshot/process absence не заменяет proof. |
| A16 / ASM-04 | Каждый шаг отдельно failing/throwing: stop/release/unregister/focus/route/wakelock/worker cleanup; затем несколько failures вместе. | Attempt-all остальных собственных steps; failure/unknown не успешный OFF и не Invocation. Original errors retained; чужой owner не освобождается. Absent step не выдаётся за successful cleanup. |
| A17 / ASM-04/07 | Block read/native-return; watchdog/control свободны; stall4999/5000/5001, cleanup4999/5000/5001; poll≤250ms fake schedule. | Deadline revoke/unknown quarantine не стоят за blocked audio/decoder lane. Actual REQUESTED→main COMMITTED. Late handle остаётся старому ledger и очищается на owner lane. Нет premature lease release. |
| A18 / ASM-04 | Fatal Error identity на acquisition/use/cleanup/dispatch; secondary cleanup failures, suppression-disabled original где это допускает dependency. | Quarantine и attempt-all до проброса того же Error, не wrap/swallow. Accepted99 ledger сохраняет исходные объекты, не требует включённой Java suppression. |
| A19 / ASM-04/05 | Foreground current match→actual81 Match/STOP_WAKE claim и actual069 recordMatch(g); оба barriers; fresh eligible cleanupConfirmed. | Match один раз, cleanup прежде navigation. Actual069 выдаёт opaque ISSUED(invocation), не forged interface/number. Wake leases не удерживаются до конца command. |
| A20 / ASM-05 | Match в background/lock или после потери own UI focus; foreground возвращается до/после cleanup. | NOTIFICATION_ONLY не повышается. Assembly Stop без UI/команды/auto-rearm. Offer60s не выдумывается; старый052 fallback AC отдельно OPEN, не compatibility PASS. |
| A21 / ASM-05 | Own target navigation; ack999/1000/1001ms. Wrong activity/rotation/recreation/external navigation/lock/focus loss. | Current target identity resumed+focused+unlocked+interactive+permissions+headset до deadline;999 допустим,1000/1001denied. Own-source-pause исключение только этой navigation. Отказ begin0, token revoked. |
| A22 / ASM-05 | TTL4999/5000/5001 после выдачи, в том числе между consume и authorizeBegin; checked overflow/clock rollback/error из069. | AUTHORIZED только now<expiry;5000/5001denied, consume/ack не продлевают TTL. Ошибки fail closed, original Fatal identity сохраняется. Старые069 assertions неизменны. |
| A23 / ASM-05 | Consume/authorize replay, cross-policy/foreign token, old lookup, duplicate target ack; отдельно actual begin rejected по старому Android guard. | Ровно одна допустимая capture attempt, Invocation spent и при begin отказе. Foreign replay не отзывает новую identity. AUTHORIZED→guarded begin без post/queue/yield: source + thread event trace. |
| A24 / ASM-05/06 | Успешный own handoff→actual VoiceInputActivity→DictationCoordinator.reserve→AudioDiagnosticService; controlled command PCM/decoder по production цепочке. | Одна actual DictationSession/capture, wake leases уже свободны. Manual guards сохранены. Прямые bindSession/showProposal/target ActivityScenario.launch не заменяют этот путь. |
| A25 / ASM-06 | Wake→команда «Запомни: Проверить фильтр Саманты»→real parser/review→confirm/double tap/duplicate result. | До confirm repository unchanged, HTTP/LLM/TTS0; после одна actual note исходного text/ID. Unknown/Invalid не сохраняют; storage failure не saved. Нет seed repository/fake review. |
| A26 / ASM-06 | Новая явная wake сессия после cleanup→«Моя память: фильтр Саманты»→отдельный confirm→actual Memory экран→та же note. | Результат из actual A25 repository, поиск не меняет storage; сеть0. При lock private text не доступен/не озвучивается. После unlock старый consent не восстанавливается. Используется actual принятый CommandParser, без нового alias. |
| A27 / ASM-06 | Новая wake→«найди в интернете Синтетический запрос»→production import→draft edit→review→confirm. Controlled transport отдаёт synthetic source. | До confirm requests0, после1 с текущей правкой. Source/URL/snippet доступны прежними controls. Wake/command consent не HTTP consent. Key/network/quota/malformed/cancel/stale cases78 сохраняются; live provider0. |
| A28 / ASM-06 | Startup controlled FullSpeechEnvironment.factory/headsetReader по S0.3; actual command→подтверждённый result/note→full_speech_headsets→Read→Cancel, затем fresh confirm→controlled driver callback→UI Stop. Проверить held button, retired catalog/deviceId, permission/lock/source loss и sticky quarantine. | Factory/speak0 до confirm и после cancel/old button. Один speak exact current text через actual FullSpeechControls/Confirmation/Coordinator/shared guards; deviceId равен UI selection. Permission/unlocked readers null; catalog≤128 CONTROLLED_CATALOG согласован с OUTPUT CONTROLLED_ROUTE. Retired device denied; own Stop/quiescent cleanup прежде restoration, unknown не reset. Generic status не A28, hardware OPEN. |
| A29 / ASM-06/07 | В listening/command capture/review/search running/speech отдельно реальный UI/notification Stop и Back; затем retained callbacks. | Revoke identity/fence/private actions прежде cleanup. Нет late write/HTTP/speech/navigation. Back на consent отменяет панель, не подтверждает. Старые manual Back/Modal тесты применимы только к exact unchanged code. |
| A30 / ASM-06/07 | Permission/route/call loss, Activity/service destruction, low-memory/deadline на каждой lane; recreation. | Revoke до новых действий, attempt-all и sticky quarantine при unknown. Нет persisted enabled/request/Invocation/PCM/consent/rearm. Реальный call/headset путь hardware OPEN; controlled loss доказывает software реакции. |
| A31 / ASM-07 | Exact source inventory: manual/diagnostic/wake capture, ASR, localLLM/model operations, summary, generic/full speech, publication. | Единая actual RuntimeAdmission.authority/shared actual ownership; REQUESTED/COMMITTED no-new-work, own cleanup сохраняется. Нет alternate gate/allocator/stronger old requires. Checked generation/lookup exhaustion fail closed по source+existing pure proof, без MAX seeds. Source proof не runtime PASS всех физических schedules. |
| A32 / ASM-07 | Actual quarantine при held wake attempt; REQUESTED→main COMMITTED; start из cached/новых service/Activity manual/wake/command/TTS. | Все отказывают без новой allocation/work, owned late resource всё ещё закрывается своим ledger. Recreation не снимает latch. Existing86 evidence только по exact применимым pins. |
| A33 / ASM-07 | Existing052/069/78 positive/negative, manual memory/question; source/API diff enum additions/общего guarded begin. | VOICE_ACTIVATION не меняет старые kinds/owners/returns. Manual Start с прежними допусками работает. Никаких новых requires старым API. Старый052 fallback отдельно OPEN за пределами узкого assembly scope. |
| A34 / ASM-01/06/07 | No-headset/no-model/permissions/busy/ERROR/STOPPING/unknown UI+notification; увеличенный шрифт и existing UI layout checks, actual Stop label. | Понятный текущий текст/доступный Stop; private text не notification. Отказ/unknown не successful OFF/Ready. Нет новых accessibility порогов или ASUS proof из PNG; OS1 критерии сохраняются. |
| A35 / ASM-03/06/07 | Synthetic markers в PCM/command/note/query; source audit Intent/Bundle/preferences/log/files, controlled port counters после lifecycle. | Нет PCM persistence; Intent только lookup-id, authority/Invocation/consent не serialized/restored. Сеть получает только explicit confirmed query, не note/audio. Не собирать реальные private logs. |
| A36 / ASM-01…07 | Exact candidate: целевые independent tests, make android-check, make check, неизменённый CI и independent source/actual review. | Все обязательные software families покрыты без failures/errors/skips; missing proof OPEN. Pin mismatch/unknown/new defect блокирует зависимую приёмку. Framework green не whole83/ASM-H/#59/#92 PASS. |
| A37 / ASM-02/07 | Неверное WakeLanes binding: main неmainLooper, audio неAudioRuntime.handler, совпавшие control/decoder/main/audio. Повтор component access или новый Application при sticky quarantine. | IllegalArgumentException до ресурсов/постановок при неверных lanes; readonly single component, нет gate reset/reinstall. Правильный binding сохраняет положительный Start. |
| A38 / ASM-02/04/07 | Throwable/неверное время из platform/clock/model, navigation failure, постановка на stopped own control/decoder handler; shared lane refusal проверить source. | Revoke/attempt-all, UNKNOWN при неизвестном physical outcome, no implicit retry. Не quit global AudioRuntime/main ради теста, не фабриковать безопасный исход. Возврат Handler.post проверен на каждом required hop. |

## Связный маршрут A24…A29

Один установленный candidate, реальные UI/service/coordinator/069/DictationSession/
repository/search/speech controllers; controlled recorder/decoder/transport/driver.
Повторная сессия — новый явный Start после подтверждённого Stop, не auto-rearm.
До запуска snapshot synthetic repository; note записывается только действием A25,
не подготовкой. Тот же note ID/text проверяется A26/A28. Счётчики сети/LLM/речи
сверяются до/после каждого перехода. Начальный launcher может вести через
Settings→diagnostics к wake пункту, как S; прямой launch не UI достижимость.

A27 читает выбранный result по existing78. Qwen summary не подменяется fake текстом
под видом семантической приёмки. Если UI точной сборки имеет summary92, сохранение
этого пути проверяется прежними independent tests; actual Q7 FAIL отдельно OPEN.
Полностью hands-free confirm не входит: Save/Search/Read и отдельные согласия
остаются явными. В lock/background match заканчивается Stop по S, это не повод
разрешить BAL/снять privacy. Software тест такого отказа не аппаратный wake PASS.

## Аппаратный ASM-H и итог software

Аппаратный checklist OPEN/NOT_CHECKED: ASUS8GB/main phone, real INPUT/OUTPUT pair,
отсутствие phone-mic fallback, keyguard/background/OEM, calls/headset controls,
ASR accuracy/native RAM/нагрев/latency/battery. Нужен отдельный согласованный
finite протокол после software. Ничего здесь не N/A и не PASS по fake reports.

Software verdict может быть PASS только по точному assembly scope после A01…38
при открытом ASM-H. Это не полноценный MVP; whole зависимости и другие обязательные
AC остаются открытыми по receipts. Контрпример actual Android path не прячется
за pure PASS. Несоответствие literal API P/S блокирует зависимый код, не чтение/подготовку.

## Evidence, остановка и откат

До runtime root фиксирует один bounded packet: candidate/dependency manifest,
S/P pins, test identities/параметры, APK hashes, среда/изоляция, существующие
временные бюджеты, число разрешённых запусков, serial heavy-check schedule.
Этот P сам такого запуска не даёт. Тесты времени используют fake clock;
callback ждут события/latch с прежними bounded harness limits, не sleep.
По уточнению writer для S0.2 promotion — отдельный elapsed limit0…3000ms
inclusive, >3000denied. Startup S81 now>=30000 и route now>=5000 не меняются.
Это oracle exact S0.2; его независимое принятие ещё требуется.

Одна запись результатов: каждая семья Axx→actual test/source proof→raw XML/log
hash→limitations. Сырые доказательства хранятся один раз. Первый отказ/timeout/
skip/неизвестное завершение остаётся отдельным FAIL/UNKNOWN; blind retry запрещён.
Production исправляет разработчик после конкретного RED, tester сохраняет oracles.
Новый SHA требует своих checks/review; прежние доказательства применимы лишь
при подтверждённом отсутствии влияющих изменений, не автоматически ко всей сборке.

Reviewer принимает exact S/P до кода и final candidate после проверок. ROOT не
выдаёт authorize из самого текста P. Hardware, новый native grant или открытый
software AC не заменяются подписью в отчёте. Rollback — Stop с подтверждённым own
cleanup; unknown удерживает запрет до отдельного подтверждённого восстановления/
завершения процесса без обещания physical release; затем обычный revert assembly.
Не удалять заметки/модель/доказательства. В этом задании выполнены только чтение
и подготовка P: runtime/build/ADB/native/model/сеть не запускались.
