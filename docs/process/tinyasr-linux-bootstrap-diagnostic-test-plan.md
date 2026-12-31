# Linux bootstrap: план независимой проверки диагностики

## Версия и независимость

- Родитель: #106. План P0.1, tester `mvp_blocker_check`.
- S: [Первый Linux bootstrap](tinyasr-linux-bootstrap-first-failure.md), commit
  `eac455a8b6d7b34a3a8c732049cdb339e9453a4b`, SHA256
  `51c29d982bb8717371d0a1306276041ac16092f3c36f077a750e5472ce914193`.
- База плана: тот же commit. Проверяемый helper до изменения:
  `tools/prepare_tinyasr_native.py` из `596cc8a76a87607f9a87b69abae52870ef849b0b`.
- Tester не пишет диагностическую реализацию. Независимый reviewer назначается ROOT.
- Статус: DRAFT, до кода. Никакой запуск этим планом не разрешён.

## Закрытие контракта до кода

S задаёт три этапа и код `UNCLASSIFIED`, но ещё не фиксирует полный allowlist кодов,
безопасных типов и точные диагностические ключи worker/receipt/stdout. Это существенный
пробел для проверки закрытой схемы, а не разрешение разработчику выбрать произвольный
вывод. Writer и reviewer должны закрепить этот набор до кода.

Конечные oracle-якоря плана — четыре существующих predicates, без новых отказов:
`Source inventory pin`, `Exact24 source files`, `NDK revision mismatch` и
`Ambient ancestor Cargo configuration refused`. До принятия S/P каждому назначается
один фиксированный код. В принятом документе нужна таблица «predicate → stage/code»;
она не строится из тестируемой реализации во время теста. Предлагаемые имена:
`SOURCE_INVENTORY_PIN`, `SOURCE_FILE_COUNT`, `NDK_REVISION`, `AMBIENT_CARGO_CONFIG`.
Этапы соответственно `SOURCE_TREE`, `SOURCE_TREE`, `NDK_PREPARATION`, `PRE_CARGO`.
Имена — предложение для принятия, а не уже существующий API.

Существующие `version`, `phase`, `errorType`, `status` сохраняют значения и смысл.
Writer определяет точное место stage/code: отдельное закрытое diagnostic-поле либо
отдельный закрытый envelope. Проверка не допускает произвольного расширения схемы.
Для неизвестного исключения код ровно `UNCLASSIFIED`; не допускаются сообщение,
путь, repr/traceback или динамическое имя пользовательского exception-класса.
Список безопасных type и fallback также нужно закрепить. Внутри процесса исходный
exception остаётся primary по identity; перенос этого объекта через fork не обещается.

## Конечная матрица

