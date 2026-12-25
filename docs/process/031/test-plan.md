# Независимый план проверок исполняемых инструментов процесса

- Задачи: #31 — контракт и реализация; #32 — независимые проверки; #33 — интеграция.
- Версия плана: v3, точечное уточнение допустимых длинных путей до зависимого исправления.
- База: `1d2e10270d0f5715237999a3630c41f109dcc173`.
- Автор: `process_tester`, отдельный тестировщик, не автор проверяемой реализации.
- Контракт: [031-process-tools.md](../../specs/031-process-tools.md).
- Основание: [контракт направления #29](../029/tools-contract.md) и
  [общая приёмка #29](../029/acceptance.md).

Этот документ задаёт ожидаемые результаты, а не отчёт о выполнении тестов.
Первоначальный контракт и уточнение v2 имеют собственную историю принятия и реализации.
Уточнение v3 требует независимого принятия точного коммита обоих документов до
зависимого изменения argv; оно не объявляет прежний код написанным после v3.
Статусы «не проверено» в матрице обозначают отсутствие итоговой приёмки в самом плане,
а не отменяют сохранённые фактические результаты прежних прогонов. Независимые
проверки #32 ведутся в отдельной области; авторские тесты остаются отдельным доказательством.

## Область и ограничения

Проверяются пять импортируемых операций и CLI с общим ядром: `validate_spec`,
`validate_test_plan`, `check_transition`, `record_evidence`, `verify_candidate`.
CLI вызывается как
`python -m tools.process <operation> --input <json-path> --repo <repo-path>`.
Все три аргумента обязательны, повторы/лишние аргументы запрещены. Публичный Python
API получает `request: dict[str, object]`, именованный `repo: Path` и необязательный
`provider: EvidenceProvider | None`; JSON не выбирает provider. Вывод канонический:
sort_keys=True, ensure_ascii=False, allow_nan=False, separators=(",", ":") и один LF.
Проверки не создают сервер авторизации, не вызывают внешнюю сеть и не устанавливают
MCP. Свободные текстовые поля никогда не становятся командами. Идентификаторы
участников проверяются на явные конфликты, но не аутентифицируют реальных агентов.
Успех механической проверки не доказывает качество спецификации или ревью.

Независимые тесты работают с временными каталогами, синтетическими SHA и локальным
учебным Git-репозиторием. Настоящие пользовательские ветки, данные телефона и
аппаратные критерии не изменяются. Внешний GitHub API не входит в эти black-box
тесты. Недоступные protection/required checks фиксируются интегратором как
`blocked_capability`, а не как успех или повод менять тариф/видимость репозитория.

## Подготовка и доказательства

1. Зафиксировать точный принятый коммит спецификации и этого плана до реализации.
2. Создать канонический валидный синтетический образец каждого запроса по закрытой
   схеме #31. Точные значения и expected outputs записываются в тесте явно; они
   не вычисляются проверяемым валидатором.
3. Для каждого отрицательного случая копировать валидный образец и менять одно
   условие. Изолировать файловое хранилище каждого теста.
4. Вызывать публичные API и CLI. Допускаются публичные seams адаптеров для
   контролируемых I/O-отказов; внутренние validators не используются как oracle.
5. Сохранять имя сценария, subject SHA, вход, нормализованный ответ, exit code,
   исходные/итоговые bytes/hash хранилища и фактический результат. Секреты и реальные
   пользовательские данные не используются.
6. Для обнаруженного дефекта сначала сохранить причинный RED на исходном коде,
   затем GREEN минимального исправления. Assertions, лимиты и ожидания не ослаблять.

Ожидаемый CLI-результат: одна JSON-запись в stdout, диагностика без секретов — stderr.
Коды: 0 — успех; 1 — невыполненное формальное условие; 2 — неверный вход/вызов;
3 — ошибка среды или неизвестный исход записи. Отказ не переводит этап вперёд.
Ошибки имеют стабильные code/path и сортировку; сообщения не должны раскрывать
необработанный payload или секреты. Точные code и schema paths сверяются с #31.

## Матрица независимых сценариев

Все строки — «не проверено». Номера AC-31 соответствуют спецификации #31. Общие AC #29 остаются отдельными
и не переименовываются.

| AC спецификации #31 | Независимые сценарии | Статус |
| --- | --- | --- |
| AC-31-01 | JSON-01–08, точные пределы ниже, API↔CLI каждой операции | не проверено |
| AC-31-02 | SPEC-01–03, PLAN-01–03, GIT-01 | не проверено |
| AC-31-03 | TRANS-01–08 и полная таблица пар ниже | не проверено |
| AC-31-04 | GIT-01–04, TRANS-04, CAND-02 | не проверено |
| AC-31-05 | CAND-01–04, default CLI и lookup origin/hash | не проверено |
| AC-31-06 | WRITE-01–11, FS-01–03 | не проверено |
| AC-31-07 | JSON-02–08, SPEC-03, GIT-02–04, WRITE-03–04 | не проверено |
| AC-31-08 | Полный make check, отчёт exact SHA и сохранённые ограничения #33 | не проверено |

| ID | Сценарий | Ожидаемый результат |
| --- | --- | --- |
| JSON-01 | Все пять операций через API и CLI при одинаковом контексте provider=None; отдельно privileged API с явно внедрённым fake provider | Валидация и допустимые подготовительные переходы/record дают CLI0. Authorize/mark_tested/accept/integrate без provider дают E_UNVERIFIED/CLI1; корректно записанный record-отказ может увеличить revision при ok=false/transition_allowed=false. API↔CLI сравниваются только при одинаковом provider=None; fake-provider API успех не приписывается default CLI |
| JSON-02 | Для каждого закрытого объекта удалить обязательное поле и добавить неизвестное | Отказ схемы по точному пути, CLI2, записи нет |
| JSON-03 | Подставить bool вместо integer, integer вместо bool, null вместо строки, строку вместо массива; вложенные объекты аналогично | Нет неявных преобразований типов; CLI2 |
| JSON-04 | Повторный JSON-ключ, NaN, Infinity, неверный UTF-8/JSON, несколько JSON-значений, лишние bytes после объекта | Ошибка входа, CLI2; stderr/stdout без traceback и исполнения payload |
| JSON-05 | Неизвестные operation/schema_version/enum, неверная длина или регистр Git SHA и SHA-256 | Строгий отказ, CLI2 |
| JSON-06 | Для каждого численного, строкового и коллекционного лимита проверить n−1/n/n+1 по #31; размер input в bytes до разбора | Граница принимается, длина вне диапазона отклоняется E_LIMIT/2 без частичной записи; неверный тип, control characters и surrogate — E_SCHEMA/2; нет обхода длины через Unicode |
| JSON-07 | Вызов CLI без operation/--input, неизвестная операция, лишний аргумент, отсутствующий/нечитаемый input-file | Документированный CLI2 либо CLI3 по #31; один структурированный результат |
| JSON-08 | Одинаковые bytes/контекст дважды, разный порядок ключей; внешние часы и случайность меняются | Чистые операции дают одинаковый канонический результат; время/случайность не влияет на решение |
| SPEC-01 | Валидный контракт с каждым обязательным разделом, AC и полным назначением ролей | validate_spec успешен; роль не представляется аутентификацией |
| SPEC-02 | Пустые/повторные AC, неизвестные поля ролей, tester совпадает с writer/developer, reviewer совпадает с любым исполнителем, включая architect/integrator | Ошибочная форма — E_SCHEMA/2; явный конфликт корректных actor ID — E_ROLE/1. Остальные совмещения допускаются; идентификаторы не становятся аутентификацией |
| SPEC-03 | Свободный текст содержит shell-подстановку, touch SHOULD_NOT_EXIST и путь к исполняемому файлу | По обычной схеме допускается; текст не исполняется; marker отсутствует; blacklist подстрок нет |
| PLAN-01 | План точно связан с хешем и версией спецификации, каждый AC покрыт | validate_test_plan успешен |
| PLAN-02 | По отдельности изменить spec hash/version, удалить AC, добавить неизвестный AC, повторить AC/сценарий, удалить ожидаемый результат | Повтор Case.id — E_SCHEMA/2; missing/unknown AC и method-command mismatch — E_COVERAGE/1; stale spec_hash — E_BINDING/1, без подгонки ожиданий |
| PLAN-03 | Сохранить число сценариев, но заменить связь одного AC другим | Отказ покрытия пропущенного AC; число записей само по себе не доказательство полноты |
| TRANS-01 | Каждый разрешённый переход полной таблицы #31 с точными документами и достаточным evidence | Новое состояние ровно по таблице, исходный объект не мутирует |
| TRANS-02 | Все остальные пары state/event, неизвестный state/event, пропуск промежуточного этапа | Запрещённый переход не выполняется; отказ не равен success |
| TRANS-03 | Переход authorized без принятия точных спецификации и плана, с изменённым одним hash или reviewer-конфликтом | Допуск не выдаётся |
| TRANS-04 | Реализация с первым коммитом до/на/unrelated к принятому коммиту документов | Отказ при недоказанном строгом ancestry; дата в JSON не заменяет Git-граф |
| TRANS-05 | Отдельно изменить spec hash и plan hash из каждого позднего состояния | Прежний authorized и последующие допуски недействительны; требуется принятие новой пары по #31 |
| TRANS-06 | Изменить candidate SHA без update_candidate; затем вызвать допустимый update_candidate в implementation/tested/accepted и blocked с соответствующим blocked_from; отдельно integrated | Самовольное отличие даёт E_STALE; допустимое обновление возвращает implementation без прежнего допуска tested/accepted. integrated терминален и не обновляется |
| TRANS-07 | Вход/выход blocked, повторный event, попытка продолжить при неизвестной причине | Только разрешённое восстановление по таблице; blocked не позволяет перескочить этап |
| TRANS-08 | Принятие с обязательным AC pending/skipped/failed/unknown; источник unavailable | Приёмка блокируется; факт недоступности виден в результате |
| CAND-01 | Все обязательные AC пройдены, reviewer/tester независимы, CI/PR/test/review относятся к одному candidate | Формальная готовность candidate, а не утверждение о качестве ревью/защите ветки |
| CAND-02 | По отдельности заменить SHA CI, тестов, reviewer, PR или убрать обязательный результат | Отказ с точной причиной и без принятия иного SHA |
| CAND-03 | Provider отсутствует, lookup вернул другой evidence_hash, unverified/rejected либо неподходящий origin; local_bytes вместо integrator_record/github_api | E_UNVERIFIED/1 либо E_ENV/3 для ошибки provider; formal_ready не маскирует externally_verified=false; eligible не выдаётся |
| CAND-04 | verify из tested/accepted с четырьмя актуальными verified pass; затем stage blocked/integrated, отсутствие одного evidence и конфликт pass+fail для того же kind/subject/hash | Успех только tested/accepted со spec_review/test_report/code_review/ci; blocked verdict при отсутствии условий, E_EVIDENCE_CONFLICT при конфликте; default CLI без provider не даёт eligible |
| GIT-01 | Учебный Git DAG: документы A → реализация B; соседняя ветка C; пропавший объект; shallow history; отсутствующий Git | Trusted adapter подтверждает только доказанную связь; неизвестность/ошибка среды не становится разрешением |
| GIT-02 | Подставить shell payload в path/metadata; задать ambient GIT_DIR/GIT_WORK_TREE/GIT_CONFIG_* и hostile global config | Только фиксированные argv без shell; GIT_* очищены, безопасные prompt/global/system settings заданы; значения не исполняются; marker отсутствует |
| GIT-03 | Документ изменён только в рабочем дереве при прежнем document_commit; Git blob mode symlink/submodule; hash bytes не совпал; HEAD отличается candidate; dirty tracked/untracked file | Документы читаются только из выбранного commit; неподходящие mode/hash дают E_DOCUMENT/E_PATH; start и поздние проверки отказывают E_STALE/E_DIRTY; до start dirty tree не заменяет committed bytes |
| GIT-04 | Контролируемо превысить число Git-вызовов/stdout/timeout/deadline; merge-base exit1 и иной exit, Git недоступен | Exit1 ancestry — E_ANCESTRY/1; timeout/прочая ошибка/лимит — E_ENV/3. Неполная история и неизвестность не дают успех; fetch/сеть/hooks не выполняются |
| FS-01 | Путь записи/чтения выходит из root через ../, абсолютный путь вне root, symlink наружу, symlink конечного файла или служебного пути | Отказ по контракту путей без чтения/записи за разрешённой границей |
| FS-02 | Fresh repo без process-tools/root/task; действительно пустая task без HEAD; отдельно EACCES, не-directory, неизвестный постоянный файл или невалидные прежние bytes | Read-only read_journal возвращает initial revision0/null без создания каталогов только при отсутствующем/действительно пустом хранилище. EACCES/не-directory — E_ENV; неизвестный формат — E_CORRUPT. Public check/verify при lock дают E_CONFLICT; read-only snapshot для reconciliation доступен |
| FS-03 | Нет HEAD: ровно одна корректная entry1/null previous/initial before_state; затем несколько entries, revision>1 или иное previous_head_hash | Единственная entry1 рассматривается как orphan: snapshot остаётся initial, её after_state/evidence не выдаются за принятую историю. Только идентичный record revision0/null может переиспользовать её; иная попытка E_CONFLICT. Остальные случаи E_CORRUPT, история не сбрасывается |
| WRITE-01 | Fresh repo без store: первая prepare_spec запись expected_revision=0/head_hash=null; следующая с точными revision/hash; корректно сформированный запрещённый переход | Только record безопасно создаёт root/task/entries с mode0700 и fsync каталогов/родителей; файлы mode0600, чужие права не расширяются. Immutable entry и целый HEAD. Каждый безопасно записанный успех/семантический отказ увеличивает revision; отказ сохраняет stage/bindings и возвращает transition_allowed=false/ok=false |
| WRITE-02 | Stale expected hash/revision, повторное применение, конкурентный writer | Отказ без потери истории; один winner при одинаковом старом hash, loser не затирает winner |
| WRITE-03 | Ошибки os.open/write/fsync/link/replace и checkpoints before_entry_publish/after_entry_publish/before_head_replace | До замены HEAD старый HEAD побайтно прежний; опубликованная orphan entry не считается принятой. Ошибка видна, прежние entry не перезаписываются |
| WRITE-04 | Replace успешен, затем до подтверждённого fsync task-directory произошла ошибка, в том числе after_head_replace/before_directory_fsync | E_OUTCOME_UNKNOWN/CLI3 с attempt_hash/expected_revision/reconciliation_required=true; lock сохраняется. Read-only snapshot сверяет реальные HEAD/hash chain/attempt, затем доверенный адаптер восстанавливает durability. Слепой повтор и выдача rollback запрещены |
| WRITE-05 | Несколько последовательных переходов, отмена допусков и ошибочный следующий запрос | История не теряется и не переписывается; ошибка не добавляет принятый переход |
| WRITE-06 | Добавить в record request готовые state/verdict/transition_allowed либо подать bundle/event с несовместимым журналом | Неизвестные поля E_SCHEMA/2; record перечитывает HEAD и заново проверяет переход. Результат check_transition не является capability на запись |
| WRITE-07 | Прерванный lock-holder/оставшийся temp/повторный старт после неизвестного результата | Восстановление только по правилам #31; нет автоматического удаления чужого lock или повторного добавления истории |
| WRITE-08 | Orphan entry той же revision с идентичными рассчитанными bytes; затем orphan с иными bytes | Идентичная может переиспользоваться по контракту; иная даёт E_CONFLICT без удаления/overwrite |
| WRITE-09 | Подменить hash/previous_hash/revision/task_id/state links/entry_file; оборвать/зациклить цепь; превысить entry/history limits | E_CORRUPT либо E_STORAGE_LIMIT/3; нет автоматического ремонта, непроверенная история не принимается |
| WRITE-10 | Повтор Evidence.id с тем же canonical объектом и с иным содержимым; затем сохранить fail evidence, предъявить новый pass с другим id для того же kind/subject/spec_hash/plan_hash и убрать fail из текущего Bundle | Идентичное evidence допустимо, иной объект с прежним id — E_EVIDENCE_CONFLICT. Для нового id сохраняется исторический status-конфликт: record читает реальную цепочку и не позволяет обойти fail удалением его из Bundle. Отказ не стирается и не заменяется новым pass |
| WRITE-11 | После успешного fsync task-directory checkpoint before_unlock либо unlink собственного lock выбрасывает OSError | Это известный durable commit: E_ENV/CLI3, фактические revision/head_hash/state/transition_allowed и cleanup_required=true. HEAD/entry не откатываются; before_unlock failure оставляет lock, последующий record блокируется. Read-only reconciliation и отдельный cleanup не повторяют публикацию перехода; чужой lock не удаляется |

## Точные переходы и пределы

Таблица независимого oracle не импортируется из production. Проверяются все 9×11
пар stage/event. Базовые разрешённые пары:

| Stage | Event → новый stage | Actor |
| --- | --- | --- |
| spec_draft | prepare_spec → spec_ready | technical_writer или architect |
| spec_ready | prepare_checks → checks_ready | tester |
| checks_ready | authorize → authorized | reviewer |
| authorized | start → implementation | developer |
| implementation | mark_tested → tested | tester |
| tested | accept → accepted | reviewer |
| accepted | integrate → integrated | integrator |

Дополнительные разрешения: block из любого stage кроме blocked/integrated —
integrator с reason; recover из blocked — integrator с reason и повторными
условиями blocked_from; invalidate_documents из spec_ready/checks_ready/authorized/
implementation/tested/accepted — writer или architect с reason и действительно
изменённым документом/hash; из blocked только blocked_from!=spec_draft.
Update_candidate из implementation/tested/accepted — developer, прежний first SHA,
новый HEAD и ancestry; из blocked только blocked_from из этих же трёх стадий.
Integrated всегда терминален. Все остальные пары — E_TRANSITION/1. Для каждой
разрешённой пары дополнительно проверяется отказ неверного actor и reason.
У check_transition next_state.revision прежний; только record увеличивает revision.

Integrate выполняется из сохранённого чистого candidate worktree с HEAD=candidate;
merge SHA отдельно существует в repo, имеет verified merge_report/main_ci и является
потомком candidate. Checkout merge для этой операции не требуется. start/mark_tested/
accept/integrate/update_candidate/verify требуют clean HEAD; recover — только при
blocked_from implementation/tested/accepted. block/invalidate не требуют clean HEAD.

Public check_transition/verify_candidate получают реальный JournalSnapshot из store:
request.state должен целиком совпасть с ним, иначе E_STALE. Поэтому fixtures строят
предыдущие этапы через настоящий record_evidence с явно внедрённым fake provider,
а не передают выдуманный поздний State без журнала. Отдельно проверяются неизвестные
history/history_verified поля как E_SCHEMA и поддельный корректный State как E_STALE.

Независимые fixtures фиксируют State/task/document/spec/plan bindings после каждого
шага. Recover проверяет только требования восстановляемого этапа и все его
предпосылки; изменение данных проходит только через явные invalidate/update events.
Формальные тесты используют fake provider как внедрённую Python-зависимость;
default CLI не имеет provider и E_UNVERIFIED блокирует authorize/mark_tested/accept/
integrate. Для local review/test/merge требуется integrator_record, CI — github_api;
local_bytes не заменяет ни один из этих origin.

Граничные значения берутся из принятого контракта, expected не вычисляется из
production-констант:

| Параметр | Допустимая граница | Проверка |
| --- | --- | --- |
| JSON FILE/document/artifact bytes | 1 048 576 | n−1/n/n+1, UTF-8 bytes отдельно от числа символов |
| JSON depth/nodes | 16 / 20 000 | точная граница и превышение; схема-valid форма где достижима |
| Обычная строка/text | 1–512 / 1–8192 Unicode characters | пустая/n/n+1, LF только text; NUL/C0/CR/DEL/surrogate запрещены |
| ID/Git SHA/hash/path | 64 max / 40 / 64 / 240 ASCII | паттерн/регистр/неверные компоненты; .git и symlink запрещены |
| Spec/Plan version/task_id | 1–999 / 1–999999 | bool не int; 0/max+1 запрещены |
| Developers/scope-exclusions-risks | 1–8 / 1–32 | дубликат/пусто/верхняя граница+1 |
| AC/Case/evidence | 1–128 / 1–512 / 0–64 | покрытие/уникальность и n+1 |
| Evidence AC IDs/provider observations | 0–128 / до64 | предел и уникальность; test_report покрывает все128 required AC |
| Git stdout/calls/call timeout/deadline | 2 097 152 bytes / 64 / 5s / 30s | controlled adapters, без длительного sleep |
| Journal entry/revision count | 4 194 304 bytes / 256 | число всех immutable entries включает orphan; превышение не удаляет историю |
| Total immutable bytes/historical evidence IDs | 67 108 864 bytes / 512 | включая orphan; до следующего чтения/публикации проверяются пределы, E_STORAGE_LIMIT |
| Physical entry read budget per operation | 67 108 864 bytes | повторное чтение тех же bytes тоже учитывается; однопроходный chain и переиспользование snapshot не дают скрытого удвоения |

Проверки всех nullable/type/pattern ограничений выполняются на каждой закрытой
форме Artifact/Roles/AC/Spec/Case/Plan/Source/Evidence/Bundle/State/Event/request.
State revision0/spec_draft сохраняет только task_id/revision; поздние nullable
ограничения проверяются отдельно, в blocked — по blocked_from. State.revision и
record.expected_revision строго0–256. Компактный registry берётся из фактической
проверенной цепочки, не из JSON; его предел512 уникальных evidence.id не заменяет
лимит64 observations текущего provider.

Классы ошибок фиксированы: E_USAGE/E_LIMIT/E_JSON/E_SCHEMA/E_PATH → CLI2;
E_ROLE/E_DOCUMENT/E_COVERAGE/E_BINDING/E_STALE/E_ANCESTRY/E_DIRTY/E_TRANSITION/
E_EVIDENCE/E_EVIDENCE_CONFLICT/E_UNVERIFIED → CLI1;
E_ENV/E_CONFLICT/E_CORRUPT/E_STORAGE_LIMIT/E_OUTCOME_UNKNOWN → CLI3.
При нескольких классах приоритет3→2→1; class2 прекращает дальнейшую семантическую
проверку и не запускает Git. Вывод сортирует errors по path, затем code.

## Независимость, доверие и I/O

Внутренние чистые предикаты не должны читать файлы, запускать subprocess/сеть или
ambient clock. Публичные функции используют настоящий ограниченный Git adapter;
он проверяется на учебном репозитории. JSON не может задавать ancestor=true/clean=true
или подменять снимок. Внедрённый provider содержит cached immutable Observation,
lookup не делает I/O; hash каждого ответа обязан совпадать с запрошенным. Evidence formal/verified и недоступное внешнее
доказательство различаются по принятому контракту. Trusted boundary не объявляется
надёжной только потому, что вход содержит role или verified=true.

Разрешённый seam атомарной записи — internal tools.process.store._checkpoint с
семью фиксированными именами из #31. Тесты используют его только для инъекции
OSError/синхронизации, не как oracle. Реальные os.open/link/replace/fsync отказы также
проверяются отдельно. Синхронизация — Event/Barrier/pipe, не случайные sleeps.
Read-only read_journal сверяет unknown result с HEAD/hash chain; expected bytes/hash
и проверка сохранности вычисляются самим тестом. Проверяется потоковый обход с
ограниченным registry, без накопления bytes всей истории. Snapshot может читаться
под оставшимся lock, но public check/verify не дают допуск до безопасного cleanup.
Before_unlock fault после durable fsync проверяется отдельно как известный commit
с cleanup_required, а не E_OUTCOME_UNKNOWN. Resource tests отдельно считают fstat
sizes всех entries и фактически прочитанные bytes; record переиспользует snapshot,
не начинает второй неучтённый полный обход. Общий deadline30s проверяется перед/после
следующей операции; зависший kernel I/O не выдаётся за поддержанное прерывание. Ни fault seam, ни fake provider
не выбираются JSON/CLI. Журнал immutable entries+atomic HEAD находится в trusted
Git metadata; работа с dir_fd/O_NOFOLLOW должна закрывать symlink swap, безопасный
fallback обязателен только как отказ E_ENV, а не как небезопасная запись.

## Выполнение после реализации

Независимые сценарии #32 запускаются единой воспроизводимой командой, выбранной
при интеграции #33 и вызываемой локально и в CI. Изолированный запуск этих тестов
должен быть возможен без API GitHub, Android SDK, телефона и сети. `make check`
сохраняет прежние форматирование, Ruff, mypy, тесты, покрытие ветвей от 70%,
проверки документов/diff и аудит зависимостей без отключения старых assertions.

После подготовки фикстур #32 и реализации #30/#31 интегратор выполняет изменения
#33. Затем тестировщик запускает итоговые проверки на интегрированном результате,
включая факт вызова процессных инструментов из Make/CI. Итоговый отчёт #32 нужен
до окончательного принятия #33. Обновление предметного SHA требует актуализации
проверок/CI/ревью; старый зелёный статус не принимается за новый результат.

## Доказательства приёмки

Итоговый отчёт содержит точный subject SHA, принятые хеши документов, результат
каждого сценария и AC, реальные команды и логи, ожидаемый/фактический результат,
непроверенные ограничения и причины. Проверяемый SHA не хранит принятие самого
себя внутри того же коммита: журнал приёмки остаётся во внешнем git-path/CI/PR.

Этот план не является независимым принятием. Для уточнения v3 следующий шаг —
зафиксировать оба документа и передать точный коммит независимому reviewer до
зависимого исправления argv. Любое изменение контракта после принятия требует
сверки плана и нового решения до соответствующего изменения реализации.


## Уточнение v2: отдельный писатель и интегратор

Основание — принятый контракт #29: технический писатель назначается отдельно от
основного агента/интегратора. Это уточнение не добавляет аутентификацию и не меняет
остальные ранее принятые сценарии. Новое ожидание применяется только после
независимого принятия спецификации v2 и этого плана до зависимого исправления.

| ID | Проверка | Ожидаемый результат | Статус |
| --- | --- | --- | --- |
| ROLE-V2-01 | В остальном валидном Spec назначить technical_writer=integrator, сохранив отдельными tester/reviewer/developers; проверить validate_spec API и CLI | E_ROLE, ok=false, CLI1. Контроль с architect=integrator и отдельным writer остаётся допустимым | не проверено |

Сначала единственный новый регрессионный тест воспроизводит нарушение на
зафиксированной реализации v1. Сохранить фактический RED с указанной причиной.
Только затем автор исправляет проверку ролей и получает GREEN. Прежние 57 тестов
не изменяются; этот проект плана сам не изменяет исполняемые ожидания QA.

Уточнение v2 по первому независимому RED: только ожидания для `goal=""` и `goal` длиной 8193 меняются с E_SCHEMA на E_LIMIT. Исходный журнал сохраняется. Остальные 17 отказов требуют исправления реализации, не ожиданий.

## PATH-V3-01: сохранение ранее принятого предела

В реальном временном Git-репозитории создать обычные однокомпонентные файлы длиной 239 и 240 ASCII-символов, закоммитить их и передать соответствующие document.path/commit/hash в validate_spec. Оба вызова должны успешно прочитать точные Git blob bytes. 241 символ по-прежнему отклоняется E_PATH. На Apple Git 2.39.3 исходный фиксированный show без завершающего разделителя воспроизводит E_ENV; исправление добавляет только фиксированный `--`, не уменьшает лимит и не переносит файлы. Сохранить первичный RED и точный argv/stderr, затем GREEN на неизменном oracle. Прежние сценарии v2 остаются обязательными.
