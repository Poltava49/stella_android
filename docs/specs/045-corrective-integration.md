# Корректирующая интеграция диагностического компонента

Задача: #45 (C). Версия: v1, НЕ ПРИНЯТА.
Технический писатель: migration-writer. Архитектор/интегратор: root.
Отдельные tester и reviewer назначаются до принятия; роли не совмещаются с авторами.
Канонические пути проекта: docs/specs/045-corrective-integration.md,
docs/process/045/test-plan.md. До принятия документа номера
issue/PR и названия worktree/ветки фиксируются в handoff без изменения графа ниже.

## Основание и новый предмет

Исходная targetref integration/android-process — строго M:
`32d60736315ada0f5eee6d669b5b7e1c1a15cbec`.
Условный компонент F — строго `f6768cd9c0c2c30a809ffab09d135c3fd5868097`.
Точный успешный CI, отдельные tester/reviewer и accepted F обязательны как вход;
упоминание F здесь не означает, что эти условия уже выполнены.

Исходный039 spec blob SHA256:
`660db2dbb23ec4b7698e822d9a71ecbaadd1df0f37ff2dca6dff402b02c376e5`.
Исходный042 v1 spec blob SHA256:
`88799709bb7c85ec48bd65cfc2348e3414e8cf7f80f516065b553a76b6cfca24`.
Новая C не переписывает их прежнюю приёмку или разрешение реализации F.
Содержательное основание — предложение corrective пути и независимое advisory:
новое состояние G/T допустимо рассмотреть при открытой исторической причине,
но только после принятия точных C и совместимой042 revision/plan/metadata.
Само advisory не является принятием этих документов или разрешением Git-операций.

M/run51779763334 остаётся неуспешной попыткой:103tests/1failure/0errors/0skips,
45s nonblank accessibility oracle не выполнен. Историческая причина UNKNOWN.
Новый предмет — проверить новое состояние G/T с диагностикой042 и всеми исходными
проверками, а не переименовать descendant в PASS M. Старый039 AC-08 остаётся
невыполненным для M. #39 остаётся OPEN, journal BLOCKED revision8 без recover,
история/RED не меняются. Исторический ASR-дефект #44 также OPEN.
Административного закрытия, superseded/not-planned исхода эта C не разрешает.

## Единственный граф и барьеры

1. D0 — отдельный docs-коммит от точного M: C spec/план и совместимая042 v2
   spec/план. В private Git artifacts сохраняются D0-bound строгие Bundle metadata
   C и042, document hashes и отдельное принятие reviewer. Metadata не исполняется
   и не является аутентификацией или bool-разрешением. Подготовка документов
   допустима при условном F, но ни одна зависимая операция не начинается до
   actual принятия exact F и D0 вместе с обоими планами/metadata.
2. G — один обычный merge D0 в диагностическую ветку с первым родителем exact F
   и вторым exact D0. Никаких squash/rebase/cherry-pick/reset/force/других графов.
   G получает test diff F относительно M и только принятые документы D0.
   Включение D0 в F не изображает историческое разрешение реализации F.
3. PR43 получает head G и base integration/android-process, ожидаемый base SHA M.
   На G заново выполняются полные candidate проверки C и042; CI/receipts F не
   переносятся. Только после независимых exact G tester/reviewer/CI принимаются
   candidate C и обновлённый candidate042; содержательный merge hold снимается
   лишь для этой операции при выполнении всех принятых условий.
4. T — один обычный GitHub merge PR43 при head G и actual targetref M. Проверяются
   actual родители [M,G], tree(T)=tree(G), targetref=T и результат API. T до merge
   неизвестен и фиксируется по реальному результату, не вычисляется как доверенный
   caller-supplied SHA. Если targetref/head изменились — остановка для сверки,
   ожидаемый SHA не обновляется автоматически. Не выбирать иной граф во время работы.
