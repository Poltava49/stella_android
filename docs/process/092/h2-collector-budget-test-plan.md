# #92 H2: план проверки бюджета collector

## Версия, роли и границы

Версия0.1 DRAFT. Tester: `search92_semantic_contract`. Writer S: `policy12_writer`.
Вход S: `docs/process/092/h2-collector-budget-draft.md`, commit
`ad110772c68ec12b327d409e2d73c0d33bc44087`, SHA-256
`51151d6000e9aa33ae1fd0c5f7371c1a7e48fc6c0beaaedbd4f23f5963b0fffa`.
Прочитаны tester INSTRUCTIONS.md/TOOLS.md и exact S. Этот план не принимает S и не
разрешает реализацию. Независимый reviewer принимает обе версии до зависимого кода.
Tester не пишет allocator/scheduler/cache или проверяемую реализацию исправления.

Область — host tooling. Candidate Android остаётся `84eb3483`; модель, native, семь
fixtures, prompts, sampling, semantic thresholds, ≤1attempt на случай, ≤7generation
и original1200s envelope неизменны. Все будущие проверки здесь synthetic. Ни реальный
ADB, ни модель, JNI, JVM, установка, сеть, публикация или повтор old H2 не разрешены.
Новые synthetic grant-файлы в TemporaryDirectory являются входами fake boundaries,
а не реальными ROOT permissions. Прежние actual journal/grants/FAIL не открывать для
записи и не передавать исправленному allocator.

## Общая независимая фикстура

Каждый тест имеет новый канонический TemporaryDirectory, отдельный runID и неизменные
входные bytes. Внешние `subprocess.Popen/run`, socket и реальные sleep запрещены
sentinel, кроме явно переданного FakeProcess/runner. Попытка такого вызова — ERROR
фикстуры, не ожидаемый продуктовый RED. Fake runner сохраняет argv, stdin, порядок,
точное число вызовов и возвращает non-UTF8 stdout/stderr/rc/PID при соответствующем
сценарии. Порты подают существующие closed-schema данные; production parsing,
allocator, scheduler, full collector, publisher и unchanged validators не заменяются
вторыми алгоритмами. Допустима подмена внешних IO/process/clock/wait boundaries.

Fake monotonic clock задаёт абсолютное время; fake wait/sleep двигает его без сна.
FakeProcess.poll/wait имеют конечный заранее заданный trace. Любой неожиданный argv,
второй launch, иной PID после identity read, выход за список событий или >конечного
лимита шагов — немедленная ошибка. Timeout не kill/terminate. Host clock сохраняется
монотонным, кроме специально названного отрицательного случая. Финальные bytes
создаются fixture до чтения; реальные device/model данные не используются.

Для count oracle используются literal значения S, независимо от вычислений кода:
preflight15, launch1, identity2, publisher46, baseline132, first-checkpoint18, final24.
Сумма238; остаток18 не разрешает дополнительные действия. Проверять одновременно
raw dispatch trace, phase ledger, intent/result/raw SHA и bounded refusals. Резерв
не считается выполненной командой. Не проверять лишь итоговый self-report счётчика.

## Конкретный RED на старом source

Исходный предмет: immutable V2 `h2_control.py` SHA `42c75ed02d533c252b96ad3cd8f6790c5e0adce4b9c7ffe44b178ff19cae5576`,
`h2_collector.py` SHA `7062128bcaa1a5a1fbee11a0e8a2bf1cd7bda9a95248bdc78923787462352530`.
Actual COMMAND_LIMIT уже сохранён отдельно; следующий RED — самостоятельная fake
регрессия. **Этот документ её не запускал и не утверждает actual synthetic RED.**

RED-01 исполняет настоящий старый Collector.run/call/collect_committed/control.command
с fake runner/launcher/clock. Подготовить валидный synthetic manifest/packet, host
artifact bytes и настоящий closed-schema prefix: cp000 nullable PREPARING, cp001 full
PREPARING, все7 NOT_RUN/attempt0. Fake preflight успешно проходит15 observations.
С момента L до L+600 published anchor неизменен(cp001); ls также показывает только
этот committed prefix. Повторные чтения возвращают те же exact bytes без IO-ошибки.

На L+600 fixture планирует один отдельный publisher, который должен иметь возможность
выполнить неизменные46 observations/mutations через fake remote. Затем fixture может
показать все18 валидных checkpoints/COMPLETED и exit на L+1150; полные final24 команды
успевают до t0+1200 при instant runner. Никакой model computation нет: trace задаёт
только synthetic protocol records. В старом source busy polling раньше L+600 заполняет
все256 реальными fake-runner dispatches; следующий command отказывает COMMAND_LIMIT.
Следует проверять причину, а не только общий exception. Сохранить первый256 raw
receipts и минимальный failure receipt. Failure не является filename collision:
000…255 содержат реальные completed/допустимые absence observations.

