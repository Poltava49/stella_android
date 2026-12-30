# Повторная публикация build assets: source-only proposal v0.1

**NOT ACCEPTED / NO CODE OR RUN GRANT.** Исследователь/технический писатель
`search92_run_packet`; база `498e43b4ab409133f9b7b4cee5b1d93fd534833e`, отдельная ветка
`docs/build-incremental-reuse`. Прочитаны AGENTS.md, writer INSTRUCTIONS/TOOLS и handoff
из этой базы. Изменён только этот документ. Issue и решение ROOT ещё не созданы.

## Вывод и доказательства

Причина лишней LLM publication подтверждена source: `prepareLlmAssets` всегда запускается
(`app/build.gradle.kts:41–53`, `outputs.upToDateWhen { false }`) и является dependency
preBuild/configureCMake. Source-output `.llm-cache/llama.cpp` намеренно не объявлен Gradle
output: комментарий запрещает Gradle pre-create неверифицированного native source.
Удалять эту защиту для UP-TO-DATE нельзя.

`prepare_llm_assets.prepare_assets` каждый раз проверяет cached archive/tiny hash, заново
извлекает archive в новый stage, пишет marker и без сравнения содержимого вызывает
publish. extract_source пишет файлы через `open("xb")`, без восстановления tar mtime.
publish переименовывает прежний owned destination в `.previous`, stage в destination,
затем удаляет backup. Поэтому равные source bytes не сохраняют прежние inode/mtime.
`install_file` также заменяет tiny fixture новым verified temporary, кроме source==target.
CMakeLists.txt:13–18,34 включает именно этот source tree через add_subdirectory.
Это конкретный механизм ненужного изменения native inputs, даже при androidTest-only delta.

Actual `CENTRAL/97-p05-red-test-build-f4eec264.log`: строка10 ASR **UP-TO-DATE**,
11 prepareLlmAssets executed,51/55 и62/66 configure/buildCMake для обеих ABI executed,
27 production Kotlin UP-TO-DATE,54 test Kotlin rebuilt;85–86 SUCCESS4m42s,10 executed/
42 up-to-date.283.82s — переданное ROOT внешнее elapsed, не native task timing.
Та же последовательность есть в full d670:18–19,51–73 и8a57:12–14,65–75.

**Гипотеза ASR+LLM как общая причина неверна для этого run:** ASR не запускался и CMake
не включает его generated assets. ASR publisher тоже заменяет равное содержимое, но это
отдельная потенциальная оптимизация после фактического запуска ASR task.
Статус CMake task executed не доказывает компиляцию всех translation units. В данных logs
нет compiler commands/Ninja dirty reasons/per-task timing/парных mtime snapshots.
Связь конкретного полного native recompile с mtime и его доля283.82s — **UNKNOWN**.
Возможны CMake configure overhead, test Kotlin/dex/package, daemon startup или иные
native inputs. Экономию минут нельзя обещать по этим logs; benchmark здесь не проводился.

Source blobs в базе byte-identical actual f4eec264:

| Файл | Git blob |
| --- | --- |
| `tools/prepare_llm_assets.py` | `967dc32d7fb5173a828300bc6da814c1a8b306c6` |
| `tools/prepare_asr_assets.py` | `1dce96838b29bee61e75834b228eec8a591f0e31` |
| `app/build.gradle.kts` | `f7c8ed4609e04b5fec75e669efaf9206cf85cf05` |
| `app/src/main/cpp/CMakeLists.txt` | `83b67c8efa9e4a4bdeae62d07cea8e354bb9e87c` |

SHA-256 logs соответственно f4eec/d670/8a57:
`1ede3aab4de12dfb19498a223f9319da56907c33b68b30416bc22d3bfd70812c`,
`43b722bd3f6d77dc2c5cfaa61ddd136162a9e1fd403290b0cc6d11e9c493b1e0`,
`bfe73e4ef7932397b9beb0d12df21707d6bc3379406f2552752e2736e26055ee`.

## Минимальный prospective контракт

Цель — не публиковать равные **проверенные** bytes повторно. Первый узкий вариант:
оставить Gradle wiring и полную cache/archive verification/extraction как есть;
после существующих ownership/`.previous` checks сравнить verified stage и owned output
по полному набору relative paths/types и file bytes. Marker сам не доказательство
равенства. При равенстве не rename/write/touch output, сохранить mtimes/inodes; temporary
stage удалит его прежний owner. Не брать равенство из size/mtime/cache marker без content.
Сравнение bounded по прежним archive limits, без следования symlinks/special entries.
Несовпадение использует прежний publication path; corrupt output не считается hit.

LLM install_file: source verify и destination symlink rejection остаются первыми;
равный regular destination с exact size/hash допускает skip replace. Неравный destination
заменяется прежним verified temporary. Corrupt cached artifact по-прежнему ошибка,
без redownload/обхода проверки. Пустой Gradle output ASR сохраняет прежний разрешённый
publication path; чужой nonempty output, wrong marker и `.previous` остаются отказом.
Ошибка сравнения не трактуется как cache hit. Исключения и rollback существующего rename
пути сохраняются. Нет новой interprocess concurrency гарантии; ROOT должен сохранить
exclusive publisher или принять отдельную locking спецификацию до параллельной записи.

ASR имеет два complete stages до publication, но publishes их **последовательно**:
это не общая atomic transaction. Skip не должен менять это обещание или скрывать отказ
второго output. Гарантия — прежняя per-directory complete publication с rollback при
ошибке stage.rename, не абсолютная crash/power-loss atomicity. Model weights/revision/
checksum, licenses/notices, Android packaging, ABI/CMake flags и build budgets неизменны.
Ускорение extraction/hashing или Gradle task skipping в этот первый вариант не входят.

## Конечные проверки до реализации и следующий шаг

Отдельный tester фиксирует семь synthetic non-native cases: (1) два equal stages —
mtime_ns/inodes/files/marker output неизменны; (2) same-size changed byte — verified
replacement; (3) missing/extra/nested path — не hit; (4) corrupt cache/fixture — прежний
отказ; (5) symlink/foreign marker/`.previous` — прежние refusal predicates; (6) injected
rename failure — old complete output восстановлен; (7) ASR equal main+changed test и
failure второго publish — прежняя последовательная семантика. Без sleeps: сравнивать
сохранённые stat values и rename/write counters, не вероятность filesystem timestamp tick.
Существующие `test_prepare_llm_assets.py` и `test_prepare_asr_assets.py` сохраняются:
они уже покрывают hash, unsafe archive, ownership, rollback и symlink, но не равный
повторный output с сохранением mtime. Здесь тесты не запускались.

ROOT решает, нужен ли issue для узкого LLM equal-content skip; ASR можно оставить вне
первого изменения, поскольку он не причина actual run. Затем отдельные S/P/review до
кода. Performance acceptance требует отдельного разрешённого наблюдения task timings/
Ninja reasons на exact candidate; не менять пороги ради доказательства ускорения.
Откат — revert будущей skip ветви, возвращающий прежнюю verified publication. Сейчас
только source/log read и diff-check; без builds/benchmark/native/ADB/model/network,
cache deletion, production edits или grants.
