# Независимый план: ограниченная диагностика голосового runtime-теста

Задача: #42. Версия: v1, проект ДО КОДА. Все проверки ниже — НЕ ПРОВЕРЕНО.
Тестировщик: process_tester, отдельно от разработчика diagnostic helper и runtime-теста.
Исходная база: 32d60736315ada0f5eee6d669b5b7e1c1a15cbec (M), target integration/android-process.
Дерево M равно 15f2586c18435088f905854135f8a84f91c7d0bc, но результат CI не наследуется.
Спецификация: docs/specs/042-runtime-diagnostics.md v2, точные draft bytes
SHA-256 88799709bb7c85ec48bd65cfc2348e3414e8cf7f80f516065b553a76b6cfca24.
Канонический план: docs/process/042/test-plan.md. Полный doccommit SHA обоих
документов фиксирует интегратор до кода; изменение spec требует пересверки плана.
Прочитаны AGENTS.md, фактические agents/tester/INSTRUCTIONS.md и agents/tester/TOOLS.md
в samantha-android-process-worktree (пути найдены rg --files agents), шаблон плана.
Источник причинного анализа: независимый tester-отчёт об отказе #39 в private Git artifacts.
Независимый reviewer должен принять точные spec+plan до реализации; автор плана
не принимает ни свой план, ни реализацию единолично. Сейчас разрешён только проект плана.

## Что план доказывает

Разделить факт исходного wait, состояние production session/callback и геометрию UI.
Исторический run51779763334: 103/1 failure, исходный 45000ms UiDevice oracle не
достигнут; production callback/Vosk/layout причина неизвестна. Passing51776183997
на том же дереве её не устанавливает. Диагностический PASS означает соответствие
наблюдения контракту, а не исправление приложения, flaky diagnosis или закрытие #39.
#39 wholeAC08 и код #40 остаются BLOCKED. Аппаратные AC ASUS/наушники открыты.

Никакой код, тест, CI, SDK/эмулятор или телефон в рамках подготовки плана не запускался.
Ниже — будущие воспроизводимые проверки после независимого принятия документов.

## Фазы и критерий решения

| Фаза | Обязательное доказательство | Допустимое решение |
| --- | --- | --- |
| Docs | exact spec+plan, independent next_scope_review | Только затем код |
| Candidate | AC-01..AC-07, original runtime PASS и полный exact CI | TESTING_PASS/accepted только при всех обязательных PASS |
| Неуспешная диагностическая попытка | сохранить первичный Throwable и snapshots даже если они полезны | Candidate не принят; blocked, причина отдельно расследуется |
| Postintegration | AC-08: реальный merge в integration/android-process и отдельный dispatch точного mergeSHA | Отдельный postintegrationreport; не main_ci и не integrated #31 |
| Исторический дефект | отдельное доказательство причины и принятое разрешение отказа #39 | Этот план его не даёт; #40 не разрешает |

AC-08 отсутствует как обещание выполненного merge в candidate bundle. Whole AC-08 и
вся diagnostic-задача открыты до postintegration. Нужен прежний parent/tree/ref/CI
порядок без самозависимости. Изменённый candidateSHA требует новых проверок/review/CI.

## Будущие команды и среда

Из выделенного worktree записать `git rev-parse HEAD`, `git status --porcelain`,
`git diff --name-status 32d60736315ada0f5eee6d669b5b7e1c1a15cbec HEAD`.
Должны меняться только принятые документы, VoiceQuestionRuntimeTest.kt и минимальные
helper/tests в androidTest. Production, app/core sources вне разрешённого теста,
assets, зависимости, ресурсы, разрешения, версии, workflow/Make и таймауты — без diff.
Сверить точные байты исходного oracle/всех прежних assertions, а не только их число.

После codefreeze: один локальный `make check`, один `make android-check` по очереди
при отсутствии другого тяжёлого прогона; exit0, все обязательные тесты без skips,
прежние Python/Android/lint/coverage/audit gates без ослабления. Число новых reporter
тестов N фиксируется по реальному инвентарю перед запуском. Полный emulator suite
содержит все прежние 103 testcase IDs + новые N, все 25 прежних PNG. Не выдавать
`103+N` за заранее известное число и не заменять пропавший case новым одноимённым.

До вызова CI получить exact approved SHA, текущий head/base, разрешение интегратора
на единственную диагностическую candidate-попытку, список прежних run и решение о
конкретном пробеле наблюдения. Использовать неизменённый существующий workflow.
Не выполнять rerun; читать run/jobs/logs/XML/artifact из фактической попытки.
Команды polling/download интегратор фиксирует по выбранному runID; до назначения
runID нет разрешения запускать произвольный dispatch. Доказательства сохранять вне
candidate SHA в назначенном Git artifact path, без секретов и без переписывания RED.

## Матрица независимых проверок

Все строки имеют статус НЕ ПРОВЕРЕНО, включая предполагаемые детерминированные тесты.
Fake dispatcher/clock/sink/observer применяются только к test-only reporter и безопасным
синтетическим полям; исходный real runtime case не получает fake decoder/session.
Точные имена будущих тестов и API helper определяет принятый минимальный design;
ожидания и границы ниже не меняются под реализацию.

