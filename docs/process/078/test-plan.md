# План независимых проверок #78

## Версия и независимость

Версия0.1 DRAFT. Тестировщик `voice_search_test_plan` не пишет проверяемую реализацию.
Reviewer `voice_search_precode_review`, интегратор `root`.
База worktree `34d4f6ee94234b6cdea6e8954c72d86a210dd694` (`origin/main`).
Вход — S78 0.1, `docs/specs/078-voice-search-narration.md`, writer commit
`e60be4333fe5ee19026cb0de9ae2de2554ed2052`; SHA-256 точных bytes
`b415b218a2c0b5df5b840b7eecdd5aff0ca1e56e30a081993cc5961180255fa1`.
Spec-notes SHA-256 `34598ebcb4a67f331d6c737e26d84f66dbcb7806adcce1d5b618b4d03f6ecd99`.
Исходный draft среза: `7f99a58ab09402d8dda4d11ec7061d24dc9cbba1`.
Root разрешил commit этих двух документов после сверки writer scope; precode acceptance
S78/P78 и dependent implementation/runtime этим не разрешены. Это план oracles, не тестирование.

Зависимость — принятый программный #73 и exact integrated base. До exact S78/P78 и
independent precode acceptance код78 запрещён. Предки: [S49](../../specs/049-full-speech.md),
[S51](../../specs/051-web-search.md), [цель MVP](../../specs/072-product-mvp.md).
Grounded Qwen-сводка/background/locked wake/ASUS этим планом не закрываются.

## Уровни, команды и evidence

**K** — pure policy/controller с literal expected values, fake clocks/effects/identity.
Caller lifecycle boolean не Android proof. **A** — actual API33 Activity/coordinator/threads/
FullSpeechControls с controlled adapters и actual-send. **S** — source/manifest audit,
не замена A для платформенных событий. **H** — физическая ASUS/гарнитура/TTS, отдельно NOT_CHECKED.

После кода: `make android-check` (core/Jacoco/lint/APK), `make check` (общий набор/аудит),
`make ui-check` в прежнем CI API33. Тяжёлые локальные прогоны последовательно.
Workflow/deadlines/Orchestrator/clearPackageData/модели/старые guards не менять ради GREEN.
Точечный genuine RED — дополнительная диагностика, не замена exact-SHA full CI.

Case→actual method→literal vectors→command/environment→SHA→raw XML/log/PNG связывает tester.
Количество методов выводится из кода/XML, не обещается заранее. Fresh SHA требует своих gates/CI/review.
Все cases ниже **NOT_EXECUTED / OPEN**. Группы ограничены существенными связанными векторами,
не требуют полного декартова произведения несвязанных состояний.

## Матрица AC

| AC | Кейсы | Положительный oracle | Ошибка/граница/отмена | Уровень |
| --- | --- | --- | --- | --- |
| AC-01 | V01–V03 | Explicit current import→Draft→Review/Confirm→request1. | Без Confirm0; invalid/stale/edit/cancel/double click. | K+A |
| AC-02 | V04–V06 | ASR/audio owner фактически завершён до нового действия. | Blocked worker/closer, unknown cleanup/quarantine, no overlap. | K+A+S |
| AC-03 | V07–V09 | Current Results допускает выбор; остальные исходы локальны. | Empty/NoSafe/errors/cancel/revision/stale completion. | K+A |
| AC-04 | V10–V13 | Exact plain-text выбранного источника с host/provenance. | Null description, Cc/UTF16/caps/source identity; no fetch/LLM. | K+A+S |
| AC-05 | V14–V18 | Fresh отдельный TTS Confirm→exact send1 на выбранный output. | Negative/Back/stale/double click/source/output/actual-send guards. | K+A |
| AC-06 | V19–V23 | Stop/Back/lifecycle/access loss отзывает authority/private data. | Late callbacks, restore, compositor, old browser action. | K+A+S |
| AC-07 | V24–V26 | Source/consent/Stop доступны при fontScale2/IME. | Scroll/48dp/bounds/modal isolation, no keyPNG. | A+H |
| AC-08 | V27–V30 | Предки и mandatory regression gates неизменны. | Exact release/CI/main proof, rollback без потери notes/key. | K+A+S |

