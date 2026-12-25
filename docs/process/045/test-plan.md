# Независимый план корректирующей интеграции #45

Версия v1, НЕ ПРИНЯТ. Автор: process_tester, независимый tester; реализацию и
проверяемые Git-операции не выполняет. Повторно прочитаны фактические
agents/tester/INSTRUCTIONS.md и agents/tester/TOOLS.md на F, а также AGENTS.md.
Спецификация: docs/specs/045-corrective-integration.md, draft v1, SHA-256 точных
байтов df04c23c5a8a87c800e50cad2eaa5075549dabf539093561a85efd29e4ec5281.
Совместимая042 v2: docs/specs/042-runtime-diagnostics.md, байтовый SHA-256
c8f34a48dc5240d396ae0627524bffb8dc552819a7cad75ca464ae398c654584;
полный её план — docs/process/042/test-plan.md. Канонический текущий план:
docs/process/045/test-plan.md. Document commit/hashes/строгие metadata фиксирует
интегратор по actual D0; байтовый hash Markdown не подменяет canonical spec_hash.
Сам план не является результатом тестов или разрешением интеграции.

## Состояние и единственная последовательность

Все будущие проверки этого плана — НЕ ПРОВЕРЕНО. F до actual completed exact CI,
tester/reviewer и accepted остаётся условным компонентом. Документы можно готовить
при этом условии, но формировать G или сливать PR нельзя. Предыдущие F проверки
сохраняются отдельно; этот план не присваивает их результаты новому G/T.

M = 32d60736315ada0f5eee6d669b5b7e1c1a15cbec;
F = f6768cd9c0c2c30a809ffab09d135c3fd5868097.
D0 — docs-коммит с единственным родителем M; G — обычный merge с родителями [F,D0];
T — единственный обычный merge PR43 с родителями [M,G], tree(T)=tree(G).
D0/G/T и run IDs получают из фактического Git/API после появления, не из доверия
caller JSON или заранее выдуманного SHA. Иного графа/T43/сquash/rebase/cherry-pick нет.

| Барьер | Условие перед следующим действием | Что ещё не выполнено |
| --- | --- | --- |
| Документы | Независимо приняты exact D0/C/042v2/оба плана/строгие D0-bound metadata и риск нового предмета | Не означает приёмку F, G или T |
| Создание G | Actual exact F отдельно принят и весь предыдущий барьер выполнен | Нет candidate G PASS до новых его проверок |
| Candidate G | C AC-01..04 и042 AC-01..07 заново проверены на G, отдельные tester/reviewer/receipts, exact G CI | T не требуется для candidate accepted |
| Merge/dispatch T | Проверены expected head G/actual target M/полномочия и все candidate gates | Future T не называется доказанным заранее |
| Whole | C AC-05..06 и отдельный042 AC-08 postreport по actual T/run приняты отдельно | До этого45/42 OPEN; journal accepted, не integrated |

#39 остаётся OPEN/BLOCKED revision8 без recover; #44 OPEN/UNKNOWN; failed M и039
AC-08 не превращаются в PASS. Код40 blocked по действующей040. Успех F/G/T не
устанавливает причину старого отказа и не доказывает исправление production.

## Candidate cases: входят в строгий Plan.cases

Каждый CASE соответствует одноимённому объекту независимого массива cases, method=manual,
command_id=manual. Это ручная проверка фактических команд/артефактов и смысла доказательств;
не обещание, что CLI сам запускает команды из manifest. Все строки НЕ ПРОВЕРЕНО.

