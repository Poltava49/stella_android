# S83-ASM v0.1: сквозной сценарий Саманты в приложении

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