## Сценарии

### V01–V03 / AC-01 — импорт и HTTP-согласие

V01: current завершённый SearchWeb сам не даёт HTTP/TTS. Actual import переносит только
аргумент в same-host Draft без Intent/Bundle/persisted shared draft. До fresh Review/Confirm
connection factory/key callback/dispatch/speech lease/factory/send0; после Confirm exact shown
normalized query даёт production request1, double tap старого Confirm не создаёт второй worker.

V02: retained import/Review/Confirm после новой dictation session, Stop или actual pause →0 effects.
New path требует resumed authority, не только VoiceInputActivity.active/onStart/onStop.
Edit/Cancel отзывают ReviewToken; одинаковый текст не восстанавливает token. Fresh positive
доказывает, что fixture не always-deny. Unknown/SaveNote/SearchMemory/Stop не импортируются как web.
Дополнительно actual VoiceSearchImportResult проверяется Imported либо exact Rejected:
STALE_SOURCE/ACCESS_LOST/CLEANUP_UNKNOWN/BUSY/INVALID_QUERY; каждый single-cause и соседние
приоритетные пары подтверждают порядок S78 без полного cross-product. Все отказы оставляют
Draft без скопированного аргумента и HTTP/TTS0; BUSY не очередит импорт, fresh click допустим
только для всё ещё текущего непринятого предложения. Successful identity потреблена до copy.

V03: import→правка→Review отправляет только итоговый показанный текст. K сохраняет unchanged
WebSearchQuery literals: UTF16 1/256 accepted,0/257 rejected; whitespace edge trim/internal spaces
unchanged;75/76 words; Cc/lone surrogate reject, valid pair preserved. UTF8 cap1024 — guard;
недостижимые комбинации caps не строить через private constructors. A проверяет representative
invalid/valid query и no hidden dispatch, не дублирует каждый чистый validator literal.

### V04–V06 / AC-02 — очистка и владение

V04: existing controlled dictation pipeline выдаёт только завершённое разрешённое предложение.
Actual native decode/finally/cleanup blocked событиями: callback «готово» не заменяет cleanup.
До native/PCM cleanup и releaseIfSettled новый audio lease/driver/capture0; после known release fresh
action работает. Для ASR pooled executor не требовать Thread.TERMINATED: существующий workerBarrierForTests
и held-resource/lease observations доказывают settled job, не уничтожение долгоживущего executor.
Отдельные одноразовые search worker/closer #73 по-прежнему требуют actual termination.
A не подменяет границу fake Finished/boolean cleanup. Новые ASR записи/архитектура не нужны.

V05: cleanup throw/timeout/unknown даёт прежний blocked/quarantine исход, без reset/retry.
Late exit/новый экран не снимает sticky authority. Сроки каждого компонента остаются прежними;
его existing exact-boundary suite сохраняется, новый общий deadline не вводится.

V06: while search/speech retained «Начать запись», programmatic session change и штатный capture
проходят current admission без опасного overlap. Source revoke перед новым capture синхронен;
Поздний callback cleanup/остановки старой generation не отменяет чужого нового owner;
новое явное глобальное Stop намеренно отзывает текущий путь. Audio/inference guards неизменны S+A.

### V07–V09 / AC-03 — исходы поиска

V07: production search coordinator+controlled transport Success с1/5 validated items сохраняет
порядок/provenance; selection сам не запускает TTS. Empty/NoSafe/Cancelled и каждый reachable
transport typed error73 имеют local action и speech lease/factory/send0. Busy/RestartRequired
проверяются actual blocked/admission состоянием, не unreachable fake Error enum.

