# #83: Android-сервис ограниченного ожидания фразы

## Назначение и версии

Issue [#83](https://github.com/Poltava49/stella_android/issues/83), parent #72/#81.
Версия 1.0, **DRAFT / NOT ACCEPTED / OPEN ARCHITECTURE ITEMS**.
База `1496cd46401cfaba02ca0171614cfdade2d5c7c4`.
Технический писатель wake_session_writer; архитектор root. Тестировщик и ревьюер отдельные.
[Задание, source notes и блокеры](../process/083/spec-notes.md) — часть передачи.
Точные SHA/hash фиксируются вне принимаемого коммита. Независимый план ещё не подготовлен.
Этот шаг — только подготовка спецификации, не разрешение реализации, запуска APK или микрофона.
Открытые B1/B2/B3 должны быть решены архитектором новой версией до precode-принятия.

## Цель и границы

После явного согласия в resumed/unlocked/interactive UI отдельный non-exported microphone
FGS запускает bounded локальное ожидание «Саманта» на выбранной гарнитуре. Используется
существующая [policy81](081-wake-service-session.md) без изменения контракта. Только уже
подтверждённое LISTENING продолжается при Home/background/lock/screen-off; STARTING при
таком изменении останавливается. Match → отзыв PCM → cleanup → OFF либо ERROR. Нет
команды, handoff, Invocation069, auto-capture VoiceInput, UI launch, уведомления-offer,
памяти, web, TTS, автоматической отправки, новой роли, background start или auto-rearm.
Прежние 052/069/приватные unlock guards не меняются; новый путь отделён от их coordinator.

Телефон — единственная целевая платформа. Используются pinned Vosk/model/SDK текущей базы.
Новые модели, зависимости, CI, привилегии, платные API/квоты или расходы не входят.
ASUS, акустическое качество, Bluetooth/lock/OEM и ресурсные бюджеты остаются аппаратными OPEN.
Программируемый контракт ниже задаёт будущую реализацию; platform facts и неизвестное отделены.

## Компоненты, типы и доверие

| Компонент | Ответственность и ограничения |
| --- | --- |
| Wake settings UI | Согласие на микрофон до10мин после готовности, возможное ожидание в фоне/под lock, батарею и Stop; отдельный выбор гарнитуры. Intent/role/открытие экрана не означают enable. |
| Process WakeCoordinator | Один owner policy81/session на процесс, сериализованный control executor, in-memory admission request, resource ledger, cancellation fence. Живёт дольше Activity/Service instance. Не пересоздаёт policy при ERROR. |
| WakeListeningService | Non-exported microphone FGS, START_NOT_STICKY; promotion/notification/Stop и dispatch, без самостоятельного admission/restart. Отдельно от AudioDiagnosticService. |
| Audio adapter | Только AudioRuntime.handler владеет AudioRecord, route/focus/registration cleanup. Не блокирует control/watchdog. |
| Decoder adapter | Один отдельный worker владеет pinned Model/Recognizer, потоковыми вызовами и close. Нельзя close с другого потока. |
| Process guards | Существующие AudioOwnership/InferenceOwnership плюс process-sticky wake quarantine latch; ни новый service, ни новый UI/coordinator не очищают его. |

Закрытые сообщения между исполнителями: OperationKey(session identity, generation, owner,
service-incarnation); PrepareStarted/ResourceAcquired/Ready/Failed/Released/Unknown с этой
identity и типом ресурса. Это внутренние наблюдения adapter, не входной Intent boolean.
Failure содержит только закрытый код, без текста exception/PCM/model path. Snapshot UI:
phase/reason/remainingMs; без токенов, текста распознавания, заметок или адреса гарнитуры.
Session/effect81 хранятся только в процессе. Start effect session извлекается из возвращённого
Effect.session; не добавлять отсутствующее в actual Transition поле или новый token API81.

Start request: один transient owner-issued объект, однократно сопоставляемый non-exported
service с текущим coordinator по lookup, со сроком не позже startup deadline. В Intent только
lookup-id, не authority. Непредсказуемость id не заменяет проверку origin/non-exported/identity.
Закрытый формат: START(requestId) и STOP(stopId); null/unknown action/лишние поля/старый id
не запускают capture. Stop id связан с конкретной generation/incarnation, не current-global Stop.
id положительный checked Long, без wrap/reuse в процессе; exhaustion запрещает start.
Никакие facts/permissions/success флаги из Intent, Binder или сохранённого Bundle не доверены.

## Admission и временные бюджеты

Один clock — SystemClock.elapsedRealtime; observedAt — время окончания реального наблюдения,
не время доставки старого callback. Координатор заново читает foreground собственного UI,
KeyguardManager.isDeviceLocked, PowerManager.isInteractive, runtime RECORD_AUDIO и
BLUETOOTH_CONNECT при Bluetooth, POST_NOTIFICATIONS/канал, выбранное доступное устройство,
known call/audio interruption и process leases/quarantine. Согласие одноразовое transient.

Start81 получает полную AdmissionFacts с возрастом0…1000ms включительно, без default true.
Каждый EnvironmentChanged использует заново собранный snapshot того же clock; callbacks
только повод переснять факты. Foreground tracked по Activity lifecycle, а не наличию FGS.
Пока STARTING, повторная проверка контекста обязательна на service admission, перед каждым
actual resource acquisition/start и непосредственно перед Started81. Stale/будущий timestamp
не обновляют до now без нового наблюдения. При конкурирующих причинах приоритет81 сохраняется.
LISTENING context-only изменения не отзывают сессию; permission/headset/call/route hazards отзывают.

| Бюджет | Контракт |
| --- | --- |
| Startup | 30000ms от Start81, включая FGS, проверку ModelAssets, native construction, focus/route/capture. |
| FGS promotion | До3000ms от принятого UI start, внутри startup; реальный startForeground до capture. Это продуктовый предел, не обещание системного ANR deadline. |
| Route | До5000ms от route request, внутри startup. |
| LISTENING | 600000ms от timely Started81; не продлевается при lock/unlock/match/возврате UI. |
| Cleanup | 5000ms от первого stop81, без продления повтором. |
| Observation/watchdog | Call/route/silencing/permission/context poll не реже250ms плюс callbacks; контроль отдельно от native worker. Streaming acceptWaveForm/getResult stall5000ms → unknown/quarantine. |

Все now>=deadline истекли; арифметика checked. Watchdog сообщает фактический now, не
подделывает policy clock. App suspension/CPU scheduling не дают жёсткой wall-clock гарантии:
после возобновления до любого нового ресурса/результата сначала Tick/facts и отзыв overdue. При одновременных adapter deadlines сначала проверяется
policy phase deadline, затем route deadline в STARTING либо streaming call deadline в LISTENING;
последний сразу устанавливает unknown/quarantine. Контроль не ставится в AudioRuntime.handler.
Startup native construction может занять до общего30s, streaming5s к нему не применяется.
Новый partial wake lock допустим только bounded до645000ms от admission, release в cleanup;
он не продлевает policy deadlines и не объявляется решением OEM/Doze.

## Gate, исполнение и отмена

1. UI explicit Start атомарно создаёт admission/request и Start81. Единственный START_WAKE
   claim81 выполняется coordinator после свежих guards, непосредственно перед вызовом
   startForegroundService без очереди/yield между gate и вызовом. Ошибка вызова не возвращает
   право; StartFailed81 инициирует cleanup даже если service не создан. Duplicate request BUSY/inert.
2. Service revalidates request identity/deadline/context и startForeground до постановки capture
   в audio queue. Устаревший/null/replayed start не создаёт ресурсов и не трогает новый owner.
   Notification permission/channel READY — дополнительная политика продукта; отсутствие не
   трактуется как универсальный запрет Android FGS. Revocation/blocked channel останавливают.
3. Coordinator хранит per-operation cancellation fence и resource ledger. Отзыв fence и policy
   идёт до enqueue cleanup. Каждая queued/native completion несёт identity; перед каждым
   реальным create/start проверяет fence, контекст STARTING и текущий ownership. Check→actual
   call исполняются на соответствующем resource executor без yield; control не держит lock
   на время потенциально блокирующего native вызова. Stop не ждёт native для логического отзыва.
4. Check и реальная платформа не атомарны. Если Stop пришёл во время create/start, работа
   может вернуть ресурс после отзыва. Такой ресурс никогда не становится Ready/PCM source;
   worker принимает его только в ledger старой операции и очищает на своём executor. Ledger
   учитывает in-flight acquisition до подтверждения завершения: «ресурс ещё не вернулся» не
   означает RELEASED. До5s без доказанного завершения — UNKNOWN/sticky quarantine, без нового owner.
5. Inference lease VOICE_ACTIVATION приобретается первым, audio owner VOICE_ACTIVATION вторым;
   при отказе второго первый освобождается без native. Добавление этих двух enum значений —
   будущая узкая правка, прочие kinds сохраняются. Checked owner allocation не использует
   unchecked AtomicLong wrap. Захват/модель запрещены до обоих leases. IDLE в EnvironmentFacts
   исключает собственные leases, но не чужой owner/quarantine.
6. Started81 только после FGS, verified model/recognizer, recording, доказанного route/input и
   свежего STARTING context; старый Ready после отмены inert. Микрофон может использовать
   route-probe до LISTENING, но PCM до Ready не передаётся decoder и немедленно очищается.
   Только текущие LISTENING identity/fence могут передавать PCM и принять match.

## Маршрут, decoder и очистка

Выбранный communication sink фиксируется на сессию, без speaker/phone fallback или автоматической
смены гарнитуры. setCommunicationDevice=true и requestAudioFocus=GRANTED необходимы, но не
достаточны. Нужны подтверждённый текущий communication device, AudioRecord.routedDevice
как внешний input, активная запись и not-silenced AudioRecordingConfiguration для своего
recorder. Source соответствует выбранной гарнитуре по принятой mapping table; **B1 OPEN**:
таблица ещё не утверждена, sink id не равен автоматически source id. Пустой address
не является wildcard-доказательством выбранного input, совпадение одного типа недостаточно. Нельзя показывать LISTENING
по preferredDevice или факту доступности sink. Unknown/mismatch → stop без phone PCM decode.
Route/focus loss, silencing, disconnect и known call/VoIP прекращают сессию. AudioManager
признаки не доказывают обнаружение всех звонков. READ_PHONE_STATE/VOICE_CALL не добавляются.

PCM16 mono16kHz, блок до3200байт, до2pending+1decoding+1capture buffer=12800байт managed PCM;
native/system buffers отдельно и не объявлены ограниченными этим числом. Очередь overflow →
stop, не накопление записи. После использования buffers очищаются; PCM не пишется/логируется.
ModelAssets/pinned hashes обязательны, отдельный streaming Recognizer. Match только из getResult
после acceptWaveForm=true; trim+lowercase(Locale.ROOT) ровно «саманта». Partial/EOF final/
добавочная речь/late result не дают Match. JSON parser соблюдает S52:4096UTF-8bytes, depth16,
tokens512, unique keys, строгий Unicode/один root object/text string/no trailing data.
Наличие подходящего streaming adapter/parser нельзя выводить из существующего batch VoskOfflineDecoder.
**B3 OPEN**: exact streaming adapter interface, result parser implementation boundary, native
validation protocol и пределы native/system allocation ещё не приняты. Приведённые managed
лимиты — проект контракта, не доказательство native RAM/latency/акустического результата.
До отдельного принятия этого блока нельзя объявить весь decoder path implementation-ready.

Stop UI/notification, match, deadline, system/task removal, observed interruption, startup context
loss, low-memory и service destruction сначала отзывают fence/PCM, затем исполняют STOP_WAKE.
Непредставленные в81 runtime failures отображаются STARTING→StartFailed, LISTENING→
EnvironmentChanged(AUDIO_INTERRUPTED); неизвестный ресурс сначала ставит process quarantine,
EnvironmentChanged(QUARANTINED), claim Stop, Cleanup(UNKNOWN), без изменения81. Полная свежая
EnvironmentFacts при этом сохраняет81 priority; нельзя выдумывать foreground/permission для причины.

Cleanup пытается независимо завершить все реально acquired/in-flight ресурсы: прекратить
capture и delivery, stop/release AudioRecord, снять callbacks/route/mode/focus/wake lock;
на decoder worker закончить вызов/close Recognizer/Model, очистить pending PCM. Только после
обоих подтверждений и отсутствия in-flight операций освобождаются оба leases и отдаётся
Cleanup(RELEASED) текущего claimed Stop81. Partial release не считается успехом. Exceptions не
прерывают попытки независимых cleanup шагов, но дают FAILED/UNKNOWN, generic UI, без stack text.
Fatal Error сначала логический отзыв/quarantine, затем проброс; cleanup success не предполагается.

Watchdog unknown немедленно latch-ит process quarantine обоих ресурсов, даже до истечения
cleanup5s. Existing ownership APIs не позволяют карантинировать уже освобождённый lease;
поэтому process latch обязателен и проверяется каждым новым audio/inference admission, включая
manual paths, без обхода при service/coordinator recreation. Это инфраструктурное ограничение,
не ослабление старых guards. **B2 OPEN**: exact shared-latch API/coverage всех entrypoints должен
принять архитектор до кода. Late release может завершить физическую очистку старого owner,
но не снимает latch и не освобождает чужой owner. Public reset нет; test reset только в отдельном
новом instrumentation process. В живом процессе безопасного автоматического восстановления нет.

При cleanup claim после deadline/clock failure соблюдается81: первый DENIED→ERROR сохраняет
pending Stop; следующий claim в ERROR без clock один раз разрешает только best-effort cleanup.
Новый descriptor не выдаётся; любой ack не снимает ERROR. Foreground notification не удаляется
как «успешная OFF» при unknown: service прекращает capture/best-effort cleanup и показывает
общую ошибку через доступное UI/уведомление. Поведение остановки FGS при зависшем native
ресурсе не обещает освобождение; latch остаётся до смерти процесса, hardware outcome OPEN.

## Уведомление, уничтожение и OS boundary

Постоянное нейтральное уведомление без transcript/идентификаторов, отдельный канал, Stop доступен
с lock screen. Explicit immutable PendingIntent в собственный non-exported service содержит
ограниченный stopId текущей session/incarnation, не start request и не arbitrary reason.
Stale/duplicate Stop не меняет новый owner и не продлевает5s. Нажатие старого Stop может создать
пустой service, который немедленно stopSelf без capture. Notification construction/promotion
exception, отказ handler.post или service start failure идут через тот же cancel/cleanup protocol.

Service — same-process, без IPC authority/public Binder (onBind=null). Поэтому Binder death
не является сигналом успешной очистки. Service disconnect/destruction при живом coordinator
отзывает session и ждёт ledger acknowledgements; неизвестное даёт quarantine. Future Binder
вариант требует отдельного контракта, не подразумевается. System user Stop/force-stop/kill
могут не вызвать onDestroy. После process death нет request/consent/notification token/intent
recovery; новый процесс OFF. START_NOT_STICKY, без BOOT/job/alarm/sticky restart/rebind auto-arm.

[Research74](../research/074-locked-screen-activation.md) содержит официальные источники по
microphone FGS continuation, restrictions of background start/while-in-use, BAL, AudioManager
и user Stop. Это source evidence, не проверка этой реализации. Min33/target36 не доказывают
runtime34–36. Новый FGS старт только из visible UI; роль assistant не обход. Исключения FGS/BAL,
VIS/DSP/overlay/root не используются. Уже LISTENING lock continuation остаётся проверяемой
гипотезой на конкретном устройстве; программный факт policy не доказывает microphone runtime.

## Критерии приёмки

Все AC сейчас OPEN/NOT_CHECKED. План отдельного tester и precode-review обязательны.

| AC | Программируемый результат | Доказательство будущего candidate |
| --- | --- | --- |
| AC-01 | Fresh explicit UI admission; defaults/replay/null/background/lock/startup-context loss не запускают capture; только LISTENING context loss продолжается. | Controlled clock0/1000/1001ms, API33 lifecycle/permissions, manifest/request source audit; real/fake факты отмечены отдельно. |
| AC-02 | Claim→actual action и late acquisitions не обходят cancellation; одна identity и оба shared leases. | Deterministic barriers Stop перед/после claim/create/start/Ready; stale callbacks/new generation, every shared kind conflict, owner overflow, process latch recreation/all entrypoints. B2 закрыт. |
| AC-03 | Настоящий microphone FGS promotion≤3s, neutral notification/Stop, no restart/BAL. | API33 service/notification instrumentation, denied channel/permissions/start exception/post failure/null/duplicate/stale Stop, destruction/kill/relaunch OFF; fake tests не доказывают FGS. |
| AC-04 | LISTENING только при доказанном selected headset input, без phone fallback. | Принятая B1 mapping table, deterministic unknown/mismatch/silenced/focus/call tests плюс реальные route probes отдельно; hardware BT/ASUS не заменяются injected success. |
| AC-05 | Bounded streaming wake, exact final match только завершает; без handoff/команды/PCM persistence. | Parser/queue/cancel fixtures, fake decoder boundaries отдельно от будущего согласованного pinned native validation; no network/file/Invocation/UI/TTS audit. Новый WAV/native experiment сейчас запрещён. |
| AC-06 | Deadlines30s/600s/5s/route5s inclusive, streaming stall sticky; нет false OFF/нового owner при cleanup unknown. | Exact deadline±1ms, blocked worker/control heartbeat, each cleanup exception/partial/in-flight/late release, claim ERROR branch и unchanged81 regression. |
| AC-07 | Прежние manual/052/069/privacy guards, модели/deps/CI неизменны; UI доступен. | Regression inventory/independent source diff, accessibility tree/labels/fontScale2.0; TalkBack runtime отдельно OPEN. Нет расходов и личных данных в артефактах. |
| AC-08 | Exact candidate отдельно имеет software и hardware статусы. | Независимые plan/evidence/review+обязательные проверки после разрешения реализации. ASUS/lock/OEM/calls/route/акустика/батарея/RAM/нагрев остаются OPEN без утверждённых измерений. |

## Независимая проверка и откат

Сначала архитектор закрывает B1/B2/B3 новой версией, отдельный tester готовит exact plan, ревьюер
принимает spec/plan до кода. Изменение interface/deadlines требует повторного принятия.
Writer не принимает себя; текущий docs draft не закрывает #83, #52, MVP или hardware AC.
Документы проверяются статически без тяжёлых сборок/экспериментов. Будущая реализация требует
полного согласованного software gate и отдельного ограниченного runtime протокола с разрешением.
Откат docs — revert. Откат feature — Stop/подтверждённый cleanup либо завершение процесса при
quarantine, затем revert и regression manual paths; нет persisted enabled state/миграций/заметок.
