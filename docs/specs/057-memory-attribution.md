# Измерение ресурсов при переходе ASR → Qwen

Issue #57: https://github.com/Poltava49/stella_android/issues/57. Версия 1.3, проект спецификации до реализации.
База: `6147361646f0f840d797d0b967cc36ff10adfe39` (C53).
Принятый исходный software source: `a495339a805058ec903c8f073adaadcd348625b9` (S55).
Технический писатель: memory_attribution_writer. Архитектор и интегратор: root.
Канонический будущий путь: `docs/specs/057-memory-attribution.md`.
План проверок отдельного тестировщика: `docs/process/057/test-plan.md`.
Ветка: `chore/57-memory-attribution`; отдельный worktree создаёт интегратор.
Независимый ревьюер: main_transfer_reviewer. Решения ещё нет.
Полный коммит документов, SHA-256 и решение хранятся во внешнем отчёте после фиксации;
этот документ не заявляет собственный будущий SHA.

## Цель и установленный контрпример

Получить ограниченные измерения памяти своего процесса и Android гостевой системы
в том же запуске, где настоящий Vosk передаёт review, а явное подтверждение запускает Qwen.
Определить, какие версии о причинах давления подтверждаются данными, а какие остаются UNKNOWN.
Диагностика не обязана установить причину callback за один эксперимент.

В C53 own CI `52046695058`, attempt 1, check/android SUCCESS, UI 214/215 PASS.
В `VoiceQuestionRuntimeTest.licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen`
own PID 22719 получил APP_TRIM10 во время GENERATE. Затем произошла отмена,
GENERATE END=CANCELLED и TERMINAL=FAILED. Код native 2 выведен из исходного mapping,
сам integer в raw trace не записан. Источник APP_TRIM10 остаётся UNKNOWN: ОС, controlled test injection или queued callback
не различены текущими артефактами.
Это не доказательство утечки, retained Vosk, OOM, ошибки native4 или недостаточности телефона.

Спецификации 025/027 требуют отмены при own Application memory callback level >=10.
Защита выполнена по контракту. Эта задача добавляет наблюдение, а не исправляет доказанный дефект.
Негатив C53 и предыдущие отрицательные результаты сохраняются без ретроспективного принятия.

## Границы и этапы

1. Отдельные issue, ветка, worktree. Root проверяет фактическую базу и публикует документы.
   Тестировщик готовит план. Ревьюер принимает точные версии до зависимого кода.
2. Разработчик реализует только ограниченное наблюдение и его авторские проверки.
   Тестировщик проверяет схемы, границы, privacy, отсутствие влияния на продуктовые переходы.
   Ревьюер проверяет source/manifest readiness точного инструментированного SHA и разрешает
   ровно одну попытку эксперимента. Это не candidate acceptance, mark_tested или accept.
3. Один диагностический эксперимент: один полный исходный UI suite на одном одноразовом hosted
   Android API33 x86_64 google_apis эмуляторе с текущими RAM4096, disk4096 и прежним workflow timeout. Изменять workflow для обхода обязательных job нельзя.
   Все исходные 215 уникальных тестов исполняются без skips и изменения оракулов. Новые проверки
   диагностики учитываются отдельно. Нет повторного запуска target или suite для получения PASS.
4. Тестировщик и ревьюер сопоставляют raw результаты с исходниками точного SHA. Итогом является
   доказательная классификация, включая UNKNOWN. FAILED/INCOMPLETE означает BLOCKED и
   только частичный исследовательский отчёт. Приёмка diagnostic candidate возможна лишь при
   GREEN всех обязательных local/CI проверок и выполненных AC, включая исходные215;
   UNKNOWN причинности допустим только при полноте остальных обязательных проверок.
   Конкретное исправление lifetime или CI isolation
   допускается только отдельным принятым контрактом после установленной причины.

Manifest до запуска содержит exact SHA, workflow/source digest, expected 215 case IDs,
фиксированные emulator параметры, model/runtime hashes, run binding, attempt=1, включённые
точки измерения и лимиты этой версии. GitHub run_id добавляется при фактическом создании run.
Неизвестный исход запуска сначала сверяется чтением CI; второй запуск запрещён автоматически.
Новый контракт или существенный план требуют нового принятия до кода/эксперимента.

## Контракт наблюдения

### Входы и доверие