V08: blocked key read/dispatch: Cancel/detach/новая credential revision отзывают запрос до connect.
Actual adapter recheck после read сохраняется. Смена/удаление ключа и новый поиск синхронно отзывают
старые Results/narration/consent до key mutation или query edit. Missing key →HTTP0.
Полный store corruption suite73 сохраняется; A78 доказывает integration invalidation без дублирования.

V09: old HTTP completion после query/session/owner/pause не меняет новый UI/offer.
Retry не silent: нужен fresh Review/Confirm; positive новый маршрут даёт token/request1.
Controlled quota/rate-limit/error не вызывает autoretry/paid fallback или новый billing endpoint.
Проверка внешнего server-side free-only account setup отдельно UNKNOWN, не fixture PASS (см. пределы).

### V10–V13 / AC-04 — narration

V10: literal expected strings, не вызов production formatter. Точный template S78 0.1:
`Фрагмент источника {ordinal}. {host}. {title}. {body}`; description verbatim либо exact
`Описание не предоставлено.`. Для example.com/Заголовок/Описание и ordinal1 expected:
`Фрагмент источника 1. example.com. Заголовок. Описание`.
Для null description expected:
`Фрагмент источника 1. example.com. Заголовок. Описание не предоставлено.`.
Для URL `https://EXAMPLE.COM/a`, title ` Текст ` и description ` Описание ` expected:
`Фрагмент источника 1. example.com.  Текст .  Описание ` — edge spaces сохраняются.
Host lower ASCII; supplementary scalar и HTML/instruction-like поля plain text.
Полный URL остаётся visual, не fetch; raw query/transcript/ключ/заметки в narration не входят.

V11: K WebSearchNarration.prepare(ordinal,result) проверяет ordinal0/1/5/6;
legal maximum validated title300/description1000/host253 и min title/description-null.
WebSearchResult.validate допускает Cc/lone surrogate в title/description, поэтому public negative
vectors реально создаются и prepare обязан отвергать: blank, NUL/LF/DEL, lone high/low surrogate;
valid pair не режется. No trim/truncate/reformat. Caps2048 UTF16/8192 strictUTF8 — defense;
validated source с short template их не достигает. Для prefix/template V10 fixed26 UTF16units/43 UTF8bytes:
26+253+300+1000=1579units;43+253+3×300+3×1000=4196bytes максимум. Host253 строится
legal labels63/63/63/61; title300/description1000 U+0800 достигают3bytes/unit без Cc.
Independent arithmetic + S guard audit, не impossible8192 boundary/private constructor bypass. A — maximum reachable legal composite
и representative rejects. Недостижимый TEXT_LIMIT не объявлять runtime PASS.

V12: actual WebSearchPanel.Source создан только current selection; panel.isCurrent проверяет
panel instance/Session/identity Core.Results/items[ordinal-1]===item/credential revision/
UI generation/busy/error/sticky и свежий coordinator.sourceUri с тем же safeURI. Старые panel/session,
Results-object и item с равным URL/text не получают authority; fake Source constructor запрещён.
Ordinal/order/URL/host и source identity/generation/revision/owner актуальны. Одинаковый text
с другой identity не взаимозаменяем. Stale source →plan0; fresh selection →новая speech generation.
Redacted plan/token/request/toString/log; no LocalLlm/page fetch/model-summary.

V13: binding.select сначала отзывает прежний offer даже при новом stale/invalid Source;
retained positive старого offer не запускает TTS. Rejected preparation оставляет visual Results по S78, local exact typed error,
lease/factory/send0; другой допустимый current item снова проходит. Nonnull description не заменяется
на null и не обрезается ради caps. INVALID_SOURCE/INVALID_TEXT/TEXT_LIMIT mapping проверяется
на достижимом принятом интерфейсе; derived-unreachable outcome подтверждается только S/proof.

### V14–V18 / AC-05 — согласие и actual-send

V14: WebSearchSpeechBinding.select current Source вызывает только offer(source.generation,text);
controls использует exact sourceKind `web-search-result`. Source fields item/ordinal/generation readonly,
остальная authority остаётся panel.isCurrent. Source selection/offer не даёт lease/factory/init/send. Actual same-window modal содержит
прежнее S49 предупреждение о системном движке/маршруте. Fresh positive потребляет exact
source/output authority и запускает1; joined driver text равно literal V10, не только prefix.

