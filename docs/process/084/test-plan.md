# #84: независимый план parser результата

## Версия и независимость

P84v1.0, tester `parser84_tester`. Статус **PLAN READY / NOT ACCEPTED / NOT EXECUTED**.
Issue [#84](https://github.com/Poltava49/stella_android/issues/84), parent #83/B3.
База `1496cd46401cfaba02ca0171614cfdade2d5c7c4`; frozen S84v1.0 получена коммитом
`368b855fbfed95839e488040d67419d54c07b3d6`.
[Спецификация](../../specs/084-wake-result-parser.md) SHA-256
`44e4ad57d3fc97069a7c5170f7ba7021e502353a72ec6b21f847db61d6876688`;
[заметки писателя](spec-notes.md) SHA-256
`8154902eda3ac6bba09e68d7eb7c2aee2a724608f247316837e6ef79788ad6ca`.
Точный коммит и hash этого плана фиксирует интегратор вне принимаемого коммита.

Прочитаны AGENTS.md, tester INSTRUCTIONS/TOOLS, template test-plan, полные S84/notes и S52clause6.
Tester не пишет проверяемую реализацию. Здесь только план и его [заметки](tester-notes.md).
До independent precode acceptance executable tests и product не создаются. Новый parser отсутствует
на базе: искусственный RED отсутствующего класса не требуется. Независимый ревьюер назначается root.

## Матрица AC до кода

| AC | Нормальный oracle | Отказ/граница | Группы, среда и доказательство |
| --- | --- | --- | --- |
| AC-01 | Закрытый API, любой non-null String, exact Result, повторяемость | Malformed/oversized не требуют valid-input предусловия; Rejected без payload | F01/F13, source/API audit и будущие JVM XML |
| AC-02 | Точный decoded root text, допустимые неизвестные значения | Без trim/case folding/Unicode normalization; строгие числа | F02/F05, literal JVM fixtures |
| AC-03 | Raw Unicode и UTF8 budget4096 inclusive |4097, unpaired и first-failure порядок | F03/F04/F11, literal boundaries плюс source preflight audit |
| AC-04 | Root depth1, depth16 и512 tokens допускаются | Depth17/token513 и delimiter/body precedence | F09/F10/F11, independent constructions |
| AC-05 | Unknown fields полностью проверены | Duplicates любого object, grammar/escape/surrogate/root/tail | F06/F07/F08/F11, exact closed reason |
| AC-06 | Missing/type reasons только после valid whole JSON | Поздние malformed/limit/Unicode не скрываются ранним text type | F11/F12, paired combined-error fixtures |
| AC-07 | Own allocation bounded, вызовы независимы | Oversized input не кодируется целиком, нет retained input/global state | F13/F14, source audit и controlled JVM fixtures; upstream/native отдельно OPEN |
| AC-08 | Exact принятые docs/candidate имеют все software gates и independent reports | Skip/чужой SHA/непроверенный обязательный AC запрещает PASS | F14, actual local logs/XML/coverage/CI и independent review |

## Формат будущего evidence

Для каждого F01…F14 сохранить exact candidate, test method IDs, входы или построение из literal
чисел, exact Parsed.text/Rejected.reason и реальный disposition. Числа4096/16/512 и ответы не
читать из production constants как oracle. Проверять весь результат, а не только isSuccess.
Source audit указывает реальные пути/строки и проверенные границы; самоописание автора недостаточно.
Все группы обязательны. Ниже записаны expected values, результаты исполнения пока отсутствуют.

### F01 — API и закрытый результат (AC-01, AC-07)

Проверить `com.samantha.core.WakeResultParser`, object и `parse(String): Result`, вложенные
sealed Result/Parsed(text)/Rejected(reason), ровно5 Reason из S84. Parsed содержит только decoded
text, Rejected только Reason; API не возвращает input/offset/exception/model path/authority.
Обычные malformed inputs из F06/F07 возвращают Rejected, не бросают syntax exceptions.
Source audit: нет catch(Error/Throwable), маскирующего fatal JVM Error как обычный Rejected;
не вводить искусственный production hook для инъекции fatal Error. Нет default valid-input guard.
Повторить один valid и один invalid input последовательно после других результатов: exact equality.

### F02 — Extraction без нормализации (AC-01, AC-02)

`{"text":""}` → Parsed(пустой text). `{"text":" СамАнТа "}` → точный ` СамАнТа `.
`{"\u0074ext":"a"}` → Parsed("a"). Unknown object/array включают все primitive types и
контейнеры: `{"text":"z","x":[true,false,null,{},[],{"n":1e9999}]}` → Parsed("z").
Root text до и после unknown полей даёт тот же exact output. `{"text":"\\\"\/\b\f\n\r\t"}`
декодирует последовательность backslash, quote, slash, U+0008/U+000C/U+000A/U+000D/U+0009.
Текст U+00E9 и text U+0065+U+0301 остаются разными Parsed.text; literal и escaped формы одного
scalar равны. Empty/пробелы/слово «саманта» сами не выдают Match или другие effects.

### F03 — Raw Unicode и исходные UTF8 bytes (AC-03, AC-05)

В valid string проверить raw U+007F/U+0080/U+07FF/U+0800/U+D7FF/U+E000/U+FFFF,
raw пары U+D800+U+DC00 и U+DBFF+U+DFFF. Все Parsed с исходными decoded code units;
noncharacters U+FDD0/U+FFFF допустимы. U+FEFF внутри string допустим. ASCII=1byte,
U+0080/U+07FF=2, U+0800 и non-surrogate BMP=3, любая valid supplementary pair=4.
Raw lone high/low, high+ASCII, high+high, low+high в любом месте input → INVALID_UNICODE.
Input `!` с raw lone surrogate позже → INVALID_UNICODE: preflight предшествует grammar.
Raw control scalar сам по себе valid Unicode; его JSON допустимость проверяет F06, не preflight.

### F04 — Byte boundaries без production constants (AC-03, AC-07)

Base `{"text":""}` занимает11 UTF8bytes.4085 ASCII `a` в text →4096bytes/Parsed;
4086 `a` →4097/LIMIT_EXCEEDED.2042 `я` +ASCII `a` →4096/Parsed;
2043 `я` →4097/LIMIT_EXCEEDED.1021 U+1F600 +ASCII `a` →4096/Parsed;
1021 U+1F600 +два ASCII `a` →4097/LIMIT_EXCEEDED.
1361 U+0800 +два ASCII `a` →4096/Parsed; добавить ещёASCII →4097/LIMIT_EXCEEDED.
680 textual escapes `\u0061` +5ASCII `a` внутри text →4096/Parsed с685 `a`;
добавить1ASCII →4097/LIMIT_EXCEEDED: бюджет считает исходный escape за6bytes.
4096 ASCII spaces →INVALID_JSON, а4097 spaces →LIMIT_EXCEEDED: preflight раньше empty grammar.
Проверить4095 bytes перед valid supplementary pair →LIMIT_EXCEEDED, без частичного принятия scalar.

### F05 — JSON numbers только ASCII grammar (AC-02, AC-05)

В unknown `x` допустимы0,-0,1,-1,10,0.0,-0.01,1e9,1E+9,1e-9,1e9999,-1.2E-9999;
для каждого whole root с text"ok" →Parsed("ok"). Никакой conversion/finite predicate.
`+1`,01,-01,.1,1.,1e,1e+,--1,NaN,Infinity,-Infinity,truex,nullx →INVALID_JSON.
Unicode digits U+0661/U+FF11 вместо первой цифры, после ASCII integer, после минуса,
в fraction и exponent →INVALID_JSON. Значения string с этими digits допустимы и сохраняются.
Проверить numbers перед comma/closing bracket/closing object и whitespace; delimiter не входит в число.

### F06 — Root, delimiters, whitespace и raw controls (AC-01, AC-05)

Все четыре JSON whitespace U+0020/U+0009/U+000A/U+000D до/между tokens/после root допустимы;
если text"a", результат Parsed("a"). Каждый raw codepoint U+0000…001F внутри string
даёт INVALID_JSON (включая tab/LF/CR). Остальные допустимые raw string scalars сохраняются.
U+00A0/U+000B/U+000C/U+2028 вне string →INVALID_JSON; inside string допустимы,
кроме U+000B/U+000C, которые входят в raw-control запрет. Leading U+FEFF →INVALID_JSON.
Пустой input, whitespace-only, root[]/"a"/0/true/null, comments, unquoted NAME, single quotes,
missing colon/comma, doubled comma, trailing comma object/array, unmatched delimiters,
unterminated string/container, два root object и любой trailing non-whitespace →INVALID_JSON.
Trailing valid JSON whitespace после единственного root с text"a" →Parsed("a").

### F07 — Escapes и escaped surrogate precedence (AC-02, AC-05)

Проверить каждый допустимый simple escape и4 hex позиции с ASCII0…9/a…f/A…F у `\uXXXX`.
Unicode digits U+0661/U+FF11 в любой hex позиции →INVALID_JSON.
`{"text":"\uD83D\uDE00"}` →Parsed U+1F600; граничные пары D800/DC00 и DBFF/DFFF допустимы.
Lone escaped low, high без немедленного textual prefix `\u` (end/quote/x/backslash-q),
или high +valid escaped non-low →INVALID_UNICODE. High +prefix `\u`, но malformed hex
или truncated0/1/2/3 hex digits →INVALID_JSON. В частности `\uD800\uZZZZ`, `\uD800\u12` →INVALID_JSON.
Обычный escape `\q`, `\U0000`, `\x00`, dangling backslash и malformed/truncated first `\u` →INVALID_JSON.
Raw high+low рассматривает F03; escape pair не принимается частично. JSON unescaping не выполняет
Unicode normalization. В NAME действуют те же правила, включая неизвестные nested objects.

### F08 — Duplicate decoded keys во всех object (AC-02, AC-05)

`{"text":"a","\u0074ext":"b"}` →INVALID_JSON. Nested unknown
`{"text":"","x":{"a":0,"\u0061":1}}` →INVALID_JSON. То же внутри object в array.
Две одинаковые supplementary keys, одна raw U+1F600 и одна `\uD83D\uDE00`, →INVALID_JSON.
Keys U+00E9 и U+0065+U+0301 различны; `a` и `A` различны; один key в разных sibling object
не duplicate. Эти valid unknown constructions с root text"ok" →Parsed("ok").
`{"Text":"a"}` →MISSING_TEXT; `{"text":"a","Text":"b"}` →Parsed("a").
Одинаковый empty NAME в одном object →INVALID_JSON. Duplicate NAME проверяется после его
полного decoding, до обхода value; malformed escape в самом втором NAME обнаруживается раньше
сравнения. Unknown поля не освобождаются от duplicate/Unicode/grammar/budget проверки.

### F09 —512 semantic tokens и charge order (AC-04, AC-05)

`{"text":"","x":[` +505 чисел0 через comma + `]}` →512tokens/Parsed;
506 чисел →513tokens/LIMIT_EXCEEDED. Формула независима: root BEGIN/END2, NAMEtext1,
string value1, NAMEx1, array BEGIN/END2, Nprimitive =N+7. Colon/comma0.
`{"text":"","x":[` +507 чисел0 через comma + `,"\q"]}` →LIMIT_EXCEEDED на начале513-го
string token до bad escape. Те же507 чисел, затем `"\q"]}` БЕЗ comma →INVALID_JSON,
потому что string недопустим на месте separator и не списывает token.
Дополнительный paired vector:507 чисел и `]}` →LIMIT_EXCEEDED на END_ARRAY token513;
507 чисел и `:0]}` →INVALID_JSON на неправильном separator до попытки charge.
Primitive types/string/NAME/container BEGIN/END каждый считают1; допустимые punctuation/whitespace0.
При valid512token fixture достаточно byte budget; не смешивать с отдельным4096 пределом случайно.

### F10 — Depth16 inclusive, root1 (AC-04, AC-05)

`{"text":"","x":` +15 открытых `[` +0 +15 закрытых `]` +`}` →depth16/Parsed;
16 arrays →depth17/LIMIT_EXCEEDED. Primitive не добавляет depth.
Независимо: prefix `{"text":"","x":` +15 раз `{"k":` +0 +15 закрывающих `}`
+root `}` →depth16/Parsed;16 child objects →depth17/LIMIT_EXCEEDED. Mixed path из15
поочерёдных array/object с matching closures также depth16/Parsed; +1container →LIMIT_EXCEEDED. Token/byte budget этих fixtures
заведомо ниже512/4096. Контейнеры в sibling полях не суммируются: каждый pathdepth≤16 допустим.
Попытка17-го opening delimiter даёт LIMIT_EXCEEDED до чтения его содержимого.

### F11 — First failure и combined errors (AC-03, AC-04, AC-05, AC-06)

Raw lone U+D800 при сумме до лимита +большой suffix →INVALID_UNICODE.
4097 ASCIIbytes +raw lone U+D800 →LIMIT_EXCEEDED: suffix не сканируется.
4095 ASCIIbytes +raw lone U+D800 →INVALID_UNICODE, не предполагаем UTF8 replacement size.
Malformed JSON prefix +поздний raw lone surrogate в пределах4096 →INVALID_UNICODE (preflightfirst).
Root text1 +unknown malformedarray либо trailing `x` →INVALID_JSON, не INVALID_TEXT_TYPE.
Root text1 +depth17 unknown →LIMIT_EXCEEDED. Root text1 +unknown escaped lone low →INVALID_UNICODE.
Root БЕЗ text +unknown duplicate →INVALID_JSON, +token513→LIMIT_EXCEEDED,
+raw lone surrogate→INVALID_UNICODE. Иначеvalid whole JSON даёт semantic reason F12.
F07 определяет exact malformed-second-escape precedence; F09 — token/body/separator precedence.
Все combined fixtures задают literal expected reason, не «любой rejection».

### F12 — Отложенная root text семантика (AC-02, AC-06)

`{}` и `{"x":{"text":"nested"}}` →MISSING_TEXT; nestedtext не roottext.
Roottext со значениямиnull,true,false,0,[],{} при otherwisevalid JSON →INVALID_TEXT_TYPE.
Все эти значения полностью обходятся, включая non-string object/array в самом text:
`{"text":{"a":1,"a":2}}` →INVALID_JSON, не INVALID_TEXT_TYPE;
prefix `{"text":` +16 открытых `[` +0 +16 закрытых `]` +`}` →depth17/LIMIT_EXCEEDED.
Roottext empty string и supplementary valid string →Parsed. Правильный text не маскирует
поздний malformed unknown field. Дубликат roottext любой пары типов →INVALID_JSON.
Никакая semantic ошибка не разрешает пропустить remaining JSON/trailing check.

### F13 — Allocation, privacy и stateless calls (AC-01, AC-03, AC-07)

Source audit до первой input-size allocation: preflight не вызывает full toByteArray/regex/
JSON tree/копию input, останавливается на первом >4096scalar либо invalidrawUTF16. После gate
все strings/key sets ограничены общим input/token budget, recursion≤16, числа не материализуются
как BigDecimal, unknown tree/history/cache не сохраняются. Parsed/Rejected не удерживают lexer/input.
Многомегабайтный заранее созданный synthetic String с ранним byte overflow →LIMIT_EXCEEDED;
тот же с ранним lone surrogate →INVALID_UNICODE. Не утверждать early-stop по одному времени
выполнения: результат дополняет source proof, измерение точного heap не обещается.
Последовательные mixed valid/rejected calls не загрязняют следующий result. После кода4 controlled
workers по64 mixed calls с общим стартовым barrier и exact per-input oracles:256 корректных результатов.
Bounded await fixture только anti-hang, без sleep/скоростного oracle. Нет глобального mutable parser state,
I/O/threads/callbacks/dependencies/native/authority. Rejected.toString/fields не содержат synthetic secret marker.

### F14 — Старые regressions, gates и границы доказательства (AC-07, AC-08)

До кода независимый reviewer принимает exactS84/P84. После кода root исполняет тяжёлые проверки
последовательно; tester лично сопоставляет raw test XML IDs/dispositions с source и accepted plan.
`make android-check` (JDK17/SDK36/build-tools35.0.0) включает core:test/JaCoCo≥70%, lint и
Debug/AndroidTest/Release build. `make check` включает formatting/Ruff/mypy/docs/process tests/
coverage≥70%/diff/audit. Сохранить реальные exit/loghash/coverage, не пропускать обязательный gate.
Старые production/core/app tests/guards, decoder/models/deps/CI не меняются; source diff проверяется.
Новый parser сам по себе не подключён к Android. Обычный approved matching CI и final independent
review обязательны для завершения; artifact/XML/candidate hashes сверяются, skipped не PASS.
Никаких дополнительных ASR/native/аудио/эмулятор экспериментов от tester. Upstream String/native
allocation, acoustic match, streamingdriver, route/FGS/ASUS/full B3/MVP остаются OPEN/NOT_CHECKED.

## Среда, риски, результаты и откат

Только synthetic strings, включая surrogate code units, без данных пользователя. JVM17/core tests
после разрешения реализации; новые зависимости/JSON library не вводятся. Для parser нет cancellation,
clock или resource-lease API: не придумывать такие callbacks; проверяются отказ и отсутствие effects.
Группы сейчас NOT_EXECUTED. Все8softwareAC остаются OPEN до exact implementation/gates/evidence.
Изменение spec или существенного плана возвращает их на precode review. При первом несовпадении
сохранить SHA/input/actual vs expected, вернуть разработчику и не подгонять oracle. Новый SHA требует
актуальных checks/CI/review. Откат — revert изолированных новых docs/core/tests; данных/миграций нет.