Только debug/androidTest в синтетическом instrumentation контексте. Arming строго
per-test/per-process: arm один раз после setup конкретного метода, disarm/export в его finally;
не переносить generation, buffer или данные между методами/процессами. При OFF нет записей,
sample requests, collector thread и расхода buffer, включая controlled32-case callback matrix.
Controlled injection markers пишутся только если memory collector уже armed данным тестом.
Если armed matrix/fixture превышает64records, cap не расширяется: truncated/drop→UNKNOWN
для утраченных сведений. Boundary fixture может проверять это как ожидаемое ограничение,
но не объявляет неполный эксперимент полным. Включение явно из теста
после проверки debuggable/test context; по умолчанию OFF. Нет Intent, UI-переключателя,
сетевого API, системного разрешения, user setting или запуска на основном телефоне.
Чужой PID, UID, package, text, path и внешние произвольные команды не являются входом.

`run_id` — положительный integer, `attempt` — integer 1, `sha` — 40 lower hex
только во внешнем manifest интегратора, не в device record и не через fake constants.
До запуска manifest закрепляет source/plan/model/workflow pins; фактические GitHub run_id/head/attempt
добавляются при readback API. После выгрузки manifest связывает raw artifact hashes,
XML exact test ID и собственные PID/gen с этим run. Без этой связи результаты UNKNOWN.
Новый канал передачи CI env/Gradle args и изменения workflow не входят в задачу.
`pid` — положительный integer собственного процесса, `gen` — integer >=0; 0 означает
suite boundary вне активной target generation. Нельзя приписывать gen=0 сведения target session.
Для target markers используются фактические PID/gen из существующей диагностики, не догадки по времени.
Все значения из Android/proc считаются недоверенными: неверный тип/отрицательное/переполнение → null.
Разрешён только список числовых метрик ниже. Изменение набора или смысла требует новой версии.

### Точки и порядок

Фиксированные stage: SUITE_START, TARGET_START, ASR_BEGIN, ASR_CLOSED, REVIEW_READY,
QWEN_LOAD_BEGIN, QWEN_LOAD_END, GENERATE_BEGIN, APP_TRIM, GENERATE_END,
WORKER_CLOSED, TARGET_END, SUITE_END. ACTIVITY_TRIM, CONTROLLED_PRESSURE_BEGIN и
CONTROLLED_PRESSURE_END допускаются только как marker.
SUITE_START/END относятся лишь к фактически наблюдаемому instrumentation процессу/test
lifetime: Android Test Orchestrator с clearPackageData=true может создавать отдельный процесс
для каждого метода. Эти markers не означают единый процесс для всех215 или общую whole-suite
ретенцию. Невидимая межпроцессная история всегда UNKNOWN, не восстановление из test order. Смена PID разрывает сравнение; непрослеженный интервал помечается UNKNOWN.

ASR_CLOSED — после фактического закрытия Vosk Recognizer и Model, а не только освобождения lease.
WORKER_CLOSED — после native close/finally, а не при запросе отмены. Новый collector не меняет
их порядок и не задерживает публикацию готовности/close. Marker фиксирует событие, а sample
снимается отдельно и содержит собственное время; marker не утверждает одновременность sample.

Callback APP_TRIM/ACTIVITY_TRIM фиксирует лишь bounded неблокирующий числовой marker.
Действующая отмена/очистка выполняется сразу по прежнему пути. В callback запрещены Binder,
proc read, dumpsys, PSS measurement, filesystem/log serialization, ожидание очереди или блокировки.
Старые 41-польная диагностика и 21-польная trace не меняются и не используются как метрики памяти.
Новый диагностический namespace не расширяет их схемы.

Тестовые места, которые явно вызывают Application/Activity pressure callback или coordinator
pressure simulation, определяются полным source caller audit перед freeze. Только эти контролируемые
вызовы получают CONTROLLED_PRESSURE_BEGIN/END markers непосредственно вокруг фактического
вызова, с тем же PID и числовой привязкой. Product callback помечается CALLBACK_UNKNOWN;
отсутствие соседнего controlled marker не доказывает OS provenance. Для queued/asynchronous
callback время близости само по себе не доказывает связь. Не допускаются stack dump, caller names
из runtime, suppression callback или изменение очередей для атрибуции. Если полный caller audit
невозможен либо markers потеряны, происхождение остаётся UNKNOWN.

