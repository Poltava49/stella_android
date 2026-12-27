# Native bootstrap Vosk — #59, спецификация 3.0

## Назначение и версии

База `026a8276e958d11c2fbfd1921520d539cd2d1453`; v2 docs commit `23f1f04334c7899162cc068c828327592d0cf00c`. Задача [#59](https://github.com/Poltava49/stella_android/issues/59). Writer: `asr_repeatability_spec`; архитектор/интегратор: основной агент; tester и reviewer отдельные. Автор не принимает себя.

Дополнение к [spec v2](native-observation-spec-v2.md) и [плану v3](native-bootstrap-test-plan-v3.md). Статус: проект до независимого принятия точных commit SHA и SHA-256 обоих документов во внешнем решении. Применяется [канонический шаблон](../../spec-template.md).

## Цель и границы

Run `52095379559` — INVALID `symbols:Other` до Model/header. Raw/reports и `v2-bootstrap-static-readback.json` находятся в common Git `process-59-artifacts`. Оба символа экспортированы по принятым offsets. Исследование `/tmp/samantha59-v3-bootstrap-research.json`, SHA-256 `6c3877688a8347fce02f598639fba6d15a0a2ff5ae6ae5d29ff9ccf845899d66`: static loader difference и signed maps parser hazard доказаны; точная runtime-причина и наличие high region в том процессе UNKNOWN. Старый run не повторять и не переименовывать.

Цель — минимальный test-only bootstrap штатным explicit LibVosk classloader и безопасная локализация отказа. Production fix/merge, новые framework, model/native memory writes, seed, oracle drift и ASR запрещены. #59 остаётся BLOCKED. Исторические RED и аппаратные ограничения сохраняются.

## Контракт

V2 ABI/read scope, offsets, symbols, pinned model/fixture/weights/runtime/licenses, закрытые JSON records, 2 fresh Models stock/derived, 0 ASR/PCM/frame hash, 300000 ms cap, workflow resources, cancel/close/cleanup неизменны. Unknown metadata не разрешают unsafe reads; hash/layout/native fault дают INVALID. Pointer-positive, alignment, overflow и полный readable-span guards не ослабляются.

После прежних hash/ABI/schema gates использовать `NativeLibrary.getInstance("vosk", LibVosk::class.java.classLoader)` — options штатного Native.register. LibVosk class literal/getClassLoader не должен намеренно запускать native методы. Без запасных loaders, ручной SO extraction, search paths, Class.forName initialize=true и новых initialization экспериментов. Bootstrap `dl` остаётся прежним.

Наш диагностический префикс хранит только константные stage/category; исходные throwable messages, causes, stack traces, адреса, paths, loader identities и произвольные exception class names в него не выводятся. Это не меняет штатные JUnit failure stacks и публичные model native logs. Нет новых JSON kinds/fields.

Закрытые stages: guards, gates, assets, voskload, vtable, setter, dlload, dladdr, modulegate, mapsparse, header, modelstock, modelderived, cleanup. Stage ставится до соответствующей операции. `mapsparse` локализует только чтение/разбор maps: после успешного parse восстанавливается caller stage, при исключении остаётся mapsparse. Readable-span проверка неизменна и может отказать в caller stage. Первый отказ неизменен, cleanup вторичен и его не затирает.

Whitelist categories, specific-before-parent: UnsatisfiedLinkError, ExceptionInInitializerError, NumberFormatException, SecurityException, CancellationException, IllegalStateException, IOException, JSONException, Other. Никаких raw throwable/cause/message. Отказ любой категории даёт INVALID без обхода guards и retry.

Pure maps parser только внутри test file: bounded строка не более 4096 символов; parse range и permissions, оставшийся path не хранить/не выводить. Range имеет ровно один dash; endpoints — ASCII unsigned hex 1..16 digits через Long.parseUnsignedLong(radix16); compareUnsigned(end,start)>0 проверяется до фильтрации. Permissions — ровно 4 символа: [r-][w-][x-][ps]. Malformed/overflow/reversed/empty/negative значения дают Invalid с постоянной причиной, никогда readable.

Типы: Region(startLong,endLong,readable), ExcludedHighRange, Invalid(reasonConstant). Unsigned-сравнения: если start>Long.MAX_VALUE, вся строка ExcludedHighRange; crossing-domain start<=Long.MAX_VALUE<end даёт Invalid. Иначе endpoints используются как положительные Long с прежними span guards. Low range boundary start=0 допустима; required native pointer=0 всегда INVALID. High rows не делают несвязанные low rows невалидными; high/negative target pointers по-прежнему запрещены. Остальные malformed строки fail-closed. Ровно ноль native reads для отвергнутого target/span.

## Критерии приёмки

| AC | Ожидаемый результат | Проверка и доказательство |
| --- | --- | --- |
| AC-01 | Minimal explicit LibVosk loader; v2 scope неизменен. | Независимый source diff и pinned bytecode/research evidence; целевой source RED baseline missing loader против GREEN исправленной версии, без заявления runtime-причины. Нет prod/pin/resource изменений. |
| AC-02 | Bootstrap отказ локализован константными stages и whitelist category без утечки данных. | Synthetic exception cases включая новые категории, first-failure/cleanup и отсутствие messages/causes/addresses; старый symbols:Other остаётся историческим UNKNOWN. |
| AC-03 | Parser принимает допустимые high rows без unsafe spans. | Pure synthetic low readable/unreadable, high+low coverage, malformed/>16digits/crossing/negative/reversed/empty cases, gap/unreadable/overflow targets; baseline signed parser RED, final GREEN. Gate negatives 0 Model/read; bad headers 0 rejected-span reads. Без fake native pointers. |
| AC-04 | После принятия кода, compile и preflight один новый exact-SHA focused run сохраняет v2 бюджет. | Предварительная независимая проверка SHA/пинов/guards, compile logs; один новый run/attempt, SDK33/x86_64, 2 Models/0 ASR/0 PCM/300000 ms, raw structured metadata и cleanup. Без rerun старого или blind retry. |
| AC-05 | Raw результат независимо разобран как OBSERVED/INVALID, без product acceptance. | Отдельные tester/reviewer отчёты на точном SHA, сравнение raw/XML/logs и неизменной JSON schema; UNKNOWN/INVALID не маскируются, #59 BLOCKED, нет fix/merge. |

## Независимая проверка и откат

Tester согласует AC и план; reviewer принимает точные байты обоих документов до зависимого кода. Существенная смена parser/loader/stages требует повторного принятия. Existing tools.process и роли сохраняются; открытый AC не считается выполненным. Synthetic negatives не выполняют небезопасные native обращения.

Риски: loader correction может не устранить runtime-причину; parser change может выявить другой отказ. Даже последующее OBSERVED не доказывает, какой hazard вызвал старый INVALID. Для дальнейшей диагностики нужен новый принятый план, автоматический повтор запрещён.

Откат — прекращение временной диагностики и cleanup только собственных model copies после close. Production неизменён; без reset/force push/удаления доказательств. При неизвестном исходе внешней записи сначала read-only сверка.
