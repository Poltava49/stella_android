# Идемпотентная публикация LLM assets: спецификация v0.1

**DRAFT / NOT ACCEPTED. Зависимая реализация не разрешена.**

## Назначение и версии

Задание ROOT: source-only спецификация перед ускорением сборки Samantha Android.
Issue не назначено. Технический писатель: `build_reuse_contract`; архитектор и
интегратор: ROOT. База: `6990c341ca79d92447c842866796ffbfcfeabc83`;
ветка `docs/build-incremental-reuse`. Прочитаны AGENTS.md,
`agents/technical-writer/INSTRUCTIONS.md`, `agents/technical-writer/TOOLS.md`,
`agents/README.md` и [шаблон передачи](../../agents/templates/handoff.md).
Вход: [source-only proposal](build-incremental-reuse-proposal.md) v0.1.
Отдельный тестировщик и независимый ревьюер назначаются ROOT. План проверок ещё
не подготовлен. Полный коммит и SHA-256 точных байтов этого документа фиксируются
в передаче вне принимаемого коммита, без самоссылки.

## Цель и границы

После полной проверки входов повторная публикация равного дерева llama.cpp и
равного LLM fixture сохраняет существующие выходы. Это контракт корректности,
а не обещание ускорения: доля native compilation и экономия времени UNKNOWN.

Область будущего изменения: `tools/prepare_llm_assets.py`, его синтетические
проверки. Настоящий этап меняет только этот документ. ASR вне изменения.
Не меняются Gradle wiring и принудительный запуск `prepareLlmAssets`, CMake,
ABI, native flags, Android packaging, модели, revisions, checksums, лицензии,
CI, provider, бюджеты и права. Source-output не объявляется Gradle output.
Не пропускаются download/cache verification, extraction, проверка обязательных
файлов или проверка fixture. Ускорение hashing/extraction, build/benchmark,
ADB, запуск моделей, сеть и удаление рабочего cache не разрешены этим документом.

## Контракт

### Входы и доверие

Сохраняются текущие типы `Path` и `Artifact` и текущие pinned значения. Пути и
наличие marker не доказывают правильность содержимого. Перед сравнением каждый
cached artifact проходит текущие size и SHA-256 проверки. Повреждённый cache
остаётся ошибкой; автоматическое скачивание взамен повреждённого cache запрещено.
Archive проходит полный текущий validation/extraction с `MAX_FILES = 12000` и
`MAX_EXTRACT_BYTES = 268435456`. Stage новый, содержит обязательные
`include/llama.h`, `LICENSE` и точный текущий marker. Нельзя доверять дереву
из прошлого запуска вместо создания проверенного stage.

ROOT обеспечивает единственного publisher: во время проверки и публикации
никто не меняет stage, destination, fixture и их родителей. Новые гарантии
межпроцессной синхронизации, защиты от враждебной гонки и crash/power-loss
atomicity не добавляются. При отсутствии этой предпосылки зависимая реализация
требует отдельного контракта, а не неявного cache hit.

### Равенство полного дерева

Сравниваются stage и существующий destination, включая корни. Оба корня —
реальные каталоги, а не symlink. Каждый относительный путь перечисляется без
следования symlink; множество включает все regular files, каталоги, пустые
каталоги и marker. Не учитываются лишь корни как относительные имена.

Равенство означает одновременно:

1. Точное совпадение полного множества относительных путей и типа каждого пути
   (`regular file` или `directory`). Порядок перечисления не влияет на результат.
   Отсутствующий, лишний или иначе типизированный путь исключает равенство.
   Каталоги, не созданные текущим extractor, в том числе лишний пустой каталог,
   не игнорируются. Symlink, включая dangling symlink и symlink на каталог,
   socket, FIFO, device и иные специальные типы не являются допустимыми типами.
2. Для каждого regular file совпадают размер и SHA-256 полных байтов, включая
   marker. Marker, size, mtime, inode или их сочетание не заменяют checksum.
   Каждый destination file на пути успешного равенства прочитан полностью.