Sample выполняется одним выделенным diagnostic worker вне UI, ASR/native ownership worker
и cancellation callback. Очередь bounded: максимум 1 ожидающий sample. Если занята — запрос
не ждёт и получает LIMIT marker; drops считаются явно. При callback sample запрашивается
только после обычной отмены; он описывает состояние после события, не физический пик до него.
Нет periodic polling. На stage допускается один sample request за target generation;
APP_TRIM — не более одного sample request. Максимум 16 sample requests за эксперимент в процессе.
Повторный callback не вызывает новый sample. Ожидание collector не входит в product deadline.

Метрики: own RSS/PSS, native allocated heap, Java used heap; guest OS available/total/threshold
memory и lowMemory boolean. Источники выбираются из доступных Android API и собственного proc
без root/новых разрешений. RSS/PSS в KiB, остальные размеры в bytes. `java_used_bytes` —
Runtime.totalMemory minus freeMemory; `native_alloc_bytes` — allocator-reported allocated size.
Эти величины не складываются автоматически: RSS/PSS/heap overlap и shared pages различаются.
Показатель allocator не доказывает live model retention. Хостовая память не выводится из guest OS.

### Точные API33 адаптеры и разрешённые изменения

Все источники вызываются только diagnostic worker. Own RSS: единственный фиксированный
файл `/proc/self/status`, одна попытка open/read, максимум16384bytes + один sentinelbyte
для определения превышения. При превышении/denied/ошибке нет дальнейшего чтения, RSS=null.
Парсятся только ASCII строка `VmRSS:` и decimal unsigned KiB suffix `kB`; максимум128bytes
на строку, duplicate/invalid/overflow/missing → null. Никаких glob, сторонних PID, proc/maps,
имен процессов, произвольных путей или raw dump. Прочитанный bounded byte buffer не экспортируется.
API35 Debug.getRss запрещён на базеAPI33. RSS — приблизительное ядровое значение, не exact peak.

Own PSS: `android.os.Debug.getMemoryInfo(preallocated Debug.MemoryInfo)` и `getTotalPss()`;
native heap: `Debug.getNativeHeapAllocatedSize()`; Java: `Runtime.getRuntime().totalMemory()`
minus `freeMemory()` с проверкой nonnegative/no overflow. Guest metrics: один
`ActivityManager.getMemoryInfo(preallocated ActivityManager.MemoryInfo)` и только
availMem/totalMem/threshold/lowMemory. Не используются API37 freeMem или неподдержанный API35.
Все операции выполняются один раз на sample; несколько API не образуют атомарный snapshot.
Отрицательное значение, permission failure либо exception даёт null, не retry/fallback0.
PSS и Binder могут завершиться поздно: 1000ms ожидания экспорта не обещает их физическое
прерывание. Измерение стоимости — sample_end-start; переносимого жёсткого CPU/latency SLA нет.
Если нельзя обеспечить bounded ownership, безопасную финализацию и отсутствие product locks,
соответствующий API в этой реализации не вызывается, значение null; support остаётся OPEN
до фактической проверки API33. Нельзя объявить нулевое влияние на тайминг без доказательства.

Разрешены только следующие новые файлы под `app/src/` (package com.samantha.assistant):
`debug/java/.../MemoryResourceProbe.kt`, `release/java/.../MemoryResourceProbe.kt` (no-op facade),
`androidTest/java/.../MemoryResourceProbeTest.kt` и
`androidTest/java/.../MemoryResourceProbeAssertions.kt`. Тестировщик до implementation freeze
закрепляет exact diagnostic @Test IDs/count в плане; неизвестный набор блокирует реализацию.
Допускаются только passive hook вставки в main `VoskOfflineDecoder.kt` (до Model и после
закрытия nested use), `LocalLlmCoordinator.kt` (до/послеload, до/послеgenerate, послеclose),
`SamanthaApplication.kt` и `VoiceInputActivity.kt` (callback marker, без reorderingguards).
Hook получает только числовые/enum аргументы, не Context/Activity/text/PCM/native handle.
Existing androidTest `VoiceQuestionRuntimeTest.kt` допускает только arm/disarm/export и
boundary markers вокруг исходных операций без изменения их asserts/control flow.
Controlled markers допускаются только в `LocalLlmCoordinatorTest.kt`, `InferenceAdmissionTest.kt`,
`VoiceQuestionUiTest.kt`, `VoiceAdmissionTraceTest.kt` вокруг фактических direct pressure calls
с сохранением исходной синхронности, finally и cleanup. Все эти имена относительно
`java/com/samantha/assistant`; ellipsis в новых путях означает тот же фиксированный package.
Source caller audit до кода закрепляет все concrete calls/line hashes; новые callers вне
аудита блокируют interpretation, не автоматически объявляются OS. Existing old41/21 code
не меняется. JNI/C++, core, models, manifests, dependencies, permissions, workflow/Makefile,
user UI и product resource policy вне разрешённой записи. Любое расширение whitelist требует
новой версии и pre-code review. Диагностический JSONL выгружается существующим test artifact
путём, без изменения workflow. Path выбирается фиксированно и не содержит private данных.

