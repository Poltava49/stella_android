# Первый Linux bootstrap: потеря диагностической причины

Исходник: `596cc8a76a87607f9a87b69abae52870ef849b0b`.
Actual run: `52895382679`, attempt1, FAIL. Это source-only разбор уже
сохранённого результата, без повторного получения или исполнения.

## Что доказано

Artifact SHA256:
`d9d8456878a93fe30754f33edc804cf350a088a83ccb094b1cb7ea5c92fb9430`.
Raw logs SHA256:
`53681df0e2ae592c454ce4b993163d4518118dea9748c08d54aa0548c477c93d`.

`acquire.json` подтверждает шесть logical GET и exact archive pins. Все пять
`install-N.json` имеют exit0. Наличие `install.json` означает, что
`installed_toolchain` завершил проверку установленного inventory и запись receipt.
В опубликованном наборе отсутствуют Cargo/ar/ELF logs и measurement candidate.
Следующий наблюдаемый результат — `failure-build.json` с ValueError.

Поэтому отказ находится после toolchain installation, до первого Cargo runner:
`source_tree`, `installed_ndk` либо подготовка environment/source snapshot перед
Cargo. Из существующего artifact нельзя доказать конкретный failed predicate.
NDK symlink/ZIP64, disk reserve и source inventory — неподтверждённые гипотезы.
Сам факт ValueError не доказывает ни одну из них.

## Конкретный дефект исходника

В `tools/prepare_tinyasr_native.py` worker `bounded_operation` заменяет
исходную причину на `message="redacted"`. Родитель создаёт новый ValueError
только с именем inner exception type. Обработчик `prepare` пишет лишь
phase/errorType/status. Обработчик `main` снова выводит только exception type.
Даже детерминированный отказ `need` с фиксированной причиной невозможно отличить
от другого ValueError по сохранённому результату. Первый отказ сохранён как FAIL,
но его точный источник утрачен. Увеличение лимитов или повтор не обоснованы.

## Закрытый диагностический контракт S0.2 — до независимой приёмки

Область: existing helper и отдельные independent synthetic tests. Не менять
predicate, exception precedence, deadlines, archive policy, argv, source/lock pins,
модель, workflow, provider и число разрешённых вызовов. Это исправление потери
диагностики, не исправление ещё неизвестной причины actual bootstrapFAIL.

Этапы — ровно `UNSCOPED`, `SOURCE_TREE`, `NDK_PREPARATION`, `PRE_CARGO`.
В `build` вызов `source_tree` получает SOURCE_TREE, `installed_ndk` получает
NDK_PREPARATION, следующие environment/directories/ambient-Cargo/source-snapshot
действия до первого Cargo runner получают PRE_CARGO. Остальные участки UNSCOPED.
Вложенный worker наследует статический этап вызывающего участка; arbitrary payload
не может выбрать другой этап. Граница этапа не выполняет новый effect call.

| Existing predicate | Stage | Code |
| --- | --- | --- |
| `Source inventory pin` | SOURCE_TREE | SOURCE_INVENTORY_PIN |
| `Exact24 source files` | SOURCE_TREE | SOURCE_FILE_COUNT |
| `NDK revision mismatch` | NDK_PREPARATION | NDK_REVISION |
| `Ambient ancestor Cargo configuration refused` | PRE_CARGO | AMBIENT_CARGO_CONFIG |
| Любой другой или неизвестный отказ | Текущий статический этап | UNCLASSIFIED |

Code allowlist — ровно пять значений из таблицы. Известный code присваивается в
месте существующего predicate, до worker redaction. Равный текст произвольного
ValueError не является основанием присвоить известный code: запрещено выводить code
из str/repr исключения. Все четыре known predicates сохраняют прежние условия.

Безопасный type allowlist — ровно `TimeoutError`, `OSError`, `ValueError`,
`RuntimeError`, `OtherError`. Классификация последовательно проверяет isinstance:
TimeoutError, OSError, ValueError, RuntimeError; иначе OtherError. Поэтому подкласс
с динамическим именем не раскрывает это имя. Реальный exception type/message внутри
процесса не заменяется; safe type существует только для отчёта. В parent worker
прежний wrapper ValueError остаётся wrapper; diagnostic.type отражает safe inner
category, outer errorType — category реально выброшенного parent exception.

