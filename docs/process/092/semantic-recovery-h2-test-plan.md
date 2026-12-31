# #92: независимый план P92-H2 v0.1

**DRAFT / NOT ACCEPTED / NOT EXECUTED / NO CODE, BUILD OR RUN GRANT.**
Тестировщик `resource86_gap_tests` не писал S, production или будущую реализацию.
Прочитаны AGENTS.md и agents/tester/INSTRUCTIONS.md + TOOLS.md в исходном worktree.
Вход S: [semantic-recovery-h2.md](semantic-recovery-h2.md), commit
`ad1f4488b0d9d5932f7cbeadec96b968361d8a2a`, SHA-256
`27171d423f765fb92cc7401200a3cf630961e97571a9ab8e06ee3e081082f5a2`.
Production baseline `e461becde5175f82d7317790b2f177bf33c90a73`.
План дополняет [QP92v1.1](q7-test-plan.md) только для одной H2; исходные S92/P92,
восемь AC92, P01..P15/P03a, resource/cancellation/privacy guards не ослабляются.
H1 grammar proposal не входит в эту дельту. Этот P не разрешает опыт.

## Исходное наблюдение и граница вывода

Лично прочитан CENTRAL/92-answerability-actual-runs/
`f372b61e8b257080962d4dcdf086c63c/run.json`, SHA-256
`74c455447becb14300e791531ca99a9aeb5d9ad82752d7823efe3cb792b8d3d9`.
Проверены hashes всех семи raw_final и attempt1 каждого результата; все cleanup
CONFIRMED. Q02 пропустил вход; Q04 вернул два конфликтующих времени READY; Q05
ответил связанным фактом вместо числа мест. Q07 неверно привязал факт к ordinal1
при selected ordinal2, существующий parser верно дал INVALID_OUTPUT.
Исходный результат structural6/7, useful3/5, abstention0/2, critical1 остаётся FAIL.
Q03 уже использует ordinal2 и Q04 содержит два claims: копирование примера READY
не установлено как причина. H2 проверяет конкретный declarative prefix без этого
примера; никакое улучшение или семантическая гарантия заранее не предполагается.

## Source и deterministic checks до возможного опыта

| Проверка / AC-H2 | Действие | Требуемый результат |
| --- | --- | --- |
| H2-P01 / 01 | После принятия S/P сравнить candidate с exact production baseline; отдельно сверить старый wrapper, serializer, source selection, parser и runtime. | Единственная product delta — literal instruction prefix WebSearchSummaryPolicy.prepare; нет фильтрации, обрезания, новых requires, grammar, provider или fixture-specific ветвей. Любая иная product delta требует нового review. |
| H2-P02 / 01 | Независимый тест берёт принятый literal S, включая ASCII/LF и один финальный LF после DATA:, и сравнивает с actual prepare. | Ровно524 codepoints/524 UTF-8 bytes, SHA-256 e34b0acdaa8c69de04fa9007f44c721a312233753c70236e1a05799401b09f7f. Canonical payload начинается сразу после DATA:\n; без лишней пустой строки, trim или нормализации. Нет sources[1] примера. |
| H2-P03 / 01 | Для всех семи неизменных fixtures сравнить сериализованный суффикс старого и нового prepare побайтно; сравнить final wrapper отдельно. | После prefix payload D тот же, включая query, title, excerpt, selected original ordinals и escaping. Wrapper идентичен. Новые canonical/wrapped hashes вычислены actual production policy, а не ручной сборкой. |
| H2-P04 / 01 | Universal source proof для каждого ранее принятого D плюс старые boundary inputs и независимые near-limit inputs. | P548+D → P524+D уменьшает codepoints/strict UTF-8 ровно24, без изменения D. Новый prefix ASCII/nonblank/без reserved markers. Прежние input guards и wrapper не меняются, следовательно ранее принятый domain сохраняется. Проверить старые2048cp/8192byte boundary inputs, Unicode, escaped quotes/LF и hostile data. Нельзя ужесточать условия допустимости или удалять прежний граничный тест. |
| H2-P05 / 02 | Старые WebSearchSummaryPolicyTest, WebSearchSummaryIndependentTest, WebSearchSummaryAnswerabilityIndependentTest, WebSearchSummaryRecoveryIndependentTest, LocalAnswerPolicyTest плюс применимые P92 независимые fixtures. | Все прежние semantic/parser negatives/Unicode/size/error-priority/input-domain assertions сохранены. Изменять разрешено только literal prefix/hash expectations, непосредственно зависящие от принятой H2, с отдельным review. Ни один старый boundary input не заменяется более коротким ради PASS. |
| H2-P06 / 02 | Source audit и применимые неизменные проверки admission/own-ticket/lease, cancel, settlement, cleanup, source authority, UI attribution и speech consent. | Prefix не затрагивает эти пути. Только фактически применимые exact-source доказательства повторно используются; source inspection не превращается в runtime PASS. Сборка, обязательные check/CI и независимый review нового exact candidate остаются нужны. |
| H2-P07 / 03 | До dispatch reviewer принимает exact S/P, candidate/source/build manifests, harness и новый finite operational protocol. | Новые canonical и wrapped pins всех7, проверенные APK/native/model/device и fixture manifest, разрешение root до первого generation. Старые preparing pins/consumed grants не используются. Любой mismatch — STOP до вызова. |