5. Один workflow_dispatch на exact T/target branch выполняет полный набор. После
   него составляются ДВА отдельных postintegrationreport: C и042 AC-08. Одинаковый
   T/run может подтверждать оба только потому, что их subject/gates заранее
   одинаковы; каждый отчёт имеет собственную карту AC и отдельное независимое
   решение. Ни G, ни T не называются M. Других T43 или альтернативных merges нет.

До шагов2..5 обязательны все предыдущие барьеры. Неуспех/unknown/missing на любом
шаге блокирует следующий. Unknown outcome API сначала сверяется read-only; мутация
не повторяется вслепую. Разрешение пользователя на PR/merge действует в прежней
области, но не заменяет эти технические условия и независимое принятие риска.

## Разрешённый diff, входы и доказательства

G против F: только четыре принятых файла D0:

- docs/specs/045-corrective-integration.md;
- docs/process/045/test-plan.md;
- docs/specs/042-runtime-diagnostics.md;
- docs/process/042/test-plan.md.

Нормализованные metadata/receipts и journal вне проверяемого дерева в private
Git artifacts, привязаны к D0 и exact G после его появления. Если нужны иные
пути/изменения, revision принимается до соответствующей операции.
G против M: ровно test-only изменения F плюс эти четыре документа.
При docs-конфликте merge используются точные принятые blobs D0; иное разрешение
конфликта требует остановки и повторного принятия, не расширяет разрешённый diff. Итоговый
test diff M..G побайтно равен M..F; никакого нового runtime fix в этой задаче.
Production, assets/model pins, permissions, dependencies, data format, Make,
workflow, deadlines, logger whitelist/границы042 не меняются. Пять process API,
provider и integrate main/push правила не ослабляются.

До действия сохраняются read-only M/main/PR28/issue27/#39/journal39 snapshots,
исходный RED/run51779763334, XML/job/logcat/артефакты и оба cause-отчёта.
Прежняя successful F evidence и новая G evidence раздельны. Отдельные reporter
дефекты042 не выдаются за причину исторического ASR-отказа.

На G и затем отдельно T обязательны три completed SUCCESS jobs check/android/ui,
полные Python checks/process/asset tests/branch coverage≥70/diff/audit, Android
core/JaCoCo/lint/debug/test/release обеих ABI и настоящий Vosk→production callback
→explicit edited review→реальный Qwen. Все исходные test IDs/assertions сохраняются.
Инвентарь —103 исходных Android tests плюс22 reporter tests, всего125 на выбранном
F;25 прежних PNG. Число не заменяет поимённую сверку и смысл assertions. Никаких
skips/cancelled/hidden missing jobs или mocks вместо runtime. Две runtime записи
review_wait и test_exit должны быть полноценными, безопасными, outcome=pass,
sample=ok, diagnostic_error=none; schema/privacy/PCM/busy/semantic значения
проверяются по принятому042 plan, не одним наличием tag. Синтетические error-path
reporter tests и их unavailable записи не считаются заменой этих двух real снимков.

Если фактический инвентарь F иной, остановить принятие документов для уточнения
до интеграции; не выдумывать count и не удалять тест ради указанного числа.
Артефакты/receipts содержат exact commit, run/jobs, команды/exit, hashes и ограничения.

## Лимит проверок и границы выводов

C заранее обосновывает ОДИН candidate run G и ОДИН обязательный postmerge dispatch T:
проверяется новый заранее принятый integration предмет с неизменными gates и
наблюдаемостью. Это не статистический rerun M или F ради GREEN. Новый SHA/docs сами
по себе не являются причинным основанием бесконечных попыток. Каждый первый исход
сохраняется. При отказе остановить зависимую часть и разобрать причинную ветку;
следующая попытка требует конкретного нового обоснования и отдельного принятия.
Ни успешные F/G/T, ни отсутствие повторного отказа не устанавливают историческую
причину и не доказывают исправление/надёжность production. UNKNOWN и риск повторения
сохраняются в каждом отчёте. Reviewer до интеграции отдельно принимает допустимость
именно нового software предмета при этом открытом риске. Формальный Bundle не
подменяет содержательное решение. При отказе reviewer все hold сохраняются.

