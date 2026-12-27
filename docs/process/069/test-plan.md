# План независимых проверок #69 — 1.2

## Версия и независимость

Tester `/root/asr_repeatability_reviewer` не пишет проверяемую реализацию и не принимает собственный план.
Вход: [S69 1.2](../../specs/069-wake-invocation.md) и [notes](spec-notes.md), writer HEAD `a190343e1b2fc63aef3f6c6d4f560fa3e26ede66`.
Spec SHA256 `be5e98d9d1ba5e1470985891bad1e310fc5c15015a2c8b82c96cf928f5448c68`;
notes SHA256 `47835c21c8c5a050af8909f5373a3dc48d000c1c2f07a4a0835df4dfaaf5696a`.
База `9514a8acc37ae7c5de88e70fd022e2fb2736af92`. AGENTS, tester INSTRUCTIONS/TOOLS и шаблон прочитаны.
NOT EXECUTED / NOT ACCEPTED. Полный коммит плана фиксирует root после коммита; отдельный reviewer принимает точные байты обоих документов до кода.

## Матрица до реализации

| AC | Нормальный результат | Граница, ошибка или отмена | Проверка и доказательство |
| --- | --- | --- | --- |
| AC-01 | EMPTY; положительные generation растут; token opaque | Неверный/reused g отзывает попытку; чужая identity не принимается | C01, API/source audit, snapshot и clock spy |
| AC-02 | AUTO + match + explicit cleanup + facts дают один ISSUED | Нет выдачи до ack, после false/duplicate/stale/Stop | C02, отдельные переходы и exact results |
| AC-03 | Каждый требуемый fact проверен; target gates только consume/final | Background ceiling не повышается; каждый отказ отзывает | C03, таблицы по одному нарушению |
| AC-04 | Один RESERVED, затем один AUTHORIZED | Duplicate consume отзывает reserve; Stop/new g/foreign/reuse | C04, identity и snapshot assertions |
| AC-05 | TTL от cleanup; одна временная отметка на операцию | Inclusive expiry, invalid clock, overflow, Throwable/Error | C05, literal boundaries, spy и same-object Error |
| AC-06 | Pure bounded policy без эффектов и app wiring | Старые контракты/tests/guards/deps/CI не меняются | C06, exact diff, target/core XML и проверки root |

## Данные и ожидаемые результаты

Один сериализованный caller, mutable fake elapsed-ms clock и отдельный счётчик чтений. Без sleep, потоков, сети или Android.
После каждого вызова сравнить результат и полный immutable snapshot; после отказа проверить невозможность дальнейшего handoff.
AllFacts: resumed/unlocked/interactive/permissionsReady/notificationsReady/headsetReady/audioIdle/inferenceIdle=true;
quarantined/knownInterruption=false; targetResumed/trustedTargetAck=true. Все 12 аргументов явные, без defaults.