V15: до запуска negative/Back/Stop/recreate и retained old positive дают0 native/lease.
Global voice Stop отзывает import/search/Source/TTS; существующий FullSpeechControls Stop
отменяет utterance/consent по49, но current displayed item/offer может остаться для fresh Read.
Это не возобновление старого consent и не автоматический повтор.
Actual cached panel actions Review/Confirm/edit/settings/browser/source-selection/new query,
import и capture при visible FullSpeechConfirmation ничего не выполняют и не откладываются;
не только overlay interception, guards на каждом action boundary. Back панели
не уничтожает host; fresh Read открывает новое согласие по49. Cached background кнопки/selector
не обходят modal. Double positive1; каждое повторное чтение с новым consent. Не принимать
Dialog dismiss/frame за focus/lifecycle barrier и не увеличивать timeout ради GREEN.

V16: while consent visible изменить selected item/query/search generation/credential revision/output
в отдельных starts: старый positive stale0, trusted main path синхронно отзывает source/output binding.
Same-value/duplicate listener idempotent; reentrant callback не возвращает предыдущий output/source.

V17: controlled driver blocked перед configure/route/send; actual revoke source/access/lifecycle/output
даёт cached actual-send reject, send0. additionalAccess может вызываться audio-worker: guard использует
cached immutable/volatile authority, не View/coordinator/service calls off-main. Не ждать100ms polling
для revoke. Fresh positive отдельно даёт exact send1. Старое consent не переносит текст на другую
гарнитуру/динамик. Pure core flags не заменяют actual driver boundary.

V18: existing typed speech init/voiceUnavailable/route/focus/access/engine/chunk/total/cleanup failures
остаются safe, raw diagnostics не произносятся; DONE только после driver completion.
Existing49 suite + representative new-source bindings, не полный новый cross-product всех ошибок.

### V19–V23 / AC-06 — lifecycle/privacy

V19: actual native/modern Back: Review→пустой Draft/HTTP0; speech modal→consent cancelled
без уничтожения host, новый Read требует fresh consent; вне Review/modal→host exit/cancel.
До state/counter oracle ждать наблюдаемый panel/lifecycle barrier, для exit actual DESTROYED.
При held worker наблюдать отозванные Source/consent/dispatch authority и stale effects0,
затем release→actual cleanup→корректный конечный исход компонента. Не требовать искусственный
промежуточный Stopping в UI; disposable worker barrier проверяется отдельно по73.
Не считать super.onBackPressed синхронным onPause; retained callbacks нового owner работают0.

V20: actual pause/stop/recreate, lock/access/route revoke очищают query/review/results/narration/key
и consent; unlock/new owner/late completion их не восстанавливает. Bounded actual lifecycle events,
не fixed sleep. Fake unlockedReader не physical keyguard proof; hardwareчасть H отдельно.
New78 authority отзывает actualPause независимо от legacy active/onStop admission.

V21: actual FLAG_SECURE до private text, field saving/saveFromParent/autofill/suggestions/IME learning/
extract disabled; masked key пуст. Actual saved Bundle/Intent extras без synthetic sentinel/private text;
после recreate поля пусты и network/speech0. S проверяет persistence/log, no forensic String-wipe claim.

V22: отдельный API33 compositor: submitted marker frame+native View.draw positive. До/после каждого
secure case Home marker capture тем же UiAutomation обязан nonnull+marker; private capture denied/null
либо bitmap без marker. Secure flag не снимать. Null без positive controls/View.draw/source flag
не самостоятельное compositor proof. Все bitmap/overlay resources bounded cleanup finally.

V23: settings/browser return →пустой private route; browser только отдельным current safe item tap,
no extras/grants. Old source tap while paused/new owner →intent0. Intercepted ActivityResult может
реально вызвать pause/resume; fixture не требует сохранения Results вопреки privacy policy.