## Candidate критерии

- AC-01. Read-only baseline/evidence исходного M/failed run/journal39 сохранены;
  #39 и #44 OPEN, причина UNKNOWN, нет PASS M. Проверка: API,
  history/backup hashes, сравнение исходных логов и независимый отчёт.
- AC-02. Actual exact F принят; D0/C/042revision/оба плана/metadata и решение по
  риску приняты до merge D0 в F. Полученный G имеет родителей F,D0 и разрешённый
  diff/ancestry. Проверка: независимые pre-action receipts и Git blobs/parents/diff.
- AC-03. Полный exact G CI/инвентарь/PNG/два настоящих безопасных snapshot прошли
  все gates выше, без ослабления042 или исходного oracle. Проверка: actual jobs,
  XML, runtime records, Python/core/lint/coverage/build logs и независимый tester.
- AC-04. Раздельные candidate C и042 decisions/receipts относятся к тому же G и
  завершённому CI. PR43 actual head G/base M/target, прежнее разрешение и предел
  одной операции проверены до merge. Проверка: exact reviewer/tester/CI receipts,
  live API snapshot. Будущий T не требуется для candidate accepted.

## Postintegration критерии полной задачи

- AC-05. Реальный PR43 merge имеет родителей M,G, tree G, targetref T. Полный
  dispatch именно T успешен; все исходные gates/snapshots/инвентарь сохранены.
  Проверка: actual merge API/Git, run/jobs/XML/PNG/снимки. При pending/fail/unknown
  весь C остаётся OPEN независимо от принятия candidate G.
- AC-06. Два самостоятельных postreport C и042AC08 принимают один actual T/run с
  раздельными AC-картами; baseline main/PR28/issue27/#39/journal39 неизменен.
  #39 OPEN, #44 OPEN/UNKNOWN, journal39 BLOCKED rev8; код40 blocked.
  Проверка: независимые postreview reports, API/история/backup. Никаких completed
  старого039, recovery journal или разрешения040 этим результатом.

Candidate Bundle C содержит только AC-01..AC-04. AC-05..06 остаются обязательными
postconditions полного плана, не circular предусловием приёмки G. Journal C
достигает accepted после exact G gates и остаётся accepted после промежуточного T;
core integrate/main_ci не используются. Whole C закрывается только после обоих
postconditions и отдельного решения. Если завершить их невозможно, задача открыта.

## Остальные зависимости и откат

Никакой040 revision не готовится этой задачей. По действующей040 зависимости код40
остаётся blocked даже после успеха C/042. Любое будущее изменение этой зависимости
требует отдельного BEFORE CODE принятия полного контракта/плана/provenance/metadata,
а не замены ссылки/булева accepted. Аппаратные AC, installed cert, runtime-retention
ASUS остаются OPEN; телефон/данные не трогаются. Main/PR28 не меняются.

Откат — отдельно проверенный revert-коммит принятой интеграции без переписывания
истории. Не возвращать ref через reset/force, не удалять journal/receipts/RED,
не превращать rollback в скрытый повтор M. До любой новой операции сохраняется
read-only состояние и принимаются её точные проверки. Никаких обещаний завершить
расследование неизвестной исторической причины из отсутствующих данных.

## Поддерживаемый путь журналов #31 для revision042 и C45

Этот порядок использует только существующие операции/переходы #31. Он не
обходит document binding, E_ANCESTRY или проверки candidate. До любых переходов
нужен фактически принятый exact F по v1 #42: actual completed CI и независимые
tester/reviewer receipts. Интегратор архивирует полные v1 Bundle, evidence и
receipt bytes/pins, journal entries/HEAD/state/revision и фактические Git SHA.
Архив и прежние hashes сверяются; история v1/F не удаляется и не перепривязывается.
Условный F в проекте документа не является выполнением этого барьера.