### Закрытая схема и лимиты

Один UTF-8 JSONL record ≤2048 bytes, без дополнительных ключей:

| Поле | Тип и смысл |
| --- | --- |
| v | integer 1 |
| pid, gen | Собственный процесс и фактическая generation |
| seq | integer 1..64, строго возрастает в пределах PID |
| mono_ms | integer >=0, Android elapsedRealtime для события record |
| wall_ms | integer >=0, Unix ms для связи с CI, не causal ordering |
| event | MARKER или SAMPLE |
| stage | Только enum точек выше |
| provenance | CONTROLLED_TEST для explicit injection markers; CALLBACK_UNKNOWN для pressure callback; BOUNDARY для остальных |
| trim | integer 0..100 только trim marker/sample; иначе null |
| request_seq | seq исходного marker для SAMPLE; иначе null |
| sample_start_ms, sample_end_ms | mono ms, end>=start для SAMPLE; иначе null |
| metrics | Закрытый объект ниже для SAMPLE; иначе null |
| status | MARKED, OK, PARTIAL, UNAVAILABLE, ERROR либо LIMIT |
| dropped | integer >=0, число потерянных marker/sample requests к этому record |

`metrics` содержит ровно 8 ключей: rss_kib, pss_kib, native_alloc_bytes, java_used_bytes,
os_avail_bytes, os_total_bytes, os_threshold_bytes, os_low_memory. Первые семь —
integer 0..9223372036854775807 либо null; последний — boolean либо null.
Недоступное/отказанное/неподдержанное измерение всегда null, никогда 0. OK — все доступны,
PARTIAL — часть null, UNAVAILABLE — все null; ERROR — адаптер завершился ошибкой без payload, все8полей null. При отдельных
ошибках поле null, успешно прочитанные поля сохраняются со status PARTIAL.
LIMIT — предел/очередь/время не позволили измерение. MARKER имеет status MARKED либо LIMIT.
SAMPLE со status LIMIT имеет metrics из8null, request_seq с существующим MARKER;
если чтение не начато, start/end обаnull, иначе start>=marker.mono и endnull до завершения.
Такой sample никогда не входит в causal comparison; позднее завершение не дописывает экспорт.
Для обычного SAMPLE start/end обаinteger; ERROR все8null и оба времени присутствуют.
trim разрешён только stage APP_TRIM/ACTIVITY_TRIM/CONTROLLED_PRESSURE_BEGIN/END,
на остальных stage строгоnull. Для этих stage действует0..100 либоnull при недоступности.
Ошибка не включает exception message, stack, имя файла, URI или command output.

SAMPLE.request_seq обязан ссылаться на существующий MARKER того же PID/gen/stage;
MARKER.mono_ms <= sample_start_ms <= sample_end_ms <= SAMPLE.mono_ms. Потеря marker, orphan SAMPLE,
смена PID либо неверная связь → invalid correlation/UNKNOWN, не восстановление по близости времени.
Trim вне0..100 считается недоверенным и сохраняется null. MARKER сохраняет status MARKED:
он подтверждает лишь событие, не валидность исходного trim или причину callback.
Для SAMPLE недоступныйtrim такжеnull и сам по себе не меняет metric status. Схема не расширяет
набор product memory levels и не меняет реакцию продукта на исходный callback.