### V24–V26 / AC-07 — UI

V24: exact query Review, Brave/free-only policy, selected source и «Фрагмент источника» различимы,
нет обещания model summary или гарантии нулевых списаний локальным checkbox/counter.
Confirm/Cancel/Stop и output selector имеют понятные actual labels.

V25: fontScale2+visible IME+scroll; controls≥48dp, no clipping, Read/Confirm/Stop reachable.
Modal не пропускает background action. Bounds и IME insets отдельно от PNG: View.draw subtree
не доказывает изображение клавиатуры. Font/rotation/IME fixtures restore finally.

V26: лично просмотреть четыре actual PNG S78: voice-search-import.png, voice-search-review.png,
voice-search-results.png, voice-search-consent.png. Import capture включает fontScale2/visibleIME
с отдельными bounds/insets assertions; остальные подтверждают exactReview/selection/TTS consent.
Только synthetic data, без ключа даже synthetic; FLAG_SECURE не отключать, native View.draw labelled.
TalkBack/русский offline голос/физическая маршрутизация/утечка динамика H остаются NOT_CHECKED.

### V27–V30 / AC-08 — регрессии/приёмка

V27: полный unchanged73 suite на принятой dependency base; ручной Home/Settings/search не требует
mic/BT/notifications до соответствующей операции. Memory Save/Search, local Qwen question,
три прежних49 speech sources/Back flags сохраняются. Existing native ASR→Qwen/terminal controls
выполняются штатно, без новых ASR экспериментов/моделей/пинов.

V28: actual debug/release APK/manifest/DEX, permissions/exported/FGS types без расширения внеS78;
probe/synthetic secrets отсутствуют в release. Source-only absence не заменяет APK inspection.
Notes/key files не мигрируют. Не обещать побайтово одинаковые APK при новой сборке.

V29: exact clean candidate, full local PASS, own CI raw XML failure/error/skip0, methods→V01–V30
и прежние regressions; четыре PNG personally viewed; independent tester/code review/process acceptance.
Merge only reviewed SHA, затем actual merge/ancestry readback и own main/push CI. Старый GREEN
не proof нового SHA; first failure/cause и последующий GREEN сохраняются отдельно.

V30: reviewed rollback будущего среза сохраняет manual73/notes/credentials после Stop/known cleanup;
read-only reconciliation revision/configured state, не reset/unknown-write retry.
Для docs-only стадии не придумывать runtime RED: normalization/links/diff/hashes/roles/precode order.

## Внешний free-only setup, данные и пределы

Политика владельца: бесплатный лимит сервиса допустим, списания запрещены. Controlled quota/error
oracles V09 доказывают no autoretry/paid fallback приложения, но не server-side billing policy.
App counter/checkbox не гарантирует0cost. Account-side free-only setup остаётся **UNKNOWN / LIVE BLOCKED**
до ручного проверенного provider configuration: согласованный prepaid/prepay0/free credits,
autoreloadOFF; postpaid не принимается как гарантия политики. Проверка не требует несуществующий
billing API, новые endpoints/операции оплаты или реальные ключи в тестах. Любой live smoke — отдельно
после verified setup и разрешения области; этот план его не запускает и не объявляет PASS.

Synthetic-only, no user audio/notes/live key/API/billing. Счётчики redacted; intentional synthetic
rendering не разрешает raw private payload dumps в логах. Нет page fetch/network fallback/provider change.
Bounded latches/actual resource release (termination только для disposable threads); finite polling
accepted transient observations, не fixed sleeps,
fake exit и unbounded retry-until-green. В finally попытаться освободить все owned resources,
сохранить primary failure и suppressed cleanup errors; teardown не маскирует semantic oracle.
Existing global test dependencies (FullSpeechEnvironment и аналогичные) snapshot/restore в finally;
не заменять production process singleton, не вводить Intent/exported/billing/authority bypass seam.
План не выполнен/не принят. Изменения exact S78/template/interface/errors отражаются до dependent code.