3. Проверка не выходит за дерево, не следует ссылкам и сохраняет текущие
   archive limits. Обход destination ограничен конечным набором stage paths
   плюс одним лишним entry для обнаружения несовпадения; чтение файла ограничено
   ожидаемым размером плюс одним байтом. Превышение границы не является hit.
   Ошибка lstat/read/hash/traversal, обнаруженная ссылка или специальный тип
   означает отказ без публикации, а не равенство. На первом доказанном обычном
   различии разрешён прежний replacement path; последующее содержимое старого
   дерева не служит доказательством hit и не разыменовывается.

POSIX uid/gid, permission bits, xattrs, timestamps и распределение hard links
не входят в равенство содержимого. Ownership здесь означает только текущую
проверку marker, а не право ОС или доверие к владельцу. Этот контракт не меняет
права файлов. Hard link допускается как regular file с проверкой его байтов;
проверяющий не пишет в существующий inode.

### Порядок отказов и публикации

До ветви равенства выполняются прежние предикаты `publish` в прежнем порядке:

- Если `<destination>.previous` существует или является symlink, отказ с
  требованием осмотра. Даже равное дерево не позволяет удалить backup или
  обойти этот отказ.
- Stage должен пройти `owned_directory`: реальный каталог и regular marker,
  не symlink, с точным `MARKER_CONTENT`.
- Symlink destination запрещён. Существующий destination без текущего ownership
  marker запрещён, включая пустой каталог, файл и wrong-marker каталог.

Если destination отсутствует, используется прежняя публикация полного stage.
Если допустимый destination и stage равны, отсутствуют rename, write, touch,
chmod, удаление или замена любого пути внутри destination и его корня. Их
inode и `mtime_ns` сохраняются. Проверка чтением может менять atime; его
неизменность не обещается. Временный stage убирает его прежний владелец.
Нельзя создавать `.previous` ради равного случая.

Обычное различие в owned destination ведёт в прежний путь: destination
переименовывается в `.previous`, затем stage в destination; после успеха backup
удаляется. Если rename stage завершается OSError, прежний backup возвращается
в destination и исходная ошибка передаётся вызывающему коду. Успешный rollback
оставляет полное прежнее дерево. Ошибка rollback или cleanup не скрывается как
успех; фактические destination/stage/`.previous` требуют осмотра перед повтором.
Неизвестный исход не разрешает слепой повтор, удаление или присвоение backup.
Этот контракт сохраняет нынешнюю per-directory публикацию и её пределы.

### Установка fixture и последовательность

`install_file` сначала полностью проверяет source по текущему Artifact. Затем
сохраняет отказ для symlink destination. Только существующий regular destination
с точным размером и SHA-256 полного содержимого допускает отсутствие replace.
Ошибка чтения/проверки destination не считается hit. Обычный size/hash mismatch
идёт по прежней установке через новый verified temporary и atomic replace.
Случай `source.resolve() == destination.resolve()` сохраняется после source
verification и symlink refusal. Нерегулярный destination не признаётся равным;
его существующий отказ/ошибка установки не обходится. Родительские каталоги и
соседние файлы fixture не становятся новым owned tree.

Сохраняется порядок `prepare_assets`: оба cached artifact проверены, stage
извлечён и проверен, source опубликован/сохранён, затем установлен fixture.
Это не общая транзакция source+fixture. Отказ fixture после успешной публикации
source не откатывает source. Не меняются отдельный Qwen guard и его ограничения;
общая `install_file` обязана соблюдать тот же контракт для любого переданного
Artifact. Нового разрешения на Qwen или сеть нет.

## Критерии приёмки

Все проверки ниже будущие, конечные и синтетические. Они выполняются после
принятия спецификации и плана, без native build, сети, моделей и sleeps.
Ни один AC сейчас не отмечен выполненным. Тестировщик задаёт точные команды
для candidate SHA. Для каждого случая используются временные каталоги,
малый pinned synthetic Artifact и instrumented filesystem операции.

