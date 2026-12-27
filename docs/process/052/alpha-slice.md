# #52: первый core-срез, контракт alpha 1.1

Статус: DRAFT / NOT ACCEPTED; код запрещён до независимого принятия точных документов.
База: `9b153ba84e3866496f8857dd0050b9a6685c63eb`; ветка `feat/52-alpha-activation`.
Issue: [#52](https://github.com/Poltava49/stella_android/issues/52).
Writer: `asr_repeatability_research`; интегратор: root; tester/reviewer назначаются отдельно.
Прочитаны AGENTS, agents/technical-writer/{INSTRUCTIONS,TOOLS}.md и agents/templates/handoff.md.

## Сохранение полного требования

[Полный spec 1.1](../../specs/052-voice-activation.md), [план](test-plan.md) и
[заметки](spec-notes.md) перенесены байт-в-байт из `feat/52-voice-activation` (`6c7983d979c9fd2545495cddb9e2bdafd8f5ec8b`).
Это исторические проекты, не доказательство принятия или выполнения. Их база и прежние test counts
не являются актуальным baseline этой ветки. Их AC не отменяются и не объявляются PASS этим срезом.
Настоящий документ определяет самостоятельный внутренний primitive, не заменяет публичный интерфейс
VoiceActivationSnapshot/Invocation и не меняет semantics полного spec.

## Подтверждённое исходным кодом

Manifest содержит exported ACTION_ASSIST entry Activity и non-exported VoiceInputActivity,
но не VoiceInteractionService и не wake service. Открытие assistant не разрешает фоновой записи.
VoiceInputActivity.begin и authorized обслуживают существующую ручную диктовку; их не менять.
AudioOwnership проверяет owner и сохраняет quarantine при cleanup failure;
InferenceOwnership проверяет identity lease и блокирует acquire после неизвестной очистки.
Их enum сейчас не содержит VOICE_ACTIVATION. Новый primitive не приобретает и не освобождает leases.
AudioSession использует monotonic clock и границы route 5000/listening 600000ms; он не wake coordinator.
Это статический source audit; runtime/гарнитура/расход батареи не проверялись.

## Разрешённый срез и файлы

После принятия: только `core/src/main/kotlin/com/samantha/core/ActivationLifecycle.kt` и
`core/src/test/kotlin/com/samantha/core/ActivationLifecycleTest.kt`; пакет com.samantha.core.
Документы этого среза: `docs/process/052/alpha-slice.md`, будущий независимый `alpha-test-plan.md`.
Никаких Android wiring, manifest/permissions/UI/service/recorder/Vosk/PCM/network/storage/threads,
изменений shared gates/enums, моделей/ASR oracle/CI/dependencies и прежних tests.
Нет keyword match, notification, foreground handoff, Invocation или автоматического begin.
Эти следующие срезы остаются обязательными для полного #52 и потребуют отдельных контрактов.
Новый primitive пока нигде в app не подключается; пользовательского изменения на этом этапе нет.

## Типы и инварианты primitive

`ActivationLifecycle(clock: () -> Long)` — сериализованный caller-owned объект без callback/effects.
Все операции и snapshot выполняются одним caller; clock возвращает monotonic elapsed milliseconds.
Nested Phase: OFF, STARTING, LISTENING, STOPPING, BLOCKED, ERROR.
Nested Reason: USER_STOP, TIMEOUT, PERMISSION, NOTIFICATIONS, HEADSET, BUSY, QUARANTINED,
AUDIO_INTERRUPTED, LOCKED, NAVIGATION, MEMORY, MODEL, DECODER, SERVICE, CLEANUP_UNKNOWN, STALE.
Snapshot immutable: phase, generation:Long?, reason:Reason?, deadlineElapsedMs:Long?. Без audio/text/deviceId.
StartFacts immutable booleans: userAction, consent, resumed, unlocked, interactive, permissionsReady,
notificationsReady, headsetReady, audioIdle, inferenceIdle, quarantined, knownInterruption.
Это заявленные adapter факты, а не аппаратные права: primitive их самостоятельно не доказывает.
Никаких разрешений/Intent/capabilities/параметров default true; StartFacts требует явных значений.
StartResult: ACCEPTED(generation), BUSY, DENIED(reason). Snapshot не отдаёт mutable коллекций.
Начало нового объекта: OFF/null/null/null; состояние не сохраняется и не возобновляется автоматически.
Generation положительный, монотонный, никогда не переиспользуется данным объектом; без overflow wrap.

## Операции, время и отказы

`start(facts)`: в STARTING/LISTENING/STOPPING возвращает BUSY без изменения состояния/срока/generation.
При sticky ERROR/CLEANUP_UNKNOWN возвращает DENIED(CLEANUP_UNKNOWN) без изменения.
Порядок admission отказов: userAction/consent/resumed→STALE; unlocked/interactive→LOCKED;
permissionsReady→PERMISSION; notificationsReady→NOTIFICATIONS; headsetReady→HEADSET;
knownInterruption→AUDIO_INTERRUPTED; quarantined→QUARANTINED; audioIdle/inferenceIdle→BUSY.
Отказ из чистого OFF/BLOCKED: BLOCKED, generation/deadline null, reason отказа; ресурсов нет.
Успех из OFF/BLOCKED: новая generation, STARTING, reason null, deadline=now+30000.
`ready(generation)`: текущий STARTING до deadline →LISTENING с deadline=now+600000;
при now>=STARTING deadline непосредственно →STOPPING/TIMEOUT с deadline=now+5000, как tick.
Это ack внешней готовности, не доказательство реально работающего захвата; callback не выдаёт права записи.
`stop(generation, reason)`: текущий STARTING/LISTENING→STOPPING, причина сохранена, deadline=now+5000.
Повторный stop в STOPPING/ERROR и чужой generation ничего не меняют; stop не делает cleanup сам.
`tick()`: при now>=STARTING/LISTENING deadline выполняет stop(TIMEOUT);
при now>=STOPPING deadline →ERROR/CLEANUP_UNKNOWN, generation сохранён, deadline null, sticky.
`ready`/`cleanup`/`stop` сначала проверяют generation/фазу; stale и phase-ineligible вызовы не читают clock
и не меняют snapshot. Start BUSY также не читает clock. Допустимая операция читает clock ровно один раз;
проверки времени и все deadline этой операции используют один snapshot now, без повторного чтения в stop.
`cleanup(generation, success)`: только текущий STOPPING до deadline; true→OFF/null/null/null;
false либо now>=STOPPING deadline при любом success→sticky ERROR/CLEANUP_UNKNOWN с текущей generation и deadline null.
Cleanup до stop, старые ready/cleanup/stop и дубликаты inert; никакого освобождения чужого owner.
Нет autoresume; после успешного cleanup нужен новый явный start со свежими facts.
Ошибочный clock (negative/backwards), исчерпание generation или overflow deadline fail closed:
ERROR/CLEANUP_UNKNOWN, deadline null, start запрещён; старый generation сохраняется при наличии.
Операция в таком случае не бросает raw exception и не продолжает LISTENING; clock не сбрасывается.
Ошибки устройства передаются adapter через stop с закрытым Reason; произвольные сообщения не хранятся.

## AC и воспроизводимые проверки

- A52-01: default OFF; каждый admission отказ отдельно и при нескольких отказах по порядку выше;
  all-ready explicit start единственный путь в STARTING. Табличные pure-core tests с fake clock.
- A52-02: повторный start BUSY не меняет snapshot; generations растут после cleanup;
  чужие/stale/duplicate callbacks inert. Проверить exact snapshots и deadline, не только phase.
- A52-03: ready до/на/после 30000; listening timeout до/на/после 600000;
  late ready сам делает STOPPING/TIMEOUT; repeated ready не продлевает срок. Fake clock без sleep;
  tick/ready race обоих порядков; clock-call spy проверяет zero reads для inert/BUSY и one для допустимых операций.
- A52-04: stop логически отзывает текущую сессию; новый start BUSY до cleanup; old ready inert;
  cleanup true до 5000→OFF, false или >=5000→sticky ERROR; поздний true не снимает неизвестную очистку.
- A52-05: Stop/timeout/cleanup порядок, повторный Stop не продлевает 5000;
  clock negative/backwards/overflow и generation overflow не дают reuse/autoresume/ready.
  Только для bounded unit setup разрешена reflection private generation-counter→Long.MAX_VALUE;
  без нового production constructor/API. Проверить наличие source checked guard до increment, без wrap.
- A52-06: source/API audit подтверждает отсутствие effects/Android/PCM/text/leases и app references;
  прежние gate/manual-dictation tests сохранены. Отдельный tester фиксирует команды/матрицу до кода.

На этом шаге сборки/CI/tests не запускались. Не выдавать запланированные проверки за PASS.
Следующий этап: независимый tester составляет alpha-test-plan, reviewer принимает exact bytes обоих;
root даёт code authorization. Исправление принятого контракта требует новой версии до зависимого кода.
Откат primitive — обычный revert isolated core commit; продукт пока не подключён, данных/миграций нет.
Полный #52, native keyword quality, Android 13–16 runtime, ASUS/BT/calls/battery остаются открытыми.
