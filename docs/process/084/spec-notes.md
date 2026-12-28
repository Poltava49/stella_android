# #84: передача технического писателя

Writer parser84_writer, архитектор root. S84v1.0 до кода, база
`1496cd46401cfaba02ca0171614cfdade2d5c7c4`, ветка docs/84-wake-result-parser.
Область записи: только этот файл и [спецификация](../../specs/084-wake-result-parser.md).
Статус READY FOR INDEPENDENT PLAN / NOT ACCEPTED. Writer не принимает собственный результат.

## Прочитанные входы

- AGENTS.md; agents/technical-writer/INSTRUCTIONS.md и TOOLS.md; docs/spec-template.md.
- S52v1.1 clause6, особенно строка42:4096UTF8/depth16/512tokens/strict Unicode/duplicate keys.
- Независимый `83-independent-scope-review.json`, точный source audit B3: batch whole-PCM decoder
  не streaming boundary; JSONObject не задаёт bounded strict parser; upstream native result String
  уже выделен до parser. Реализация native/system RAM данным документом не доказана.
- Исходный API/порядок ошибок/границы/исключения переданы архитектором root в задании #84.

## Уточнение до заморозки

Первичная формулировка задания считала colon/comma в512tokens. Writer сравнил её с S52 clause6
и вернул контрпример: punctuation counting отвергает некоторые JSON, допустимые по старому
semantic token budget. Root лично перечитал S52 и подтвердил correction до кода: BEGIN/END/NAME/
primitive каждый1, colon/comma0. S84 фиксирует именно S52 правило. Старый контракт не менялся,
ожидания не подгонялись под реализацию; кода ещё нет.

API уточнён явно: object WakeResultParser; nested sealed Result, Parsed(text), Rejected(reason),
Reason из5 кодов. Error precedence и preflight сравнивают исходный UTF8 byte size, не decoded text.
Неизвестные значения полностью валидируются, semantic missing/type text отложены до конца.
Встроенные literal boundary oracles:11byte empty-text base,4085ASCII,2042я+ASCII,505zero tokens,
15 nested arrays. Это будущие expected values, не выполненные тесты.

## Ограничения и передача

AC-01…08 пока OPEN. Следующий адресат — отдельный tester для exact независимого плана, затем
независимый reviewer для обоих документов. Только после этого разработчик пишет новые файлы.
Нет root/Android/native/ASR/audio/emulator/CI экспериментов, product/test edits, JSON dependency,
keyword matching, authority, user data или permission claim. #83/B3 в целом, upstream allocations,
ASUS и full MVP OPEN. No requires(valid/boundedJSON) и нет total-native-memory обещания.

Статические проверки выполняются без тяжёлой сборки; точные commit/hashes/команды переданы отдельно.
Full обязательные gates нужны после кода и до принятия exact candidate. Откат — revert docs/new module.