| Семейство | AC | Вход и способ | Независимый oracle |
| --- | --- | --- | --- |
| LD01 | D1 | Два раздельных малых source fixtures. Первый имеет неверный checksum inventory. Второй имеет верный checksum и 23 rows вместо 24. Реальный `source_tree`, fake только предыдущего toolchain leaf. | Оба дают SOURCE_TREE, но разные заранее закреплённые коды. Первый отказ не доходит до второго predicate. Второй не запускает extractor/Cargo. Sentinels отсутствуют во всём выводе. |
| LD02 | D1 | Малый собственный SDK fixture с восемью обычными файлами closure и неверной revision в source.properties. Реальный `installed_ndk`/`ndk_closure`; предыдущие стадии заменены конечными fake leaves. | NDK_PREPARATION + закреплённый NDK_REVISION, отличимый от обоих LD01. Ноль installer/external command вызовов. |
| LD03 | D1 | Toy source с `.cargo/config.toml` в собственном предке. Предыдущие stages — fake leaves; настоящий pre-Cargo predicate. | PRE_CARGO + закреплённый AMBIENT_CARGO_CONFIG. Runner не вызван, ready/native/measurement output отсутствуют. |
| LD04 | D1, D2 | Неизвестный exception с sentinel в message, path, repr и динамическом имени класса; обычный ValueError с теми же данными. | UNCLASSIFIED, статический этап вызывающего участка и безопасный type/fallback из принятого allowlist. Ни одна sentinel-строка не покидает worker через pipe, receipt, stdout/stderr или note. |
| LD05 | D2 | Primary ValueError и primary BaseException подкласс; по одному вторичному отказу записи failure receipt и own-lock cleanup. Точный первичный объект сохраняется тестом. | В процессе наружу выходит тот же primary (`is`), прежние exit/status/приоритет. Вторичная ошибка не становится stage/code первичного отказа. Вторичные сведения только в принятой безопасной форме. Это четыре конечных сочетания, не Cartesian campaign. |
| LD06 | D2 | Worker envelope содержит неразрешённый stage, code или type; отдельно превышение прежнего receipt cap. Синтетический pipe, без внешнего worker payload. | Недоверенные поля не печатаются и не принимаются как известный predicate. Сохраняются существующие отказ/unknown и cap; не появляется ready output. Точное безопасное fallback определяет принятый контракт. |
| LD07 | D1, D2 | Один нормальный toy result и один заранее известный отказ через реальный diagnostic/CLI path с fake external leaves. | Success result не меняется. Failure: exit1, прежние поля failure-build.json и их значения, только принятые diagnostic keys. CLI выводит только stage/code/type из закрытого набора. acquire/workflow/argv/pins не меняются. |
| LD08 | D2 | Один локальный worker, который не завершает action, и read-only diff прежних deadlines, stop grace, caps, predicates и количества effect calls. | Прежний timeout/termination protocol, без следующего stage и без retry. Только после подтверждённого reap можно считать worker завершённым; timeout/unknown не становится success. Числа и проверки не ослаблены. |

Для LD01–LD04 каждый raw channel сканируется на отдельные ASCII и Unicode sentinels,
включая абсолютный toy path. Наличие только слова `redacted` не заменяет проверку
различимых кодов. Expected mappings и schema keys фиксируются до реализации.
Synthetic source/SDK hashes относятся только к явным входам соответствующих leaf
fixtures; глобальные production pins, профили и ожидаемые официальные checksum
не подменяются. Настоящие архивы и SDK для этих fixtures не нужны.

## RED, исполнение и доказательства

После принятия S/P и отдельного finite execution grant tester пишет новый test file.
Будущая команда: существующий verified Python `-m unittest -v <выделенный модуль>`;
точное имя модуля и candidate SHA фиксируются в grant, не выбираются из CLI-ввода.
Сначала LD01 и LD02 на исходнике должны показать потерю stage/code при корректно
достигнутых разных predicates. Это будущий RED, сейчас NOT_RUN. Compile/import error,
fixture error или timeout не считается этим RED. После source fix сохраняется
первый GREEN того же неизменённого oracle; повторов ради PASS нет.

Не более восьми семейств из таблицы; общий host budget ≤120s. Для LD08 один малый
worker с прежним stop-grace, весь случай ≤10s. Остальные fixtures — локальный tmpdir,
обычные файлы и управляемые fake leaves; запрещены настоящий HTTP/acquisition,
installer, Cargo/compiler, Gradle, native/model, ADB, setup и смена зависимостей.
План не увеличивает ни один production bound и не даёт нового bootstrap attempt.

Сохраняются exact SHA S/P/source/test, commands, первый return code, raw channels,
закрытые receipts, реальные уникальные test outcomes и source-only invariant diff.
Sentinel fixtures не содержат настоящих секретов. Пропуски — NOT_RUN, не PASS.
Actual FAIL run52895382679 и его hashes остаются неизменными. Его конкретная причина
по-прежнему UNKNOWN. План и будущие synthetic PASS не принимают Linux profile;
для нового actual bootstrap нужен отдельный ROOT grant.