Диагностический объект имеет ровно четыре поля:
`{"version":1,"stage":STAGE,"code":CODE,"type":SAFE_TYPE}`.
Никаких дополнительных полей, null, bool вместо integer1 или динамических строк.
Пара stage/code обязана совпадать с таблицей; UNCLASSIFIED разрешён на любом этапе.
Для known code type обязан быть ValueError. Это валидация диагноза, не новое
предусловие выполнения существующей операции.

Worker success envelope остаётся прежним: ровно ok=true/result, result не меняется.
Worker failure envelope имеет ровно ok=false/errorType/message/diagnostic;
errorType содержит safe category inner exception, message — только literal redacted.
Ключ diagnostic содержит закрытый объект выше. Прежний receipt byte cap сохраняется.
Неизвестный stage/code/type, лишние поля или неверная пара не принимаются/не
печатаются: прежний отказ родителя ValueError и безопасный diagnostic с текущим
родительским stage, UNCLASSIFIED/ValueError. Overflow сохраняет прежний отказ/unknown,
не превращается в успех. Ни одна строка недоверенного envelope не попадает в вывод.

Failure receipt имеет ровно version/phase/errorType/status/diagnostic. Первые четыре
поля сохраняют прежние значения для существующих builtin categories: version1,
phase=исходный action, status=FAILED_OR_UNKNOWN_NO_RETRY. errorType — safe category
реального outer exception; OtherError — единственный fallback вместо динамического
имени неизвестного класса. diagnostic — ровно описанный объект. Success receipts,
acquire result и measurement manifest не меняются.

CLI сохраняет прежний catch tuple, exit1 и отсутствие ready output. Для handled
failure ровно одна строка stderr:
`TinyASR preparation refused: OUTER_TYPE; stage=STAGE; code=CODE; type=SAFE_TYPE; no retry or repair`.
Все подстановки берутся только из указанных allowlists. Не печатать str/repr,
traceback, raw pipe bytes, пути, argv, секреты или динамические имена классов.
Не расширять CLI catch на BaseException: неизвестный BaseException в direct API
остаётся тем же объектом у caller; этот контракт не подменяет интерпретатор Python.
Unknown exception, перенесённый через существующий worker wrapper, получает
UNCLASSIFIED и safe inner type, без раскрытия его имени/сообщения.

Внутри одного процесса наружу выходит тот же primary exception по identity,
с исходными args/type и прежним приоритетом cleanup. Межпроцессная identity не
обещается: существующий wrapper остаётся. Диагноз primary фиксируется первым;
ошибка записи receipt/owned-lock cleanup не меняет его stage/code/type. Вторичные
notes сохраняют прежний смысл с safe type из того же allowlist, без raw текста или
динамического имени. Diagnostic annotation сама не должна маскировать primary.

AC-D1: отдельный tester проверяет фиксированные четыре predicate anchors таблицы,
два различимых source codes, NDK stage, PRE_CARGO stage и UNCLASSIFIED. Worker,
receipt и CLI имеют ровно принятые keys/значения; ASCII/Unicode/path/class-name
sentinels отсутствуют во всех управляемых raw channels. Не запускать настоящий
HTTP, installer, compiler, модель или ADB.

AC-D2: primary/secondary identity и precedence, success behavior, exit/status,
неизвестный/невалидный worker envelope, прежний cap/timeout/reap и отсутствие next
stage/retry сохраняются. Все числа/предикаты/argv/source pins неизменны. Independent
P0.1 commit ceff7e4043c8b8b2859913debb6587d6382dccf3 задаёт LD01–LD08; tester должен
сверить этот закрытый S0.2 и обновить pin до независимого S/P review. Этот текст не
разрешает tests, production code или execution.

Следующий шаг — independent exact S/P review, затем отдельный source/test grant.
Новый actual bootstrap требует отдельного ROOT grant. Исходный FAIL и consumed
grant неизменны; его конкретная причина UNKNOWN, Linux profile не принят.
