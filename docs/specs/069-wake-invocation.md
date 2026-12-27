# #69: локальная одноразовая Invocation, проект 1.2

Issue [#69](https://github.com/Poltava49/stella_android/issues/69), parent [#52](https://github.com/Poltava49/stella_android/issues/52).
База `9514a8acc37ae7c5de88e70fd022e2fb2736af92`, ветка `feat/69-wake-invocation`.
Writer asr_repeatability_research; архитектор/интегратор root; tester и reviewer отдельные.
DRAFT / NOT ACCEPTED. Код запрещён до независимого принятия точных spec и будущего плана.
AGENTS, technical-writer INSTRUCTIONS/TOOLS и handoff прочитаны. [Source notes](../process/069/spec-notes.md).

## Цель и границы

Изолированная pure-core policy одноразового foreground handoff после ActivationLifecycle.
Это объектная capability внутри одного процесса, не Android permission и не доказательство доверия caller.
Полные S52v1.1/P52 обязательны: #52 и аппаратные NOT_CHECKED не закрываются этим срезом.
Не входят keyword/ASR, FGS/AudioRecord/UI, NotificationOffer60s, trusted navigation orchestration/ack1s.
Будущий adapter выполняет target ack1s и узкое trusted source-pause исключение S52 до consume;
primitive принимает факты, но не реализует Android переход и не объявляет его проверенным.
Не подключать primitive к app. Не менять ActivationLifecycle, Android/Vosk/models/guards/oracles/CI/deps.
Нет I/O/persistence/Intent/Parcelable/Serializable/token logs/network/threads/новых native экспериментов.

## Интерфейс и закрытые типы

`WakeInvocationPolicy(clock: () -> Long)`: все вызовы одним сериализованным caller, без callbacks.
`Invocation` — public sealed interface, opaque handle без issuer/constructor/copy/id/payload/mutable fields.
Выданные объекты — private final implementation `Token` внутри policy, без доступной внешнему caller
фабрики/конструктора/copy/data-class/equals по полям. Создаёт их только private issuing path policy.
Policy проверяет identity `===` текущему выданному объекту и owner-instance/generation;
foreign handle DENIED inert, в том числе из другой policy. Raw generation/boolean не заменяет token.
Sealed handle не объявляется final class; private issued implementation остаётся final.
Не registry, не глобальная factory closure и не криптографический token.
Phase: EMPTY, ARMED, WAIT_CLEANUP, READY, CONSUMED, SPENT, REVOKED, ERROR.
Snapshot immutable: phase, generation:Long?, expiresAtMs:Long?; token в snapshot не выдаётся.
Expiry non-null только READY/CONSUMED; terminal фазы удаляют token/reservation/expiry, сохраняют current g.
Неописанные phase-ineligible операции DENIED inert; исключение — повторconsume в CONSUMED отзывает reserve.
Ceiling: FOREGROUND_AUTO_CAPTURE, NOTIFICATION_ONLY; фиксируется при match и не повышается.
FreshFacts: обязательные booleans resumed/unlocked/interactive/permissionsReady/notificationsReady/
headsetReady/audioIdle/inferenceIdle/quarantined/knownInterruption/targetResumed/trustedTargetAck.
Без default true; facts передаются заново, не сохраняются policy. Caller доказывает актуальность вне core.
Issuance требует первые10 facts=true кроме quarantined/knownInterruption=false;
consume/final begin дополнительно требуют targetResumed/trustedTargetAck=true.

| Операция | Результат |
| --- | --- |
| beginGeneration(g:Long) | ACCEPTED или DENIED |
| recordMatch(g, ceiling, listening:Boolean) | ACCEPTED или DENIED |
| cleanupConfirmed(g, success:Boolean, facts) | ISSUED(invocation) или DENIED |
| consume(invocation, facts) | RESERVED или DENIED |
| authorizeBegin(invocation, facts) | AUTHORIZED или DENIED |
| revoke(g) / tick() | Unit |

Результаты — отдельные enum/sealed types с указанными вариантами, без raw reasons/messages.
EMPTY/null/null по умолчанию. Максимум одна generation, ceiling и token/reservation, без истории/очереди.

## Переходы и доверенная граница

beginGeneration принимает только g>0 и строго больше последнего принятого g в этом объекте;
сразу отзывает прежний token/reservation →ARMED/g/null. Не включает запись и не возобновляет сессию.
Неверный/reused g от beginGeneration →DENIED, REVOKED текущей попытки; last accepted g сохраняется.
Неверный begin не читает clock. Valid begin читает clock до смены g; clock failure сохраняет прежний g.
Increment в policy отсутствует; пустая policy с неверным begin остаётся без g в REVOKED.
recordMatch только current g/ARMED/listening=true →WAIT_CLEANUP, ceiling сохраняется.
current ARMED recordMatch(listening=false) DENIED inert с0 clock reads; дубликат/старый g inert. Это доверенный adapter факт текущего LISTENING match,
не text matcher/JSON parser; provenance final-getResult и логический Stop по S52 остаются adapter обязанностями.
cleanupConfirmed только current g/WAIT_CLEANUP. success означает явное подтверждение adapter:
все capture/route/focus/Recognizer/Model очищены, оба leases освобождены своевременно.
Cleanup5s inclusive/sticky unknown остаётся требованием ActivationLifecycle/S52; policy его не дублирует,
не выводит success из OFF snapshot и не доказывает реальную очистку. false →sticky ERROR без token.
true с NOTIFICATION_ONLY либо неподходящими fresh facts →REVOKED/DENIED, без token;
возврат foreground позже не даёт upgrade или повторный cleanup issuance.
true с AUTO+подходящими facts →private factory, READY, expiry=cleanupNow+5000, один ISSUED.
Дубликат ack не создаёт token и не меняет expiry. Нет issuance после Stop или ERROR.
consume только identity-current token/READY/now<expiry/свежие target facts →CONSUMED/RESERVED.
Это одна резервированная попытка, не запуск микрофона. authorizeBegin той же identity/CONSUMED
при now<expiry и заново переданных свежих target facts →SPENT/AUTHORIZED, без второй попытки.
Adapter вызывает final gate непосредственно перед своим реальным begin без очереди/повтора;
Android begin всё равно проверяет свои guards. Atomicity core→Android здесь не обещана.
Ошибка реального begin не восстанавливает token; новый явный цикл требует новой generation.
Повторный consume собственного current token в CONSUMED →REVOKED/DENIED, reservation уничтожена,
0 clock reads: это специальная ineligible ветка логического отзыва без проверки времени.
Повторный authorizeBegin после SPENT всегда DENIED. Foreign/cross-instance/old token DENIED inert,
не отзывает новую capability. Отказ fresh facts текущего consume/final gate →REVOKED/DENIED.
revoke current g по Stop/посторонней navigation/lock/error →REVOKED с удалением token/reservation/expiry;
старый/чужой g inert. После SPENT revoke не даёт новую попытку. ERROR sticky и revoke не снимает ERROR.
Смерть процесса теряет объекты; новая instance EMPTY, старую identity не принимает. Ничего не сериализуется.

## Время и ошибки

Expiry inclusive: now>=expiry →REVOKED/DENIED; tick в READY/CONSUMED отзывает по тому же условию.
Успех consume/authorizeBegin не продлевает5000ms. Arithmetic checked до сложения, overflow→ERROR.
Negative/backwards clock→sticky ERROR, token/reservation/expiry удалены; корректный clock не восстанавливает.
Любой non-Error Throwable из clock supplier даёт такой же sticky ERROR/drop и DENIED либо Unit
по типу операции, без проброса и без хранения текста исключения/cause. Error сначала вызывает тот же
fail-closed переход/drop, затем пробрасывается ТОТ ЖЕ объект Error; fatal Error не поглощается.
ERROR отвергает новый begin и все выдачи; нет reset/backdoor API. g=Long.MAX_VALUE допустим как последний g.
Same/lower/zero/negative g отвергается без wrap; после MAX нельзя принять следующий больший g.
Допустимые beginGeneration/recordMatch/cleanup/consume/authorize/tick читают clock ровно один раз;
Eligible READY consume и CONSUMED authorize читают clock once. Stale/phase-ineligible callbacks,
listening=false, duplicate consume в CONSUMED, foreign tokens, повторы после SPENT/ERROR не читают clock.
revoke не читает clock. Решения вызова используют один snapshot now, backwards сравнивается с предыдущим
eligible observation. tick вне READY/CONSUMED inert. Неизвестный исход никогда не разрешает handoff.

## Software AC и передача

- AC-01: default EMPTY, явная monotonic generation, identity owner; handle public sealed interface,
  issued implementation private final, нет доступного issuer/constructor/copy; foreign handle DENIED inert.
- AC-02: AUTO match+explicit cleanup+facts даёт один ISSUED; до ack/false/duplicate/stale/Stop token не выдаётся.
- AC-03: background ceiling не повышается; нарушение каждого требуемого для операции fact запрещает её;
  независимая таблица8 admission positives+2 hazards; targetResumed/trustedTargetAck требуются
  дополнительно только consume/final gate, их false не запрещает issuance. Не только общий all-false case.
- AC-04: RESERVED/AUTHORIZED однократно; повторconsume отзывает reserve; foreign tokens inert;
  Stop/navigation/new generation отзывают READY и CONSUMED, no reuse/cross-instance/process persistence.
- AC-05: literal cleanup1000→expiry6000; consume/final gate5999 допустимы,6000/6001 DENIED;
  сроки не продлеваются; negative/backwards/overflow, supplier non-Error Throwable/Error
  (тот же identity Error после fail-closed) и zero/one clock-call spy.
- AC-06: bounded state/no effects/app wiring, прежние tests/ActivationLifecycle неизменны;
  source/API audit + target/core gates exact candidate, без ослабления контрактов/timeouts/coverage.

Отдельный tester пишет план с функциональными/adversarial literal fixtures; writer не пишет plan/код.
До code root фиксирует точные docs hashes и independent precode. Отсутствие нового класса не fake RED.
После code: независимые tests/review, свой exactSHA CI по разрешению root; этот документ PASS не утверждает.
Откат изолированного primitive — обычный revert; app не подключён, данных/миграций нет.
Любое изменение интерфейса/полномочий/сроков требует новой версии до зависимого кода.
