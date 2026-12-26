# Перенос программной версии Саманты в main

## Назначение и версии

- Задача: [#53](https://github.com/Poltava49/stella_android/issues/53).
- Версия спецификации: 1.0, до исполнения переноса. Автор: отдельный технический писатель `main_transfer_writer`; архитектор и интегратор: root. План составляет отдельный `full_speech_v11_test_planner`; точного независимого ревьюера назначает root до принятия документов. Использованы [шаблон спецификации](../spec-template.md) и [шаблон передачи](../../agents/templates/handoff.md).
- Рабочая ветка: `chore/53-main-transfer`; отдельный worktree `../samantha-main-transfer-worktree`. Независимый план: `docs/process/053/test-plan.md`. До его создания путь обозначает следующий обязательный документ, не выполненную проверку; форма — [test-plan](../../agents/templates/test-plan.md).
- S — принятая интеграционная версия `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`. B — прочитанный remote main `b111f7a42b141f832b80dbee7903b87de3d11d12`. B является предком S; данный контракт не разрешает иной состав или разрешение конфликтов.
- Разрешение владельца на перенос и обычное слияние дано в чате. Оно не заменяет проверки. Доказательства исходных документов, ролей и свежего baseline: [spec-notes.md](../process/053/spec-notes.md).

Решения о принятии и точные hashes/commit bindings хранятся вне принимаемых файлов. Автор не принимает свою работу. Все AC и POST этой задачи исходно **НЕ ПРОВЕРЕНЫ**. Уже принятый результат #49 — вход, а не PASS нового C или H.

## Цель, границы и исторические условия

Один consolidated PR доставляет полный принятый стек S в main с документами этого этапа. Main становится основной веткой разработки программного продукта. Это не аппаратно принятый выпуск для ежедневного использования на ASUS ROG Phone5/8 GB.

Перенос не добавляет функции и не меняет app/core/tools, модели, SDK/NDK/dependency pins, workflow, подписи APK, Keystore или формат заметок. Поиск #51 и голосовой вызов #52 разрабатываются отдельно; незавершённые ветки не входят в payload S. Новые установочный комплект и отчёт о проценте завершения не являются предусловиями этого переноса.

Спецификация040 ранее устанавливала зависимость последующего main merge от аппаратных AC. Спецификации040/045 сохраняли main и PR28 в своих прежних задачах. После фактической полной программной приёмки и закрытия #49 этот новый, независимо принятый контракт ограниченно заменяет только два будущих правила для #53:

1. Перенос принятой программной версии в development main не ожидает отложенных аппаратных проверок.
2. Для старых PR6/8/10/12/14/16/18/20/22/24/26/28 применяется административная политика ниже: немедленное наблюдение автоматических состояний после H, ручное завершение только после принятого POST-01.

Исторические спецификации, результаты и причины отказов не переписываются. PR28 не обязан фактически оставаться OPEN после H: GitHub может отметить содержащийся PR как indirectly merged. Это серверный эффект, не приёмка старого PR задним числом и не hardware PASS. До H и до его отдельной postmerge-приёмки запреты на ручную уборку сохранены.

Аппаратные AC остаются DEFERRED/NOT_CHECKED. Не приняты реальные наушники/физический выход звука, сеть системного TTS, звонки, задержка остановки, память, нагрев и батарея ASUS. Установка, обновление, откат APK и сохранность заметок/модели на телефоне не проверены. У #39 сохраняются OPEN/BLOCKED revision8 и UNKNOWN историческая причина; #44 остаётся OPEN/UNKNOWN. Не выполняются phone adb, установка, wipe, downgrade или доступ к пользовательским данным. Существующий CI вправе использовать adb только на своём одноразовом эмуляторе.

## Входы и последующие привязки

S — actual U49 после обычного PR50, принятого candidate C10 `801812bd588a5e5ca2c2f0a526f82301e326cc00`. Родители S: `a2af1f074fb754f64855b11f53c3e00f32666580`, C10; tree S/C10: `baef620351508a7677772eba5388b5698b768f33`. #49 закрыта программно после собственного CI run51986642650 attempt2 и отдельных tester/reviewer решений; первый timeout сохранён.

Следующие значения возникают только на своих этапах и не угадываются заранее:

- D — точный коммит, содержащий эту спецификацию, notes и отдельный план, принятые независимым ревьюером до зависимого исполнения. Exact commit/hash bindings находятся в решении и формальном bundle, без самоссылки внутри D.
- I — первый коммит исполнения: root после принятия D добавляет только `docs/process/053/readiness.md`, sole parent D. Это действующий guide по источнику S, версии приложения, границам development main, аппаратным ограничениям и сборке. Он не утверждает будущие PASS и не меняет runtime.
- C — окончательный проверенный head consolidated PR, I либо docs-only потомок I в разрешённой области. Новая версия C требует актуальных local/CI/tester/reviewer доказательств.
- H — фактический ordinary merge C в main. Требуются родители ровно [B,C], tree(H)=tree(C) и remote main=H. Слияние выполняется через PR, без squash/rebase/force/direct-main push.
- Номер consolidated PR, candidate run и post-main run записываются при фактическом создании/обнаружении. Закрывающая ссылка на #53 до H не ставится: закрытие задачи допустимо лишь после POST-01..03. Используется обычное `Refs #53`.

Разрешены ровно четыре пути документов передачи: `docs/specs/053-main-transfer.md`, `docs/process/053/spec-notes.md`, `docs/process/053/test-plan.md`, `docs/process/053/readiness.md`. Их точные blobs/hashes закрепляются внешним DOC_MANIFEST для C. Все остальные blobs относительно S должны совпасть. Полный B..C diff и сохранность всех входных heads проверяются независимо. Дополнительный product diff, конфликт или drift B/S/старого head останавливает зависимый шаг; требуется отдельно принятый точный план композиции, не слепое слияние, reset, rebase или cherry-pick.

### Старые PR: закреплённые heads

Таблица относится к свежему чтению до принятия документов. Перед H и перед ручной операцией её mutable поля проверяются заново. Base — имя ветки, не разрешение изменить её head.

| PR | Head | Base | Исходное состояние |
| --- | --- | --- | --- |
| 6 | `8150b644ffc7e47911ea6de493620ff12ac66a56` | `chore/1-development-process` | open; draft=true |
| 8 | `3c10fafbf698edbd1bec0076e2f66c057e3d96ef` | `feat/5-audio-prototype` | open; draft=false |
| 10 | `4556655c6f93cdaf07031ce14aade760754bcb2b` | `feat/7-ui-automation` | open; draft=true |
| 12 | `c2456b73be395cfb62ad3899a43005d8468821b1` | `feat/7-ui-automation` | open; draft=false |
| 14 | `39be71c42c904f0a44d62ff201de7c603a08f517` | `feat/9-local-memory` | open; draft=true |
| 16 | `c1c4d04b7fe9502077f15b68f2a5a7e2e39ca570` | `feat/13-offline-asr` | open; draft=false |
| 18 | `a1deab2f7bc73e9ccf09cbcd15e8df009dfdd875` | `feat/15-voice-memory` | open; draft=true |
| 20 | `ccace8ed65762f323bcb91f9453865138ba659c7` | `feat/17-speech-output` | open; draft=false |
| 22 | `6b5b63c24bcd37380cad57c445cfcd686da92b9b` | `docs/19-os1-design-assets` | open; draft=false |
| 24 | `adc6007006b0a986f5b22af89638a51b9f0971d3` | `feat/21-os1-interface` | open; draft=true |
| 26 | `e92350dd06a1a0c5fd72697b58f7135bb523f4e1` | `feat/23-system-assist` | open; draft=true |
| 28 | `757187eac6b4dda2e450b1627c80d19e5ded8ef9` | `feat/25-local-llm` | open; draft=true |

Affected closing/readback set включает17 существующих PR: legacy12 выше и уже merged41/43/46/48/50, плюс будущий consolidated PR. Их фактический состав установлен полным paginated repository PR scan и ancestry. Дополнительно включается любой PR, чьи commits или closing channels фактически затронуты B..C. Полнота set обосновывается audit, не только известным числом12. Ручная cleanup область остаётся legacy12.

| Уже merged PR | Head | Actual merge в integration |
| --- | --- | --- |
| 41 | `15f2586c18435088f905854135f8a84f91c7d0bc` | `32d60736315ada0f5eee6d669b5b7e1c1a15cbec` |
| 43 | `9c0cda9dbf024cc0f9f3e3cbc157fdb3a1973980` | `0aedae66fe1d7550e5e7ea0ea14d672d3a052284` |
| 46 | `c03c7b44559eb20ea4900d6ded12681156d8d8b6` | `73b4c18991b4d9cff99e4b19e59b33554e576fac` |
| 48 | `6475675d0d5a821f340e440645496d1fbf5bed49` | `a2af1f074fb754f64855b11f53c3e00f32666580` |
| 50 | `801812bd588a5e5ca2c2f0a526f82301e326cc00` | `f6e6d8a86ed583f6059e8b631df6e13f670d4adc` |

### Защищённые issue и допустимые программные закрытия

Все ключи ниже относятся к `Poltava49/stella_android`.

- Protected аппаратные/исторические OPEN: #5, #9, #13, #17, #23, #25, #27, #39, #44. Для #39/44 сохраняются специальные ограничения выше.
- Protected текущие отдельные работы OPEN: #51 и #52. #53 также OPEN до разрешённой ручной финализации POST-03.
- Единственные допустимые automatic software closures: #7, #11, #15, #19, #21. Они относятся только к программной области; не принимают аппаратные AC предков. У #21 реальный TalkBack остаётся отдельной ручной NOT_CHECKED проверкой, даже если его software issue закрывается.
- Baseline #49 уже CLOSED программно; эта задача не меняет его причину и не выдаёт новый hardware PASS.

Свежий baseline подтвердил пять существующих body directives: PR8→issue7, PR12→issue11, PR16→issue15, PR20→issue19, PR22→issue21. Ссылка PR8 на зависимость PR6 не является issue closing directive. Эти факты не разрешают будущий изменённый body и не заменяют exact-C/pre-H scan.

Незнакомый closing target, внешний issue без разрешимой классификации, неожиданно CLOSED защищённый issue или неполный обязательный канал — BLOCKED. Предыдущий CLOSED software issue сам по себе не даёт разрешения закрывать другой. Прочие issue, включая #51/#52, этой задачей не завершаются.

## Baseline, данные и границы доверия

До freeze D root сохраняет timestamped whitelisted baseline refs B/S,17 affected PR, #49 и всех защищённых/допустимых issue, permissions/protection, primary HEAD/branch/status/index, refs и существующие worktrees. Закрепляются неизменяемые hashes178 исторических файлов/журнала39,12 файлов старого kit0.5.0-r2 с manifest SHA256 `fc515dab1b929dea03ba3d3244d0b56c9fbc90b2a3ea6dff8d0ffe4b286a1103`, model pins/форматы и acceptedS source/test inventory. До H и после H сравниваются те же поля. Разрешены только новые refs/worktrees этой задачи и явно согласованные изменения процесса в их metadata.

Repository уже public по решению владельца. Текущие main/integration protection ответы `404 Branch not protected` означают отсутствие настроенной защиты, а не старое private403 capability ограничение. Старые403 записи сохраняются как история. Workflow сам по себе не серверный required check. Интегратор соблюдает процедурные gates; настройка protection, видимости, тарифа, прав и auto-close checkbox в #53 не меняется.

Токены, raw repository metadata, приватные данные и исходные пользовательские тексты не публикуются. API-доказательства сохраняют только нужную проекцию и hashes полных прочитанных body/messages. Ошибка/null/partial не превращается в [] или false. Внешний отчёт, роль в JSON и исторический PASS не подтверждают авторство, качество или фактический новый запуск. Trusted provider и реальные receipts применяются по существующему процессу; его схемы и правила не меняются.

## Closing channels: gate до H

Auto-close setting, если API не возвращает достоверного поля, остаётся UNKNOWN. Принимается консервативная модель assumed ON. Она разрешает продолжение без обязательного browser/OFF, только если все остальные closing channels полностью прочитаны и безопасны. Даже известный OFF не отменяет эти проверки. Настройку не менять.

Для каждого affected PR прочитать непосредственно три `PullRequest.closingIssuesReferences` connections: all без manual-фильтра, manual с `userLinkedOnly:true`, automatic с `excludeUserLinked:true`. Поддержку schema подтвердить фактически. Аргумент `includeClosed` не существует и не используется. Manual не вычисляется вычитанием. Каждая connection полностью пагинируется через свой after/endCursor; сохраняются filter identity, timestamp, totalCount, pageInfo, полные owner/repo#number и state. Внутри connection нужны unique keys, count equality и конечный hasNextPage=false. Overlap между тремя категориями допустим. Cursor loop, count drift, duplicate внутри connection, missing page/null/errors/partial/unsupported schema — BLOCKED, без тихого deduplication.

Current references могут не показывать исторические CLOSED issue. Поэтому отдельно полностью сканируются свежие body affected PR, все полные commit messages exact B..C, точный итоговый merge message и прямые manual/automatic links. Connections не заменяют commit scan. Каждый найденный closing trigger связывается с полным issue key и явно допустимой software/protected категорией. Внешняя неразрешимая ссылка или любой trigger к защищённому issue блокирует H. Нельзя скрыто убрать trigger переписыванием истории, предположить OFF или обещать reopen после H вместо pre-H доказательства.

Непосредственно до merge повторно читать B/C/head/base, mutable bodies/links, protected states/events и права/protection, сверить точный merge message с принятым scan. Snapshot не транзакционный: drift требует остановки и новой сверки. Ошибка или неизвестный ответ write сначала разрешается readonly reconcile; blind повтор мутации запрещён.

## Проверки C и отдельного H

C заново проходит последовательные тяжёлые локальные проверки `make check`, `make android-check` и `./gradlew --no-daemon :core:test --rerun-tasks`. Условия прежних тестов и пороги не снижаются. Fresh core XML связываются с execution window/логом и exact source IDs:167 уникальных,0 failure/error/skip; branch coverage не ниже70% и других действующих усиленных требований. Local XML не называется CI-uploaded XML. Debug/test/release outputs, ARM64+x86_64, appId `com.samantha.assistant`, code7/name0.6.0/min33/target36/compile36, noGGUF, production privacy и конкретные test-only diagnostic exclusions проверяются по фактическим APK/manifest/DEX. Записываются реальные SHA256/bytes/certificate/source/build bindings. Старый APK не называется заново собранным C или H.

На C нужен один собственный exact-C run check/android/ui и новые raw результаты. На H нужен отдельный собственный exact-H run check/android/ui; сначала readonly discovery автоматического main push run, без duplicate dispatch. S/C tree equality не заменяет H execution. Все jobs в принимаемом run имеют нужные head/event/attempt и SUCCESS; missing/pending/fail/unknown оставляет gate открытым. Успех чужого SHA, частичный stdout или смесь jobs разных attempts не принимаются.

Сохраняются все исходные acceptedS test methods и assertions:167 core,199 UI, прежние125 UI входят в этот набор. Runtime и тесты не меняются переносом. XML199 unique source IDs,0 failure/error/skip. Полный inventory34 PNG сохраняется, а root/tester/reviewer каждый лично просматривает девять новых critical raw кадров: memory/local-answer/voice-answer consent и playing, stopped, cleanup-error, large-font-consent. Полные имена `full-speech-<name>.png` берутся из закреплённого inventory. Пять state кадров показывают правильный status, Stop и выбранную гарнитуру с реальными full visible bounds; крупный шрифт проверяется фактическим рендером и доступностью обеих действий, не обещанием уместить весь warning в один кадр. PNG не является доказательством physical routing или acoustic quality.

В каждом новом UI run независимо проверяются actual licensed WAV→Vosk→explicit edited review→Qwen и два закрытых JSON runtime records с ровно41 literal ключом, без duplicates/missing/extra. Оба record относятся к одному PID/Activity, идут до первого PAUSED/cleanup этого host; сохраняются actual view/phase/callback/PCM wiped/busy/Qwen0→1 assertions. Поздние records после нового RESUMED и только число41 не заменяют исходные oracles. Later Stop/storage/cleanup/replay assertions должны реально завершиться, не быть пропущены ранним return.

Существующий C10 debug APK94696136 bytes/SHA256 `6efc1c1bc23bc31cb6c9cc52132830998ee30d73b3fa1fa184878439c49ac6a9` и certificate `9c434b2eca68123623459a31a4be67334e561397a6c76393f2d6169c3eb6dbdb` — исходная историческая привязка. Она не доказывает текущую установленную версию телефона или новое output C/H. Старый kit не пересобирается; новая kit-публикация вне #53.

Первый отрицательный результат и точный SHA сохраняются. Blind same-SHA retry, увеличение timeout ради PASS, skip/shard/filter, удаление assertion или ослабление coverage запрещены. Контрпример требует причинного разбора; изменение контракта возвращается на независимое принятие до зависимой правки. Обоснованная повторная мера не подразумевается автоматически прежним разовым решением #49. Изменённый C проходит собственные актуальные проверки и review.

## Немедленное наблюдение после H и административное завершение

Сразу после ответа ordinary merge, не ожидая H CI/POST-01, readonly читать remote main, все12 PR и остальные affected PR, защищённые issue states, доступные timeline/events/closing references. Сохранить timestamped before/after с head/base/draft/state/merged/merge SHA. Automatic indirect MERGED записать фактически; не требовать OPEN PR28 и не считать этот эффект приёмкой.

Hardware invariant независим от PR status. Unexpected protected issue close сохраняется как FAIL с before/after/H/причиной; ручная уборка и postacceptance останавливаются. Допустима только узкая однозначная административная remediation: вернуть issue в OPEN, если доступно и причина установлена, сохранив body/labels/history/доказательства и journal39. Нужен свежий readback; недоступность/causeUNKNOWN не называются исправлением. Первый close не удаляется из отчёта. Это аварийная реакция, не допустимая pre-H стратегия и не hardware PASS.

До принятого POST-01 запрещены ручные close/merge/retarget старых PR. После POST-01 каждый из12 ещё раз читается и сравнивается с baseline и immediate-after-H: неизменный head должен быть предком accepted H. Already indirectly merged означает no-op без отдельного merge. Если PR всё ещё OPEN, unchanged и contained, разрешён administrative close со ссылкой на consolidated delivery и пометкой hardware pending. Новый head/noncontained/unknown не закрывается; блокер передаётся интегратору. Не удалять ветки/worktrees и не сливать отдельно12 PR ради меток. Административный close не называется самостоятельным software acceptance.

## Критерии приёмки

Пять AC относятся к принятию C до merge. Три обязательных POST проверяются только после H; они не создают кругового предусловия принятия C.

| Критерий | Дано / действие / результат | Проверка и доказательство |
| --- | --- | --- |
| AC-01 | При явном запросе владельца и завершённой #49 новый development-main scope заменяет только описанные future040/045 gates; hardware остаётся отложенным. | Exact spec+отдельный план+независимое precode решение, readiness и PR без hardware completion/ретроприёмки. |
| AC-02 | B/S,12 legacy heads и17 affected PR, protected/approved set и собственная приёмка/closure49 закреплены свежим baseline; closing channels полностью безопасны. | Whitelisted timestamped API/Git/links/body/messages/rights/protection/issue snapshots с hashes и явными UNKNOWN; отдельные actual49 proofs. Missing mandatory channel блокирует H. |
| AC-03 | C содержит B,S и все12 heads; относительно S разрешены только четыре DOC_MANIFEST paths. | Ancestry/parents/tree/blob manifests, полный рассмотренный B..C diff, exact C/head/base. Runtime/test/dependency/format blobs=S; drift/conflict/extra blob — STOP. |
| AC-04 | Exact C имеет новые успешные local/CI/APK и весь acceptedS набор, без failure/error/skip, и принят tester/reviewer. | Actual command logs, fresh167 core XML/coverage,199 exact UI XML,34PNG/9 personal views, runtime41, production APK proofs, own CI и independent exact-C decisions. |
| AC-05 | Primary, старые refs/worktrees,178 historical39 файлов/журнал, kit12, модели и форматы сохранены; телефон не затронут. | Сопоставимые before/after hashes/status/index/ref/command audit; допустимы только согласованные новые task refs/metadata и docs. Не обещать byte-level сохранность телефона без доступа. |
| POST-01 | Actual ordinary H имеет parents[B,C], treeC, remote mainH; немедленные side effects прочитаны, собственный exact-H CI и posttester/reviewer приняты. | Immediate-after-H snapshots отдельно от последующего raw H run/XML/PNG/runtime, независимые postreports и существующие formal integrate/main_ci evidence. C run не является H run. |
| POST-02 | После принятого POST-01 завершены только доказанно доставленные unchanged/contained старые PR; protected issue invariant сохранён. | Per-PR три snapshots/ancestry/actual action+readback либо no-op; свежие protected states и при необходимости сохранённое нарушение/remediation. Missing cleanup proof остаётся открытым. |
| POST-03 | Итоговый независимый отчёт и журнал точно отражают software-main, hardware deferred и фактический итог; #53 закрывается после всех обязательных postconditions. | Exact C/H/run bindings, AC/POST matrix, фактические PR/issue states, сохранность baseline, independent final decision, actual issue53 closure/readback. Непроверенный обязательный пункт не PASS. |

Для POST-03 независимый final report сначала проверяет все выполненные AC, POST-01/02 и подготовленный итог, затем разрешает root закрытие. После actual closure/readback root добавляет подтверждение в evidence и завершает POST-03. Closed #53 не является предусловием решения, разрешающего его закрыть.

## Независимость, отказ и откат

Тестировщик не пишет проверяемую реализацию readiness, ревьюер не принимает собственные spec/plan/изменения. Формальные функции проверяют фактические привязки с доверенным provider; default role JSON не авторизует привилегированный переход. Для настоящего main используются существующие integrate/main_ci правила; их схемы и проверки не ослабляются. Итоговый exact-C review следует собственному tester и фактическому CI. Для H нужны новые отдельные tester/reviewer решения.

Неопределённый ответ операции сначала сверяется readonly. Drift, missing proof, failure или конфликт блокирует зависимую мутацию; независимые безопасные чтения и разбор продолжаются. Не следует автоматически менять настройки, бюджет, провайдера или историю ради gate.

Откат main — отдельный независимо принятый ordinary revert фактического H с mainline parent1, после сверки новых потомков/чужих изменений. Требуются новый exact SHA, полные проверки/CI/review и actual delivery/readback. #53 не исполняет такой revert заранее. Reset/force, restore чужих worktrees, phone downgrade/wipe не являются откатом. Revert не обещает автоматически вернуть статусы indirect/manual-closed PR, восстановить данные телефона или аппаратную готовность. Такие ограничения сохраняются в итоговой передаче.