После реальной приёмки F создаётся отдельный новый v2 Bundle042,
document_commit=D0, с hashes принятой042 v2 spec/plan и проверенными metadata.
В нём first_implementation_sha=null, candidate_sha=null, evidence=[]: прежние
v1/F evidence не копируются как доказательства новой revision. Append-only
invalidate_documents получает этот NEW v2 D0-bound Bundle и прежний actual state
accepted F с актуальными expected_revision/head. Старый v1 Bundle нельзя подавать
для этой операции: неизменные document/spec/plan bindings вызывают E_BINDING.
Полный новый plan допустим на invalidate_documents; затем prepare_spec использует
новый Bundle с plan=null, а prepare_checks — с полным новым plan. Таким образом
переход в spec_draft не подменяется повторным принятием старых документов.
Сначала сверяются actual state и результат операции; unknown outcome не повторяется
вслепую. Далее prepare_spec → prepare_checks → authorize привязаны к точным
D0/doc/plan/metadata и новым действительным независимым решениям. Документы
принимаются до зависимой операции. update_candidate сам по себе не используется
для замены document binding.

Append-only registry сохраняет все прежние evidence IDs. Для новых042 v2 evidence
используются только новые уникальные IDs с prefix issue42-v2-; старые issue42-*
не переиспользуются даже после invalidate_documents: это E_EVIDENCE_CONFLICT,
а не основание чистить registry/history или менять API. Prefix — правило новых
ID этой revision, не способ аутентификации. C45 использует отдельный task и свои
уникальные IDs. После каждого принятого шага сохраняются реальные revisions/heads.

Все042 v2 переходы выполняются в ТОМ ЖЕ существующем journal42 в worktree
`/Users/trofimchukden/Desktop/projects/samantha-runtime-diagnostics-worktree`,
где реально принят v1/F. Git metadata paths в linked worktree являются
worktree-private. Интегратор получает путь штатным Git-resolved metadata_path
действующего инструмента и Git rev-parse --git-path для его фактического имени,
сверяет task42/state/revision/HEAD с сохранённым v1 head и immutable entries.
Абсолютный внутренний subpath не угадывается. D0 docs-worktree не получает пустой
journal42 вместо существующей истории. Нельзя копировать, сбрасывать или очищать
journal ради новой привязки. Git commit objects D0 доступны в общем repository;
доступность D0 проверяется без смены места журнала. Отдельный task journal45
может находиться в том же runtime worktree, не заменяя task42 или task39.

Только после actual F acceptance и принятия/authorize точного D0 допускается
обычный merge D0 в F, образующий G. Для v2 #42 start получает
first_implementation_sha=G и candidate_sha=G. Это первая зависимая ИНТЕГРАЦИОННАЯ
операция новой revision, а не первый код диагностического компонента F.
D0 является предком G; это проверяется настоящим Git. Ни D0, ни новый журнал не
объявляют разрешение реализации F задним числом. Отдельный journal45 проходит
свои prepare_spec/prepare_checks/authorize по C45 Bundle D0-bound, затем start
с first_implementation_sha=G и candidate_sha=G как первой операции C45.

Результаты переходов, actors/provider observations и Git bindings сверяет
интегратор действующими функциями #31; строки этого документа не являются готовым
запросом API или подтверждением исполнения. Если реальный state/schema/ancestry
не допускает названный переход, зависимые действия останавливаются для разбора
root и независимого reviewer; не подменять IDs, hashes, expected head, документы
или API ради успеха. Изменений публичных функций/схем/provider не допускается.

После новых exact G checks/CI/review каждый собственный журнал042 v2 и45 может
достигнуть accepted. Postintegration T подтверждается двумя отдельными отчётами,
не core integrate/main_ci промежуточной ветки. Journal39 BLOCKED revision8 не
затрагивается: никакого recover, invalidate или принятия старого M по потомку.