- C01: default EMPTY/null/null; begin1 → ARMED/1/null, begin2 отзывает прежний token/reservation. Отдельно 0, -1, same/lower g → DENIED/REVOKED с прежним accepted g и reads0; fresh invalid g сохраняет null. Long.MAX_VALUE допустим последним g, повтор MAX отвергнут без wrap. Valid begin с clock failure не меняет прежний g. ERROR sticky, в том числе для нового valid begin и revoke.
- C01 API: Invocation — public sealed interface, не final class; выданный Token — private final implementation внутри policy. У caller нет доступного issuer/constructor/copy/id/payload/mutable fields; Token не data class, без field equality/serialization. Только private issuing path policy создаёт выданный Token, без глобальной factory closure. Snapshot tokenless и immutable; policy проверяет текущую identity через `===` и owner-instance/generation. Foreign handle DENIED inert/reads0 в READY и CONSUMED, чужой handle не отзывает собственный token/reserve. Это audit API usage, не защита от hostile reflection; не требовать final у sealed interface.
- C02: begin1 → recordMatch(1,AUTO,true) → WAIT_CLEANUP. До ack никакая операция не выдаёт Invocation. cleanupConfirmed(1,true,AllFacts) при1000 → ISSUED(token1), READY/1/6000. Duplicate ack не выдаёт второй token и не меняет expiry; stale g и phase-ineligible callbacks inert.
- C02: current ARMED listening=false → DENIED, snapshot прежний, reads0; повторный match после accepted match также inert/reads0. cleanup false → sticky ERROR/null expiry; поздний true ack, новый begin и revoke не снимают ERROR. Stop/revoke перед ack запрещает выдачу. Supplied success означает внешний своевременный cleanup ack, а не доказанный lease release.
- C03: на issuance, consume и authorizeBegin отдельно изменить каждый из восьми positive facts на false и каждую из двух hazards на true. Текущая допустимая операция → DENIED/REVOKED/null expiry; восстановление facts не возвращает token/reserve. Не заменять таблицу общим all-false case.
- C03: targetResumed=false и trustedTargetAck=false по отдельности и вместе НЕ запрещают issuance при остальных правильных facts. На consume и final каждый false отдельно → DENIED/REVOKED. Передать новые facts на каждой стадии, не использовать сохранённые facts.
- C03: NOTIFICATION_ONLY match → successful cleanup → REVOKED/DENIED без auto token. Возврат foreground и повторный ack не повышают ceiling. AUTO при последующей потере любого требуемого fact отзывается, а не понижается с возможностью восстановления.
- C04: cleanup1000 → consume1100 RESERVED/CONSUMED с expiry6000 → authorize1200 AUTHORIZED/SPENT/null expiry. Повторный authorize → DENIED/reads0. Ни facts, ни RESERVED/AUTHORIZED сами не включают запись. Ошибка будущего реального begin не восстанавливает token; нужен новый явный цикл.
- C04: duplicate consume своего token в CONSUMED → DENIED/REVOKED/null expiry/reads0; authorize после этого невозможен. Две policy A/B с одинаковыми g/facts/time: tokenA в B DENIED inert/reads0, tokenB и reservationB сохранены; проверить B в READY и CONSUMED.
- C04: new g2 в READY и CONSUMED отзывает token1; old token1 не трогает новый token2. revoke current g из обеих фаз по Stop/navigation/lock → REVOKED; stale g inert. Новая instance EMPTY отвергает старую identity. Token нельзя реконструировать из g/boolean; persistence отсутствует по source audit.
- C05: fresh cleanup1000 → expiry6000. Независимые cases consume5999 → RESERVED, consume6000/6001 → DENIED/REVOKED. Для final: consume1001, затем authorize5999 → AUTHORIZED; при6000/6001 → DENIED/REVOKED. consume5999 не продлевает срок: authorize6000 запрещён.
- C05: отдельные READY и CONSUMED: tick5999 сохраняет фазу/expiry, tick6000/6001 отзывает. Tick вне этих фаз inert/reads0. На самой границе consume/authorize без предварительного tick тоже запрещены.
- C05: каждый eligible begin/match/cleanup/consume/authorize/tick читает clock1 раз. Spy возвращает иное значение при втором чтении, чтобы обнаружить повтор. Stale/foreign/phase-ineligible/listening=false/duplicate consume CONSUMED/после SPENT или ERROR/revoke читают0; clock, бросающий при чтении, не должен менять результат этих inert веток.
- C05: negative initial clock → ERROR/null/null; begin1000 → match999 даёт ERROR/1/null. В READY/CONSUMED invalid eligible consume/authorize/tick удаляет capability; последующее правильное время не снимает ERROR. Equal elapsed time допустимо, только backwards запрещён.
- C05: при монотонных setup times cleanupNow=MAX-5000 даёт expiryMAX; MAX-4999 → ERROR без wrap. При expiryMAX tick/consume/final наMAX запрещены inclusive; предыдущее времяMAX-1 допустимо в свежем case. Source audit подтверждает проверку до сложения.
- C05: на каждой eligible операции clock бросает отдельный non-Error Throwable, включая RuntimeException и прямой Throwable: DENIED либо Unit, sticky ERROR, token/reserve/expiry удалены, g сохранён. Затем правильный clock не восстанавливает policy; message/cause не хранятся и не выводятся.
- C05: на каждой eligible операции clock бросает один заранее созданный Error; catch проверяет `caught === suppliedError`, после catch snapshot ERROR/tokenless, правильный clock не восстанавливает. Состояние закрывается до rethrow; Error не поглощается. Дополнить исходным READY/CONSUMED token, чтобы проверить отзыв не только пустого состояния.
- C06: source whitelist после принятия документов — только новый WakeInvocationPolicy.kt и WakeInvocationPolicyTest.kt. Не меняются ActivationLifecycle, app, старые tests, models/native, guards, CI, deps. Максимум одна текущая generation/ceiling/token/reservation, без истории/очереди/reset/backdoor. Нет PCM/text/headset ID, capability payload в snapshot/toString/errors/logs/storage, I/O, эффектов или callbacks.

## Выполнение и пределы

До кода независимый reviewer принимает S69 1.2 и этот план. Отсутствие нового класса не RED; для найденного существующего дефекта нужен настоящий исходный контрпример, а не намеренно сломанный новый adapter.
После реализации root снимает inventory прежних core tests на базе и запускает target: `./gradlew --no-daemon :core:test --tests 'com.samantha.core.WakeInvocationPolicyTest'`.
Затем root запускает `./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification` и обязательные repository checks/Android gates/собственный CI точного candidate по процессу проекта, без снижения порогов.
Tester независимо сверяет exact SHA, реальные команды/exit/log/XML IDs, cases C01–C06 и старый inventory; первичный отказ и GREEN хранятся отдельно. Source audit дополняет, но не заменяет runtime обязательных unit cases.
Среда — закреплённые версии проекта, fake clock без реального ожидания TTL. Здесь выполнена только подготовка документов, а не продуктовые проверки. Непроверенный обязательный case блокирует приёмку.
Supplied facts/cleanup ack не доказывают платформенные права, физический cleanup или доверие caller; serialized API не обещает thread safety и atomicity core→Android.
Полные S52/P52, keyword/native provenance, cleanup5s, target ack1s, trusted navigation, NotificationOffer60s, ASUS/BT/battery остаются открытыми. Срез #69 не закрывает родителя и аппаратные AC.

## Изменение 1.2 до возобновления реализации

Реальный compiler blocker private nested factory сохранён отдельно интегратором; это не runtime RED поведения policy. S69 1.2 меняет только представление handle/issued Token; C02–C06, сроки, факты, переходы и oracle ошибок не меняются.
Независимый reviewer должен заново принять точные S69/P69 1.2 до зависимого изменения кода. Наличие двух untracked файлов разработчика не означает принятия либо разрешения продолжить реализацию; tester их не меняет и не включает в docs commit.
После принятия root отдельно проверит actual Kotlin compile/API и runtime fixtures на новом exact candidate; прежний compiler failure не выдаётся за исправленный до новых доказательств.