- **AC-01 — равное дерево.** Дано owned destination и два независимо созданных
  равных verified stages с вложенными файлами и marker. После двух вызовов
  публикации прежние destination path set, bytes, inode и `mtime_ns` корня и
  каждого пути неизменны; `.previous` не создан. Проверка: снимки lstat и SHA-256
  до/после плюс нулевые счётчики rename/write/touch внутри destination. Stage
  cleanup не затрагивает destination. Доказательство: таблица снимков и counters.
- **AC-02 — обычное различие.** В пяти отдельных случаях изменить один байт
  при том же размере, удалить файл, добавить файл, добавить пустой вложенный
  каталог, заменить regular file каталогом. Каждый owned output не является
  hit; опубликованный полный набор путей/типов/checksums совпадает со stage,
  backup после успеха отсутствует. Проверка: конечная таблица пяти случаев,
  rename counters и full-tree manifest до/после.
- **AC-03 — проверка входов обязательна.** Для равного output отдельно повредить
  cached archive, cached fixture, archive entry с unsafe path и отсутствие
  обязательного `include/llama.h`. Каждый случай даёт прежнюю ошибку до
  публикации; выходы неизменны, redownload не происходит. Проверка: четыре
  synthetic cases, счётчики verification/extraction и запрещённый network stub.
- **AC-04 — ownership и backup.** Для равного содержимого отдельно создать
  foreign marker, отсутствующий marker, пустой unowned destination,
  `.previous` directory и dangling `.previous` symlink. Каждый случай даёт
  прежний refusal; ни destination, ни backup не меняются. Отдельно markerless
  stage отвергается. Проверка: шесть cases, ошибка и до/после manifests;
  равенство не обходит refusal.
- **AC-05 — типы, пределы и ошибки сравнения.** Отдельно проверить symlink
  корня destination, marker symlink, вложенный file symlink, directory symlink,
  dangling symlink, FIFO; затем injected lstat/read failure и превышение
  размера/числа entries. Root/marker случаи сохраняют прежний refusal; остальные
  обнаруженные unsafe entries и ошибки дают отказ без hit и публикации.
  Обычное превышение как доказанное различие допускает прежний replacement
  согласно контракту. Проверка: конечная таблица исходов, bounded read/visit
  counters, отсутствие обращения к symlink target и отсутствие writes при отказе.
- **AC-06 — rollback.** Для owned различного output внедрить единственный
  OSError на rename stage → destination после rename destination → backup.
  Ошибка передана, старые bytes и полный набор путей восстановлены,
  `.previous` отсутствует после успешного rollback. Отдельная ошибка rollback
  передана и оставляет явный неизвестный исход для осмотра, без success/hit.
  Проверка: две fault-injection трассы, manifests и точный порядок rename.
- **AC-07 — fixture и частичный успех.** Конечная таблица: равный regular
  fixture сохраняет inode/mtime и не replace; same-size changed fixture
  заменён verified bytes; symlink destination отвергнут после source verify;
  corrupt source отвергнут даже при равном destination; source==destination
  всё равно проверен; ошибка fixture replace после успешной source publication
  не откатывает source и не выдаёт общий успех. Проверка: шесть synthetic cases,
  hashes/stats, порядок вызовов и injected replace failure.

## Независимая проверка и откат

Тестировщик готовит план AC-01–AC-07 для точных байтов v0.1. Независимый ревьюер
принимает точные коммит/SHA-256 спецификации и плана до кода. ROOT проверяет
реальные pins, затем решает о разрешении реализации. Принятие документа не
принимает реализацию и не выдаёт run grant. Любая смена контракта требует новой
версии и повторного независимого принятия. Разрешены только синтетические
manifests, hashes, stat snapshots и сообщения ошибок без секретов и моделей.

Откат будущего изменения: revert только ветвей equal-content reuse, возвращающий
прежнюю verified publication. Перед повтором осмотреть оставшийся `.previous`
и не удалять рабочие данные автоматически. Проверка отката в отдельной
синтетической среде подтверждает прежний replacement и rollback. Внешние
ссылки, CI и performance сейчас не проверялись. Обязательные native/device AC
продукта этим документом не закрываются.
