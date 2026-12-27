# Наблюдение завершения LLM в runtime-тесте

## Назначение и версии

- Задача: [#65](https://github.com/Poltava49/stella_android/issues/65).
- Версия спецификации: **1.1**, подготовлена до зависимой реализации.
- База: `4f1ee4203ee8a01d5c14413df542fd9fa356847a`.
- Технический писатель: отдельный агент `terminal_spec`; архитектор и интегратор: root.
- Отдельных тестировщика и независимого ревьюера назначает root. Автор себя не принимает.
- Задание, источники и ограничения: [заметки писателя](../process/065/spec-notes.md).
- Канонические формы: [спецификация](../spec-template.md),
  [передача](../../agents/templates/handoff.md), [план проверок](../../agents/templates/test-plan.md).
- Полный коммит и SHA-256 байтов документов передаются отдельным отчётом после коммита.
  План отдельного тестировщика и независимое принятие пока не получены. Реализация ожидает их.

## Цель и границы

Исправить наблюдение результата в
`VoiceQuestionRuntimeTest.licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen`.
Тест должен различать завершение запроса и закрытие созданного native engine.
После отмены до создания engine тест должен немедленно сообщать отказ success-сценария,
а не ждать невозможное событие `Engine.close` до истечения 120 секунд.

В main CI `52163994745` на базовом SHA наблюдались `APP_TRIM15` во `VERIFY`,
`CANCELLED_CHECK`, затем `WORKER FINALLY CANCELLED`; `created/generated = 0/0`.
Первичный отказ находится на ожидании `closed.await(120s)` в строке 186 базового теста.
Это доказательство ошибки наблюдения. Оно не доказывает native hang или дефект production cancel.
Источник trim остаётся `UNKNOWN`; уровень callback и замер памяти не устанавливают причину.

Область изменения — instrumentation test и его test-only helper/fixtures.
Использовать существующий `LocalLlmCoordinator.subscribe`; production API не расширять.
Не менять guards, отмену, RAM, модель, native код, Vosk/ASR, deadline или условия CI.
Запрещены skip, assume, retry, повторный запуск до PASS, искусственный close и принятие отмены за ответ.
Причина trim, ресурсы CI, #59 ASR и аппаратная приёмка находятся вне задачи.
Это узкое исправление диагностики теста; оно не закрывает #53 и не является исправлением trim.

## Контракт

### Входы, изоляция и включение наблюдения

1. Вход — поток существующих `State(busy, installed, status)` от отдельного passive subscriber
   свежего изолированного coordinator, созданного этим runtime-тестом.
   У `State` нет request ID. Обязательны отсутствие прежних jobs и иных запросов
   на этом экземпляре, исходное состояние `IDLE` и `busy == false`.
   Нарушение изоляции — отказ теста; observer не угадывает принадлежность результата.
2. Observer получает собственный subscription token. Не использует token владельца Voice UI.
   Не вызывает `answer`, `install`, `delete`, `cancel` и не становится владельцем job.
3. Подписку установить до явного подтверждения. Проверку исходного состояния и атомарный arm
   выполнить на main непосредственно перед первым существующим `ask.performClick()` в том же main-turn.
   Сохранить оба явных клика: проверка двойного подтверждения обязательна.
4. Выход observer — первый сохранённый типизированный итог либо timeout с ограниченной диагностикой.
   До arm игнорировать callbacks. После arm игнорировать `IDLE` и все `busy == true` updates.
   Начальный, в том числе отложенный, `IDLE` не является завершением.
   Не требовать `seenBUSY`: `publish` вычисляет State при доставке на main,
   поэтому быстрый worker может завершиться до первого наблюдаемого BUSY.

### Терминальные исходы и предел времени

5. Первый callback после arm с `busy == false` и `status != IDLE` фиксирует итог один раз.
   `DONE` или `LIMIT` разрешают перейти к строгим native assertions.
   `CANCELLED`, `ERROR`, `OVERFLOW`, `INVALID` немедленно завершают success-сценарий отказом
   на test thread. `INSTALLED`, `DELETED`, settled `BUSY`/`STOPPING` и иной неожиданный исход
   также дают отказ. Последующий callback не заменяет первый итог и не превращает отказ в успех.
6. Один монотонный deadline на 120 секунд начинается при arm непосредственно перед explicit click.
   Ожидание terminal и любое ожидание реального close используют только остаток общего budget.
   Итог, доставленный после deadline, не разрешает успех, даже если test thread ещё не проснулся.
   Нельзя складывать два ожидания по 120 секунд. `@Test(timeout = 300_000)` сохранить.
   При timeout сообщить типизированный итог/его отсутствие и числовые counters без запроса/ответа.
7. Terminal `DONE`/`LIMIT` с `!busy` публикуется после settled cleanup coordinator.
   Поэтому к этому моменту для единственного реально созданного engine обязательно
   `closed.count == 0`: latch получен от настоящего `Engine.close`, а не уменьшен observer.
   Проверить этот факт до `waitForIdleSync()` и чтения финального UI.
   Допустимое ожидание close, если оно используется, ограничено остатком того же deadline;
   оно не заменяет проверку успешного close. Вызов close должен завершиться успешно ровно один раз.
   Само уменьшение latch из `finally` close-wrapper не доказывает успешное закрытие:
   исключение close даёт `ERROR` coordinator и отказ. Нельзя обойти этот отказ проверкой latch.
   При pre-create cancellation latch остаётся 1; ожидать его после terminal failure запрещено.

### Строгий oracle, потоки и очистка

8. Успешный terminal сам по себе не даёт PASS. Сохранить все прежние assertions и границы:
   реальный Vosk публикует review; PCM стёрт; dictation и audio освобождены до Qwen;
   до подтверждения `created/generated = 0/0`, ответ пуст;
   native получает prompt из отредактированного review;
   `nativeResult` равен 0 или 1; финальный status — `DONE`/`LIMIT`, coordinator не busy;
   реальные create, generate и успешный close выполнены по одному разу;
   UI содержит непустой ответ без `\uFFFD` и `<think>`; кнопка повторного запроса отключена;
   двойное подтверждение не создаёт вторую сессию; memory storage отсутствует;
   прежние проверки ownership, PCM, storage и audio остаются обязательными.
   Сохранить существующий worker barrier и tracing/diagnostic assertions.
9. Callback не блокирует main и не выполняет assertions. Хранит только ограниченное atomic
   состояние arm/первого типизированного итога и latch. Не сохранять переданный text,
   prompt, PCM или необрезанные списки событий. Assertions и ожидания выполняются на test thread.
   Допустимая диагностика — enum status, busy, факт arm, числовые counters и elapsed time.
10. В `finally` удалить именно observer token. `unsubscribe` вызывает owner-cancel,
    поэтому чужой token запрещён. После снятия подписки callbacks не меняют принятый итог.
    Сохранить прежнюю очистку coordinator, activity, fixture и model store.
    Ошибка cleanup не скрывает первичный отказ; сохранить её отдельно или как suppressed exception.
    Если первичного отказа не было, ошибка cleanup сама даёт FAIL.
11. `unsubscribe(observerToken)` может создать `CANCEL REJECT/OWNER_UNSUBSCRIBE`, хотя observer
    не владеет job. Снимать подписку после исходного `test_exit` и `VoiceAdmissionTraceAssertions.finishAndEmit`
    в защищённом внутреннем finally, до закрытия `ActivityScenario.use` и первого `PAUSED` целевого host.
    При ошибке экспорта этот cleanup также обязателен. Завершённый recorder игнорирует новые marks:
    observer cleanup не добавляет synthetic cancellation в принятый trace и не меняет `first_cancel_seq`.
    Не переносить finish за Activity close, не исключать реальные cancellation records,
    не менять схемы, лимиты, classifier и assertions voice trace/memory probe ради observer.

## Критерии приёмки

| AC | Дано / Когда | Тогда | Проверка и ожидаемое доказательство |
| --- | --- | --- | --- |
| AC-01 | Fresh coordinator `IDLE/!busy`, subscriber установлен; arm на main перед click; queued initial IDLE и BUSY updates | IDLE/BUSY не завершают ожидание; первый settled DONE/LIMIT принимается даже без seenBUSY; чужие jobs исключены | Детерминированные test-only fixtures: pre-arm terminal, queued IDLE, BUSY, прямой DONE/LIMIT без BUSY. Независимый план указывает точные тесты и доказывает изоляцию runtime case |
| AC-02 | После arm пришёл settled CANCELLED/ERROR/OVERFLOW/INVALID либо неожиданный исход | Немедленный FAIL success-сценария; latch close не ожидается; последующий DONE не меняет отказ | Fixtures для каждого enum, pre-create cancel с `create/generate/close = 0/0/0`, latch close остаётся 1. Проверять отказ observer, а не только правильность production cancel |
| AC-03 | Terminal отсутствует, приходит поздно либо close не завершён успешно | Один общий budget 120s; timeout/close error дают FAIL; внешние 300s сохранены | Управляемые часы/короткий test budget проверяют остаток и отсутствие повторных 120s. Fixtures проверяют close error, `closed.count`, ровно один реальный close до main UI flush; source diff подтверждает неизменность runtime deadlines |
| AC-04 | Реальные Vosk/Qwen успешно прошли explicit edited review | Все прежние строгие assertions выполнены вместе с terminal/close условиями; cancel не PASS | Exact-candidate native runtime instrumentation: native0/1, DONE/LIMIT/!busy, create/generate/close1, UI/ownership/PCM/storage/double-confirm. Raw XML и trace; synthetic PASS не заменяет native success |
| AC-05 | Callback выполняется на main; тест или cleanup падает | Callback ограничен и не бросает assertion, observer passive, token свой; первичный отказ сохранён; terminal до FIRST_PAUSED | Source review и fixtures: repeated callbacks, first-result immutability, finally unsubscribe после trace finish при success/failure/export exception и cleanup exception. Доказательство отсутствия text retention, мутации Voice job и изменения прежних trace/memory assertions |
| AC-06 | Новое test-only наблюдение подготовлено по принятым документам | Сохранены actual baseline RED и source counterexample; реальные functional fixtures нового observer пройдены; production/guards не изменены | Run52163994745/exactbase4f1ee420, исходные XML/log и анализ close-only completion; deterministic fixtures actual observer по AC-01..05, включая real pre-create cancel. Exact diff, целевые проверки, независимый tester/reviewer и обязательный CI того же SHA. Новый доказанный дефект существующего поведения требует собственного RED→fix→GREEN; #53 остаётся открытой |

## Независимая проверка и откат

Отдельный тестировщик готовит план каждого AC до зависимого кода. Независимый ревьюер принимает
точные версии спецификации и плана. Изменение контракта возвращает документы на принятие.
Решение и хеши хранить вне принимаемого коммита, без самоссылочного SHA.

Сохранить actual baseline RED `52163994745` на
`4f1ee4203ee8a01d5c14413df542fd9fa356847a`, исходные XML/log и source counterexample:
worker завершился CANCELLED до factory; close отсутствующего engine невозможен,
поэтому close-only не является универсальным наблюдением terminal запроса.
Исходный native-success тест правильно дал FAIL при отмене. Новое наблюдение улучшает
классификацию и скорость отказа, не исправляет native success или источник trim.
Не заменять baseline новым логом и не объявлять native hang.

`VoiceAdmissionTraceTest.verifyWorkerCancellationEdges`, edge 0, уже покрывает production
cancel до factory. Его прежний PASS не является новым RED этой задачи.
Новый observer — test-observability capability. Детерминированные functional fixtures
должны проверять фактический новый observer по AC-01..05: initial/pre-arm/queued IDLE,
быстрый terminal без BUSY, каждый failure status, неизменность первого итога,
поздний callback/deadline и общий budget, passive token/cleanup и real pre-create cancel.
Нельзя создавать намеренно неполный adapter, копировать старый close-only код ради нового RED
или считать missing class/ошибку компиляции поведенческим RED. Искусственный fresh RED не требуется.
Если обнаружен новый доказанный дефект существующего SUT, сохранить его причинный RED
до исправления и получить GREEN тех же проверок после исправления. Исторический baseline
не освобождает от этой обязанности. Конкретные functional проверки задаёт независимый план.

После реализации observer тестировщик проверяет точный candidate SHA. Для native PASS нужны реальные
runtime assertions и исходные XML/trace; синтетическая отмена не заменяет эту проверку.
Если trim повторится, сохранить явный FAIL и оставить native success открытым.
Причина trim остаётся UNKNOWN до отдельного причинного доказательства.
Непроверенный обязательный AC блокирует завершение; аппаратные AC не засчитываются эмулятором.

Откат — отдельный revert test-only коммита с повторной проверкой diff и целевых тестов.
Он возвращает прежнее ошибочное ожидание, что необходимо явно указать в отчёте.
Production политика отмены остаётся по [#25](025-local-llm.md) и [#27](027-voice-local-answer.md).
Не использовать откат или изменение deadline как способ получить зелёный native тест.
