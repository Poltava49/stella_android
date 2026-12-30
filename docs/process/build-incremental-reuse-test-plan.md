# Независимый план build asset reuse · P1

**DRAFT / NOT ACCEPTED / NO CODE OR RUN GRANT.**

Тестировщик `search92_run_packet` не является автором новой S или реализации.
Он автор только исходного исследовательского proposal; не принимает S/P сам.
База `6990c341ca79d92447c842866796ffbfcfeabc83`, ветка
`test/build-incremental-reuse`, отдельный `samantha-build-reuse-plan-worktree`.
Прочитаны AGENTS.md, agents/README.md, tester INSTRUCTIONS/TOOLS и шаблоны
handoff/test-plan из этой базы. Разрешён только данный новый документ.
Спецификация: `docs/process/build-incremental-reuse-spec.md`, v0.1, commit
`99b0af333266e89ca5bbb4266064a1dd0140a0c9`, SHA-256
`261135e0e52fc66242b7c891aa0da36e4cf218fb2da3fe0c8470e315aad870a3`.
Issue и независимый reviewer назначаются ROOT. До exact S/P review код запрещён.

## Среда и наблюдения

Будущие проверки используют Python standard library, локальный TemporaryDirectory и
малые синтетические bytes. Ни весов, ни native source archive из сети, ни production
cache. Каждый подслучай имеет свежие directories и завершает своё владение temporary;
не удаляет существующие cache/output. Один publisher, без конкурирующего writer.
Работает SAME production publish/install_file/prepare_assets, а не модель алгоритма.
Изолируются только I/O boundaries для фиксированных отказов и счётчиков effects;
отказ воспроизводится один раз, без retry или sleep.

Базовое owned дерево T: точный marker импортируется из соответствующего модуля,
`include/a.txt=b"abcd"`, `nested/b.bin=b"\x00\x01"`, `empty/`.
D и stage имеют одинаковые bytes, но намеренно разные stat times; не считать marker
или size/mtime доказательством равенства. Для каждого output сохранить sorted mapping
relative path → lstat type, file bytes, st_dev/st_ino, st_mtime_ns, st_mode; включая root,
marker и пустые directories. Atime не oracle: разрешено чтение. Symlink target вне
сравниваемого дерева имеет отдельный sentinel bytes/stat; не следовать ссылке.

Effect trace фиксирует output write/touch/chmod/unlink/rename/replace и порядок
stage→destination/backup moves. Read-only сравнение не должно трогать outputs;
работа с temporary stage допустима. Проверка не опирается на совпадение inode после
rename: для замены oracle — точные complete bytes/path set и trace прежнего publish.
Не требуется durability при power loss или общая транзакция source+fixture.

## Семь конечных AC

Все результаты сейчас NOT_RUN. Область — только LLM; ASR не входит в AC.
Нумерация и конечные подслучаи соответствуют S v0.1.

| AC | Конечные подслучаи и oracle | Доказательство |
| --- | --- | --- |
| AC-01 | Два независимых равных verified stage T, с другими inode/mtime. После каждого publish полный output mapping, bytes, inode/mtime корня и каждого пути прежние; output mutation trace пуст, `.previous` не создан. Stage убирает владелец, без изменения destination. Для hardlink regular file — те же full bytes, без записи в inode; permissions не являются сравнением contents. | Два snapshots, effects0; size/hash каждого файла прочитаны полностью. |
| AC-02 | Пять отдельных owned destination относительно stage: same-size byte `abcd→abce`; missing file; extra file; extra empty nested directory; regular file заменён directory. Не hit; прежняя цепочка old→backup, stage→destination, cleanup backup. Итоговое множество paths/types/hash точно равно stage. | Матрица5, before/after manifests, rename trace; отсутствие backup. |
| AC-03 | Равные output, четыре отдельных отказа: corrupt cached archive, corrupt cached fixture, unsafe archive path, отсутствующий `include/llama.h`. Полная прежняя verification/extraction перед сравнением; ошибка до publication, выходы прежние. Network stub всегда бросает, вызовов0; cache не чинится. | Матрица4, exception class, verification/extraction counters, output snapshots. |
| AC-04 | Шесть отдельных отказов при прочих равных bytes: foreign destination marker; missing destination marker; empty unowned destination; `.previous` directory; dangling `.previous` symlink; markerless stage. Прежний отказ до equality и любых output effects. Backup/symlink sentinel неизменны. | Матрица6, before/after inventory, exception; no rename/write. |
| AC-05 | Шесть unsafe cases: destination root symlink; marker symlink; nested file symlink; directory symlink; dangling symlink; FIFO. Nested unsafe entry расположен вместо обязательного stage path: до него нет обычного mismatch. Каждый обнаруженный unsafe даёт отказ без публикации и target read. Ещё lstat failure и read failure, затем file size>expected и destination entries>stage+1. Ошибки дают отказ; ordinary extra byte/path допускает прежнюю замену, никогда hit. | Матрица10; bounded counters (не более stage entries+1; file read не более expected size+1), no target open; effects0 для отказов. |
| AC-06 | Две отдельные fault трассы: (1) stage→destination OSError после успешного old→backup — один backup→destination восстанавливает old complete bytes/paths, ошибка выходит без retry; backup отсутствует. (2) та же primary fault + ошибка rollback — наружу ошибка, outcome UNKNOWN, запись actual residual stage/output/backup, без удаления/повтора/success. | Ordered rename trace, exceptions, old/restored/residual snapshots; не обещать crash safety. |
| AC-07 | Шесть отдельных fixture cases: равный regular destination — inode/mtime прежние, replace0; same-size changed bytes — verified temporary replace; destination symlink — отказ после source verify; corrupt source при равном destination — отказ до skip; source==destination — source проверен; replace failure после successful source publication — source остаётся новым, fixture старым, temporary убирается прежним finally, общего success нет. | Матрица6, hashes/stats, source verification counter, временный файл verified до replace; последовательный trace source→fixture. |

