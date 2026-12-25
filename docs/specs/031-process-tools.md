# Контракт исполняемых инструментов процесса

- Задача: #31, блок P2 принятого плана #29.
- Версия: 3. База: `1d2e10270d0f5715237999a3630c41f109dcc173`.
- Автор технического контракта: `process_tools_architect`.
- Технический писатель: `process_writer`; оформление и проверка полноты документа, без изменения технических условий.
- План проверок: [отдельный план тестировщика](../process/031/test-plan.md).
- Статус: точечное уточнение v3 до зависимого исправления чтения длинных путей; прежняя реализация v1/v2 не объявляется написанной после v3.
- Принятие фиксируется отдельным решением независимого ревьюера с точными версиями и коммитом этого документа и плана проверок. Автор не принимает свою работу.

## Цель и границы

Реализовать пять функций Python 3.11 и единый CLI для формальной проверки документов,
переходов процесса и доказательств, с журналом вне дерева проверяемого коммита.
Использовать только стандартную библиотеку. Не создавать сервер, БД, MCP provider,
универсальный workflow engine или исполнение команд из входных данных.

Этот контракт уточняет [план #29](../process/029/implementation-plan.md) и
[направление API](../process/029/tools-contract.md). Проверки не заменяют независимое
содержательное ревью, не аутентифицируют агентов и не ограничивают прямой Git/shell.
Защита ветки остаётся `blocked_capability` до фактической доступности сервиса.
Android и аппаратная приёмка этим изменением не затрагиваются.

В #31 реализуются формальные инструменты по этому контракту; отдельные независимые
проверки относятся к #32. Подключение Make/CI, доверенные адаптеры источников и миграция
относятся к #33. Указание будущей зависимости не означает её выполнения в #31.
Открытые обязательные критерии прежних задач и аппаратные проверки ASUS сохраняются.

## Публичный Python API и CLI

Пакет: `tools/process/`. Публичные функции:
`validate_spec`, `validate_test_plan`, `check_transition`, `record_evidence`,
`verify_candidate`. Каждая получает `request: dict[str, object]`, именованный
`repo: pathlib.Path`, и необязательный `provider: EvidenceProvider | None = None`;
возвращает `dict[str, object]` общего формата результата. `provider` не используется
в первых двух функциях. Это доверенная Python-зависимость, не поле JSON и не plugin.
Повреждённые внешние данные возвращают ошибки, а не traceback. Программные ошибки не
маскируются под успешную проверку.

CLI: `python -m tools.process OPERATION --input FILE --repo REPO`.
Все три аргумента обязательны. Только пять перечисленных OPERATION; stdin не читается.
FILE читается как UTF-8 bytes с ограничением; REPO задаёт корень доверенного локального
репозитория, проверяемый Git. Произвольные параметры, повтор аргументов и лишние
позиционные аргументы запрещены. CLI не импортирует пользовательский plugin,
не читает токены и не выполняет сеть. stdout содержит ровно один JSON-результат с LF.
Ошибки использования CLI тоже возвращаются этим форматом; stderr допустим только для
краткой несекретной диагностики ошибки среды.

JSON сериализуется с `sort_keys=True`, `ensure_ascii=False`, `allow_nan=False`,
`separators=(",", ":")`, затем LF. Этот формат без LF называется canonical JSON и
применяется для SHA-256 объектов. Canonical bytes публичного Python request также ограничены 1 048 576 bytes; API
проверяет глубину/узлы до сериализации и отклоняет циклические контейнеры E_SCHEMA.
Входной порядок полей и незначащие пробелы не влияют
на hash объекта; hash файла относится к его точным bytes и не нормализует Markdown.
Публичный API валидирует тот же закрытый типизированный объект, что CLI. Python bool
не принимается как int; tuple, bytes, float и нестандартные dict/list-подклассы запрещены.

## Общие типы и лимиты

Все объекты ниже закрытые: перечислены все допустимые и обязательные поля, отсутствие
поля или неизвестное поле — ошибка. `null` разрешён только там, где он указан явно.
Строки не содержат NUL, C0 control characters, CR, DEL; LF допустим только в `text`.
Обычная строка — 1–512 Unicode-символов, `text` — 1–8192. Пустая строка запрещена. Выход длины строки за указанный диапазон даёт E_LIMIT/2.
Неверный тип, control characters и surrogate дают E_SCHEMA/2.
ID — `[a-z][a-z0-9_-]{0,63}`; Git SHA — 40 строчных hex; hash — SHA-256, 64 строчных hex.
AC ID — `AC-[0-9]{2,3}`, CASE ID — `CASE-[0-9]{3}`.
Все массивы имеют уникальные элементы либо уникальные ID; порядок значимых массивов
сохраняется. Пустой массив разрешён только там, где указан диапазон от нуля.

- Вход FILE: до 1 048 576 bytes включительно; вложенность JSON до 16; до 20 000 узлов.
- Duplicate JSON keys, NaN/Infinity, float и числа за пределами указанных диапазонов запрещены.
- Строки кодируются UTF-8; BOM, неверный UTF-8 и surrogate code points запрещены.
- Документ/локальный артефакт: до 1 048 576 bytes; stdout Git: до 2 097 152 bytes на команду.
- До 128 AC, 512 случаев, 64 evidence; до 128 AC ID в одном evidence.
- До 64 доверенных observation в provider; каждый lookup без I/O.
- Git: не более 64 вызовов на операцию; timeout 5 секунд на вызов и общий deadline
  30 секунд. Ошибка/превышение лимита возвращает ошибку среды. Сеть не используется.
- Размер одной canonical journal entry до 4 194 304 bytes; до 256 записей на задачу.
  Суммарно не более 67 108 864 bytes immutable entries, включая orphan. До 512 уникальных
  исторических evidence.id. Лимиты проверяются до чтения/публикации следующей записи;
  превышение — E_STORAGE_LIMIT. Достигнутый лимит требует нового явно согласованного
  цикла, старые записи не удаляются.

## Закрытые объекты входа

`Artifact = {path, sha256}`. `path` — относительный POSIX путь 1–240 ASCII-символов
из букв, цифр, `_`, `-`, `.`, `/`. Не допускаются пустые компоненты, `.`/`..`, начальный
`/` или `.git/`, обратная косая черта, colon и symlink в любом компоненте.
Git-документы читаются из `document_commit`, а не из рабочего дерева; blob mode только
`100644`/`100755`. Локальные evidence читаются из выделенного artifact root, не из пути
произвольного оператора. Для них также запрещены symlink и выход за root.

`Roles = {technical_writer, architect, developers, tester, reviewer, integrator}`.
Все значения — actor ID; `developers` — массив 1–8 actor ID. Tester отличается от
technical_writer и всех developers. Reviewer отличается от всех остальных исполнителей,
включая architect/integrator. Technical_writer отличается от integrator; совпадение
их actor ID отклоняется E_ROLE. Совмещение architect=integrator по-прежнему разрешено.
Остальные совмещения допустимы. Это проверка заявленных идентификаторов, а не
доказательство личности или независимости мышления.

`AC = {id, statement, required, kind}`: `statement` — text, `required` — bool,
`kind` — `automated` либо `manual`.

`Spec = {version, document, goal, scope, exclusions, risks, rollback, roles, ac}`:
version — int 1–999; document — Artifact; goal/rollback — text; scope/exclusions/risks —
массивы 1–32 обычных строк; roles — Roles; ac — 1–128 AC с уникальным id.
Исключение отсутствующих рисков описывается строкой, а не пустым массивом.

`Case = {id, ac_id, scenario, expected, evidence, method, command_id}`:
scenario/expected/evidence — text; method — `automated` или `manual`;
command_id — `make_check`, `process_check`, `android_check`, `ui_check` либо `manual`.
Для manual method обязателен command_id=manual; для automated он не может быть manual.
`ac_id` ссылается на один AC; каждый AC имеет хотя бы один Case.
Текст полей и command_id никогда не выполняются инструментами #31.

`Plan = {version, document, spec_hash, cases}`: version — int 1–999;
document — Artifact; spec_hash — canonical hash полного Spec; cases — 1–512 Case.
`plan_hash` — canonical hash полного Plan. Таким образом metadata и bytes документов
связаны отдельно: изменение любого поля или документа отменяет принятие.

`Source = {kind, reference, sha256}`. kind — `local_artifact` или `external`.
Для local_artifact reference — Artifact.path, sha256 — hash проверяемых bytes.
Artifact root: путь `git rev-parse --git-path process-artifacts`, полученный адаптером;
его не передают через JSON. Для external reference — строка до 512 символов,
начинающаяся с `https://github.com/Poltava49/stella_android/`; sha256 — hash
immutable доказательства, полученного доверенным адаптером #33. Инструмент #31
не получает внешний URL и не считает его существование подтверждённым.

`Evidence = {id, kind, actor, subject_sha, spec_hash, plan_hash, status, ac_ids, source}`:
kind — `spec_review`, `test_report`, `code_review`, `ci`, `merge_report`, `main_ci`;
status — `pass`, `fail`, `pending`, `unknown`, `skipped`; subject_sha — Git SHA;
spec_hash/plan_hash — hash; ac_ids — 0–128 AC ID; source — Source.
Для review и CI ac_ids может быть пуст; test_report содержит все required AC и только
существующие AC. Уникальны evidence.id и canonical hash evidence; никакая новая запись
не заменяет или не удаляет прежнее evidence с тем же id. Повтор того же id с побайтно
одинаковым canonical объектом допустим; иное содержимое даёт E_EVIDENCE_CONFLICT.
Проверка распространяется на всю историю record, а не только на текущий Bundle.
Изменение требует нового id.

`Bundle = {task_id, document_commit, spec, plan, first_implementation_sha, candidate_sha, evidence}`:
task_id — int 1–999999; document_commit — Git SHA; spec — Spec; plan — Plan или null;
first_implementation_sha/candidate_sha — Git SHA или null; evidence — 0–64 Evidence.
Оба implementation SHA либо null, либо заданы вместе. Все subject SHA существуют в repo.
Для validate_spec plan и implementation SHA должны быть null, evidence пуст.
Для validate_test_plan plan обязателен, implementation SHA null, evidence пуст.
Для остальных операций plan допускается null только до checks_ready.

`State = {revision, stage, blocked_from, task_id, document_commit, spec_hash, plan_hash,
first_implementation_sha, candidate_sha}`. revision — int 0–256; stage — одно из
spec_draft/spec_ready/checks_ready/authorized/implementation/tested/accepted/integrated/blocked.
blocked_from — stage кроме blocked/integrated либо null. SHA/hash nullable.
Изначально revision=0, stage=spec_draft, task_id задан, остальные поля null.
Для revision>0 document_commit/spec_hash обязательны кроме stage=spec_draft; plan_hash
обязателен начиная с checks_ready. implementation SHA обязательны начиная с implementation.
В blocked применяются требования blocked_from. Очищенный spec_draft сохраняет только
task_id/revision. Это исчерпывающие ограничения nullable для State.
В blocked поле blocked_from обязательно; в остальных null.

`Event = {name, actor, reason}`. name — `prepare_spec`, `prepare_checks`, `authorize`,
`start`, `mark_tested`, `accept`, `integrate`, `block`, `recover`, `invalidate_documents`,
`update_candidate`; actor — actor ID; reason — обычная строка или null.
reason обязателен непустым для block/recover/invalidate_documents/update_candidate,
для остальных строго null. Никаких caller-supplied target stage или verified bool.

Запросы validate_spec/validate_test_plan: `{schema_version, bundle}`.
Запрос verify_candidate: `{schema_version, bundle, state}`.
Запрос check_transition: `{schema_version, bundle, state, event}`.
Запрос record_evidence: `{schema_version, bundle, event, expected_revision, expected_head_hash}`.
schema_version строго int 1; expected_revision — int 0–256;
expected_head_hash — hash, либо null только при expected_revision=0.
Record не принимает готовый verdict или State: перечитывает журнал и сам повторяет проверку.
check_transition и verify_candidate также читают фактический журнал этой task_id read-only;
request.state должен целиком совпасть с его текущим State, иначе E_STALE. Вход не может
передать выдуманную историю, предыдущий stage или history_verified. Эти операции не
создают store. Их внутренний чистый предикат получает уже проверенный JournalSnapshot,
а публичный API всегда получает snapshot от файлового адаптера.

## Git snapshot и доверенный provider

Адаптер Python сам проверяет repo и читает Git; пользователь не передаёт `ancestor=true`,
`clean=true` или snapshots в JSON. Внутренние чистые предикаты получают типизированный
immutable snapshot, созданный адаптером; он не публичный JSON API.
Фиксированный argv с `shell=False`: `git --no-pager --no-optional-locks
--no-replace-objects -c core.fsmonitor=false -c core.hooksPath=/dev/null -C REPO`
и далее только
`rev-parse --show-toplevel`, `rev-parse --git-path NAME`, `rev-parse HEAD`,
`rev-parse --absolute-git-dir`, `rev-parse --git-common-dir`, `cat-file -e SHA^{commit}`,
`ls-tree -z SHA -- PATH`, `show SHA:PATH --`, `merge-base --is-ancestor A B`,
`status --porcelain=v1 -z --untracked-files=normal`. NAME — только process-tools,
process-artifacts. SHA/PATH проверяются до вызова. Все ambient `GIT_*` переменные удаляются;
`GIT_TERMINAL_PROMPT=0`, `GIT_CONFIG_NOSYSTEM=1`, `GIT_CONFIG_GLOBAL=/dev/null` задаются явно.
Автоматический fetch, hooks и пользовательские shell-команды не запускаются.
Для start/mark_tested/accept/integrate/update_candidate/verify_candidate требуется
чистое рабочее дерево и Bundle.candidate_sha, равный текущему HEAD. Для recover это
требование действует при blocked_from=implementation/tested/accepted. Для block и
invalidate_documents clean/HEAD equality не требуются: они не дают новый допуск.
Для этого дополнительно разрешён фиксированный `rev-parse HEAD`. До start рабочее
дерево не является источником документов. integrate вызывается из сохранённого
чистого candidate worktree с HEAD=candidate; merge SHA отдельно существует в этом repo
и проверяется через evidence/provider и ancestry. Checkout main/merge в этом worktree
не требуется и с данным запросом запрещает допуск, если HEAD уже отличается.

Документы существуют в document_commit, их bytes соответствуют Artifact.sha256.
Отношения проверяются реально: document_commit — строгий предок first_implementation_sha,
first_implementation_sha — предок либо тот же candidate_sha. `merge-base` exit1 — false,
прочий неуспех — ошибка среды. Git-граф доказывает порядок коммитов, а не момент написания
кода или личность автора. Метаданные accepted не вносятся внутрь subject commit.

`EvidenceProvider` — Python Protocol с `lookup(evidence_hash: str) -> Observation`.
Observation — immutable тип с `evidence_hash`, `verdict` (`verified`, `unverified`,
`rejected`), `origin` (`local_bytes`, `integrator_record`, `github_api`).
Функция обязана вернуть hash ровно запрошенного Evidence. Источники `integrator_record`
и `github_api` предоставляются доверенным адаптером #33, получающим реальные доказательства;
не из boolean, JSON role или URL. Lookup не делает I/O; observations заранее собраны
адаптером, ограничены 64 элементами. Ошибка provider — ошибка среды, не принятие.

#31 проверяет local bytes и hashes, но `local_bytes` не подтверждает истинность review,
успешный CI либо реальную личность. Для spec_review/code_review/test_report/merge_report
требуется verified origin=integrator_record; для ci/main_ci — verified origin=github_api.
Отсутствующий provider или неподходящий origin даёт E_UNVERIFIED. Запись файла с полем
pass не повышает доверие. Тестовый fake provider разрешён только в тестах Python API.
Default CLI не имеет доверенного provider, поэтому authorize/mark_tested/accept/integrate
по умолчанию блокируются, а валидация и подготовительные этапы доступны.
#33 добавляет собственный фиксированный адаптер поверх того же Python API; динамические
plugins и флаги `--trust-input` запрещены. Этот предел #31 должен быть описан в TOOLS.md.

## Полная таблица переходов

Все неперечисленные пары stage/event запрещены E_TRANSITION. До применения перехода
валидируются закрытые схемы, Git-документы/ссылки, роли и совпадение bindings состояния.
State.task_id равен Bundle.task_id. После prepare_spec state привязан к document_commit
и spec_hash; после prepare_checks — также plan_hash. Bindings не меняются обычным событием.
Каждая успешная либо корректно сформированная отклонённая record-попытка увеличивает
revision; отказ не меняет stage/bindings. check_transition не увеличивает revision.

| Исходное состояние | Событие | Исполнитель | Дополнительные условия | Новое состояние |
| --- | --- | --- | --- | --- |
| spec_draft | prepare_spec | technical_writer или architect | validate_spec проходит | spec_ready; устанавливаются document_commit/spec_hash |
| spec_ready | prepare_checks | tester | validate_test_plan проходит | checks_ready; устанавливается plan_hash |
| checks_ready | authorize | reviewer | verified pass spec_review относится к document_commit и обоим hashes | authorized |
| authorized | start | один из developers | оба implementation SHA заданы; Git ancestry и clean HEAD верны | implementation; устанавливаются оба implementation SHA |
| implementation | mark_tested | tester | verified pass test_report для candidate; все required AC пройдены | tested |
| tested | accept | reviewer | verified pass code_review и ci на candidate; все required AC/test_report актуальны | accepted |
| accepted | integrate | integrator | verified pass merge_report и main_ci на одном merge SHA; candidate — его предок | integrated |
| любое кроме integrated/blocked | block | integrator | reason задан; schemas/bindings валидны | blocked; blocked_from=прежний stage |
| blocked | recover | integrator | reason задан; повторно проверяются все условия blocked_from, включая verified evidence | blocked_from; blocked_from=null |
| spec_ready/checks_ready/authorized/implementation/tested/accepted/blocked | invalidate_documents | technical_writer или architect | reason задан; новый Spec или Plan hash либо document_commit действительно отличается | spec_draft; все bindings и implementation SHA очищаются |
| implementation/tested/accepted/blocked | update_candidate | один из developers | reason задан; bindings документов прежние; тот же first_implementation_sha; новый HEAD candidate отличается и ancestry верна | implementation; candidate обновляется, blocked_from=null |

integrated терминален; ни одна операция, включая block, не меняет его.
Для blocked событие update_candidate разрешено только если blocked_from был implementation,
tested или accepted; invalidate_documents допустимо при любом blocked_from кроме spec_draft.
recover в spec_draft требует только валидного входа; в spec_ready — валидной спецификации;
в checks_ready — также плана; в authorized — verified spec_review; в implementation — ещё
Git ancestry/clean HEAD; в tested/accepted — также соответствующих тестов/review/CI.
Новые документы не могут получить старые approvals: invalidate_documents записывает
ссылки на старые и новые hashes в историю, затем возвращает подготовку к spec_draft.
Если candidate изменился без update_candidate, обычный переход и verify_candidate
отказывают E_STALE; при изменении документов — E_BINDING. Для invalidation и update
проверяется прежнее состояние из журнала, а намеренное отличие разрешено только в
описанных полях. Самовольное редактирование State в JSON не меняет журнал.

Обязательные evidence: spec_review actor=reviewer; test_report actor=tester;
code_review actor=reviewer; merge_report actor=integrator. Для ci/main_ci actor=integrator:
это ответственный сборщик evidence, не identity GitHub runner. Для spec_review subject_sha=document_commit, для test_report/code_review/ci —
candidate_sha, для merge_report/main_ci — один общий merge SHA. Все evidence содержат
текущие spec_hash/plan_hash; evidence другого subject/hash не используется для допуска.
Любой status кроме pass не засчитывается. Conflict key определяется ровно как
(kind, subject_sha, spec_hash, plan_hash); evidence.id, actor, source и набор AC не входят
в этот ключ и не позволяют обойти прошлый отказ. Для выбранного ключа допускается один
pass; наличие любого другого зарегистрированного evidence с тем же ключом и status
fail/pending/unknown/skipped даёт E_EVIDENCE_CONFLICT. Повтор того же canonical Evidence
с прежним id не считается вторым pass. Несколько разных pass-id одного ключа тоже
E_EVIDENCE_CONFLICT: источник должен быть выбран однозначно.

Источник исторических фактов — только проверенная immutable цепочка entries до текущего
HEAD. На каждом record/check_transition/verify_candidate она потоково проверяется и
сворачивается в ограниченный registry. Из каждой entry, включая отклонённую попытку,
берутся Evidence её request.bundle; для каждого id сохраняются первый canonical hash,
conflict key и status. Подмена уже известного id в более поздней отклонённой попытке
остаётся в аудите, но не заменяет и не добавляет вторую версию в registry. Новый id
регистрируется даже если переход той попытки был отклонён: удаление неуспешного claim из
следующего Bundle не стирает факт его предъявления. Registry объединяется с текущим
Bundle; несовпадение canonical bytes прежнего id даёт E_EVIDENCE_CONFLICT. Весь registry
не берётся из JSON, а строится адаптером и имеет не более 512 уникальных id.

Для допуска проверяются объединённые факты выбранных ключей, поэтому historical fail
нельзя скрыть другим id, другим source либо отсутствием старого Evidence в текущем Bundle.
Выбранные обязательные pass всё равно должны присутствовать в текущем Bundle для
проверки доверенным provider. Evidence другого subject/hash остаётся в аудите, но не
блокирует новый candidate. Исторический отказ не удаляется; successful retry после
fail требует нового candidate SHA, либо нового task_id для отдельно рассмотренной
ошибки источника. Внутри этого task_id нет операции отмены или удаления evidence.
Орфанная entry без ссылки HEAD не входит в подтверждённый registry и не даёт допуск.
Слепой rerun для зелёного не поддерживается.

## Выходы и коды ошибок

Общий результат: `{schema_version, operation, ok, errors, result}`. schema_version=1;
operation — одна из пяти операций либо null для неизвестного CLI-вызова; ok — bool;
errors — массив `{code, path, message}`. path — JSON Pointer или `/environment`;
message — стабильная несекретная строка. Ошибки сортируются по path, затем code.
При ошибке result=null, кроме отрицательного verify, корректно записанного отказа record
record с неизвестным post-replace outcome и record с известной durable записью,
но неуспешным снятием lock, описанных ниже.

Успех validate_spec: `{task_id, spec_hash, document_sha256}`.
Успех validate_test_plan: `{task_id, spec_hash, plan_hash, ac_count, case_count}`. Все count/revision — int с пределами соответствующего входа,
все SHA/hash/path/stage/bool соблюдают описанные типы. next_state/state — закрытый State;
from_stage/to_stage — enum stage; attempt_hash/head_hash — hash; task_id — int.
В отказе verify candidate_sha/spec_hash/plan_hash допускают null только если неверный
Bundle не позволил их вычислить; ошибка схемы возвращает result=null.
Успех check_transition: `{from_stage, to_stage, next_state}`; revision next_state
равна входной, поскольку запись ещё не сделана. Успех record_evidence:
`{revision, head_hash, transition_allowed, state, attempt_hash, cleanup_required}`;
cleanup_required — bool, false при обычном завершении; transition_allowed=false
означает записанный отказ, ok=false, errors содержат исходный отказ. Успех verify_candidate:
`{candidate_sha, spec_hash, plan_hash, formal_ready, externally_verified, verdict}`;
оба bool строго true, verdict=`eligible`. Нельзя вернуть eligible при unverified.
verify_candidate допускает только state.stage=tested либо accepted; blocked/integrated
не выдаются за новый допуск. Всегда заново проверяются Spec, Plan, bindings State,
настоящий HEAD/clean/ancestry и четыре verified pass: spec_review на document_commit,
test_report/code_review/ci на candidate. Используются те же actor/origin/AC/conflict
правила, что для authorize/mark_tested/accept. formal_ready отражает успешные схемы,
Git и evidence statuses; externally_verified отражает trusted observations всех четырёх.
Это проверка предоставленного состояния и доказательств, не запись и не аутентификация
State: только record_evidence может обновить реальный журнал.
Отрицательный verify возвращает result с теми же bindings, false для отсутствующих
условий и verdict=`blocked`; errors содержат причины, ok=false.

Повторяющийся ID в Spec/Plan/Bundle — E_SCHEMA; несовместимая method/command_id
пара и ссылка Case на отсутствующий AC — E_COVERAGE.
Коды CLI: 0 — ok=true; 1 — формальный отказ; 2 — неверный вызов/схема; 3 — ошибка среды,
storage corruption, conflict записи или неизвестный исход. При нескольких классах
приоритет 3, затем 2, затем 1. Stable code set:

| Код | Класс | Значение |
| --- | --- | --- |
| E_USAGE | 2 | Неизвестная операция/аргументы CLI |
| E_LIMIT | 2 | Превышены пределы JSON, строки, коллекции или числа |
| E_JSON | 2 | Не JSON, duplicate keys, UTF-8/NaN/float |
| E_SCHEMA | 2 | Тип, поля, enum, паттерн, nullable |
| E_PATH | 2 | Недопустимый путь/symlink/escape |
| E_ROLE | 1 | Конфликт назначений или неверный actor события |
| E_DOCUMENT | 1 | Нет документа/blob/hash не совпал |
| E_COVERAGE | 1 | AC не покрыт/неизвестный AC/несовместимый Case |
| E_BINDING | 1 | Версия/hash/task/documents не совпали |
| E_STALE | 1 | Candidate/state/test/review относятся к другому SHA |
| E_ANCESTRY | 1 | Git ancestry не соответствует контракту |
| E_DIRTY | 1 | Рабочее дерево не чистое |
| E_TRANSITION | 1 | Переход не разрешён |
| E_EVIDENCE | 1 | Нет pass evidence/обязательного AC |
| E_EVIDENCE_CONFLICT | 1 | Несовместимые evidence одного subject |
| E_UNVERIFIED | 1 | Нет trusted observation/неверный origin |
| E_ENV | 3 | Git/provider/I/O failure/deadline |
| E_CONFLICT | 3 | Lock занят/expected revision/hash устарел |
| E_CORRUPT | 3 | Неизвестный формат/повреждённая история |
| E_STORAGE_LIMIT | 3 | Журнал достиг лимита |
| E_OUTCOME_UNKNOWN | 3 | После replace нельзя подтвердить результат |

Все ошибки класса2 останавливают дальнейшую семантическую проверку; неизвестный
большой ввод не запускает Git. Для верного формата допустимо собрать все локальные
ошибки; при ошибке среды результат считается отказом независимо от остальных ошибок.

## Атомарный журнал, восстановление и безопасность записи

Store root берётся только из `git rev-parse --git-path process-tools`; при относительном
ответе путь разрешается относительно repo. В JSON нет store path. Store может быть вне
рабочего дерева, включая common .git worktree metadata. Проверяется, что Git path
находится под реальным git-dir/common-dir, полученным фиксированными rev-parse
`--absolute-git-dir`/`--git-common-dir`; эти два argv также разрешены. Symlink в любом
компоненте root/task/artifact paths запрещён; работа по dir_fd и O_NOFOLLOW исключает
подмену компонента между проверкой и записью. Если среда не даёт безопасно выполнить
операцию, возвращается E_ENV; fallback на небезопасную запись запрещён.

В root/task-ID хранятся `HEAD.json`, `lock`, `entries/0000000001-HASH.json`.
ID — десятичный task_id из схемы. Только record может создать отсутствующие каталоги.
Для первой записи expected_revision=0 и expected_head_hash=null: адаптер безопасно
открывает существующий git-dir/common-dir, через dir_fd создаёт отсутствующие root,
task-ID, entries посредством mkdir(mode=0700), отвергает symlink/не-directory,
открывает созданное с O_DIRECTORY|O_NOFOLLOW и fsync каждого нового каталога и его
родителя. Существующие каталоги принимаются только если это реальные директории;
их права не расширяются и чужие содержимые не удаляются. Ошибка создания/fsync — E_ENV,
до первой durable HEAD допустимы только оставшиеся пустые каталоги или orphan.

read_journal никогда не создаёт каталоги. ENOENT для root/task-ID либо отсутствие HEAD
при действительно пустой задаче возвращает initial State revision=0/head_hash=null.
Пустая задача: нет HEAD, entries отсутствует или пуст, нет immutable entries; может
существовать собственный lock или распознанные временные файлы текущего writer. Их имена строго `.entry-HASH.tmp`
или `.head-HASH.tmp` (HASH — 64 hex); не более двух, regular file до 4 MiB каждый.
Они допустимы только при существующем lock, не входят в принятую историю и не
переиспользуются другим writer. Найденный temp без lock даёт E_CORRUPT; интегратор
расследует и сохраняет его отдельно, автоматической очистки чужого temp нет.
Наличие lock отражается lock_present=true; public check_transition/verify_candidate
отказывают E_CONFLICT до его безопасного удаления. Snapshot для reconciliation читать
можно и при lock; writer под своим lock читает тем же адаптером с проверенным owned fd.
Отсутствие каталога из-за EACCES/не-directory не приравнивается к пустому: E_ENV.
Неизвестный постоянный файл или неизвестный формат каталога — E_CORRUPT.

Если HEAD отсутствует, но entries содержит ровно одну корректную entry revision1,
previous_head_hash=null и before_state=initial, она рассматривается как first-entry
orphan. read_journal возвращает initial и метаданные orphan, но не её after_state и
не её evidence как принятую историю. Только повтор record с revision0/null может
переиспользовать её при полностью идентичных рассчитанных bytes. Иная попытка —
E_CONFLICT, без удаления orphan. Несколько entry, любая entry revision>1 или иной
previous_head_hash без HEAD означают потерянную/повреждённую историю: E_CORRUPT, а не
новую задачу. Корректная entry сама по себе не доказывает, что HEAD когда-либо был
опубликован. Если единственный первый HEAD был внешне удалён и осталась ровно entry1,
адаптер не отличает это от first-entry orphan и не даёт допуск чтением; интегратор
расследует источник. Принятие только на основании найденного файла запрещено. Явный
record с идентичным запросом заново проверяет все условия и выполняет новую публикацию
HEAD; это не является доказательством того, что первая публикация когда-либо состоялась.

Lock создаётся O_CREAT|O_EXCL|O_NOFOLLOW с mode0600; существующий lock даёт E_CONFLICT
сразу. Автоматический stale lock removal запрещён. Ручное восстановление выполняет
интегратор после проверки отсутствия writer, с сохранением причины и копии lock вне
журнала. Неизвестная запись не перезаписывается.

Entry закрытого формата:
`{schema_version, task_id, revision, previous_head_hash, request, before_state,
after_state, transition_allowed, errors}`. request — полный валидный record request;
previous_head_hash nullable для revision1; errors — тот же закрытый массив.
Entry hash — SHA-256 canonical entry bytes. before_state берётся из HEAD, не из request.
История включает отказ перехода при валидном request; schema/path/environment failure
до возможности безопасной записи не создаёт entry и возвращает ошибку.

HEAD закрытого формата: `{schema_version, task_id, revision, entry_hash, entry_file}`.
entry_file — только basename соответствующей immutable entry. При чтении проверяются
хеши всей цепочки до revision1, последовательность revision, task_id и связь состояний;
пределы проверяются до чтения файлов. Лимит 256 относится ко всем immutable entries,
включая orphan; общий лимит 64 MiB — к сумме их fstat sizes. До открытия следующего
entry учитываются размер и общий счётчик. Физически прочитанные entry bytes за одну
операцию также ограничены 67 108 864: chain читается однопроходно, уже разобранные
данные текущего шага переиспользуются, повторное чтение того же entry входит в budget.
Registry при обходе от HEAD к revision1 отдаёт приоритет более раннему появлению id,
то есть его первая запись в хронологическом порядке остаётся канонической.
Chain обходится потоково, без накопления bytes
всех entries в памяти; открываются только regular files с O_NOFOLLOW. Общий deadline
30 секунд проверяется перед каждой следующей файловой/Git операцией и после неё.
Python не обещает прерывание зависшего системного файлового вызова; такой сбой среды
не объявляется успешным и не разрешает интеграцию. Внешне заменённая/оборванная цепочка — E_CORRUPT.
Нет partial success или автоматического ремонта истории.

Под lock перечитывается HEAD и сверяются expected_revision/expected_head_hash.
Затем заново выполняется внутренний предикат check_transition на уже проверенном
JournalSnapshot, без второго чтения chain и без рекурсивного вызова публичной функции; для
успешного перехода after_state.revision увеличивается на1. Для отказа увеличивается
только revision, остальные поля состояния сохраняются. Entry публикуется без overwrite
через временный файл того же каталога + fsync + link с O_EXCL-семантикой; bytes уже
имеющейся entry не меняются. После fsync entries directory новый HEAD пишется в temp,
fsync, os.replace, fsync task directory. Успешный fsync task directory после replace
фиксирует состояние `durable_committed`; затем вызывается before_unlock и снимается
собственный lock. Файлы entries/HEAD/temp создаются mode0600, не через permissive umask.

До replace при обычной ошибке собственный lock снимается в finally; прежний HEAD
сохраняется. После replace с неизвестной durability lock сохраняется для reconciliation.
Если durable_committed уже подтверждён, но before_unlock выбросил OSError либо unlink
lock не удался, новый HEAD и entry остаются принятыми и не откатываются. Возвращаются
ok=false, E_ENV/3 и обычный record result с фактическими revision/head_hash/state,
transition_allowed и cleanup_required=true. Это известный committed исход с ошибкой
cleanup, не E_OUTCOME_UNKNOWN. При before_unlock failure unlink не выполняется и lock
остаётся; при реальном unlink failure существование lock проверяется, но его отсутствие
не скрывает ошибку cleanup. fd закрываются, lock другого writer не удаляется. Следующий
record блокируется оставшимся lock. Интегратор сверяет journal read-only и отдельно
завершает cleanup; повтор публикации того же перехода не требуется и не разрешается.

Сбой до замены HEAD сохраняет прежний HEAD. Уже опубликованная, но не referenced entry
остаётся orphan и не считается принятой. Retry сначала обнаруживает orphan для той же
revision: если bytes полностью совпадают с текущей рассчитанной попыткой, использует её;
при иных bytes возвращает E_CONFLICT, ничего не удаляя. Интегратор расследует конфликт.
Сбой после replace до подтверждённого fsync task dir даёт E_OUTCOME_UNKNOWN и result
`{attempt_hash, expected_revision, reconciliation_required:true}`. Повторять запись
вслепую запрещено. Интегратор читает HEAD/цепочку read-only, сравнивает attempt_hash и
revision: совпадение подтверждает опубликованное состояние, но ошибка durability требует
повторного fsync доступным доверенным store-адаптером; несовпадение оставляет исход
неизвестным. Новый record до этой сверки не объявляется безопасным автоматическим retry.
Для воспроизводимого тестирования внутренний модуль `tools.process.store` имеет
функцию `_checkpoint(name: str) -> None`, production no-op. Закрытые имена checkpoint:
`after_lock`, `before_entry_publish`, `after_entry_publish`, `before_head_replace`,
`after_head_replace`, `before_directory_fsync`, `before_unlock`. Тесты Python могут
подменить её обёрткой, вызывающей исходную файловую реализацию и выбрасывающей OSError
либо синхронизирующей второй writer через threading.Event/Barrier. Именованные точки
не читаются из JSON/CLI и не являются пользовательским механизмом исполнения.
Отдельные тесты обязаны проверять реальные os.open/os.link/os.replace/os.fsync failures,
а не только no-op checkpoint. Проверка после заменённого HEAD должна сначала учитывать
полученное E_OUTCOME_UNKNOWN, а не засчитывать исключение как обычный rollback.
Для read-only сверки модуль store предоставляет внутренний helper
`read_journal(repo: Path, task_id: int) -> JournalSnapshot` с теми же path/hash/chain
проверками. Snapshot содержит state, head_hash, lock_present, компактный registry,
суммарный entry_bytes и метаданные единственного допустимого orphan. Он не содержит
неограниченный список всех entry bytes; это не шестая команда CLI и не обходит record. Интегратор использует его
для reconciliation. После E_OUTCOME_UNKNOWN вызывающий обязан получить и сохранить
такой snapshot до нового record; этот запрет автоматического повтора является
контрактом вызывающего, а не способом аутентификации разных shell-процессов.
История не содержит секреты/сырые пользовательские данные; строки ошибок не включают
содержимое документов, environment, токены или stdout Git.

## Приёмка, доказательства и откат

Следующие критерии задают ожидаемый результат будущей реализации. На момент подготовки
спецификации все они имеют статус «не проверено»; этот документ не является отчётом
о тестировании или независимым принятием. AC-31-01–08 — идентификаторы критериев этой
задачи, а не значения поля AC ID во входных JSON-фикстурах.

- AC-31-01. Все закрытые формы/лимиты принимают верные и отвергают неверные данные;
  Python API и CLI дают одинаковые canonical JSON/exit class на одинаковом снимке repo.
- AC-31-02. validate_spec/test_plan проверяют настоящие Git blobs/hash/AC coverage и роли.
- AC-31-03. Полная таблица переходов, forbidden pairs, blocked/recover и invalidation
  проверены независимыми тестами, без пропуска стадий и старых approvals.
- AC-31-04. Git adapter доказывает ancestry/HEAD/clean реально, без shell и входных flags.
- AC-31-05. Default CLI не повышает claims до trusted; injected provider проверяет exact
  evidence hash/origin, formal_ready не маскирует отсутствие external verification.
- AC-31-06. Журнал атомарен и conflict-safe; hash chain и старые отказы не переписываются.
  Проверены до/после replace, lock, stale revision, orphan, corruption и symlink race.
- AC-31-07. Нет исполнения данных/сети/динамического импорта. Все лимиты и неизвестные
  исходы fail-closed; повтор запуска не скрывает первичный отказ.
- AC-31-08. Существующий make check/порог покрытия не ослаблен. Точный итоговый SHA принят
  reviewer; отдельно фиксируются будущие зависимости #33 и blocked branch protection.

Фикстуры, сценарии, ожидаемые результаты и соответствие каждому критерию определяет
отдельный тестировщик в [плане проверок](../process/031/test-plan.md).
До независимого принятия обоих документов реализация запрещена. Тесты не должны
подменять source claims trusted observations без явно помеченного fake provider.
Документационные изменения не требуют Android-сборки. Итоговый отчёт реализации
содержит точный candidate SHA, результаты каждого критерия, команды, исходные логи,
хеши артефактов и открытые ограничения. Принятие и CI относятся к тому же SHA;
после его изменения доказательства актуализируются.

Откат — отдельный revert-коммит без force-push. Store и evidence не удаляются; старые
версии остаются доступными для расследования. Удаление исполняемого gate не означает
выполнение незакрытых критериев и не разрешает незаметный merge. Восстановление требует
нового принятия точного SHA. Для уже интегрированной задачи создаётся новый task_id.

## История версий

- V1: `fdb3159` независимо принята до реализации первой версии инструментов.
- V2: точечное согласование с принятым планом #29 — technical_writer и integrator
  должны иметь разные actor ID; совпадение даёт E_ROLE. Architect и integrator могут
  совпадать. Новое поле primary и механизмы аутентификации не добавляются.
- V2 требует независимого принятия точного коммита спецификации и плана проверок
  до соответствующего изменения реализации. Регрессионный тест сначала проверяется
  на неизменённой реализации V1 (RED), затем вносится минимальное исправление (GREEN).

## Уточнение v3: допустимые длинные пути

Уточнение сохраняет ранее принятые API, роли и предел PATH. Его область — фиксированный
argv чтения Git blob и полнота перечисления уже используемых read-only форм rev-parse.
Фактические результаты прежней реализации сохраняются; этот раздел не является
заявлением об успешном исправлении или ретроспективном принятии v3.

Предел PATH в 240 ASCII-символов сохраняется. Обычный однокомпонентный файл длиной 239 или 240 должен читаться из Git blob с проверкой исходного SHA-256. Фиксированный завершающий `--` у `show SHA:PATH --` отключает неоднозначное толкование revspec как имени рабочего файла. Независимый сценарий выявил отказ Apple Git 2.39.3 без этого разделителя; перенос файла в подкаталог или снижение лимита не считается исправлением.

Список выше также явно перечисляет уже используемые фиксированные read-only формы rev-parse для HEAD и проверки metadata root. Они не принимаются из JSON, не включают сеть, новые команды shell или произвольные параметры. Остальные схемы, роли, лимиты и фазы v2 не меняются. Точное независимое принятие v3 требуется перед зависимым изменением argv.
