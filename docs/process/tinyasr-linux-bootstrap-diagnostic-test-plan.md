# Linux bootstrap: план независимой проверки диагностики

## Версия и независимость

- Родитель: #106. План P0.2, tester `mvp_blocker_check`.
- S: [Первый Linux bootstrap](tinyasr-linux-bootstrap-first-failure.md), commit
  `e728e45b857e6c2d5915073194710f81ce74ff1e`, S0.2, SHA256
  `d315e98a469bc4b63412d85b55d8e41e8d77ba1454f692aa0d7ecb6fb9861573`.
- База docs-ветки: `eac455a8b6d7b34a3a8c732049cdb339e9453a4b`; P0.1
  `ceff7e4043c8b8b2859913debb6587d6382dccf3`. Новый S импортирует ROOT отдельно.
  Проверяемый helper до изменения:
  `tools/prepare_tinyasr_native.py` из `596cc8a76a87607f9a87b69abae52870ef849b0b`.
- Tester не пишет диагностическую реализацию. Независимый reviewer назначается ROOT.
- Статус: DRAFT, до кода. Никакой запуск этим планом не разрешён.

## Закрытый oracle S0.2

Stages ровно `UNSCOPED`, `SOURCE_TREE`, `NDK_PREPARATION`, `PRE_CARGO`.
Вложенный worker наследует статический этап caller; payload не выбирает stage.

| Existing predicate | Stage | Code |
| --- | --- | --- |
| Source inventory pin | SOURCE_TREE | SOURCE_INVENTORY_PIN |
| Exact24 source files | SOURCE_TREE | SOURCE_FILE_COUNT |
| NDK revision mismatch | NDK_PREPARATION | NDK_REVISION |
| Ambient ancestor Cargo configuration refused | PRE_CARGO | AMBIENT_CARGO_CONFIG |
| Любой другой отказ | Текущий статический stage | UNCLASSIFIED |

Ровно эти пять codes. Known code ставится в predicate, не по str/repr исключения;
обычный ValueError с тем же message остаётся UNCLASSIFIED. Known code требует
safe type ValueError. Safe types ровно TimeoutError/OSError/ValueError/RuntimeError/
OtherError, ordered isinstance в этом порядке, затем OtherError. Динамическое имя
подкласса не выводится. Порядок проверяется, включая TimeoutError как OSError subtype.

Diagnostic: ровно `version/stage/code/type`, version — integer1 (не bool).
Worker success: ровно `ok/result`, ok=true, result неизменён.
Worker failure: ровно `ok/errorType/message/diagnostic`, ok=false, message=literal
redacted, errorType=inner safe category. Невалидный envelope/пара/лишний ключ не
печатается; сохраняется parent ValueError с diagnostic текущего parent stage,
UNCLASSIFIED/ValueError. Byte cap остаётся прежним.

Failure receipt: ровно `version/phase/errorType/status/diagnostic`, version1,
phase=исходный action, status=FAILED_OR_UNKNOWN_NO_RETRY. errorType — outer safe
category, diagnostic.type — inner safe category при прежнем worker wrapper.
Для handled failure CLI stderr содержит ровно одну строку:
`TinyASR preparation refused: OUTER_TYPE; stage=STAGE; code=CODE; type=SAFE_TYPE; no retry or repair`.
Исключены str/repr/traceback/raw pipe/пути/argv и динамические имена классов.
Direct API сохраняет primary по identity/args/type; fork сохраняет прежний wrapper,
не межпроцессную identity. Secondary receipt/cleanup errors не меняют primary
stage/code/type; notes используют только safe category. CLI catch tuple не
расширяется на BaseException: direct unknown BaseException остаётся у caller.
Success receipts, acquire result и measurement manifest неизменны.

## Конечная матрица

| Семейство | AC | Вход и способ | Независимый oracle |
| --- | --- | --- | --- |
| LD01 | D1 | Два раздельных малых source fixtures. Первый имеет неверный checksum inventory. Второй имеет верный checksum и 23 rows вместо 24. Реальный `source_tree`, fake только предыдущего toolchain leaf. | Оба дают SOURCE_TREE, но SOURCE_INVENTORY_PIN и SOURCE_FILE_COUNT соответственно. Первый отказ не доходит до второго predicate. Второй не запускает extractor/Cargo. Sentinels отсутствуют во всём выводе. |
| LD02 | D1 | Малый собственный SDK fixture с восемью обычными файлами closure и неверной revision в source.properties. Реальный `installed_ndk`/`ndk_closure`; предыдущие стадии заменены конечными fake leaves. | NDK_PREPARATION + NDK_REVISION, отличимый от обоих LD01. Ноль installer/external command вызовов. |
| LD03 | D1 | Toy source с `.cargo/config.toml` в собственном предке. Предыдущие stages — fake leaves; настоящий pre-Cargo predicate. | PRE_CARGO + AMBIENT_CARGO_CONFIG. Runner не вызван, ready/native/measurement output отсутствуют. |
| LD04 | D1, D2 | Фиксированные TimeoutError/OSError/ValueError/RuntimeError; динамические неизвестный exception и ValueError subclass с sentinel в message/path/repr/class name. Отдельно обычный ValueError с literal known-predicate message. | UNCLASSIFIED, статический этап вызывающего участка и безопасный type/fallback из allowlist S0.2. Ни одна sentinel-строка не покидает worker через pipe, receipt, управляемые stdout/stderr или note. Direct unknown BaseException проверяется у caller без перехвата CLI. |
| LD05 | D2 | Primary ValueError и primary BaseException подкласс; по одному вторичному отказу записи failure receipt и own-lock cleanup. Точный первичный объект сохраняется тестом. | В процессе наружу выходит тот же primary (`is`, args/type неизменны), прежний приоритет; direct BaseException не ловится CLI. Вторичная ошибка не становится stage/code первичного отказа. Вторичные сведения только в принятой безопасной форме. Это четыре конечных сочетания, не Cartesian campaign. |
| LD06 | D2 | Девять конечных envelope variants: unknown stage; другой разрешённый stage против caller; unknown code; unknown type; extra key; неверная stage/code pair; version=true; diagnostic=null; превышение прежнего receipt cap. Только синтетический pipe. | Недоверенные поля не печатаются и не принимаются как известный predicate. Сохраняются существующие отказ/unknown и cap; не появляется ready output. Fallback ровно parent stage/UNCLASSIFIED/ValueError. |
| LD07 | D1, D2 | Один нормальный toy result и один заранее известный отказ через реальный diagnostic/CLI path с fake external leaves. | Success result не меняется. Failure: exit1, прежние поля failure-build.json и их значения, ровно пять receipt keys и четыре diagnostic keys S0.2. CLI выводит только stage/code/type из закрытого набора. acquire/workflow/argv/pins не меняются. |
| LD08 | D2 | Один локальный worker, который не завершает action, и read-only diff прежних deadlines, stop grace, caps, predicates и количества effect calls. | Прежний timeout/termination protocol, без следующего stage и без retry. Только после подтверждённого reap можно считать worker завершённым; timeout/unknown не становится success. Числа и проверки не ослаблены. |

Для LD01–LD04 каждый raw channel сканируется на отдельные ASCII и Unicode sentinels,
включая абсолютный toy path. Наличие только слова `redacted` не заменяет проверку
различимых кодов. Expected mappings и schema keys выше фиксированы S0.2 до реализации.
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