| AC | CASE и воспроизведение | Ожидаемый результат и доказательство |
| --- | --- | --- |
| AC-01 | KEEP01: независимый diff и baseline inventory | Только разрешённые test/doc paths; все исходные assertions и порядок semantic boundaries сохранены |
| AC-01 | KEEP02: проверить исходный UiDevice.wait selector resource voice_question_input/nonblank TEXT, ровно 45000ms, затем исходный assert | Результат исходного wait используется неизменным один раз. Прямой view/counter не заменяет oracle; false падает даже при nonblank direct view |
| AC-01 | KEEP03: real WAV/Vosk/coordinator/showProposal, edit→explicit ask→real Qwen/JNI; decode30s/test300s/Qwen120s; guards/cancel/owner | Нет fake runtime, sleeps/retries/второго decode/wait/новой прокрутки, tick/canPresent из reporter, ослабления cancellation или скрытия ошибок |
| AC-02 | SNAP01: controlled wait=true и wait=false, зафиксировать trace event order; затем late assertion failure | review_wait попытка сразу после wait до исходного assert: outcome=pass только при original wait=true, fail при false. test_exit до scenario.close и внешнего cleanup: normal body→pass, исходный Throwable→fail. setup/ненаблюдаемое→unknown; это не итог suite/rootcause |
| AC-02 | SNAP02: callback entered/exited trace: normal, original showProposal throws, snapshot-reader throws | entered перед исходным вызовом, exited в finally; ровно один showProposal; исходное callback exception не проглатывается; reporter не вызывает callback |
| AC-02 | SNAP03: два разных session references/token association и свежие counters двух case | Snapshot относится к удержанному owner реального reserve/bind/decode. Same reference=true, foreign=false; отсутствующая session_present=false, ненаблюдаемая association=null; owner token не публикуется. Между case нет накопления |
| AC-02 | SNAP04: setup fails до scenario/session; partial setup после scenario до session; success/full failure | Не более 3 записей/case; setup запись unavailable не притворяется activity snapshot. Если scenario жив, finally пытается test_exit. Места наблюдения не переносятся за cleanup |
| AC-03 | FAIL01: original AssertionError A и RuntimeException B; observer/main/sink/serializer бросают отдельный E | Исходный A/B по identity остаётся первичным; reporter E не заменяет, не поглощает и не превращает fail в pass. При отсутствии исходной ошибки reporter не бросает E в callback/test |
| AC-03 | FAIL02: controlled main dispatcher выполняет sample сейчас, не выполняет до budget, выполняет запоздало после timeout/close | Одна попытка ≤2000ms общего budget; non-view часть доступна, sample/diagnostic_error отражают unavailable/timeout, view поля null по закрытой схеме; поздний task не читает Activity. Нет второго ожидания, idle wait, barrier, production lock |
| AC-03 | FAIL03: отмена test-local task на close; view accessor считает чтения; sink/read failure в обоих snapshot points | Чтения только main thread и только до разрешённой живой границы; pending task отменён; no view writes/scroll/requests/permissions callback. Original operation не перезапускается |
| AC-03 | FAIL04: original wait=false при completed session, callback_entered/exited=1, nonblank=true | Исходный assertion всё равно FAIL и review_wait.outcome=fail независимо от completed/nonblank/counters. test_exit с этим Throwable→fail; setup/ненаблюдаемое→unknown. Никакой outcome не означает suite PASS или установленную historicalcause; synthetic test не causal runtime reproduction |
| AC-04 | SAFE01: независимый JSON parser/type oracle и static audit типизированного DTO/serializer | DTO принимает только enums/bounded primitives/null; нет API String/Map/Any/Throwable/View/Session/buffers. Все закрытые ключи ровно один раз, фиксированный tag SamanthaVoiceRuntimeDiag, schema_version1/case constant; нет arrays/nested objects/extra keys |
| AC-04 | SAFE02: synthetic view/exception observer с sentinel text/path/message; formatter получает только разрешённые typed metadata | Ни sentinel, его length/hash, raw buffer, путь, message/stack или token не содержатся в любом diagnostic value/log. Проверяется точный tag output, включая fallback; тест не логирует сам sentinel |
| AC-04 | SAFE03: numeric boundaries: counters0/1000/1001/negative; dimensions0/16384/outside; coords−65536/65536/outside; finite font0.1/10/NaN/Inf/outside; elapsed0/300000/outside; PID | Saturation counters; invalid geometry→null/partial, unknown enum не toString; font≤2decimals, finite; времена ограничены, positive PID. Неизвестное не заменяется false/0/success |
| AC-04 | SAFE04: worst-size JSON UTF-8 bytes incl multibyte sentinel; serialization throws; repeated snapshot invocations | Каждая запись≤2048bytes, всего≤6144bytes и≤3 records/case. Bounded fallback diagnostic_error имеет только closed enum, без exception payload. Sink не вызывает рекурсивный reporter/retry |
| AC-05 | RUN01: full unchanged CI on exact candidate; inspect XML IDs/status and original real runtime body; baseline PNG inventory | Все прежние103+N tests,0fail/0error/0skip и25PNG. Real Vosk/review/edited prompt/Qwen native result/wipe/release/zerohandles before confirm/single session/no memory all выполняются. Не только reporter tests |
| AC-05 | RUN02: собрать реальные фиксированные-tag records данного pid/case/time; сопоставить points с XML | Обязательные review_wait/test_exit доступны до cleanup, bounded safe schema, удержанный session/counters. Разные snapshots последовательные, не объявляются атомарной картиной. Incomplete mandatory snapshot оставляет AC open |
| AC-06 | AUDIT01: actual prior RED, причинные отчёты, pre-run approval, workflow run list/SHA/attempt | Исходные51779763334 и51776183997 сохранены; одна новая обоснованная candidate попытка, не blind rerun. Первый новый failure сохранён полностью. Нет подмены его поздним GREEN |
| AC-06 | AUDIT02: прочитать итоговое заключение при новом PASS и при FAIL | PASS характеризует новый run, не historical rootcause/productionfix; FAIL не принимается даже при полезном snapshot. Дальнейший run требует нового causal обоснования и отдельного решения |
| AC-07 | FINAL01: tester/reviewer decision+CI metadata exact SHA, clean/source scope, trusted pins/provider | Тот же approved candidate head/base, все AC-01..07 закрыты фактическими доказательствами, CI successful completed; непроверенное не PASS. Role field не считается аутентификацией reviewer |
| AC-07 | FINAL02: отрицательная сверка failed CI/original assertion, unknown snapshot, stale SHA или открытый review blocker | Candidate не accepted, merge не выполняется; blocked. Диагностическая полезность не отменяет gates |
| AC-08 | POST01: после разрешённого merge проверить API/Git actual parents/tree/ref, точный workflow_dispatch event/branch/mergeSHA | Правильная integration ветка, tree соответствует принятому candidate; никаких claims main/push/main_ci/integrated. До merge эта проверка НЕ ПРОВЕРЕНО |
| AC-08 | POST02: отдельный postmerge run, logs/XML/points/privacy, исходные oracle и screenshots inventory; compare exact artifacts | Успешный обязательный postmerge CI нового SHA и полный postintegrationreport; сравнение image hashes не называется личным просмотром новых PNG. Новый отказ сохраняется, wholeAC-08 остаётся open |
| AC-08 | POST03: issue39/40/journal и rollback review | Diagnostic PASS сам не закрывает39 и не разрешает40. Accepted-only journal; #31integrate не ослаблен. Откат новый revert диагностики с review, без reset/force, удаления старых журналов или действий на телефоне |

