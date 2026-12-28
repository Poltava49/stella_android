# #81: core authority заранее включённой wake-сессии

## Назначение и версии

Issue [#81](https://github.com/Poltava49/stella_android/issues/81), parent [#72](https://github.com/Poltava49/stella_android/issues/72).
Версия 1.2, **DRAFT / NOT ACCEPTED**. База `34d4f6ee94234b6cdea6e8954c72d86a210dd694`.
Технический писатель `wake_session_writer`; архитектор/интегратор root; тестировщик и ревьюер отдельные.
Прочитаны AGENTS.md, technical-writer INSTRUCTIONS/TOOLS и канонический шаблон.
[Задание и source notes](../process/081/spec-notes.md) составляют часть передачи.
Точный коммит и SHA-256 обоих документов фиксируются вне принимаемого коммита.
Независимый план отдельного тестировщика будет привязан к этой версии до реализации;
его отсутствие оставляет precode-приёмку открытой. Код разрешён только после принятия точных spec/plan.

## Цель и границы

Добавить небольшой изолированный pure-core `WakeServiceSessionPolicy`, который владеет одной
ограниченной service-сессией wake. Это основа будущего foreground → background/locked пути,
а не готовая активация Android. Сначала пользователь явно включает сессию в foreground,
при разблокированном интерактивном устройстве и свежих допустимых фактах. Только уже
подтверждённая LISTENING-сессия может логически продолжаться после background/lock/screen-off.
Новый старт из этих состояний запрещён. Лимит сессии не продлевается при смене состояния экрана.

Core возвращает чистые описатели действий; он не запускает FGS, микрофон, декодер, UI,
сеть, TTS, потоки или callbacks и не получает PCM/текст/личные заметки. Реальные Android
service/audio adapter, route/focus/leases, capture, locked runtime, ASUS и ресурсные измерения —
отдельная будущая работа. Принятые 052/069 и их guards не меняются. Токен Invocation069
не используется и не принимается. MATCH только завершает wake-сессию: нет разрешения
записи команды, command handoff, auto-rearm или BAL. Личные данные требуют прежних unlock
и отдельных согласий; голос и service identity не являются аутентификацией.

## Контракт: типы, владелец и доверие

Все операции одной instance вызываются одним сериализованным caller, без reentrancy.
`WakeServiceSessionPolicy(clock: () -> Long)` не имеет глобального singleton/registry,
I/O, persistence, зависимостей Android, reset или API восстановления сессии.
Возвращаемые snapshots, decisions и descriptors immutable. Закрытые enum/sealed типы
не принимают строки, JSON, Intent, произвольные payload или default-true поля.

| Тип | Закрытые значения / поля |
| --- | --- |
| Phase | OFF, STARTING, LISTENING, STOPPING, ERROR |
| Snapshot | phase; generation: Long?; reason: Reason?; deadlineElapsedMs: Long? |
| Reason | USER_STOP, MATCH, TIMEOUT, PERMISSION, NOTIFICATIONS, HEADSET, CALL, AUDIO_INTERRUPTED, BUSY, QUARANTINED, START_CONTEXT_LOST, ADAPTER_FAILURE, CLEANUP_UNKNOWN |
| AdmissionFacts | action: EXPLICIT_ENABLE / ABSENT; consent: SESSION_SCOPE_ACCEPTED / ABSENT; foreground: RESUMED / OTHER; lock: UNLOCKED / LOCKED; screen: INTERACTIVE / OFF; permissions: READY / MISSING; notifications: READY / MISSING; headset: SELECTED_READY / MISSING; resources: IDLE / BUSY / QUARANTINED; interruption: CLEAR / CALL / AUDIO_INTERRUPTED; observedAtMs: Long |
| EnvironmentFacts | foreground, lock, screen, permissions, notifications, headset, resources, interruption и observedAtMs с теми же закрытыми типами; без action/consent |
| Session | opaque, owner-issued in-process identity; private final implementation, без public constructor/copy/payload/serialization; generation принадлежит policy |
| EffectKind | START_WAKE, STOP_WAKE |
| Effect | opaque owner-issued handle с public read-only полями kind: EffectKind, id: Int, session: Session, reason: Reason?; START_WAKE имеет id=1/reason=null, STOP_WAKE id=2/reason non-null; private implementation, identity equality |
| CleanupOutcome | RELEASED, FAILED, UNKNOWN |
| Decision | ACCEPTED, DENIED, BUSY, IGNORED; accepted Start дополнительно возвращает Session |
| Transition | immutable snapshot, decision, список новых Effect длиной 0 или 1 |
| ClaimResult | AUTHORIZED или DENIED; это разрешение pure policy, не подтверждение выполнения |
| ClaimOutcome | result: ClaimResult, snapshot, список новых Effect длиной 0 или 1 |

`Session` и `Effect` — sealed public handles с private issued implementation; raw generation
или сконструированный caller объект их не заменяет. Проверка по `===` требует именно
текущий handle этой instance. Read-only поля Effect нужны для выбора действия consumer и
проверки соответствия session/reason; они не дают права конструировать или копировать handle.
Snapshot не раскрывает handles. Максимум одна session,
один pending descriptor и один ожидаемый claimed descriptor; история/очередь не хранятся.
Generation — внутренний положительный Long, начинается с1 и увеличивается только при принятом
Start. Не оборачивается и не переиспользуется в instance. После Long.MAX_VALUE новый Start
даёт sticky ERROR без session/effects. Effect id ограничен парой1/2, повторная выдача запрещена.
Начальный snapshot — OFF/null/null/null. STARTING/LISTENING имеют reason=null; STOPPING
сохраняет текущий generation/reason/deadline; ERROR сохраняет текущий generation (если был),
reason=CLEANUP_UNKNOWN и deadline=null. После OFF все три nullable поля null, handles удалены,
последний счётчик generation сохранён.
Новая instance начинается OFF и не принимает чужие/прошлые handles; persistence/auto-restart нет.

AdmissionFacts и typed adapter acknowledgements здесь — входы моделирования на доверенной
границе. Замена boolean на enum сама по себе не доказывает Android permission, реальный
foreground, маршрут или cleanup. В будущей интеграции только проверенный adapter сможет
формировать эти факты после наблюдения реальной платформы. Этот цикл проверяет чистый
контракт, не создаёт такой adapter и не заявляет Android trust enforcement.

## Операции и время

`handle(event): Transition`; закрытые события: `Start(AdmissionFacts)`, `Started(startEffect)`,
`StartFailed(startEffect)`, `Stop(session)`, `Match(session)`,
`EnvironmentChanged(session, EnvironmentFacts)`, `Cleanup(stopEffect, CleanupOutcome)`, `Tick`.
Stop(session) всегда означает USER_STOP; входного поля reason нет, другой Reason через Stop
невыразим. Внешние причины приходят через остальные типизированные события.
`claim(effect): ClaimOutcome` — отдельный однократный gate непосредственно перед будущим
исполнением описателя. Он не исполняет действие и не гарантирует атомарность core→Android.
Успешное изменение через handle даёт ACCEPTED; допустимый Tick без изменения — IGNORED.
Неподходящий handle/event даёт IGNORED, отказ admission — DENIED, занятый Start — BUSY.

Clock — инъецированное монотонное elapsed time в ms. Admission/Environment snapshot свеж,
если `0 <= observedAtMs <= now` и `now - observedAtMs <= 1000` включительно.
Start deadline = admissionNow +30000; listening deadline = startedNow +600000;
cleanup deadline = firstStopNow +5000. Часы и арифметика — checked Long.
Во всех фазах now>=deadline означает истечение; timely ack требует now<deadline.
Повторный Stop, stale/duplicate event, background/lock/unlock и claim не продлевают сроки.

Stale/foreign handles, duplicate claims/acks и phase-ineligible события IGNORED/DENIED inert:
0 effects, snapshot не меняется, clock не читается. Tick вне активных фаз inert.
Start в STARTING/LISTENING/STOPPING возвращает BUSY без clock/effects; Start в ERROR DENIED.
Каждый eligible handle event, Start из OFF и Tick в активной фазе читает clock ровно один раз;
решение использует этот now. claim текущего pending descriptor читает clock один раз,
кроме текущего ещё не claimed Stop в ERROR (он не требует clock). При истечении claim
возвращает DENIED и тот же timeout-переход с новым STOP_WAKE в ClaimOutcome, если Stop
ещё не выдавался. Если истёк cleanup deadline уже pending Stop, первый claim даёт DENIED,
sticky ERROR и0 effects, сохраняя именно этот Stop pending; следующий claim в ERROR может
один раз дать AUTHORIZED только для cleanup без чтения clock. Новый descriptor не выдаётся.

Отрицательный/обратный clock, overflow срока/counter или non-Error Throwable из clock
дают sticky ERROR/CLEANUP_UNKNOWN и отзыв Start/Session authority до любых новых effects.
Текст/cause исключения не хранится. Для Error сначала тот же fail-closed переход, затем
пробрасывается тот же Error. Если session существовала и Stop ещё не выдавался, возвращающаяся операция выдаёт
один emergency STOP_WAKE. Любой ещё не claimed текущий Stop можно claim в ERROR без clock,
но последующий ack не снимает ERROR. Clock failure при первом eligible claim pending Stop
даёт DENIED/sticky ERROR,0 effects и сохраняет этот Stop unclaimed. Следующий claim в ERROR
без clock может один раз дать AUTHORIZED только для cleanup. При fatal Error fail-closed
сохранение Stop происходит до проброса того же Error. Если Stop уже был выдан/claimed,
второго нет; после успешного claim повторный claim DENIED inert. Метаданные сохранённого
Stop не меняются: его reason остаётся исходным, snapshot.reason в ERROR=CLEANUP_UNKNOWN.
При пробросе fatal Error выдача описателя не гарантируется: authority уже отозвана, cleanup
неизвестен. Нет бесконечного retry/таймера или скрытого восстановления.

## Admission, переходы и descriptors

1. OFF + Start принимает только EXPLICIT_ENABLE + SESSION_SCOPE_ACCEPTED + RESUMED +
   UNLOCKED + INTERACTIVE + READY permissions/notifications + SELECTED_READY headset +
   IDLE resources + CLEAR interruption и свежий snapshot. IDLE означает отсутствие
   конкурирующего owner; собственные ресурсы текущей session не считаются BUSY в дальнейших
   EnvironmentFacts. Отказ DENIED, OFF без handles/effects;
   failed admission не увеличивает generation. SESSION_SCOPE_ACCEPTED означает видимое
   согласие на ограниченное ожидание до 600000ms, его продолжение под lock/в фоне и доступный
   Stop, без записи команды/личных данных. Accepted создаёт Session, STARTING, startup deadline
   и ровно один START_WAKE. Это предложение начать будущую service-сессию, не реальный FGS start.
2. claim текущего START_WAKE разрешён один раз только в STARTING до deadline. Handle удаляется
   из pending и отмечается claimed. Повторный/чужой claim DENIED inert. До claim Started/StartFailed
   inert. Started текущего claimed START_WAKE до startup deadline → LISTENING, новый listening
   deadline; StartFailed → STOPPING/ADAPTER_FAILURE. Started не доказывает реальный capture.
3. EnvironmentChanged проверяет свежесть snapshot. В STARTING потеря RESUMED/UNLOCKED/INTERACTIVE
   добавляет кандидат START_CONTEXT_LOST: нельзя завершить новый запуск уже из фона/под lock.
   Это не ранний return; итоговая причина выбирается по общему приоритету пункта4.
   В LISTENING только эти три изменения сохраняют текущую session/deadline и дают0 effects.
   Они не выдают новый START_WAKE/command authority. Восстановление контекста не перезапускает
   остановленную session. Устаревший/будущий/отрицательный timestamp текущего environment
   добавляет кандидат START_CONTEXT_LOST в STARTING и LISTENING, без раннего return;
   остальные поля проверяются, затем применяется общий приоритет пункта4. Это не callback
   старой session, который inert.
4. Во STARTING/LISTENING потеря permission, notifications или headset; CALL, AUDIO_INTERRUPTED,
   BUSY или QUARANTINED → STOPPING с соответствующей Reason. При нескольких причинах приоритет:
   PERMISSION, NOTIFICATIONS, HEADSET, CALL, AUDIO_INTERRUPTED, QUARANTINED, BUSY,
   START_CONTEXT_LOST. Context loss в STARTING и невалидный timestamp в любой активной фазе
   участвуют как кандидаты в том же порядке, после всех hazard-причин. Например, LISTENING:
   now=10000, observedAtMs=8999 либо10001 и permissions=MISSING → PERMISSION; те же timestamps
   при остальных допустимых facts → START_CONTEXT_LOST. User Stop и Match текущей session
   → STOPPING/USER_STOP или MATCH.
   Match не принимает речь и не распознаёт ключевую фразу; факт match — будущая adapter boundary.
5. Любой переход в STOPPING сначала удаляет pending/claimed Start и отзывает authority
   session на дальнейшее listening/Started; затем фиксирует reason, cleanup deadline и один
   STOP_WAKE(id2). Session handle сохраняется только для адресации stop/cleanup, не для restart.
   Включая Stop до claim Start: требуется RELEASED, idle нельзя вывести из отсутствия ack.
   Повторные Stop/Match/Started/EnvironmentChanged в STOPPING inert и не меняют reason/deadline.
6. claim текущего STOP_WAKE до cleanup deadline однократно разрешает только cleanup.
   Cleanup принимается только от текущего claimed Stop. RELEASED до deadline → OFF, handles
   удалены; FAILED/UNKNOWN → sticky ERROR/CLEANUP_UNKNOWN. RELEASED означает полный release
   всех ресурсов будущего adapter, не «запрос Stop отправлен». Никакой новый Start до ack.
   Поздний RELEASED после deadline и любой ack после ERROR не снимают latch. Истечение
   cleanup deadline или clock failure при claim pending Stop не потребляет этот handle:
   первый claim DENIED/ERROR, следующий claim в ERROR может один раз AUTHORIZED без clock.
   Даже RELEASED после такого аварийного claim не разрешает новый Start;0 новых descriptors.
7. Eligible event сначала проверяет deadline текущей фазы. Startup/listen expiry → STOPPING/TIMEOUT;
   событие не выполняется дальше. Cleanup expiry → ERROR/CLEANUP_UNKNOWN. При переходе из
   активной фазы Stop deadline считается от observed now, не от старого deadline.
   При первом переходе из STARTING/LISTENING и handle, и claim возвращают новый Stop сразу
   в своём результате. При cleanup expiry новый Stop не создаётся. Новых описателей нет,
   пока уже выданный Stop ждёт claim/ack. Pending Start всегда удалён до появления Stop.
8. OFF не хранит действующее согласие/authority. Новый Start после RELEASED требует нового
   EXPLICIT_ENABLE и свежих facts; нормальный cleanup не возобновляет listening. ERROR sticky
   для instance, без reset/clear по позднему callback. Смерть процесса теряет всё; новая instance
   OFF, запуск только после нового явного foreground opt-in. Пересоздание policy в том же
   процессе для обхода неизвестной очистки запрещено интеграционным контрактом: будущий
   общий resource quarantine обязан пережить замену policy до безопасного восстановления.

Effects — ограниченные предложения для будущего adapter, не callbacks и не capability на
личные данные. Consumer обязан хранить их transient, вызвать claim непосредственно перед
исполнением без yield/очереди между gate и действием и повторно проверить реальные platform
prerequisites. Отозванный/старый START_WAKE исполнять нельзя. Ошибка реального исполнения
не восстанавливает Start. Реальная платформенная гонка после gate не считается решённой
pure-core тестом; будущий adapter обязан сериализовать Stop и подтверждать cleanup.

## Критерии приёмки

| AC | Дано / когда / тогда | Проверка и ожидаемое доказательство |
| --- | --- | --- |
| AC-01 | OFF; только fresh explicit foreground+unlocked admission принимает Start. Каждый отдельный отсутствующий guard и возраст1001ms запрещают; возраст1000ms допускает. | Детерминированная таблица каждого guard, future/negative timestamp и literal ages;0 effects/generation increment на отказах. |
| AC-02 | Одна owner identity/generation; повторный Start BUSY, foreign/old handles и action replay inert; новый accepted Start после RELEASED имеет больший g. | Две instance, stale g/handle, duplicate Start/claim/ack, MAX и source/API audit private issuance/public read-only kind/id/session/reason; Stop не имеет reason input, bounded state. |
| AC-03 | STARTING→LISTENING только после claimed Start+typed Started; только LISTENING переживает context loss. Stop/Match и каждый hazard завершают; auto-rearm отсутствует. | Таблица переходов с обеих активных фаз, foreground/background/locked/screen-off, общий guard priority без раннего context return; literal now10000/observed8999 либо10001 с permissionMissing и без hazards;0 command effects. |
| AC-04 | Stop/timeout/error отзывает Start до Stop descriptor; queued Start после отзыва claim DENIED. Duplicate stop не продлевает срок. | Controlled Start→Stop→claim(Start), stale Started/cleanup в новой generation, firstStop1000→deadline6000, timeout boundary;0 stale effects. |
| AC-05 | Только timely RELEASED claimed Stop даёт OFF. FAILED/UNKNOWN/поздний ack/clock failure/overflow дают sticky ERROR, без повторного запуска. | Literal deadlines startup30000/listen600000/cleanup5000, deadline−1/deadline/deadline+1; counter/clock/non-Error/Error injections, возвращаемый emergency Stop и latch assertions; expired/clock-failed pending Stop: DENIED→ERROR→один cleanup-only claim без clock,0 новых effects, ack не снимает ERROR. |
| AC-06 | Новый primitive не использует Invocation069 и не меняет 052/069/unlock/privacy guards; не выдаёт права на память/команду/сеть/UI/TTS. | Source diff/API audit, прежние core regression tests unchanged и зелёные; нет app wiring, Android/native/deps/build/CI изменений. |
| AC-07 | Один controlled clock/caller, детерминированные pure events/effects; нет sleep, реального audio или скрытых jobs. | Независимый план по exact spec; тесты проверяют clock read counts, reason/deadline/effect identity и order, а не только общий success. |
| AC-08 | Software PASS ограничен policy; runtime/locked capture/FGS/native/ASUS не объявлены доказанными. | `python3 checks.py`, `git diff --check`, полный core/project gate после кода и независимое review exact candidate; docs/source audit исключений. Hardware остаётся NOT_CHECKED. |

## Независимая проверка, риски и откат

Отдельный тестировщик составляет plan до кода; отдельный ревьюер принимает точные SHA spec/plan.
Изменение сроков, типов, эффектов или полномочий требует новой версии и повторной приёмки.
После реализации тестировщик и ревьюер проверяют один exact candidate с обязательным CI.
Автор не принимает себя. Любой обязательный software AC без доказательства остаётся OPEN.
Этот проект документа не означает PASS и не закрывает MVP-02, #52, #74 runtime или ASUS AC.

Риски: forged adapter facts в неверной интеграции, несериализованный consumer, clock/cleanup
failure и ошибочное принятие pure effect за platform authorization. Уменьшение этих рисков
на Android требует отдельного adapter-контракта и испытаний, а не ослабления current guards.
В памяти policy только enums, bounded ids/handles и сроки; без логов, audio/text и личных данных.
Откат — отдельный revert изолированного core/docs изменения; app не подключён, данных,
миграций, разрешений, моделей и APK-доставки в этом цикле нет. Старые regression tests
и отсутствие app wiring подтверждают восстановление прежнего поведения.