## Зависимости и границы

Новых public helper signatures нет. Сохраняются
`publish(stage: Path, destination: Path) -> None`,
`install_file(source: Path, destination: Path, artifact: Artifact) -> None` и
`prepare_assets(...) -> None`; успех наблюдается по filesystem, ошибка — исключением.
Не выдумывать возвращаемый hit-status. Нового test-only production API нет.
Для AC03 synthetic archive содержит pinned-prefix `include/llama.h` и `LICENSE`,
малые bytes, локальные Artifact hash/size; исключение — case missing llama.h.
AC01/02/04/05/06 вызывают SAME publish; AC03 — prepare_assets с малыми
synthetic Artifact/archive/cache; AC07 — install_file и prepare_assets для partial success.
Внутреннее сравнение проверяется effect counters вокруг filesystem boundaries.

Существующий порядок refusal проверяется дополнительно одним composite setup:
backup присутствует + stage marker invalid + unowned destination. Ошибка backup первая,
никакой equality не вызывается. При отсутствующем destination один отдельный smoke
подтверждает прежнюю first publication. Это подслучаи AC04/02, не новые AC.
Обход bounded: finite synthetic stage из3 regular files (включая marker) и3 directories;
extra-entry counter фиксирует верхнюю границу S без обхода огромного дерева.
На раннем обычном mismatch S разрешает replacement, не обязывает искать поздние
unsafe nodes. Поэтому не требовать отказа для неосмотренного позднего unsafe node;
такой тест усилил бы контракт. Ошибка сравнения не трактуется как mismatch fallback.
Hardlink допускается как regular file; uid/gid/xattrs/permissions не входят в equality.
Один publisher — предпосылка S, а не новая тестовая блокировка продуктовых callers.

Существующий `test_prepare_llm_assets.py` сохраняется. ASR module/tests не меняются.
После кода выполнить его вместе с новыми конечными fixtures в разрешённой
среде exact candidate; фиксировать argv, exit, первичный отказ, paths и hashes логов.
Будущая целевая команда: `.venv/bin/python -m unittest -v test_prepare_llm_assets`;
она не запущена на этом этапе. Новые cases размещаются в том же test module.
Новые synthetic cases не подменяют прежние checksum/archive bounds и ownership tests.
Source review отдельно подтверждает неизменность Artifact pins/limits, Gradle wiring,
CMake/ABI/packaging и отсутствие новых concurrent guarantees, fetch fallback или
ослабления verification. Точное имя новых тестов выбирается после принятия API;
не выдавать этот план за написанные или пройденные тесты.

## RED, принятие и откат

На исходной версии equal-publication expectation должна дать RED именно по output
mutation/stat change, а не окружению. При исправлении GREEN только на exact candidate;
первичный RED сохраняется. Будущая проверка включает локальные Python checks по
действующему контракту; здесь выполняются только проверки документа и diff.
Никакие сборки/benchmarks/native/ADB/model/network/cache deletion не запускались.
Measured timing saving UNKNOWN; эти AC доказывают идемпотентность публикации, а не
ускорение CMake. Отдельный разрешённый performance experiment вне этого P.

Адресат — ROOT и независимый reviewer точных S/P. Все семь AC OPEN до исполнения.
Изменение S или существенного oracle требует нового review. Откат P — revert doc-only
commit; он не разрешает откат или удаление реальных assets. Full Android/MVP и аппаратные
AC этим планом не принимаются.
