# S92/P92: seam settled summary final delivery — v1.0

## Статус и точные входы

**DRAFT_FOR_PRECODE_REVIEW; code/build/runtime/eval budget NONE.**
Writer `unified89_writer` прочитал AGENTS.md и technical-writer INSTRUCTIONS/TOOLS.
ROOT — архитектор/интегратор; tester/reviewer независимы от implementation.
Source-read база `64730489eaceee40089e0d75563e736d9524ec73` содержит A/B+QA,
но не C. C отдельно committed `610bbd3fb81d5a80b0108f129e7a7f9e2d18805e`
под прежним grant. Это append-only дополнение не утверждает, что прежний код
был написан после этой дельты. S/P исходные bytes не меняются:

| Вход | SHA-256 |
| --- | --- |
| [S92v1.1](../../specs/092-grounded-search-summary.md) | `ed0ca81b8ba8b0b7907756ee3209ce3ad127b62787eadbfb395865428ece4571` |
| [P92v1.1](test-plan.md) | `d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd` |

Architecture review CENTRAL `92-summary-enqueue-seam-architecture-review.json`,
SHA-256 `bbbef9ad2916efecb80cc41f16f86c284dda4abfcd1ca6e3ec192b6e4131d92e`,
требует supplement/precode. Выбор ROOT ниже уже этого review proposal:
receiver не заменяет enqueue, а вызывается существующим posted main wrapper.

## Контрпример и единственное изменение границы

P07 требует реальный Fatal из final listener. Сейчас private `main.post` не даёт
безопасно перехватить Fatal снаружи production delivery без падения процесса.
Process crash, global exception handler, reflection и off-main delivery запрещены.
Нельзя прямо заменить post на constructor callback под settlement/inference lock:
inline receiver мог бы вызвать listener под lock и нарушить прежний контракт.

Разрешаемый будущий internal optional constructor parameter:
`summaryFinalDeliveryReceiver: ((Runnable) -> Unit)? = null`.
Применяется **только к settled summary FINAL**, не к streaming/progress/deadlines.
Создаётся точный production `Runnable { checkMain; deliverSummary(request) }`.
Существующий `main.post` планирует wrapper; не заменять его вызовом receiver.
Только когда wrapper позже исполняется на actual main **вне coordinator/inference
locks**, он вызывает receiver(actualRunnable), либо при null actualRunnable.run().
Wrapper не держит эти locks и не вызывает receiver из synchronized секции;
внутренние прежние проверки/короткие lock-секции deliverSummary сохраняются.
CheckMain относится к новому final Runnable; старые public API requires не усиливать.
Default null сохраняет прежний dispatch/delivery, кроме wrapper/checkMain.
Существующие constructor callers, omitted default и signatures остальных API
сохраняются. Нет изменения guards/admission/model/native/physical ownership.

## Receiver, ошибки и владение

Тестовый receiver хранит **тот же actualRunnable** в собственной очереди.
Тест вызывает его внутри existing webMain/runOnMainSync: try actualRunnable.run(),
catch только ожидаемого Fatal по identity. Catch находится снаружи Runnable,
но всё ещё на actual main. Не surrogate runnable/копия delivery/worker-thread.
Ticket/current owner/epoch/access/phase/final latch и actual settlement остаются.
Double run/stale/unsubscribed/superseded Runnable не вызывает listener повторно.

Если receiver бросает Throwable до actual delivery, wrapper под existing lock
withdraws **только этот же still-current request в SettledUndelivered**:
закрывает local content flag и стирает owned pending bytes. Global epochs, чужие
request/job/status/new owner не меняются. Тот же исходный Throwable выходит наружу
после cleanup; без retry/fallback/обещания callback и без masking исходной ошибки.
Если receiver inline вызвал actualRunnable и final listener бросил Fatal,
request уже Delivered: wrapper не переписывает результат и не маскирует Fatal;
новый job, созданный listener reentry, не затрагивается. Если receiver сначала
поставил R в свою очередь, затем бросил, withdrawn R при позднем run просто drops.
Для stale/non-current/уже Delivered/Withdrawn request нового withdrawal нет.

G01: receiver throw-before/queue-then-throw выходят из private posted wrapper
в Looper, а тест получает только actualRunnable. Их wrapper exception identity,
matched-current withdrawal, inline Fatal unwind без masking/переписывания Delivered,
late queued R drop и отсутствие чужих изменений
проверяются **SOURCE-only proof** точных ветвей/lock/cleanup paths. Не заявлять
для этих paths runtime PASS и не добавлять port/global handler/process crash.
Исходный P07 **реальный listener Fatal** внутри captured actualRunnable остаётся
обязательной runtime-проверкой с catch снаружи R на main; source audit её не заменяет.

Private source/owned bytes не раскрываются receiver/listener и не становятся
caller-owned. `finally { owned.fill(0) }` остаётся source proof, если безопасного
реального observer нет; caught Fatal не доказывает runtime wipe. Нет обещания
физического стирания immutable String. Тест cleanup после unsubscribe очищает
каждый captured Runnable из своей очереди, даже после primary failure; cleanup
не маскирует primary error. Очередь не доказательство physical release/cleanup.

## Supplemental acceptance: прежние 8 AC и P07 остаются обязательны

| Ссылка | Обязательная независимая проверка после grant |
| --- | --- |
| AC-03/P07 | Exact production R на main: RuntimeException listener без retry; настоящий Fatal identity ловится снаружи R, final latch one-shot; repeated R callback0. Wipe paths отдельно source-audit. |
| AC-03/04/P05–P10 | Runtime: held R + stale/unsubscribe/supersede/cancel сохраняют старые outcomes; actual listener Fatal/reentry сохраняет Delivered/новый job. SOURCE-only G01: receiver throw-before/queue-then-throw withdraws только same current settled request; wrapper identity/no masking/late R drop без runtime PASS claim. |
| AC-03/08 | Source audit: receiver only posted-main/outside locks; default/null и остальные stream/progress/deadline paths неизменны. Реальные controlled coordinator/host fixtures через ui-check, не assemble-only. |

Это уточнение тестируемости P07, не новые AC и не ослабление literal P07 oracle.
Нужны independent plan extension и review exact supplement pins; ROOT затем
formal invalidate/reaccept/reauthorize, сохраняя journal/history/старые отказы.
Первый DEPENDENT seam implementation commit должен следовать принятой дельте.
Документ сам не выдаёт grant; Q7/hardware/live обязательства остаются OPEN.
Откат будущего seam — обычный revert slice без reset/удаления данных/доказательств.