Максимум 64 records, 128 KiB сериализованного вывода и 128 KiB фиксированного bounded буфера
на процесс, включая slots; запрещено удержание Activity/PCM/text/native handle. Достижение
лимита прекращает новые записи, увеличивает bounded saturating drop counter; отдельный footer
с фиксированными полями `v,pid,records,dropped,truncated` (целые/boolean) сохраняется один раз.
seq выделяется только для реально сохранённых records и равен1..N, N<=64, без повторного64.
Drop counter насыщается на2147483647, не оборачивается; после исчерпания capacity records
не добавляются. Footer отсутствует → целостность UNKNOWN. Footer имеет ровно поля:
v=1, pid=ownpositiveinteger, records=integer0..64 (только MARKER+SAMPLE, footer не входит),
dropped=integer0..2147483647, truncated=boolean. truncated=true при dropped>0, отказе из-за
лимита байт/records/requests, outstanding sample или saturating counter; иначеfalse.
Ровно64 валидныхrecords без следующей попытки не требуютtruncated=true, если все заданные
точки завершены; наступление65-й попытки требуетtrue. Footer не получаетseq.
Сериализация идёт только при финальной выгрузке тестом, не в callback. До добавления record резервируется128bytes на footer. Экспорт ≤128 KiB
включает footer и LF; record, которому не хватает общего бюджета, не добавляется, dropped растёт. Нельзя обрезать JSON record до невалидного префикса.

Одна попытка чтения метрики, без retry. Ошибка/отказ доступа не меняют продуктовый статус.
Collector должен иметь stop flag и не удерживать продуктовые locks. Тест ожидает завершения
collector не более 1000ms при финальной выгрузке; незавершённый sample помечается LIMIT,
вывод неполным. Этот предел не делает блокирующий Android API прерываемым: позднее завершение
не меняет выгруженный snapshot и не удерживает Activity/native/model. Если безопасное ограничение
конкретного адаптера не показано, метрика остаётся null. Диагностика не вызывает forced GC,
trim simulation, alloc/free модели, force-stop чужих процессов, cache drop или изменение scheduler.

### Privacy и доставка

В device output разрешены только собственные PID/gen, enum, boolean,
числа памяти/времени; run/SHA остаются во внешнем manifest. Prompt/transcript/answer/audio, hash их содержимого, heap dump, model path,
URI, file list, сторонние process names/UID, сырые proc/dumpsys и private exception запрещены.
CI хранит только закрытый JSONL/footer и минимальный manifest рядом с обычными XML/логами.
Существующие synthetic fixtures разрешены прежним контрактом; эта задача их не публикует заново.

Release не содержит collector, schema/tag/export, arming path и новых memory hooks; это
проверяется по class definitions/DEX/resources, а не только поиском generic строк. Debug OFF
не читает память и не заводит collector thread. Минимальный debug facade, если нужен для
неблокирующих hooks, OFF по умолчанию; release имеет лишь безопасный no-op без диагностических
полей/tag. Формат проверки соответствия exact APK фиксируется отдельным планом тестировщика.

## Ограничения интерпретации

Время event и время sample различаются. Даже согласованные RSS/PSS изменения не доказывают
причину APP_TRIM10 или его источник. Synthetic injection и queued callback должны рассматриваться
наряду с реальным системным pressure. Присутствие callback не доказывает нехватку физической памяти. Пропущенный пик, смена PID, PARTIAL/LIMIT/drop и отсутствие trim во время
одного запуска оставляют соответствующие выводы UNKNOWN. Успешный запуск не устраняет прошлый
отказ и не доказывает отсутствие leak/pressure. Контролируемый test-provider доказывает схему
и отсутствие product effect, но не поведение ОС под реальным давлением.

Для вывода о retained ASR/model требуется согласованное ownership/lifetime доказательство и
измерения в корректных границах, с учётом allocator/mmap caches, а затем отдельный контролируемый
эксперимент по принятому контракту. Для CI contamination/isolation нужны непосредственно
связанные наблюдения внешнего ресурса и отдельная проверяемая гипотеза. Текущая задача не даёт
такого заключения автоматически и не разрешает RAM4096→больше или смену emulator image.

## Критерии приёмки

- AC-01. До кода закреплены issue/base/docs/независимый план и exact pre-code acceptance.
  До CI закреплён manifest точного инструментированного SHA. Проверка: chronology/diff/receipts.
- AC-02. На заданных synthetic provider значениях вывод соответствует закрытой схеме,
  единицам и корреляции PID/gen/request_seq/mono clocks. Ошибочные данные/denied/partial/overflow
  становятся null/status, не payload и не нулём. Проверка: независимые boundary/schema cases.
