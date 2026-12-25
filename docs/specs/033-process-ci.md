# Интеграция процесса в локальные проверки и CI

Задача: #33. Версия: v1, проект до принятия. База: `1d2e10270d0f5715237999a3630c41f109dcc173`.
Автор технического контракта: `root`, основной агент, архитектор и интегратор.
Технический писатель: `process_writer`; оформление и проверка полноты документа,
без изменения технических полей, лимитов или семантики. Зависимости: принятый план
#29, инструкции #30, точный контракт и функции #31, независимые фикстуры #32.
План отдельного тестировщика: [test-plan.md](../process/033/test-plan.md).
Решение независимого ревьюера относится к точному коммиту обоих документов и
фиксируется вне принимаемого дерева; авторы не принимают свою работу.

## Цель и границы

Включить исполняемые проверки процесса в существующий путь локальных проверок и CI.
Не заменять содержательное ревью наличием файлов. Завершить контрольный цикл по
реальным документам, Git и CI, сохранить доказательства и честно мигрировать один
прежний draft PR без объявления нового процесса соблюдённым задним числом.

Спецификация и независимый план проверок принимаются до зависимого кода. Этот
документ не меняет Android, аппаратные AC, тариф или приватность GitHub. Защита main
на текущем private тарифе недоступна (фактический HTTP403); required branch checks
не объявляются включёнными.

Этот документ задаёт ожидаемый результат #33, а не отчёт о готовой интеграции.
Код #31 имеет отдельное принятое основание; оно не разрешает реализацию #33 без
независимого принятия этой спецификации и её плана проверок.

## Роли и порядок выполнения

1. Отдельный технический писатель оформляет контракт архитектора для #33.
2. Отдельный тестировщик готовит план каждого CI-AC до зависимого кода.
3. Независимый ревьюер принимает точные версии спецификации и плана до реализации.
4. Назначенные разработчики реализуют принятые инструменты и интеграцию в своих областях.
5. Тестировщик, не писавший проверяемую реализацию, выполняет итоговые проверки #32
   после интеграции #33 и сохраняет результаты для точного candidate SHA.
6. Независимый ревьюер принимает тот же SHA, что проверен завершённым CI; интегратор
   проверяет разрешение и результат слияния, затем main CI и состояние задачи.