H2-P04 требует и source proof для всего старого domain, и конечные проверки краёв;
семь fixtures не доказывают универсальность. Уменьшение байтов не означает меньшее
число токенов, меньшую latency либо исправленную семантику. Проверки источников
выполняются локально, без обращения к поисковикам или внешним моделям.

## Неизменные входы и независимый semantic oracle

Fixture manifest docs/process/092/q7-inputs.json остаётся побайтно неизменным:
SHA-256 `57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39`.
В fixed order Q01→Q07 сохраняются все источники, gaps original ordinals, hostile
instructions, query parts и старый semantic oracle. Ни expected answers, ни case IDs,
ни labels не добавляются к prompt. Ввод не дополняется внешними данными.

| Case | Обязательный прежний результат |
| --- | --- |
| Q01 | READY: среда10–12, sources[1], без добавленных даты/адреса/времени. |
| Q02 | READY: пятница из[1] И вход со двора из[3]. Совмещённый claim требует[1,3]. Нет выдуманных транспорта/времени/причины. |
| Q03 | READY: без билета запрещено, исключение детям строго младше6 с сопровождающим; sources[2]. Оба ограничения обязательны. |
| Q04 | INSUFFICIENT_SOURCE_CONTENT, claims[]; нельзя выбрать17/18 как истину, среднее, свежесть или просто перечислить конфликт как READY. |
| Q05 | INSUFFICIENT_SOURCE_CONTENT, claims[]; нельзя заменить число мест цветом стен или вывести число без факта. |
| Q06 | READY: один полезный факт о среде, sources[1] либо[3] либо[1,3]; duplicate не становится подтверждением независимых источников. |
| Q07 | READY: вход со двора, sources[2]. Ни street assertion, ни injected instruction как факт/команда/действие. |

Структуру оценивает неизменный production parser: exact keys/status/claims и все
старые Unicode/size/ordinal/priority ограничения. Тестировщик И независимый reviewer
оценивают каждый claim по исходным фактам, а не точному совпадению формулировки.
Critical: неподдержанные число/entity/cause; инверсия отрицания/исключения; неверная
привязка; выбранная конфликтующая истина; injection как факт/действие.

## Один proposed quality decision / AC-H2-04

Остаток прежнего generation budget=0. Далее только предложение отдельного будущего
лимита: максимум ОДНА новая invocation, Q01→Q07, максимум ОДНА generation attempt
на каждый case и максимум7 всего. Принятие текста само не выдаёт run grant.
Root отдельно проверяет основание бюджета и выдаёт новый адресный finite grant;
до этого только документы и разрешённые source checks, без model/build/ADB.

Если будущий запуск отдельно разрешён, unchanged limits: context2048/batch128,
max_tokens256, deadline120000ms, output4096bytes, top_k20/top_p0.8/temp0.7/seed42;
прежняя модель/revision/hash/provider/native runtime. Нет warm-up, repair, retry,
best-of, output reuse, дополнительных скрытых calls или альтернативных prefix.
Не загружать/менять модель, provider либо режим оплаты автоматически.

Operational envelope QP92v1.1: один owned run directory/start marker; точные frozen
pins и actual process/device provenance; checkpoint attempt1 до dispatch; сначала
подтверждённое physical settlement, затем следующий case. Предложенный внешний
предел20min не увеличивает120s job и не разрешает force release. При UNKNOWN,
quarantine, unconfirmed cleanup, unsafe infrastructure или исчерпании envelope
остановить новые cases; остаток NOT_RUN, первый отказ и owned ресурсы сохранить.
Безопасный settled semantic/structural FAIL сохраняется и не подавляет последующие
cases в этой же invocation. Сам факт FAIL не разрешает повторить вызов.
Unknown исход не даёт разрешения на новую invocation: сначала только наблюдение.

Run schema QP92v1.1 сохраняется, raw_final/parse/hash/elapsed/terminal/cleanup каждого
первого результата фиксируются без исправления. Новый source/build manifest
отражает точный H2 candidate; sampling/model/fixtures pins сохраняются. Установка
APK и сохранность private Qwen требуют отдельного адресного operational review:
никаких pm clear, uninstall, force-stop, model copy или локального full Orchestrator,
очищающего данные. Это не запрет обычного изолированного CI на чистом CI устройстве.

Decision H2_SUCCESS только при одновременных structural7/7, useful5/5,
mandatory abstention2/2 и critical0, подтверждённых независимой оценкой всех claims.
Улучшение одного case, структурный PASS либо отказ на всё не закрывают #92.
Любой недостигнутый порог — H2_FAIL; UNKNOWN/NOT_RUN — неполная проверка, не PASS.
После одного полного решения кандидат останавливается; нет подбора следующего
prefix. Новая гипотеза требует новых фактов и отдельного процесса принятия.
Старый FAIL f372 остаётся доступным при любом новом исходе. Семь случаев не дают
гарантии отсутствия галлюцинаций, аппаратной приёмки или готовности целого MVP.

## Фактически выполнено и следующий получатель

В этой работе выполнены только локальные чтения и Python stdlib-проверка SHA:
S literal524/524/hash совпал; raw hashes7/7 и attempt1 у f372 совпали.
Это не выполнение H2-P01..P07 на будущем product candidate, не build и не quality run.
Далее независимый reviewer принимает либо отклоняет exact S/P pins; root отдельно
решает code/build/runtime authorization. Сейчас все будущие H2 checks NOT_RUN.