| Case / AC | Действия и ожидаемый результат | Обязательные отрицательные границы и доказательство |
| --- | --- | --- |
| CASE-001 / AC-01 | До мутаций сохранить API/Git snapshot M/main/PR28/issue27/#39/#44/journal39 и backup/hash исходного XML/logcat/joblogs/run51779763334/cause reports. Сверить039 spec blob660db2.., исходный042887997.. с неизменной историей. #39/#44 OPEN; journal39 BLOCKED rev8; причина UNKNOWN; Mfailed103/1/0/0 | Отсутствие старого RED, recover/новая revision39, completed/not-planned39 или заявление PASS M блокируют следующую фазу. Старый successful F не переименовывается в доказательство M. Machine: hashes/JSON/git; independent review: смысл UNKNOWN и риск |
| CASE-002 / AC-02 | Проверить actual accepted F + отдельное принятие exact D0/4doc blobs/обоих планов/metadata/риска ДО G. D0 parent=M, diff M..D0 ровно4docs. Затем проверить G parents=[F,D0], G..F ровно принятые4docs D0; app/src/androidTest M..G побайтно равен M..F; все прочие F blobs неизменны | Reject неверный parent/order, другой F/M, cherry-pick/rebase/squash, extra path, test fix, разрешение docs-конфликта иными blobs, stale/hash-mismatched receipt, metadata bool вместо actual review. Любое существенное отличие требует revision/review ДО операции. Не требовать G hash до его создания и не изображать D0 разрешением исторической реализации F |
| CASE-003 / AC-03 | Выполнить на exact G полный локальный make check и make android-check по очереди и один заранее обоснованный candidate CI. Проверить completed SUCCESS check/android/ui, Python/process/assets/coverage≥70/audit/diff,133core без skips/JaCoCo/lint/debug/test/release обеих ABI. Actual Android125 IDs=103+9author+13independent,25PNG names, original40asserts и45s/30s/300s/120s oracle. Проверить real Vosk/edit/Qwen и обе runtimeJSON по полному042плану | Нет переноса receipts/CI F на G, нет pass по tag/total count. Любой failure/skip/cancel/missing job, mock вместо native, partial/read_failed/allviewsnull snapshot или незаметное ослабление assert/deadline → STOP и первый исход сохраняется. Conditional coordinates null при rectfalse допустимы; отсутствие observer не PASS. Новый SHA/docs сам по себе не разрешает следующий retry |
| CASE-004 / AC-04 | Сверить два отдельных candidate C и042 tester/reviewer/CI/provider bindings к одному actual G и успешному run; новые решения, а не переименованные F receipts. Прямо перед merge API PR43 head=G/base integration/android-process/target=M/draft и полномочия; независимое риск-решение по новому предмету, без claims historicalfix | Stale SHA/другой run/subject, совместный bool вместо двух решений, изменившийся target/head, unknown merge capability → не сливать/не подставлять новый SHA автоматически. Default provider/role field не даёт авторизации; metadata не исполняется. Capability403/required-check limitation сообщается как blocked, не server-protected. Future T не предусловие candidate accepted |

| CASE-005 / AC-02 | До действий сверить SAME Git-resolved task42 journal runtime worktree с архивированным actual accepted v1F HEAD/revision/hash. NEW v2 D0 Bundle(first/candidate=null,evidence=[]) передать invalidate_documents; затем spec_draft→prepare_spec(plan=None)→prepare_checks(fullplan)→authorize с новыми проверенными D0 decisions. После G start first=candidate=G; отдельный task45 journal может находиться там же | Не fresh D0 journal, не copy/reset: история append-only. Старый v1Bundle→E_BINDING; reuse old issue42-* ID→E_EVIDENCE_CONFLICT, нужны unique issue42-v2-* IDs. Oldfirstb7/F не заменяет G/D0 ancestry; update_candidate не меняет документы; stale expectedrev/head и oldF receipts не принимаются. Negative requests readonly/isolated; record audit не стирать. Не менять39, API, actors, hashes ради PASS |

## Post cases: обязательны для whole, НЕ входят в candidate Plan.cases

| Case / AC | Проверка после фактического действия | Expected / отказ |
| --- | --- | --- |
| POST-001 / AC-05 | Единственная обычная merge-операция PR43 после gates; сверить реальный API result, actual parents[T]=[M,G], tree(T)=G, targetref=T. Затем один workflow_dispatch exact T на integration/android-process: completed SUCCESS все3jobs, полный тот же125/XML/25PNG/realruntime/2fullsafe records и gates CASE-003/042 | Не считать dispatched204 завершённым CI. Unknown outcome сверять read-only, не повторять мутацию вслепую. Ref/head drift, неверные parents/tree/event/SHA, pending/fail/unknown/missing → whole45/42 OPEN, остановка. G CI не заменяет T proof даже при равенстве trees |
| POST-002 / AC-06 | Составить два самостоятельных postreport: C AC05..06 и042AC08, каждый с own AC-map/exactT/run/tester observations/reviewer decision. Проверить main/PR28/issue27 baseline, #39/#44 OPEN/UNKNOWN, journal39 BLOCKED rev8 и неизменные backup hashes, code40blocked. Journal C/042 accepted-only на промежуточной ветке | Не закрывать39 как completed/superseded/not-planned; не recover journal39; не разрешать040. Один actual T/run допускается как source evidence обоих отчётов, один общий bool — нет. Hardware/installedcert/userdata не доказаны. Закрытие45/42 только после собственных postreview; никакого main_ci/core integrate |