- AC-03. Collector bounded, callback не ждёт и сразу выполняет прежнюю отмену; drops/late sample/
  saturation/неполный footer честно отражены. Проверка: управляемые заблокированные provider,
  события вместо sleep, точные лимиты 16 requests/64 records/128KiB/1000ms и source review. Controlled injection markers и CALLBACK_UNKNOWN различаются; пропуск/async
  не выводит OS provenance автоматически.
- AC-04. После ASR_CLOSED и WORKER_CLOSED markers соответствуют фактическому lifecycle.
  Диагностика не меняет gate/free/cancel/deadline и не создаёт модель/ASR. Проверка: точный diff
  и действующие pressure/shared-worker/UI-clear/native-cancel-reload regressions; новые только
  для нового collector. Ownership marker не объявляется доказательством physical page release.
- AC-05. Синтетические приватные строки не попадают в вывод; debug OFF без измерений/thread;
  collector/arming/tag исключены из release APK. Проверка: fake-provider malicious inputs,
  scoped source review и независимая APK/DEX inspection точных артефактов.
- AC-06. Один запланированный hosted эксперимент выполнен или честно отмечен INCOMPLETE.
  Результат каждого из исходных 215 тестов и всех новых diagnostic tests сохранён по exact IDs,
  без skips/снижения оракулов/повторных запусков. Raw C53negative сохранён. Проверка: run/head/
  attempt/jobs/XML/artifacts+manifest. Сбой исходного теста не превращается в успех diagnostics.
- AC-07. Независимый отчёт отделяет факты, source-derived значения и UNKNOWN; перечисляет
  причинные гипотезы и достаточность измерений. Отсутствие доказанной причины — допустимый
  результат исследования, но не закрытие product success AC и не разрешение merge53.
  Проверка: reviewer по raw данным и exact SHA, без самоотчёта автора как единственного источника.
- AC-08. Обязательные local/CI проверки точного diagnostic candidate, лицензии/две ABI/privacy
  сохранены. Даже diagnostics acceptance не даёт transfer53 acceptance. Проверка: отдельно
  journal/CI/reviewer evidence. Аппаратные ASUS/гарнитура AC остаются DEFERRED.

## Независимая проверка и откат

Тестировщик не пишет collector. Ревьюер не пишет эту спецификацию или план и принимает их
точные bytes до реализации. Отчёты и хеши во внешнем хранилище, без самоссылочного SHA.
Root сверяет реальный Git/CI/issue перед записью и не повторяет неизвестную запись вслепую.

Откат диагностики — отдельный обычный revert на рабочей ветке, возвращающий предыдущие hooks
и удаляющий collector/export; raw отрицательные результаты не удаляются. Не устанавливать
APK на основной телефон и не чистить его данные. В main пока нет merge. Любая будущая
software merge процедура, отдельная от диагностики, требует своих успешных обязательных
проверок/независимого принятия точного SHA и условий задачи53.

## Проверенные входы проекта

- `AGENTS.md`, `agents/technical-writer/INSTRUCTIONS.md`, `agents/technical-writer/TOOLS.md`,
  `agents/README.md` и `docs/spec-template.md` прочитаны в базе C53.
- `docs/specs/025-local-llm.md` v2 и `docs/specs/027-voice-local-answer.md` v2:
  pressure cancellation, real Vosk→Qwen и ограничения приватности.
- `.github/workflows/check.yml`: фактические API33/x86_64/google_apis/RAM4096 и 35min UI budget.
- `VoskOfflineDecoder.kt`: scoped Recognizer/Model.use; это исходный ownership факт, не RSS proof.
- `/tmp/samantha53-v11-C-independent-negative-causal-review-v1.json`,
  SHA-256 `fe730913fa16b409a016fd37acccb5b9b13a95f10a00d18274abd94ee9f659bc`:
  независимый отказ в candidate/main acceptance; callback provenance и причина UNKNOWN.

Дополнительный source/API research: `/tmp/samantha-memory-attribution-resource-research.json`,
SHA-256 `9f7befe9a3dcfb0be7bf691c997c8db6603a846c7227ecae4eac6d022e5ca17c`.
Он служит входом, не принимает этот контракт.

Это проект документа. Реализация, новые проверки и CI ещё не выполнялись.
