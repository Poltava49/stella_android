# #86: publication receipts и завершённый quarantine — proposal v2.0

**DRAFT / NOT ACCEPTED / NO IMPLEMENTATION AUTHORIZATION.** Архитектор:
summary92_ui_developer; окончательное решение — ROOT. База source-read:
`7a263d6cf9b8e352313abfca554318aa9335e009`. Отдельный writer/tester/reviewer
должен закрепить итоговые S86/P86 до кода. Это ограниченное архитектурное предложение,
не утверждение, что R86-01/R86-02 закрыты независимым ревью.

## Входы и границы

Исходный S86v1.1 находится в ветке `docs/86-shared-runtime-admission`, commit
`0490e0a46b473686b2067ec32f36866df00f4b25`, файл
`docs/specs/086-shared-runtime-admission.md`. Его статус NOT ACCEPTED.
Замечания R86-01/R86-02 закреплены в `86-independent-precode-scope-review.json`.
Внешний аудит текущих пробелов `92-mvp-current-gap-audit.json`, SHA-256
`d156f0fedfdfa0bfbe74561a45717a8c0ffa52e8bd58195b7abb33e2f7fc255f`.
Неизменные основания: [#31](../../specs/031-process-tools.md),
[#92 S1.1](../../specs/092-grounded-search-summary.md) и
[#92 P1.1](../092/test-plan.md). Foreground glue #89 не переоткрывается.

Область — один общий admission authority, явная граница публикации и
разделение operation ownership от publication identity. Нет native/ASR экспериментов,
нового wake-кода, моделей, драйверов, permission/consent bypass, новых input requires,
повышения лимитов, force-release или аппаратного PASS. Прежние local quarantine,
legacy reset fixtures, owner0/negative, allocator MAX и sticky first reason сохраняются.

## R86-01: один выбранный протокол

Предлагается **явно новый async API**, а не переименование прежнего синхронного
`quarantineUnknown(): Boolean`. Для внешних наблюдателей различаются:

| Состояние | Acquire / beginUse / admission публикации | Completed-latch |
| --- | --- | --- |
| CLEAR | Прежние guards плюс общий monitor. | false |
| REQUESTED | Всё новое отклоняется; cleanup остаётся доступен. | false |
| COMMITTED | Всё новое отклоняется; cleanup остаётся доступен. | true |

`requestQuarantine(reason)` под leaf monitor необратимо переводит CLEAR→REQUESTED,
сохраняет первую причину и выдаёт один opaque process receipt. Повтор возвращает
тот же receipt; состояние не сбрасывается. Метод не ждёт main/native/callback.
Snapshot явно показывает REQUESTED как запрещённое для нового исполнения,
но не как завершённую публикационную границу. Owner namespace exhaustion использует
ту же REQUESTED границу: EXHAUSTED ровно один раз, последующие QUARANTINED.
Старый sync API исключается из новой предлагаемой поверхности, а не скрывает pending.
Эта смена API/семантики требует отдельного precode-принятия.

Все app-owned исходящие private stream/terminal listener calls выполняются через
одну main publication lane. Входящие события Android/native сами по себе не являются
app-owned publication; старые session/cancel/privacy guards обработки сохраняются.
На lane проверяются актуальность receipt, owner/epoch/source/consent и REQUESTED
перед допуском вызова. Вызов выполняется вне authority/coordinator monitor.
На lane есть depth guard: вложенный event loop не может начать новую публикацию
или commit, пока текущий app-owned callback не вышел; он лишь оставляет работу
в управляемых bounded slots. Все выходы, включая Throwable, завершают depth в finally.

Commit REQUESTED→COMMITTED выполняется только на этой же lane при depth0,
вне coordinator locks. В момент commit текущего callback нет, а новый уже запрещён
REQUESTED; receipt получает неизменный COMMITTED acknowledgement. После commit
физический старт нового app-owned callback невозможен по порядку lane. Callback,
допущенный до REQUESTED и вытесненный перед физическим входом, может войти/завершиться
до commit. Это явно разрешённое расписание; утверждение «0 callbacks после возврата
request» запрещено. Прежний спорный интервал не скрывается дополнительным fence.
Если callback/lane завис, REQUESTED остаётся запретом запуска, commit не выдумывается.

Reentrant request из callback возвращает pending receipt; commit возможен только
после выхода callback. Никакого synchronous await receipt под coordinator lock,
worker join, внешнего callback/clock/I/O под leaf monitor либо обратного lock edge.
Внешний watchdog может читать pending/committed, но не закрывать чужие attempts.
Старые отмена, unlock, focus, permission, consent, source-current проверки не ослабляются.
Если это нельзя совместить с обязательным существующим delivery oracle, реализация
блокируется до новой версии; нельзя исправить oracle под предложение.

## R86-02: operation attempt и retained publication receipt

Актуальная база отличается от старого source-разбора: LocalLlmCoordinator
`completeIfSettled`506–528 освобождает inference после workerDone и pendingCloses0,
затем ставит summary final в main queue. Принятый P92/P05 допускает:
A settled → different-owner B accepted/active → held A final delivered.
Удержание **resource lease до listener acknowledgement** усилило бы admission и
сломало это расписание. Такой старый unaccepted вариант не предлагается.

Operation UseAttempt остаётся единственным slot gate. Он оборачивает внешний
resource call, finishUse в finally означает только конец этого call; foreign/replay
не снимает чужой slot. Созданные ресурсы удерживает старый адресный ledger до
фактического worker/source/engine settlement. Unknown не становится release.

Новый `PublicationReceipt` — opaque, privately issued, привязан к конкретным
job/owner/epoch и прежним source/session guards. Это **не resource lease**,
не новый grant, не способ начать generation/speak/микрофон и не глобальный lastJob.
Receipt может пережить подтверждённое освобождение inference: отдельная identity
нужна, чтобы проверить held final, не удерживая busy после physical settlement.

| Часть | Время жизни и завершение |
| --- | --- |
| Operation attempt | Один внешний call; finish только своим worker в finally. |
| Resource lease | До прежних workerDone/close/cleanup barriers; receipt его не продлевает и не освобождает. |
| Stream slot | На job максимум один queued cumulative snapshot плюс один running callback; новый snapshot заменяет только ещё не начавшийся cumulative snapshot. Raw bounds прежние. |
| Terminal slot | Ровно один immutable final либо error; возникает только после physical settlement; delivery или явный discard один раз. |
| Receipt | До ack всех собственных running/queued stream slots и terminal delivery/discard; отмена немедленно отзывает права/ссылки, не выдаёт cleanup success. |

Summary по #92 остаётся final-only: stream slots0. Для прежнего answer streaming
coalescing — явная предлагаемая bounded scheduling semantics, а не доказанная
эквивалентность старого пути. До кода отдельный tester должен сопоставить все старые
обязательные cumulative-stream oracles; противоречие блокирует этот срез, а не тест.
Queued snapshot не содержит authority от operation attempt: main получает отдельный
receipt admission, поэтому занятый operation slot не вызывает self-deadlock.

При normal finish каждый app-owned listener ack выполняется в finally; RuntimeException
и Fatal не удерживают receipt, первичный Throwable и suppressed cleanup сохраняются
по прежнему контракту. Никакой swallow Fatal. Revision R86-03: private permission
не равна publication identity. Matched cancel/source loss немедленно clear/revoke-ит
private payload и queued private delivery; если P92/P06 требует redacted Finished
после physical settlement, sole receipt остаётся OPEN только для него при CLEAR,
через прежние event-specific guards/main beginPublication/depth/finally ack. Новой
receipt/private/resource grant нет. Unsubscribe/old silent-discard исход revoke/close
receipt без callback. Global REQUESTED/COMMITTED до redacted admission требует
discard/ack, listener0; допущенный ранее callback завершается до commit.
После terminal delivery/discard ack ровно один раз, receipt закрывается. Не обещается
физическое стирание immutable String. Запущенный listener выходит сам; watchdog
не выдаёт за него ack. Независимый same-owner rejected B не отзывает A; accepted B
отзывает A по P92. Different-owner B не suppress A. Model delete после physical release
не отменяет уже подготовленную A. Новый process quarantine запрещает её публикацию.

После всех ack receipt удаляется, без истории текста. Его завершение не меняет
lease нового job B и не обходит owner/session/source revoke. При REQUESTED все
queued publications discard без вызова listener; running callback доходит до finally,
commit происходит при depth0. Нельзя объявить quarantine completed при незавершённой lane.

## Конкретные критерии proposal и будущие testcase

Все строки OPEN; это требования к независимому плану, не выполненные тесты.
Исходные восемь AC86 сохраняются, уточнение относится к AC03/04/07.

| ID | Given / When / Then | Независимый testcase / evidence |
| --- | --- | --- |
| RP01 | Preemption после admission перед callback; request на другом потоке. | Pending receipt, допустим callback до commit; после COMMITTED0 новых callback. Literal trace обоих порядков, без предположения «нет yield». |
| RP02 | Callback reentrant request или nested main loop. | Нет deadlock/вложенного callback/ложного commit; depth finally0, затем commit; no user callback под monitor. |
| RP03 | Callback/lane не возвращается. | REQUESTED sticky, новые acquire запрещены, COMMITTED отсутствует, cleanup unknown не объявлен settled. Fake barriers, без native. |
| RP04 | Operation slot занят generation, stream queued; затем worker/close завершаются. | Receipt stream admission не требует второго beginUse; slot bounds; финал только settled. Сравнение старых cumulative oracles обязательно. |
| RP05 | A settled held final, different-owner B start; same-owner accepted/rejected B. | Полные P92/P05 outcomes сохраняются, resource busy не продлён receipt; exact old+new integration oracles. |
| RP06 | Dispatch refused, matched cancel/source loss, unsubscribe, listener throws RuntimeException/Fatal. | Private payload0; CLEAR сохраняет mandatory redacted Finished по P92/P06 через sole OPEN receipt; silent-discard revoke/close; global REQUESTED до admission discard/ack0listener; primary/Fatal preserved. |
| RP07 | Legacy local false/reset, cached gate, MAX allocation, global request/commit. | Исходные AC01/02/05/06 literal tables и old fixtures неизменны, F08 proof conditions прежние. |
| RP08 | Все5 production callers и UI publications сведены к единому протоколу. | Source inventory/lock-order proof, controlled non-native tests, неизменные privacy/consent guards; ни pure proof, ни этот doc не закрывают весь86. |

## Формальное начало и передача

Схема #31 остаётся закрытой: Spec/Plan/Bundle, отдельные roles и exact commit/hashes;
reviewer не автор/архитектор, tester не разработчик. `prepare_spec`→`prepare_checks`
→verified spec_review→`authorize` предшествуют `start`. Default CLI привилегированные
переходы не разрешает; доверенный provider собирает только ROOT. Этот doc не receipt.

Read-only осмотр canonical `process-tools/86` в common git и metadata всех имеющихся
worktrees не обнаружил journal86. Старый STATE86 сообщает precode needs_revision,
no code authorized; это не подтверждение состояния неосмотренного внешнего storage.
ROOT до записи должен проверить настроенный artifact root/actual journal через
принятый #31 API. Нельзя переносить записи #92, делать фиктивное authorize или reset.
Если journal86 существует, актуализировать его по #31 invalidate_documents при
необходимости; если отсутствует, новый корректный цикл начинает ROOT, без выдуманной
прошлой истории. Новая версия S/P и независимое review обязательны в обоих случаях.

Следующий шаг: ROOT оценит одну выбранную архитектуру, writer оформит полный S86vNext
с этими точными API/состояниями, отдельный tester — окончательный P86 и перечисленные
расписания, reviewer примет exact bundle до кода. Нынешний commit — только proposal.
Откат — docs revert; продукт/guards/старые журналы не затронуты. Никакого native/ASR,
моделей, сборки, runtime/CI, публикации или merge этим заданием не выполнено.