## Как получить независимый oracle для reporter

Assertions ожидают конкретные constants/event sequences, а не рассчитывают expected
тем же сериализатором или state algorithm. Для FAIL02 dispatcher управляется событиями
и fake monotonic clock, а не sleep/flaky scheduling. Отдельно ограниченная проверка
реального ожидания main sample подтверждает finite return без растягивания runtime.
Для FAIL01 сравнивается identity исходного Throwable; observer исключения отличны
по identity, но их messages не выводятся. Cleanup Throwable проверяется отдельно:
reporter не изменяет исходные правила primary/suppressed exception сценария.
Для SNAP03 private token только test-local; в JSON boolean association. Counter
saturation и thread-safe read проверяются controlled concurrent callbacks; snapshot
не обязан быть транзакцией: нельзя ожидать entered==exited при callback in progress.
Ни один synthetic case не выдается за воспроизведение historical failure.

## Доказательства и итоговый отчёт

Для каждого CASE: accepted doc hash/SHA, codeSHA, команда/ручные шаги, exit/status,
точные test IDs/count/skips, elapsed и файл evidence. Сохранить original RED, первый
новый отказ до исправления, subsequent GREEN отдельно. CI metadata включает runID,
run_attempt, headSHA/event/branch и jobs, XML original runtime testcase и snapshots.
Проверять diagnostics-only tag records отдельно от обычного стороннего logcat;
не обещать отсутствие всех paths/messages в системных логах Android. Нельзя собирать
новые hierarchy/screenshots/files с пользовательским содержимым ради diagnostics.
Существующие25 screenshot artifacts разрешены прежним synthetic UI workflow.

Диагностический JSON не содержит text length/hash; ранняя идея charcount в causal
report заменена более строгим закрытым spec полем input_nonblank. Проверка не требует
Vosk native debug logging, которого нет. Если новых наблюдений недостаточно, результат
unknown/open. Аппаратные wake word/Bluetooth/ASUS/privacy/performance AC остаются
отдельными и не проверяются этим эмулятором. После документов нужны независимое
before-code review, реализация автором, независимые тесты, exact CI/review и только
потом разрешённая интеграция. Текущий документ не даёт разрешения ни на один запуск.