Fake finish_invocation.wait после отказа двигает clock к **исходному** deadline1200
и возвращает timeout/UNKNOWN без реального ожидания. Израсходовать весь finite trace
до этого terminal, не прерывать тест после первых50 virtual seconds. Проверить, что
старый кандидат не достиг предусмотренных publisher/final, хотя временной сценарий
им оставлял место. Целевой oracle — отсутствие COMMAND_LIMIT от unchanged polling,
сохранённые46/24 и корректный terminal. На старом source он RED; fixture/schema/PID
ошибка не засчитывается. После исправления тот же сценарий GREEN, без смены oracles,
увеличения cap/deadline и без перестановки publisher раньше ради прохождения.

## Матрица конечных сценариев

Каждый ID ниже обязателен. Параметры перечислены явно; случайная генерация и поиск
«удачного» seed не нужны. AC выполнен только после независимого actual fake-runner
исполнения точной принятой реализации и source-review того же hash.

| ID / AC | Конечный сценарий | Ожидаемый результат |
| --- | --- | --- |
| B01 / CB-01 | Заполнить phase caps обычными публичными claims:15/1/2/46/132/18/24. | Ровно238 возможных dispatches с unique monotonic indices. Global≤256, residue18 unused. Нет direct runner вне ledger. |
| B02 / CB-01 | Для каждой из7 phases отдельно запросить cap+1 после ровно cap допустимых dispatches. | Последний вызов отказан до runner; intent/refusal диагностируется локально. Не берёт protected46/24/unused18. |
| B03 / CB-01 | Два concurrent fake actors на событиях/barriers запрашивают collector/publisher claims; максимум32 interleavings из заранее заданных порядков before/reserve/spawn/after. | Нет duplicate индексов, oversubscription или недетерминированного double dispatch. Global и phase bounds проверены совместно. Нет busy wait/реального сна. |
| B04 / CB-01 | Unknown launch, nonzero и timeout после reservation; затем resume с теми же run/packet/source refs. Отдельно изменить каждый binding. | Consumed slot/attempt не возвращается. Resume восстанавливает реальные reservations, не counter0. Неверный binding отказывает до runner. |
| B05 / CB-01 | В synthetic temp создать old-style exhausted journal256 с полными receipts; отдельно directory без receipt и несовместимый phase ledger. | Отказ до dispatch, без reset/rename/delete/нового namespace. Actual старый H2 journal не используется. |
| B06 / CB-02 | RED-01: весь virtual1200 trace с long unchanged PREPARING и publisher на L+600. | Старый V2 — причинный COMMAND_LIMIT RED; исправленный — своевременный publisher/final без нехватки count, checkpoint poll-read0/1 по одному. |
| B07 / CB-02 | Instant commands, alive process, no early exit. Все offsets0,1,2,4,8,16,30,60…1140; после1140 доdeadline без нового слота. | ≤44polls и≤132baseline dispatches. Точный trace равен допустимым offsets; никакой команды на1s вне списка. |
| B08 / CB-02 | Удержать одну baseline command с началом L+2 до L+17; отдельно preflight задерживает L относительно t0. | Slots4/8/16 пропущены, не catchup burst. Poll clock привязан к фактическому L, envelope — к original t0. |
| B09 / CB-02 | Local approval file появляется/меняется между slots; повторный unchanged PREPARING и pure validations. | Ни одного extra wakeup/read/cp reread/autoapproval; pure hash/history проверки не расходуют command slots. |
| B10 / CB-02 | Host exit до первого slot, между slots и после1140 при remaining>0. | Немедленный reserved final после фактического poll/exit observation; не ждёт следующего scheduled slot. Новый launch0. |
| B11 / CB-03 | Initial run absent; затем cp000, затем cp001; один run read и ls на slot. | Absence завершает slot. First committed checkpoints читаются по одному ровно один раз; полная cached history0…anchor валидируется. |
| B12 / CB-03 | При unchanged anchor001 ls уже показывает cp002 с partial/malformed bytes; затем опубликован полный002. | До публикации002 чтения cp002=0 и ложного malformed refusal нет. После публикации — одно чтение завершённых bytes. |
| B13 / CB-03 | При run anchor001 ls уже содержит002/003; после run read device публикует003. | Текущий poll останавливается на exact001; будущие names не считаются committed. Следующий разрешённый slot читает только новый contiguous prefix до нового raw anchor. |
| B14 / CB-03 | Published raw равен более старому cached index; отдельно gap, anchor не найден, duplicate/out-of-bound checkpoint name, foreign runID. | Немедленный bounded refusal/сохранение evidence. Нет repair/re-read loop, stale cache не PASS. |
| B15 / CB-03 | По отдельности изменить каждый nonnull scalar pin и оба prompt hashes; full PREPARING→nullable rollback; нарушить attempt/order/terminal. | Сохраняются manifest/known-pin и unchanged full-history validators. Любой такой trace запрещён до дальнейшей работы. |
| B16 / CB-03 | До18 committed checkpoints по одному и пакетно, плюс19-й; max anchor17. |≤18first-checkpoint reads;19-й отказывает. Не перебирает все будущие archives ради нахождения удобного anchor. |
| B17 / CB-04 | После long PREPARING actual separate publisher на fake remote, protected reserve ещё46; collector concurrently пытается взять его долю. | Оба Supplier livepin14+14 и все18 unchanged remote steps проходят из своей доли. Collector rejected до вторжения в reserve. Нет второго256 namespace. |
| B18 / CB-04 | Positive publication с exact current digest/new owner/capability; отдельно destination/symlink/owner/digest negatives, source/serial mismatch, consumed operation. | Сохраняются source-bound guards, exact65 bytes/inode/exclusive intents. Ни одного autoapproval/retry/START/extra instrumentation. Отрицательные случаи не «успешная публикация». |
| B19 / CB-04 | Каждая из46 publisher steps отдельно nonzero/timeout/unknown; две отдельно granted identity reads success и bad PID/UID/starttime. | После первого отказа dependent dispatch0, резерв не используется для повтора. Identity обязательна, host ADB PID её не заменяет. Все raw diagnostics сохранены. |
| B20 / CB-05 | Host exit с terminal COMPLETED и18 archives, достаточноremaining для instant final. | Final читает run/list/collection1+1+1, каждый cp один раз, modelstat/SHA/process3:≤24. Known cached bytes сравниваются, не заменяются ссылкой на старый PASS. |
| B21 / CB-05 | В final cached checkpoint изменён только whitespace при валидном том же JSON; отдельно удаление, gap, changed digest/state/count/pins collection. | Byte comparison выявляет изменение. FAIL/UNKNOWN; final не пропущен ради238. Сырые новые command receipts сохраняются, совпадающий checkpoint artifact не дублируется. |
| B22 / CB-05 | Exit на deadline−epsilon, каждая final command занимает1s; отдельно exit ровнона/послеdeadline и process всё ещё alive. | Недостаток времени — UNKNOWN/incomplete evidence. Нет device command после original deadline/продления/cleanupPASS по process absence. Count238 не превращается в time guarantee. |
| B23 / CB-05 | Каждый operation timeout capped20/remaining; bad/rollback clock, stopped monitor, save failure до spawn/после spawn и fatal Error. | Нет kill/relaunch/reset. Pre-spawn ошибка не dispatch; неизвестный post-spawn остаётся consumed/UNKNOWN с сохранёнными первичными bytes/error identity где применимо. Первый diagnostic сохраняется до finite host wait, не через1200s. |
| B24 / CB-06 | Source diff + static inventory argv/allocators/pins, exact old source archives и accepted prior tests. | Только согласованные tooling/test files; unchanged Android/model/fixtures/prompts/Q7 validators/7case oracles. Новые allocator/glue pins требуют repin и нового ROOT grant; старые consumed grants не оживают. |