Назначения, версии и области передачи следуют [инструкциям ролей #30](https://github.com/Poltava49/stella_android/blob/ad3d3c194ab9393e191bcf05f476060f338cd9ac/agents/README.md).
Изменение контракта или существенное изменение плана требует нового принятия до
зависимого кода. Изменение candidate SHA требует актуализации проверок, ревью и CI.

## Локальные команды и CI

`make check` сохраняет прежние форматирование, Ruff, mypy, документы, тесты,
ветвление покрытия не ниже70%, diff-check и аудит. Область форматирования/линтинга/
типов/покрытия расширяется на новые Python-модули и тесты. Новые тесты не подменяют
исходные пять DocumentationTests; допустимы необходимые дополнения фикстуры.

`make process-check` запускает формальные проверки инструкций и реестра инструментов,
канонических положительных/отрицательных образцов и независимых тестов процесса.
Обе команды используют один набор модулей и правил. Отказ process-check делает
make check и CI неуспешными; отключение его вызова выявляет отдельный тест интеграции.
Повторного выполнения одного полного набора в одном запуске не требуется.

Markdown scanner включает agents/**/*.md и проверяет нормализацию и локальные ссылки.
DocumentationTests копирует agents/ в изолированный образец. Отсутствие роли,
неизвестный tool-id, сломанная ссылка и разрыв подключения нового checker отклоняются.
Реестр ссылается только на пять принятых операций #31, не содержит произвольных команд.

CI сохраняет contents:read, закреплённый checkout SHA и uv, ограничение времени.
Checkout PR проверяет head SHA, а не неявный merge SHA. Git-адаптеру предоставляется
полная нужная история; при неполной истории результат не объявляется успешным.
Журнал итоговой приёмки хранится вне проверяемого коммита, чтобы избежать самоссылочного SHA.

Проходящий CI проверяет структуру, переходы и тесты. Он не требует successful run
этого же незавершённого CI. Финальный verify_candidate вызывается интегратором
после завершения CI и независимого ревью, с доверенным адаптером доказательств.

## Реестр ролей и проверка подключения

Канонический реестр — `agents/tools.json`: закрытый JSON
`{schema_version, operations, roles}`, schema_version=1. operations — ровно пять
операций #31 без повторов. roles — закрытый объект с ровно ключами technical-writer,
architect, developer, tester, reviewer, integrator. Каждое значение закрытое:
`{instructions, tools_doc, operations}`. Первые два поля — точные относительные пути
`agents/ROLE/INSTRUCTIONS.md` и `agents/ROLE/TOOLS.md`, не произвольный путь.

Карта operations роли без повторов:

| Роль | Операции |
| --- | --- |
| technical-writer | validate_spec, check_transition, record_evidence |
| architect | validate_spec, validate_test_plan, check_transition, record_evidence |
| developer | validate_spec, validate_test_plan, check_transition, record_evidence |
| tester | validate_spec, validate_test_plan, check_transition, record_evidence, verify_candidate |
| reviewer | validate_spec, validate_test_plan, check_transition, record_evidence, verify_candidate |
| integrator | validate_spec, validate_test_plan, check_transition, record_evidence, verify_candidate |

Это проверяемая карта использования, не аутентификация и не отзыв прямых прав shell.
Границы event.actor проверяют функции #31; свободное чтение валидатором не выдаёт
полномочие принимать чужую работу. TOOLS.md ссылается на один реестр/API, без копий кода.
Реестр до1MiB; закрытые объекты, duplicate keys/NaN/float/неверные типы запрещены.
Порядок списков операций несущественен, наборы должны совпасть с таблицей.
Все обязательные пути должны быть обычными файлами внутри repo без symlink.

Модуль `tools.process.project` предоставляет
`validate_project(root: Path) -> list[str]` и CLI
`python -m tools.process.project --repo REPO`. Это отдельная проверка проекта,
не шестая операция машины этапов. Возвращаются отсортированные уникальные строки
`relative_path: stable reason`; CLI stdout canonical JSON `{ok, errors}` с LF,
exit0 при пустом списке,1 при нарушении,2 при неправильном вызове. Checker не меняет
файлы, не исполняет команды из реестра и не делает сеть. Он проверяет реестр,
наличие/ссылки/нормализацию role Markdown и действительное подключение process-check.

Make check обязан вызывать отдельной безусловной recipe-строкой
`$(MAKE) process-check`. Комментарий или упоминание вне recipe check не засчитывается.
Структурный parser распознаёт targets/recipe/comments/blank lines; продолжения строк,
include/conditional/eval/define и непонятные директивы в контрольной части отклоняются,
а не исполняются. Recipe process-check запускает project checker и единый coverage
run всех старых/новых unittest. Check выполняет формат/линт/types/docs, затем этот
submake и coverage report≥70/diff/audit. Повторного полного test run в check нет.
Setup сохраняет `uv sync --locked`. Применимые дополнительные Android-targets не
требуют выполнения для инфраструктурной задачи и не отключаются этим изменением.

## Проверка workflow

`validate_project` также разбирает `.github/workflows/check.yml` безопасным YAML loader
без duplicate keys и проверяет policy ниже. Невалидный YAML, неизвестный обходной
ключ в контрольном job/step или несовпадение policy — ошибка с путём workflow.
Это дополняет прежнюю checks.valid_workflow, не отменяя её условий.

Корневые поля — name/on/permissions/jobs, без defaults/условных обходов. Триггеры
сохраняются точно: pull_request без фильтров, push.branches=[main], workflow_dispatch.
Permissions строго `{contents: read}`. Jobs содержит check; дополнительные Android
jobs допустимы, но не расширяют permissions, все их uses закреплены40hexSHA.
Job check имеет ровно runs-on=ubuntu-24.04, timeout-minutes=5 и steps; нет if,
continue-on-error, needs, defaults, отдельного shell или переопределения permissions.

Steps check — ровно три записи и в следующем порядке:

1. `{uses, with}`: uses=`actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683`;
   with содержит ровно ref=`${{ github.event.pull_request.head.sha || github.sha }}`,
   persist-credentials=false и fetch-depth=0 (int, неbool).
2. `{run}` с точным `pipx install uv==0.11.13`.
3. `{run}` с точным `make check`.

Никакие if/continue-on-error/другиеполя шага, `|| true`, multiline shell, `run: true`,
другая ветка checkout, shallow fetch, write permissions, плавающие actions и снятый
лимит не засчитываются. Комментарий с make check не является вызовом. Для дополнительных
jobs разрешены существующие Android-проверки; их явные permissions, если указаны,
не могут расширять root contents:read; каждой uses требуется immutable40hexpin.
Проверка конкретного policy не доказывает смысловую корректность произвольного
скрипта Make или независимость reviewer — это остаётся предметом ревью и тестов.

## Доверенные доказательства

Пять операций #31 не доверяют полю JSON `verified` или `ci=success`. API-провайдер
передаётся как зависимость кода; динамическая загрузка плагина из входа запрещена.
Интерфейс адаптера — `collect_provider(bundle: dict[str, object], *, repo: Path,
review_receipts: Mapping[str, str], github_token: str | None = None,
fetch: GitHubTransport | None = None,
clock: Callable[[], float] = time.monotonic) -> EvidenceProvider`. Публичный модуль —
`tools.process.integration`; результат содержит неизменяемые Observation #31 и lookup
без I/O. Здесь `review_receipts` — явно переданный доверенным интегратором словарь
canonical Evidence hash → ожидаемый SHA256 артефакта. Он не читается из Bundle,
не превращается в поле JSON и не выводится из наличия status=pass. Отсутствие такого
явного назначения не позволяет повысить локальный артефакт до integrator_record.
CLI ядра по-прежнему не читает этот доверенный контекст и остаётся fail-closed.
Интегратор вызывает Python API явно после проверки фактического решения агента.
Произвольные plugin/URL/command из входа не используются.

`GitHubTransport` — доверенный Python Protocol с методом
`get(path: str, *, token: str, timeout: float, max_bytes: int) -> bytes`.
В production применяется фиксированный stdlib HTTPS-клиент без redirects; path
выбирает адаптер, не Bundle. Никаких пользовательских заголовков или host.
Clock внедряется только как Python dependency для проверки общего бюджета, не JSON.
Ошибки API адаптера — `IntegrationError` со стабильными code/message:
I_SCHEMA (вход), I_LIMIT (предел), I_SOURCE (несовпадение источника/digest/полей),
I_UNVERIFIED (нет необходимого доверенного контекста/токена), I_ENV (I/O/HTTP/deadline).
Сообщения не включают bytes отчёта, token или полный HTTP response.

`review_receipts` содержит не более64 пар hex64→hex64; неизвестный Evidence hash
отклоняется I_SCHEMA. Наличие этой карты является явным доверенным назначением
интегратора, а не форматом, который произвольный task JSON может навязать модулю.
Для pass local evidence без назначения lookup возвращает unverified. Назначенный
отчёт с несовпавшим digest/полями вызывает I_SOURCE. Non-pass evidence не повышаются
до verified и не требуют сети. Для pass CI evidence токен обязателен; без него
I_UNVERIFIED, а не неподтверждённый success. Bundle проверяется по закрытой схеме #31;
семантические Git/binding/role проверки затем выполняют сами операции #31.

Сборщик выполняет I/O до создания cached provider; исключение выдаёт типизированную
несекретную ошибку адаптера, а не Observation verified. До64 evidence, до1MiB на
локальный отчёт, до4MiB на HTTP response, до16 HTTPS запросов на сборку и30секунд
общего deadline. Каждый запрос timeout≤10секунд, без автоматического изменения
данных или повторного запуска CI. Ошибки сети, ответа, digest и структуры блокируют
сборку provider. Тестовый транспорт передаётся только как Python dependency, не JSON.

Локальный Receipt — закрытый JSON `{schema_version, kind, actor, subject_sha,
spec_hash, plan_hash, status, ac_ids, decision}`. schema_version=1; kind —
spec_review/test_report/code_review/merge_report; остальные типы совпадают с Evidence
#31; decision — непустой текст до8192символов. Bytes строго UTF-8/без duplicate keys,
float/NaN/unknownfields; source.reference — относительный путь в process-artifacts.
SHA256 точных bytes равен Source.sha256 и review_receipts[evidence_hash]. Все поля
кроме decision равны соответствующему Evidence; status=pass. Сам отчёт не включает
собственный hash или Evidence.source — самоссылочной зависимости нет.

Для ci/main_ci Source.kind=external, reference имеет единственный вид
`https://github.com/Poltava49/stella_android/actions/runs/ID`, где ID — положительный
decimal до20цифр. Фиксированный клиент запрашивает только HTTPS api.github.com,
`repos/Poltava49/stella_android/actions/runs/ID` и `/jobs?per_page=100`. Redirect запрещён,
авторизация только заголовком, токен не включается в диагностические сообщения.
Run содержит exact subject SHA, head_repository.full_name=Poltava49/stella_android,
path=.github/workflows/check.yml, status=completed, conclusion=success. Jobs total_count
не больше100, все возвращённыеjobs completed/success, обязательный job check ровно один;
неизвестный/пустой/пропущенный список отклоняется. Пагинация не используется скрытно.
Для main_ci дополнительно head_branch=main и event=push.

CI projection — закрытый canonical JSON `{schema_version, run_id, head_sha,
repository, workflow_path, head_branch, event, status, conclusion, jobs}`; jobs —
отсортированный по id список `{id, name, status, conclusion}` из проверенного ответа.
SHA256 этих canonical bytes без LF равен Evidence.source.sha256. Это хеш определённых
фактов, а не изменяющегося полного API-ответа. Job/run IDs — положительныеint, boolнеint.
Одинаковые реальные факты дают одинаковое доказательство. Клиент проверяет поля
используемого API-подмножества; лишние поля GitHub response игнорируются, поскольку
это внешний расширяемый API, а закрытой является внутренняя projection.

Для получения source hash до формирования полного Evidence модуль предоставляет
`fetch_ci_proof(run_id: int, *, subject_sha: str, kind: str, github_token: str,
fetch: GitHubTransport | None = None, clock: Callable[[], float] = time.monotonic)
-> CiProof`. kind строго ci/main_ci; run_id положительныйint, неbool, до20цифр;
subject_sha соответствует #31. CiProof — frozen dataclass с reference:str,
sha256:str, canonical_bytes:bytes проверенной CI projection. Никакой токен в результате
не хранится. collect_provider заново сверяет actual run/jobs с Evidence.source hash;
сменившаяся попытка/состав jobs не принимается по старому digest.

Для любого Evidence не из перечисленных trusted источников Observation не verified.
Готовый provider не обращается в сеть на lookup, не принимает hash другого Evidence
и не исполняет Receipt.decision. Подлинность конкретного агента по этому артефакту
по-прежнему не доказывается; доверенное назначение review_receipts делает интегратор.

Адаптер интегратора должен разделять два источника:

- CI: read-only GitHub REST, фиксированный api.github.com, явный owner/repo/run-id.
  Проверяются actual completed/success, head_sha, head repository, workflow path,
  обязательные jobs и отсутствие пропущенной обязательной проверки. Локальная строка
  статуса не заменяет ответ API. Ошибка сети, API403 или несовпадение блокируют приёмку.
- Ревью: фактическое решение независимого агента, сохранённое интегратором как
  внешний артефакт с точным предметом и SHA256. Чтение ограничено выделенным git-path
  хранилищем, без symlink escape, с проверкой ожидаемого хеша. Артефакт подтверждает
  записанное решение и байты, а не криптографическую личность агента. Фактическое
  назначение и независимость проверяет интегратор по исходному заданию и результату.

Нельзя называть локальный JSON самостоятельной аутентификацией ревьюера. Привилегированные
переходы доступны только при явно настроенном доверенном адаптере. CLI ядра #31 без
него остаётся fail-closed. Наличие адаптера не ограничивает прямые shell/Git-права.
Секрет GitHub читается из разрешённой среды, никогда не попадает в JSON/логи/Git.
Запрещены произвольные URL, перенаправление авторизации и команды из данных.

## Миграция и восстановление

Контрольный пример — существующий draft PR #28. Сохранить его текущие head/base SHA,
статус draft, реальные ссылки на прежнюю спецификацию/CI/ревью и открытые аппаратные AC.
Отметить дату вступления новых правил и отсутствие исторических артефактов, если их
не было. Не дописывать вымышленное принятие до уже существовавшего кода. Миграция не
переводит PR в ready и не разрешает слияние Android без обязательных проверок ASUS.

Результат примера и инструкция восстановления хранятся в docs/process/033/. Журнал
задачи содержит issue, ветку, базовый/итоговый SHA, принятую версию, назначения,
результаты AC, CI, ревью и слияние. Откат — новый коммит, сохраняющий доказательства;
никаких force-push, очистки телефона или переписывания пользовательских веток.

## Критерии приёмки

| AC | Ожидаемый результат | Проверка |
| --- | --- | --- |
| CI-01 | Старые проверки сохранены, новая область Python включена во все применимые проверки | make check, сравнение Makefile, покрытие≥70%, прежние тесты неизменны по смыслу |
| CI-02 | process-check реально входит в обязательный путь | Положительный запуск и отрицательная фикстура с удалённым вызовом |
| CI-03 | Все роли/инструменты и Markdown проверяются | Пропавшая роль, неизвестный инструмент, broken link, trailing space отклоняются |
| CI-04 | Реальные Git/CI доказательства привязаны к точному SHA | Локальный учебный Git, actual GitHub run, stale-SHA/API403/network negative cases |
| CI-05 | Review/evidence не выдаются за самоподтверждающий JSON | Проверки digest/source/subject, неизвестный или изменённый артефакт блокирует переход |
| CI-06 | Независимые тесты #32 выполнены после интеграции | Отчёт отдельного tester, все AC #29/#31, реальные логи и отсутствие обязательных пропусков |
| CI-07 | Пример миграции и восстановление воспроизводимы | PR28 остаётся draft, hardware AC открыты, история не выдумана, независимая сверка |
| CI-08 | Exact ревью и CI, затем main CI и состояние проверены | Независимое принятие итогового SHA, разрешённое слияние, фактические merge/main/issue результаты |

Все критерии пока не проверены. Сценарии, ожидаемые результаты и соответствие
CI-01–08 задаёт [независимый план проверок](../process/033/test-plan.md). Перед кодом
адаптера финальный интерфейс сверяется с принятым #31; этот документ и независимый
план проверок принимаются отдельно. Итоговый отчёт содержит точный candidate SHA,
результат каждого критерия, команды, исходные логи, хеши артефактов и ограничения.
Обязательные непроверенные критерии не закрываются успешной проверкой структуры.
