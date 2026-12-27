# #69: источники, ограничения и передача

Writer asr_repeatability_research; отдельный tester asr_repeatability_reviewer согласовал narrow API
через team handoff до заморозки spec. Это не независимое принятие документа или code authorization.
База `9514a8acc37ae7c5de88e70fd022e2fb2736af92`; user разрешил parallel worktrees.
Worktree `/Users/trofimchukden/Desktop/projects/samantha-wake-invocation-worktree`, branch feat/69-wake-invocation.
AGENTS, agents/technical-writer/{INSTRUCTIONS,TOOLS}.md, agents/templates/handoff.md прочитаны.
Разрешённая запись сейчас: только docs/specs/069-wake-invocation.md и этот файл; plan/код не написаны.

## Проверенные локальные источники

- docs/specs/052-voice-activation.md v1.1 SHA256
  bde233565c37238ccb041adbec7d43823f5183ecdeae2f2a99b1007ccafe0e9c.
- docs/process/052/test-plan.md SHA256
  ee4cc7584dd4bdc29df1644ee92f05046c397845c8d0ffbbe689e929aa0b82d5.
- docs/process/052/alpha-slice.md v1.1 SHA256
  af2aa84bfab894879f126429080727cee2b01b68388119208b7b344b1682a608.
- core/src/main/kotlin/com/samantha/core/ActivationLifecycle.kt SHA256
  5dbfa55964d1280d19a1f6a91ec5c0683daa61a4fc175949ad897526927e8869.

ActivationLifecycle уже реализует admission/generation/startup/listening/stop/cleanup deadlines.
В нём нет match/Invocation, фактического audio cleanup, Android callbacks или приобретения shared leases.
Его Snapshot OFF не является подтверждением hardware cleanup. Менять этот primitive #69 не разрешает.
S52 задаёт TTL5s от confirmed cleanup, one consume, final begin guards, owner/generation и отсутствие persistence.
P52 CASE010–018 сохраняют требования полной очистки, single begin, target ack1s и background ограничения.
Нынешний pure policy намеренно не доказывает decoder provenance/keyword/hardware/lifecycle Android.

## Согласованный аналитический выбор

consume RESERVED не равен begin. Отдельный authorizeBegin делает проверяемыми expiry после consume,
потерю свежих facts, отзыв reservation и отсутствие повторной попытки. Сам метод микрофон не включает.
TTL Invocation5s не смешивается с NotificationOffer60s, который сюда не входит.
Cleanup5s/stickyunknown — прежняя обязанность adapter/ActivationLifecycle, без второго таймера в #69.
Explicit timely-complete ack утверждает внешний owner; false даёт sticky ERROR, success не берётся из OFF.
Факты current LISTENING match и trusted target ack — inputs trusted coordinator, не публичные Intent grants.
Private identity factory защищает API usage; это не sandbox и не защита от hostile reflection в процессе.
При реконструкции процесса нет token registry или восстановления capability.

## Проверки, риски, следующий исполнитель

На этом этапе выполнены только read-only source audit и docs diff-check. Gradle/CI/native/network не запускались.
Никакие hardware/ASR/literal keyword качества не объявлены PASS; parent52 остаётся открытой.
Шесть AC требуют отдельного независимого плана: functional/adversarial literal fixtures и fake clock,
с exact snapshots/results/zero-one reads; без fake RED по отсутствию нового класса.
Будущая implementation whitelist после принятия: core/src/main/kotlin/com/samantha/core/WakeInvocationPolicy.kt
и core/src/test/kotlin/com/samantha/core/WakeInvocationPolicyTest.kt. Не меняются app/ActivationLifecycle/старые tests.
План, authorization, exact code SHA, targeted/core checks и review фиксирует root отдельными шагами.
Writer не принимает себя; tester/reviewer проверяют exact docs bytes до code.
Риски: caller может передать неверные facts; serialized caller не равен thread-safe Android coordinator;
пауза между authorizeBegin и Android begin требует финальных platform guards, без обещания атомарности.
Откат изолированного primitive обычным revert, без данных/миграций/скрытого enabled state.

## Уточнение 1.1 до независимого плана

Root-архитектор согласовал: non-Error Throwable supplier закрывает policy в sticky ERROR/drop,
возвращает DENIED/Unit без exception text/cause; Error сначала тот же fail-closed, затем same Error throw.
current ARMED listening=false и повторconsume своего token в CONSUMED читают clock0 раз;
последний отзывает reservation логически. Eligible READY consume/CONSUMED authorize читаютonce.
Tester выявил различие10 admission facts и2 target facts: target=false допустим при issuance,
но запрещает consume/final gate. AC-03 уточнён по нормативной таблице фактов, без смены admission rules.
Шесть AC переименованы AC-01…AC-06 для существующей tools.process schema; схема не менялась.
API/границы/сроки1.0 сохранены; это docs clarification, не code acceptance.

## Уточнение 1.2: Kotlin issuing boundary

Root выбрал public sealed interface Invocation и private final Token внутри policy, без глобальной closure.
Identity текущего issued object остаётся обязательной; handle не равен полномочию без проверки policy.
У abstract handle нет issuer/constructor/copy; выданные private final объекты доступны только как handle.
Чужой handle не принимается и не изменяет текущую попытку. AC-01 уточнён по форме Kotlin API.
Причина изменения: реальная compileKotlin ошибка private nested Companion.create из enclosing policy;
Kotlin не даёт enclosing классу доступ к private nested factory. Не ослаблять до internal public issuer.
Receipt: /tmp/samantha-69-private-factory-compile-failure.json, содержит команды/session IDs/source hashes
и сохранённый diagnostic excerpt; это не полный raw Gradle log и не пройденный unit test.
Первая попытка остановилась на отсутствующем SDK env; исправленный env выявил compile blocker.
Два implementation файла некоммитнуты и исключены из этого docs commit; зависимый код остановлен.
Нужны новый независимый plan/precode и root formal authorization до продолжения реализации.
Сроки, facts, transitions, ERROR/clock semantics и software/hardware границы1.1 не меняются.
