# #84: ограниченный parser результата wake-декодера

## Назначение и версии

Issue [#84](https://github.com/Poltava49/stella_android/issues/84), parent #83/B3.
Спецификация S84v1.0; база `1496cd46401cfaba02ca0171614cfdade2d5c7c4`.
Технический писатель parser84_writer; архитектор root. Тестировщик и ревьюер отдельные.
[Задание и source notes](../process/084/spec-notes.md) входят в передачу.
Точные commit/SHA-256 фиксируются вне принимаемого коммита. Независимый план ещё не получен.
Статус передачи: **SPEC READY FOR INDEPENDENT PLAN / NOT ACCEPTED**.
Реализация начинается только после принятия точных S84 и отдельного плана независимым ревьюером.

## Цель и границы

Новый pure Kotlin-компонент проверяет недоверенный JSON String результата декодера и извлекает
корневое поле `text`. Он обеспечивает собственные пределы до создания полного JSON-дерева или
полной UTF-8 копии. Он не предполагает, что вход уже корректен или ограничен по размеру.
Сохраняются пределы и grammar из [S52](052-voice-activation.md), clause6.

В область входят parser, его собственные управляемые allocation и независимые software проверки.
Никаких Android/native вызовов, JSON-зависимостей, потоков, таймеров, callbacks, I/O, логов,
нормализации или keyword match. Parser не выдаёт authority, Match, effects, команду или handoff.
Не меняются batch `VoskOfflineDecoder`, модели, зависимости, CI, старые guards и их oracles.

Входной String уже создан вызывающим кодом. Эта задача не ограничивает его предшествующую
JNI/native allocation, Model/Recognizer/system RAM и не доказывает потоковое декодирование,
физический маршрут, акустику или ASUS. Полный B3, #83 и аппаратные AC остаются OPEN.

## Публичный API и результат

Пакет `com.samantha.core`, объект `WakeResultParser`, функция `parse(json: String): Result`.
Все перечисленные типы вложены в `WakeResultParser`:

| Тип | Точный контракт |
| --- | --- |
| `sealed interface Result` | Только описанные ниже публичные варианты результата. |
| `data class Parsed(val text: String) : Result` | Единственное декодированное корневое значение text. Строка не обрезается, не меняет регистр и не нормализуется. |
| `data class Rejected(val reason: Reason) : Result` | Только закрытый код; без исходного JSON, offset, exception, текста или пути модели. |
| `enum class Reason` | Ровно `INVALID_JSON`, `INVALID_UNICODE`, `LIMIT_EXCEEDED`, `MISSING_TEXT`, `INVALID_TEXT_TYPE`. |

Вызовы детерминированы, не меняют глобальное состояние и независимы, включая параллельные.
Внутреннее mutable состояние принадлежит одному вызову и не сохраняется после него. Вариант
результата не удерживает вход или частичное дерево; Parsed удерживает только декодированный text.
API принимает любой Kotlin non-null String без предусловия valid/bounded JSON. Обычный malformed
вход даёт Rejected, а не исключение. JVM fatal Error не маскируется как синтаксический отказ.

## Пределы и порядок наблюдения

1. До grammar выполняется один линейный проход исходных UTF-16 code units слева направо.
   Он проверяет Unicode scalar representation и считает фактические UTF-8 bytes исходного JSON,
   не декодированных escape. ASCII=1byte, U+0080…07FF=2, прочий non-surrogate BMP=3,
   корректная raw high+low surrogate pair=4. Raw unpaired surrogate даёт INVALID_UNICODE.
   `\u0061` в исходном JSON содержит6 ASCII bytes, хотя декодированное значение имеет1символ.
2. Предел4096bytes включителен. Проход прекращается на первом обнаруженном unpaired surrogate
   либо первом scalar, с которым сумма стала больше4096: соответственно INVALID_UNICODE либо
   LIMIT_EXCEEDED. Более поздние данные не сканируются. До этой проверки запрещены полные
   `toByteArray`, JSON-дерево, input-sized копия/список или regex, обходящий весь oversized input.
   Счётчик не переполняется: после пересечения4096 дальнейшее суммирование запрещено.
3. После успешного preflight проверяется grammar. Не более512 semantic JSON tokens включительно:
   BEGIN_OBJECT, END_OBJECT, BEGIN_ARRAY, END_ARRAY, NAME и primitive value считают каждый за1.
   Primitive — string value, number, true, false или null. Colon, comma и whitespace дают0.
   NAME является одним token, а не NAME+string. Это точное правило S52, не число punctuation.
4. Каждый допустимый в текущей grammar позиции token списывается при его начале, до чтения
   тела. Попытка513-го token даёт LIMIT_EXCEEDED. Недопустимый delimiter/символ в текущей
   grammar позиции даёт INVALID_JSON без списания token. Поэтому лимит на начале допустимого
   string token обнаруживается раньше ошибки escape внутри него. Duplicate NAME проверяется
   после полного декодирования этого NAME.
5. Depth считает только одновременно открытые object/array: корневой object имеет depth1;
   дочерний контейнер увеличивает depth на1. Глубина16 включительна; попытка открыть17-й
   контейнер даёт LIMIT_EXCEEDED на opening delimiter. Primitive не добавляет depth.
6. После preflight grammar, Unicode escape, duplicate keys и budgets проверяются по первому
   обнаруженному нарушению указанного порядка. Семантика наличия/типа корневого text проверяется
   только после успешной проверки всего JSON и отсутствия trailing data. Сначала MISSING_TEXT,
   если поля нет; иначе INVALID_TEXT_TYPE, если значение не string. Ранний wrong-type text
   не скрывает malformed неизвестное поле, trailing data или превышение budget позже.

Собственные рабочие allocation ограничены O(4096bytes +512tokens +16depth), независимо от
полного размера уже существующего oversized String. Нет unbounded recursion/history/cache;
нет полного числового или JSON-дерева. Декодированные NAME/text/временные строки и duplicate-key
учёт входят в общий byte/token bound. Это асимптотическая граница собственного parser,
не утверждение точного числа heap bytes Kotlin/JVM объектов или всех upstream allocation.

## Grammar и text

JSON имеет ровно один root object. До и после него допускаются только JSON whitespace:
U+0020, U+0009, U+000A, U+000D. Пустой ввод, root array/primitive, leading BOM, комментарии,
trailing comma, missing delimiter и любое trailing non-whitespace дают INVALID_JSON.

Object NAME всегда string. Во всех object, включая неизвестные вложенные значения, повтор
декодированного NAME запрещён и даёт INVALID_JSON. Сравнение точное по декодированной строке,
без case folding или Unicode normalization. `text` и `\u0074ext` — один NAME; `Text` — другой.
Дополнительные поля допустимы только после полного bounded обхода их grammar и содержимого.
В значениях допустимы object/array/string/number/true/false/null. Unknown поля не сохраняются.

Числа соответствуют JSON grammar: optional минус, integer0 либо1…9 с последующими digits,
optional dot с хотя бы одним digit, optional e/E и optional sign с хотя бы одним digit.
Нет leading плюс/leading zero/NaN/Infinity. Числа не конвертируются в Float/Double/BigDecimal:
например, значение неизвестного поля `1e9999` грамматически допустимо в пределах budget.

В string запрещены raw U+0000…001F. Разрешены escapes `\"`, `\\`, `\/`, `\b`, `\f`, `\n`, `\r`,
`\t`, `\u` с ровно4 hex digits. Любой синтаксически неверный escape — INVALID_JSON.
Escaped surrogate high должен немедленно сопровождаться escaped low `\uXXXX`. Если после valid
high escape нет немедленного prefix `\u`, результат INVALID_UNICODE. Если prefix есть, но его
4hex digits malformed/truncated, результат INVALID_JSON; если4hex валидны, но не low surrogate —
INVALID_UNICODE. Lone escaped low даёт INVALID_UNICODE. Корректная pair даёт один
supplementary Unicode scalar в декодированном text/NAME. Raw supplementary pair проверена
preflight. Unicode noncharacters не фильтруются. BOM внутри string — обычное допустимое значение.

Корневой case-sensitive decoded NAME `text` обязателен и должен иметь string value.
Пустой string допустим. Любые пробелы, управляющие символы через допустимые escapes, регистр,
содержимое и Unicode representation сохраняются после JSON unescaping. Parser не решает,
совпадает ли text с «саманта», и не определяет, получен ли JSON из partial/final/EOF boundary.

## Литературные oracles до кода

| Вход/построение | Ожидается |
| --- | --- |
| `{"text":""}` | Parsed с пустым text. |
| `{"text":" СамАнТа ","x":[true,null,{"n":1e9999}]}` | Parsed с точным ` СамАнТа ` без нормализации. |
| `{"\u0074ext":"a"}` | Parsed с `a`. |
| `{"text":"a","\u0074ext":"b"}` | INVALID_JSON: duplicate decoded NAME. |
| `{"text":"","x":{"a":0,"\u0061":1}}` | INVALID_JSON, хотя duplicate находится в unknown поле. |
| `{"Text":"a"}` / `{"text":null}` | MISSING_TEXT / INVALID_TEXT_TYPE. |
| `{"text":1}x` / `{"text":1,"x":[}` | INVALID_JSON, не INVALID_TEXT_TYPE. |
| `{"text":"\uD83D\uDE00"}` / `{"text":"\uD800"}` | Parsed U+1F600 / INVALID_UNICODE. |
| `{"text":"\uDE00"}` / `{"text":"\q"}` | INVALID_UNICODE / INVALID_JSON. |
| `{"text":"\uD800x"}` | INVALID_UNICODE: после high нет немедленного low escape prefix. |
| `{"text":"\uD800\uZZZZ"}` / ввод заканчивается сразу после `{"text":"\uD800\u12` | INVALID_JSON: second escape prefix есть,4hex malformed/truncated. |
| `{"text":"\uD800\u0061"}` | INVALID_UNICODE: second escape синтаксически valid, scalar не low. |
| Prefix `{"text":"","x":[` +507 чисел0 через comma + `,"\q"]}` | LIMIT_EXCEEDED на начале513-го token, до malformed escape внутри string. |
| Тот же prefix с507 числами, затем `"\q"]}` без comma | INVALID_JSON: string недопустим на месте separator, token не списывается. |
| Base `{"text":""}` =11bytes; вставить4085 ASCII `a` в text |4096bytes, Parsed;4086 ASCII даёт LIMIT_EXCEEDED. |
| В text вставить2042 `я` и один ASCII `a` |4096bytes, Parsed;2043 `я` без `a` =4097bytes, LIMIT_EXCEEDED. |
| `{"text":"","x":[` +505 чисел0 через comma + `]}` |512tokens, Parsed;506 чисел даёт513 и LIMIT_EXCEEDED. |
| `{"text":"","x":` +15 открытых array +0 +15 закрытых array + `}` | depth16, Parsed;16 array даёт depth17 и LIMIT_EXCEEDED. |
| Raw unpaired U+D800 при сумме до лимита, после него большой suffix | INVALID_UNICODE, suffix не нужен для решения. |
|4097 ASCII bytes, затем raw unpaired U+D800 | LIMIT_EXCEEDED: preflight закончен до позднего Unicode нарушения. |

Oracles выше задают будущие проверки, не результаты выполненных тестов. Независимый tester
добавляет таблицу grammar, Unicode, boundaries и combined errors без использования production
констант как единственного ожидаемого значения. Успех синтетического parser не acoustic PASS.

## Критерии приёмки

Все AC до реализации OPEN. Для exact candidate требуются отдельные tester evidence и review.

| AC | Дано/Когда/Тогда | Проверка и ожидаемое доказательство |
| --- | --- | --- |
| AC-01 | Любой non-null String, включая oversized/malformed; parse возвращает закрытый детерминированный Result без valid-input requires. | API/source audit, повторные/параллельные вызовы, отказ без исходного JSON/exception/payload. |
| AC-02 | Один корректный root object с string text и допустимыми unknown полями; весь JSON валиден. | Literal extraction/empty/case/escaping/unknown-container/number grammar fixtures; exact Parsed.text, no normalization. |
| AC-03 | Raw Unicode/UTF8 preflight при4096 и4097bytes либо unpaired scalar. | ASCII/multibyte/supplementary/escaped literal bounds и комбинированная first-failure таблица; нет полного encode/copy oversized input до gate. |
| AC-04 | Grammar требует containers/NAME/primitive; depth и tokens достигают16/512 либо превышают. | Exact15/16array и505/506zero literal constructions; punctuation counts0; combined grammar/budget precedence. |
| AC-05 | Unknown object содержит duplicate decoded NAME, malformed JSON/escape либо invalid surrogate. | Root/nested/escaped-alias duplicates, every escape/surrogate class, strict whitespace/root/trailing tests; exact reason. |
| AC-06 | Root text отсутствует/не string, а неизвестные поля или tail ещё содержат нарушение. | Полный обход перед semantic reason; missing/type при иначе valid JSON, malformed/limit/Unicode priority cases. |
| AC-07 | Недоверенный вход любого размера, повторные вызовы. | Source allocation/complexity audit, controlled oversized-input fixtures, bounded recursion/temporary strings/key sets, no state/I/O/native/deps/wiring; старые regressions unchanged. |
| AC-08 | Exact принятые S84/plan и implementation candidate. | Полные обязательные software gates, raw evidence, отдельный tester и независимый reviewer exact SHA; no native/upstream/route/ASUS/full B3 claim. |

## Независимая проверка и откат

Отдельный tester составляет план каждого AC до кода, независимый reviewer принимает exact S84/plan.
Изменение grammar/error/budget/API возвращает документы на принятие до зависимой реализации.
Первичный отказ сохраняется, ожидаемые результаты не меняются ради кода. Новая feature не требует
искусственного RED отсутствующего класса. После реализации обязательны project/core/Android gates,
source/API/allocation audit и matching CI; они не являются аппаратной проверкой.

Откат — revert изолированных новых core/tests/docs. Нет persisted state, данных, сетевых операций,
миграций, моделей или переключения provider. #83, native allocation/streaming, #59 и ASUS остаются
отдельными; принятие этого parser не закрывает их и не подменяет исторические CI/ASR доказательства.