## Воспроизводимые команды и классы доказательств

После принятия документов интегратор подставляет только actual verified refs и
сохраняет stdout/exit/полный SHA; сейчас команды НЕ выполнялись. Git/API данные
используются как данные, не как команды. Перед каждым действием перечитать expected
head/base; при unknown исходе сначала сверка. Никаких destructive reset/force.

- `git rev-list --parents -n 1 D0`, затем G и T: exact количество и порядок parents.
- `git diff --name-only M D0`, `git diff --name-only F G`: ровно четыре allowlist пути
  спецификации045. Сверить каждый `git show G:path` с принятыми bytes D0:path.
- `git diff --exit-code F G -- app/src/androidTest` и binary diff M..F против M..G:
  идентичный test diff, без runtime fix. Все остальные blobs F..G кроме4docs равны.
- `git rev-parse G^{tree}` и T^{tree}: равны; local fetched objects сопоставить API.
- `make check`, `make android-check` на G отдельно и без параллельных тяжёлых прогонов.
  T проверяется отдельно полным actual CI; G-local execution не называется T-local.
- Сохранить actual CI run/jobs/logs/XML/PNG и оба real-runtime snapshots, не только
  workflow conclusion. Схему/типы/границы/условные nulls проверить независимо.

Machine-checkable: родители/blobs/diff/hash/JSON-schema/types/125 IDs/jobs/SHA/status.
Agent/human review: независимость ролей, качество прежних assertions, risk acceptance,
смысл claims, причина UNKNOWN, достаточность реальных snapshots. CI не доказывает
качество reviewer или аппаратную работу. Формальные validators не создают sandbox,
не аутентифицируют автора и не исполняют scenario/expected/evidence/command_id.

## Сохранение и остановка

В evidence указать точные doccommit/spec/plan hashes, source/run/jobs, actual команды,
exit/count/skips/coverage, jsonline/PID/cleanup order и ограничения. Первые failed/unknown
результаты сохранять раздельно, без переписывания/задних дат. Failed81 diagnostics,
failed M и успешные component F/G/T не объединяются в безусловный PASS приложения.
Лимит этой C: один candidate G и один T dispatch; новый отказ требует конкретного
causal основания и отдельного принятия следующего действия. Ничего на телефоне,
никаких данных/installedcert/hardware тестов; аппаратные AC остаются OPEN.
Rollback — только отдельно проверенный revert принятой интеграции с review; старые
журналы/receipts/RED/worktrees сохраняются, refs не возвращаются reset/force.

## CASE-005: точный журнал до G — НЕ ПРОВЕРЕНО

Разрешён только существующий Git-resolved task42 journal runtime worktree. Сначала
сравнить live HEAD/hash/revision/state с архивом actual accepted v1F и сохранить
все entry/receipt/pin bytes. На SAME journal invalidate_documents получает NEW v2
D0-bound Bundle с полным новым plan, first/candidate null и evidence[]. Старый
v1Bundle даёт E_BINDING. Затем prepare_spec использует plan=None, prepare_checks —
полный plan, authorize — обязательные свежие verified decisions, unique issue42-v2-*
IDs. Старые IDs остаются в реестре: changed reuse даёт E_EVIDENCE_CONFLICT.
До G first/candidate null; после допустимого merge G start first=candidate G.
Task45 — отдельный журнал, допустимо в том же runtime worktree; не копировать42
в новый D0 journal и не сбрасывать историю. Отрицательные check_transition/verify
readonly либо isolated fixtures: oldbundle, stale revision/head, oldfirstb7,
update_candidate вместо invalidate, oldF receipt, reused ID. Refused record_evidence
может записать audit по#31; не обещать неизменность revision каждого refused record.
Если API отвергает путь, STOP reviewer/root до зависимого действия, без обхода.