## Count oracle и время

B01/B17/B20 независимо разворачивают список actual dispatched argv. Publisher46 —
28livepin(2×14) плюс18remote:2+1+3+3+2+7. Final24 —3+18+3. Sole launch1 и identity2
включены в общий ledger; raw invocation receipt не делает launch бесплатным. Проверка
phase/global reservation выполняется до spawn. Count-only proofs никогда не принимают
пропуск legacy safety checks, batching новых shell actions или скрытый второй journal.

B22 — обязательный контрпример time guarantee: свободные count slots не дают времени
на24final observations при exit около1200s. Ожидается честный incomplete/UNKNOWN. Не
менять domain/runtime/deadline, не требовать «достаточно remaining» для старого валидного
входа и не засчитывать этот случай как semantic/native PASS.

## Evidence и порядок передачи

1. До кода — reviewer exact S/P. После source grant — отдельные исполняемые fixtures,
   затем причинный RED старого source, сохранённый один раз. План не является RED.
2. После fix — тот же RED-01 GREEN и B01…B24 с конечными параметрами. Сохранить actual
   source/test hashes, argv trace, raw/result/intent SHA, phase counts, virtual trace,
   elapsed host time и запрет внешних вызовов. Пропущенный шаг остаётся OPEN.
3. Проверить применимость уже принятых parser/command/publisher/manifest tests к новым
   pins. Изменённые composition boundaries проверить независимо; успешные достаточные
   неизменные проверки повторно ради отчёта не выполнять.
4. Independent reviewer принимает exact implementation/test/evidence hashes; ROOT
   связывает новые source pins/permission. Этот host-only PASS не разрешает новый H2
   опыт, retry прежнего publisher, Android/model operation или semantic acceptance.

В этом коммите только план. Все CB-01…CB-06 OPEN до actual synthetic проверок и
независимого review. Первичный H2 FAIL и reconciliation сохраняются отдельно.
