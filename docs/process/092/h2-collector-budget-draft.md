# #92 H2: ограниченный бюджет host collector

## Назначение и версии

Версия0.1 **DRAFT, НЕ ПРИНЯТО, NO CODE / BUILD / DEVICE / MODEL GRANT**. Задача [#92](https://github.com/Poltava49/stella_android/issues/92); база candidate `84eb34832a0501450cb00b38fe795659b4f5f9b7`. Writer/архитектор `policy12_writer`; отдельные tester/reviewer назначаются ROOT. Прочитаны writer INSTRUCTIONS/TOOLS и actual source, helper не импортировался. Независимые S/P review и отдельный source grant предшествуют исправлению tooling.

Input `/private/tmp/92-h2-publication-command-limit-diagnosis.json`, SHA-256 `1bec686e4e9f9d6d281215eb4aa987debeb510bc67e15e1b13f98b98e85d1bc6`. Это один сохранённый actual FAIL:256слотов000..255 за58.89s, preflight15+poll241; прежние checkpoints000/001 перечитывались48/47раз. Publisher отказал на первом live HEAD до remote effect по source ordering; **текущее remote состояние не наблюдалось**. Consumed publication attempt не восстанавливается этим документом.

Read-only source pins каталога `/private/tmp/samantha92-h2-operational-84eb3483-v2-pins`: `h2_control.py` SHA `42c75ed02d533c252b96ad3cd8f6790c5e0adce4b9c7ffe44b178ff19cae5576`; `h2_collector.py` SHA `7062128bcaa1a5a1fbee11a0e8a2bf1cd7bda9a95248bdc78923787462352530`; `h2_publish.py` SHA `3556b73468e8754976f4d577c07985d3b1d3e0362798cd27e67d46f580b901de`. Неизменяемый publish алгоритм `tools/quality/q7_approval.py` из q7-approval worktree SHA `990667a90260e355b6fc65ac8bd5dee40a2aa3754965dcffa60c236053e013c7`.

## Цель и неизменные ограничения

Исправить исчерпание command journal повторными observations, сохранив максимум256 **фактически dispatched операционных команд**, один первоначальный1200s envelope, одну instrumentation invocation, Q01→Q07/≤1attempt/≤7generation, все прежние livepins/history/identity/approval/semantic thresholds. Model/runtime/provider/prompt/fixtures/native limits не меняются. Нет warmup/retry/repair/bestof, нового runID ради обхода, удаления/сжатия/переименования старого journal, reset или второго publisher attempt.

Этот DRAFT — изменение host tooling, не Android/Q7 schema и не новый опыт. Старые FAIL/consumed grants/raw receipts остаются immutable. Он не разрешает присоединить новый allocator к исчерпанному actual journal, продолжить неизвестный device state или повторить publication. ROOT отдельно решает дальнейший опыт/сверку и выдаёт exact permissions после independent review новых pins; прежний generation budget этим S не пополняется.

## Контракт

### Единый allocator и защищённые доли

Все операционные subprocess dispatches collector/publisher/live-identity/launch учитываются в **одном** current-run journal `<work>/commands` с исходным cap256. Нельзя получить второй256 через `publisher-commands`, иной namespace/helper, direct subprocess/ADB вне allocator или batching дополнительных проверок внутри нового shell-script. Существующие неизменные publish shell operations сохраняются; count unit — actual raw command/dispatch, как в исходном command wrapper. Одна instrumentation launch также резервируется/связывается с её существующим raw invocation receipt; не считается бесплатной. Pure in-process validation/hash/чтение уже сохранённого host evidence не запускает операционный subprocess и не расходует слот.

Перед dispatch atomic exclusive reservation учитывает **одновременно** global count и cap соответствующей phase. Collector и separate publisher используют тот же allocator/journal/run binding; concurrent claims не получают один индекс. Общие фактические command indices монотонны/уникальны, без reuse; резерв бюджета не создаёт фиктивные выполненные команды. Intent/result/raw stdout/stderr/SHA/PID/rc/timeout сохраняются по прежнему контракту до отказа. UNKNOWN launch/timeout расходует попытку, не освобождает budget. При неожиданном расходе/phase overflow отказ **до** dispatch; отказ сразу сохраняет локальный diagnostic receipt без private error text, не ждёт конца1200s ради первого сообщения об ошибке.

Phase accounting ссылается на original collector intent/runID/packet/source hashes; resume перечитывает immutable reservation evidence, не начинает счётчик с нуля. Clock/deadline и grants не берутся из произвольного CLI boolean. Новые allocator/glue pins и repinned packet/review/grants нужны до любого будущего launch. Raw receipt schema и validator/checkpoint/approval65-byte protocol не ослабляются.

| Phase | Max actual commands | Source-bound derivation |
| --- | ---: | --- |
| Preflight | 15 | verify_live_pins14 + own remote-run absence1. |
| Sole instrumentation launch | 1 | source-bound original launch_once dispatch. |
| Live own Android identity | 2 | Один ps PID/UID/name и один run-as /proc/SAMEPID/stat; exact existing mandatory plan. |
| ROOT publisher | **46 protected** | Два Supplier.expected_pins:2×14=28; unchanged guarded publication18remote commands. Collector не расходует эту долю даже пока approval задержан. |
| Scheduled poll baseline | 132 | ≤44slots×≤3commands(run.json existence/read + directory list). |
| First checkpoint reads | 18 | Каждый newly committed checkpoint читается в poll не более одного раза, всего≤18. |
| Final reconciliation | **24 protected** | Terminal run.json+directory list+collection.json=3, полная byte revalidation≤18checkpoints, postrun modelstat+SHA+process observation3. |
| Неиспользуемый остаток | 18 | Не даёт retry/добавочных polls/нового grant; может остаться полностью unused. |

Итого scheduled максимум **15+1+2+46+132+18+24=238≤256**. Защищённые46+24 не перераспределяются на poll. Это верхняя граница, не требование dispatch всех238; earlyfailure потребляет префикс. Исходный checkpoint bound18 подтверждается Q7 source: initial PREPARING +full PREPARING +RUNNING +2×7case transitions +terminal =18. Изменение writer/Q7/publisher source, extra required command или checkpoint count требует нового доказанного bound до source/run grant.

Unchanged publisher18: initial regular run read2; absence approval/START1; write+regular read owner3; write+regular read pending3; final regular run read2; guarded move7 (regular owner2+regular pending2+inodebefore1+MOVE1+inodeafter1). Не убирать ни одно из28livepin/18publication checks, capability negatives, owner/digest/inode/exclusive intents. Отдельные ROOT identity reads входят в2, а не скрываются в «ручной приёмке».

### Конечное расписание без busy polling

`t0`/`deadline=t0+1200s` — **original collector start/deadline**, до preflight, сохранённые в immutable collector.intent. Вся instrumentation/publisher/final/wait деятельность использует тот же deadline; resume не продлевает его. Для ordinary observed команд timeout остаётся≤min(20s,remaining), не новый20s envelope; единственная instrumentation invocation/finish_wait сохраняет original deadline, а не обрывается на20s.

Пусть `L` — фактический момент dispatch единственной instrumentation. Разрешены poll slots только `L+{0,1,2,4,8,16,30}` и `L+60,L+90,…,L+1140`:7+37=44. Slot за original deadline пропускается. В busy command loop нет catchup burst: если предыдущая операция пересекла следующий slot, missed slots пропускаются, не исполняются подряд. Если host process уже exited, немедленно перейти в reserved final, не ждать следующего slot. Никаких дополнительных wakeups/reads при изменении видимости local approval файла или истечении1s; повторное unchanged PREPARING само по себе команд не добавляет.

В одном poll: (1) прежний scoped run.json existence test; absence — конец slot; (2) если есть, read current run.json; (3) list own run directory. Обе последние операции выполняются не более одного раза за slot. Проверяются own runID, строгая схема, bound/name grammar и непрерывность имён; все существующие manifest/prompt/native/model/APK/source bindings сохраняются. Дополнительные reads разрешены только для **новых checkpoints до текущего published anchor**, в общей доле18.

### Immutable checkpoints и continuous history

Host держит immutable cache `checkpoint-name→exact raw bytes/SHA/own receipt`, highest **committed** index и current published run digest. Это cache подтверждённых device archives, не восстановление произвольного состояния. На каждом новом raw run проверяется original runID, retained pins и прежние structural rules. Ни один known pin не становится null/другим; source-bound nullable PREPARING rules не ослабляются.

Если run bytes равны highest committed cached checkpoint, повторно cp000/001 не читать и не писать. Если опубликованный raw соответствует более старому cached index — rollback/refusal. Иначе читать новые contiguous имена по порядку начиная с highest+1, пока exact raw==current published run; сохранять каждое имя один раз и остановиться на anchor. Полный cached prefix0..anchor заново проверяется **pure** unchanged validate_checkpoints и validate_run, включая attempts/order/terminal/no-resume/pins; новая history не сводится к latest snapshot.

Критическая source race: Q7 создаёт archive до записи/fsync и только затем меняет run.json. Поэтому **не читать все видимые будущие names безусловно**: имя после published anchor может ещё записываться. Оно не является committed только по ls. Его не принимать/копировать/reject как malformed до публикации соответствующего anchor. Для unchanged anchor дальнейшие visible files не дают extra read; никакого assumption «ls existence=готовый immutable файл». Если matching anchor среди соответствующего prefix не найден/имеется gap/hash/schema contradiction — stop collection, без repair/re-read попыток.

Full PREPARING exposing происходит один раз после валидного cached prefix/fullmanifest/attempts0. SHA этого exact raw сохраняется для отдельного live reviewer+ROOT publisher. Cached bytes не заменяют publisher fresh remote-run rechecks и его два full livepin observations. Missing/foreign/stale PID/UID/starttime не разрешаются сохранённым host ADB PID. Existing2identity reads и source-bound capability evidence остаются обязательными.

### Reserved final и честные ошибки

Только после фактического собственного host process exit и пока remaining>0 final читает terminal run.json/list/collection, **каждый final checkpoint один раз**. Для ранее cached сравнивает raw bytes/SHA byte-for-byte; для новых сохраняет их как first proof. Это отдельная финальная revalidation, не повторяющийся poll. Финальный полный contiguous prefix≤18 обязан совпасть с terminal run и collection count/digest/state/pins, unchanged strict validators; прежние raw-final hashes/7case oracle встроены в эти bytes и проверяются как раньше. Postrun model bytes/SHA+process observation3 сохраняются; отсутствие процесса не объявляется physical cleanup proof.

Final не создаёт duplicate checkpoint artifacts при совпадающих bytes: повторные реальные command receipts/raw сохраняются обязательно, checkpoint cache ссылки переиспользуются. Changed/deleted/gapped checkpoint/unknownterminal/collection mismatch даёт FAIL/UNKNOWN, не PASS из старого cache. Не пропускать final байтовую сверку ради238 или завершения отчёта. Collector failure до final не расходует его долю на diagnostic retry; finally может сделать прежний finite wait/raw host capture только в original envelope, без kill/relaunch/ADB-after-deadline.

**Command reserve — не обещание времени успеха.** 7native calls могут занять≤7×120s, а approval/ADB могут задержаться. Контрпример времени: host exit непосредственно перед1200s не оставляет времени24командам; нельзя гарантировать complete final для всех допустимых schedules без изменения исходного envelope. Тогда немедленный UNKNOWN/неполное evidence, без продления и без ложного quality/settlement PASS. Сама count-модель238 математически помещается в256; time insufficiency не исправляется большим command budget. Host-only окончательная запись уже собранного evidence после deadline не разрешает новую device/operational command и не изображает более раннюю observation.

## Критерии приёмки до runtime

| AC | Контракт и проверка отдельного tester/reviewer |
| --- | --- |
| CB-01 | Synthetic command ledger доказывает общий≤256, scheduled≤238, phase caps, protected46/24, concurrent collector/publisher/no duplicate indices/resume counters/unknown consumes before dispatch. Исчерпанный old256 journal не переиспользуется. |
| CB-02 | Fake monotonic clock+runner: ровно≤44fixed slots, missed slots skip, long unchanged PREPARING не перечитывает cp000/001, ни один путь не busy-poll/не добавляет1scommands. Exact source preflight15/publish46/identity2/final24 mapping проверен независимо. |
| CB-03 | Late new checkpoints, initialabsence, archive-before-publish partialwriting, ls ahead pointer, oldpointerrollback/gap/changedbytes/pins дают правильное bounded чтение/refusal; pure full cachedhistory проверяется каждый poll, final byteproof не пропускается. |
| CB-04 | Synthetic separatepublisher подтверждает оба full14livepins/18remote steps/65bytes/owner/inode/exclusive source-bound capability; отказ/UNKNOWN никогда retry/autoapproval; retained shared budget не блокирует допустимую публикацию после long preparing только из-за повторных polls. |
| CB-05 | Hostexit early/late, final missing/mismatch, commandtimeout/envelopeexpiry/savefailure сохраняют raw diagnostics и честный UNKNOWN/FAIL, без kill/relaunch/deadline reset/physicalreleaseclaim. Отсутствие time guarantee продемонстрировано отдельным finite schedule, не скрыто новым requires. |
| CB-06 | Diff только tooling allocator/scheduler/cache/routes/reservations и tests, exact source pins repinned до будущей авторизации; Android/candidate84eb/model/fixtures/prompt/7case budgets/validators/semantic thresholds неизменны. Independent S/P review, synthetic implementation review/tests обязательны до какого-либо отдельного live grant. |

Ни один AC не выполнен этим текстом. Tester даёт конечные fake-runner/clock fixtures и ожидаемые commands до кода; независимый reviewer принимает exact S/P, не writer. Model/ADB/live checkpoints не нужны для synthetic protocol acceptance и этим DRAFT не разрешаются. Если actual неизменные обязанности потребуют>238, update proof; если>256 — предъявить полный counterexample и оставить blocker, не batch/skip/rename budget.

## Откат и передача

Rollback tooling не возобновляет consumed operation и не меняет Android artifacts. Не трогать прежний journal/raw failure; новый candidate/source/grants не принимаются автоматически. При неопределённом состоянии ROOT отдельно задаёт bounded read-only reconciliation; здесь такого grant нет. Source/checks/diff/commit передаются tester, затем reviewer. Производственный semantic FAIL #92 и hardwareOPEN сохраняются независимо от будущего synthetic collector PASS.
