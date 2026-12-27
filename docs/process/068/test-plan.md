# Независимый план проверок #68

## Версия и независимость

P68 1.0, до реализации. Tester `/root/activation_test_planner` не автор спецификации или проверяемой реализации. Reviewer `android_process_developer`; принятие остаётся открытым. Только этот документ, без кода/Gradle/CI/native/ASR/push/merge/делегации.

Ветка `feat/68-search-controller`, worktree `/Users/trofimchukden/Desktop/projects/samantha-search-controller-worktree`. Исходная C68 1.0: `59c742d76b5924f5a6417643c350af9dbaa50693`; Точный C68 1.1 и строгий parent плана: `94a86d33fcc9de34cddfa0f7f62a42f6ee51f368`. Полный коммит/hash плана передаются внешним отчётом без самоссылки. Прочитаны инструкции, handoff, S51/P51, C68/notes и preliminary /tmp notes; последние не заменяют независимый план.

## Матрица проверок до реализации

| AC | Нормальный результат | Граница, ошибка, отмена | Команда/метод | Доказательство |
| --- | --- | --- | --- | --- |
| AC-01 | CASE-001–004: точный query, bootstrap, один Start | No key, replay, revision, owner | JVM ordered events | State/effects/identity/count |
| AC-02 | CASE-005–008: Recheck и owner-only barrier | Cancel/detach/delayed/foreign completion | JVM ordered events | No second Start, discard |
| AC-03 | CASE-009–012: 20s/5s/clock fail-closed | Equal deadline, unknown cleanup, overflow, Error | JVM fake clock | Read counts, same Error identity |
| AC-04 | CASE-013–015: bounded terminal outcome | Lists/duplicates/wrong revision/error enum | JVM typed fixtures | Exact states/defensive copies |
| AC-05 | CASE-016–018: pure/opaque/redacted/bounded | Retained payload/old snapshots | JVM + source audit | Reference paths/API/import diff |
| AC-06 | CASE-019–020: exact-SHA delivery | Regression/missing evidence/rollback | Core/checks + root own CI | Source IDs/XML/logs/review |

## Среда, риски и пределы

Pure JVM, один caller/instance. Supplied facts не доказывают настоящий consent/lifecycle, socket close, singleton или revision ключа. Android coordinator/Keystore/UI/HTTP/TLS/JSON/live Brave/ASUS/ASR/BT — NOT_CHECKED вне этого scope; #51 остаётся открыт. PNG/акустика этому pure scope не нужны.

Все cases NOT_CHECKED, не результаты выполнения. Fake monotonic clock без sleeps. Common fixture: clock1000, Attach(true,0)→owner O; Edit(O,"  Саманта  поиск  ")→"Саманта  поиск"; Review(O)→token T; Confirm(O,T)→request A, generation>0/revision0/deadline21000, один Start. Каждый case отдельный controller, если не описано продолжение. Идентичность проверять через ===, не equality содержимого.

Будущее исполнение: fresh `./gradlew --no-daemon :core:test --rerun-tasks`, `make check`, применимые `make android-check` и own CI exact candidate по root. command_id `android_check`, `make_check`, `manual` для source audit/явного core rerun; новые registry IDs не вводить. Сохранять actual argv/exit/log/time/raw XML и source IDs. Сейчас эти команды не запускаются.

## Сценарии

### CASE-001 / AC-01 / Начало/query

Сценарий: Constructor/getters и user events до Attach; Attach(true,0); Edit NBSP edges, internal spaces, 256/257 UTF16, emoji128/129, 75/76 words, empty/internalCc/unpaired surrogate.

Ожидается: Initial Draft(null), owner=null,false/0 placeholder. До Attach user events inert. Только trim(Char.isWhitespace), valid Draft(normalized), invalid Error(InvalidQuery)/drop raw input, Start0. UTF8<=1024 инвариант; не изобретать unreachable valid >1024 при <=256 UTF16. Constructor/getters clock0.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-002 / AC-01 / Bootstrap/revision

Сценарий: Fresh Attach(true,0) либо Credentials(true,0)→Attach(true,0); false/0. Затем unchanged true/0, replace true/1, delete false/2, меньший revision/равный flip; first Attach/Credentials на Long.MIN_VALUE/−1/0/Long.MAX_VALUE, configured true/false.

Ожидается: Первый authoritative nonnegative snapshot разрешён, true/0 валиден; false/0 без ключа Review→SetupRequired/drop query. Любой status event отзывает consent/results, unchanged не новая authority. Strict increment принимает replacement, меньший/равный flip→sticky RestartRequired. Long.MIN_VALUE/−1 initial также sticky/no Start/dispatch; first0/MAX допустимы, false не даёт согласия без ключа. Material change при unchanged true/0 core не наблюдает; increment обязанность adapter.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-003 / AC-01 / Consent single-use

Сценарий: Edit/Review без Confirm; Confirm дважды; identical Edit/новая Review/Attach/Detach/Credentials перед retained Confirm; failure→fresh Edit/Review/Confirm.

Ожидается: Только exact current owner/token/status даёт Start1 с exact normalized query/current revision/fresh positive generation/deadline now+20000. Старые tokens inert. Retry только fresh consent, generation не переиспользуется; edit отзывает даже identical Review.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-004 / AC-01 / Owner/busy inert

Сценарий: Foreign equal-looking owner/token другого instance; old owner после Attach. Edit/Review/Confirm при Searching/Stopping, clock уже просрочен.

Ожидается: Identity rejection/inert clock0, чужой state не очищается; busy events без effects/продления deadline. Для продвижения срока caller обязан Tick, inert event timeout не исполняет.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-005 / AC-02 / Delayed dispatch

Сценарий: Сохранить Start A; Recheck(A) до IO; Cancel/Detach/Credentials во время условного blocking key access; Recheck вновь.

Ожидается: True только exact live request identity/generation/revision/configured/current owner/Searching до deadline. Иные transitions dispatchAllowed=false. После отзыва Start сохранён caller, но Recheck false; adapter обязан recheck после key read непосредственно перед IO, старый boolean не разрешение.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-006 / AC-02 / Foreign request

Сценарий: Request другого instance с одинаковыми полями; old A после fresh B.

Ожидается: Recheck false/inert/clock0, no effects, B/owner/deadline не меняются. Constructor opaque, нет public bypass; одного содержимого недостаточно.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-007 / AC-02 / Cancel/barrier

Сценарий: A active; Cancel в2000, повтор в3000; busy edits/confirm; Finished(A,old revision,Success,true) в6999; fresh B затем duplicate/late A success/failure/unknown.

Ожидается: Drop payload/request сразу, Stopping(A,7000), CancelWorker1. Deadline не продлевается, B Start0 до known terminal exit. Matching exit discards outcome/revision→Cancelled/release. Fresh B после fresh consent; late/foreign A inert/clock0, cleanupUnknown A не quarantine/release B.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-008 / AC-02 / Detach/Attach/Credentials

Сценарий: Active A→Detach(O), либо replacement Attach(true,0)→O2, либо Credentials(true,1); repeated status; matching known exit до cleanup deadline.

Ожидается: Detach owner=null/drop payload; Attach fresh O2/Stop A once, barrier occupied; Credentials сразу revoke, не второй worker. Exit после replacement Attach→Draft(null); после Detach private payload не возвращается; Credentials outcome discarded. Unknown current cleanup не release. Sticky RestartRequired Attach не снимает.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-009 / AC-03 / Search time/order

Сценарий: Confirm1000 deadline21000; known Finished20999/21000/21001; Tick21000→Finished21000 и reverse.

Ожидается: До deadline outcome применяется. Known terminal на/после deadline напрямую Timeout/release/no CancelWorker, если нет истёкшего cleanup deadline. Tick первым→Stopping/CancelWorker1/deadline26000; known timely cleanup→Timeout/release. Progress не продлевает20s, при >= никогда success.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-010 / AC-03 / Cleanup time/sticky

Сценарий: Cancel2000 deadline7000; known Finished6999/7000/7001; обе очередности Tick7000/Finished7000. Current cleanupKnown=false и поздний known exit/recreate-supplied Attach.

Ожидается: 6999 release; now>=7000 в Stopping→RestartRequired даже known terminal. Unknown current cleanup немедленно sticky/no release. Late exit/Attach/Credentials/Tick не снимают; no Start. Только новый process coordinator после реального restart восстановит поиск, новый instance сам не доказательство restart.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-011 / AC-03 / Clock discipline/Error

Сценарий: Counting clock getters/inert/current Attach/Credentials/Tick/Cancel/Recheck; equal/negative/backward/Exception; заранее созданный Error с sentinel при удерживаемом payload.

Ожидается: Inert/getters0, принятое событие ровно1 now. Deadlines first, terminal special case отдельно. Clock0 и equal now допустимы; negative/backwards/Exception→sticky/drop/no dispatch/no raw exception. Error сначала fail-closed/drop, затем rethrow того же объекта ===, текст/cause не удерживаются. CancelWorker при rethrow не обещан; arbitrary Throwable вне clock не скрывать.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-012 / AC-03 / Overflow

Сценарий: Clock near Long.MAX_VALUE: Confirm+20000/Cancel+5000; exhaustion generation; credentialMAX→wrap.

Ожидается: Overflow/exhaustion→sticky/no Start/negative deadlines/reused generation. CredentialMAX unchanged status допустим, wrap меньшим revision не принимается. Counter seed только test-side reflection/private fixture без public production reset; reviewer проверяет fixture. Повторный cancel/status не продлевает cleanup5s.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-013 / AC-04 / Success bounds/copies

Сценарий: Current known exit Success1/5/0/6 items; skipped−1/0/15/19/20/21, total20/21; duplicate exact ASCII URI. Mutable caller list изменяется после step.

Ожидается: Только1..5, skipped0..20,total<=20, unique exact ASCII URI, поля повторно валидируются существующей фабрикой. Invalid typed outcome→InvalidResponse whole/no partial. Results order supplied; defensive immutable snapshots/effects/lists. Safe literal URLs https://example.com/a и /b; malformed typed fields через test-only fixture если factory не позволяет construct.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-014 / AC-04 / Outcome/error table

Сценарий: Empty/NoSafe/Cancelled; Failure каждого enum.

Ожидается: EmptyResults различает Empty/NoSafe; Cancelled→Cancelled. Разрешены CredentialStorageError,AuthenticationFailed,RateLimited,ProviderUnavailable,RequestRejected,RedirectRejected,NetworkError,TlsError,Timeout,ResponseLimit,InvalidResponse. InvalidQuery/SetupRequired/BrowserUnavailable/Busy/RestartRequired в Failure→InvalidResponse. Нет provider string/browser effect/retry.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-015 / AC-04 / Completion status

Сценарий: Current A known Finished wrong credentialRevision до deadline; owner утрачен; matching cleanupUnknown; foreign generation.

Ожидается: Searching known exit с неверным owner/configured/revision discard→Cancelled/release A; wrong revision не публикует success. Stopping known exit discards revision. Current unknown→sticky; foreign inert. Finished — supplied terminal exit после resource close, parse-success отдельно не release; actual close вне pure proof.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-016 / AC-05 / Retention

Сценарий: PRIVATE_QUERY_68/PRIVATE_RESULT_68 в Draft/Review/request/results; Cancel/Edit/Detach/Credentials/timeout; сохранить caller snapshots/effects.

Ожидается: Controller максимум один query либо request identity/одна generation+revision/до5 results, без history/queue. Invalidating events drop own refs; Stopping/RestartRequired только cleanup generation. Caller копии не стираются, но Recheck false. Source reference audit + state assertions, не flaky GC; String zeroing не заявляется. Draft/Review/results без нового retention timer.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-017 / AC-05 / Privacy/API

Сценарий: toString всех новых payload types/states/effects/errors, invalid raw input/clock sentinels; API visibility/default arguments/imports.

Ожидается: Redacted, нет raw query/results/key/provider payload/exception в diagnostics. Secret отсутствует в API. Immutable outputs, opaque constructors/identity, explicit event args без defaults. Pure Kotlin без IO/Android/threads/persistence/new dependencies, step единственная mutation. Payload equality проверять внутри tests, не выводить sentinel в артефакты.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-018 / AC-05 / Existing regressions

Сценарий: WebSearchQuery/Uri/Result и CommandParser исходные tests; parser SearchWeb как value.

Ожидается: Validators/semantics/IDs/assertions не меняются, автоматического executor/Memory/ASR/Qwen/TTS/browser/network0. Source/dependency diff подтверждает; typed effects не сетевое действие.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-019 / AC-06 / Exact candidate

Сценарий: После exact-doc review и реализации: author tests + independent fixtures, fresh baseline/new method IDs/source-to-XML и own CI.

Ожидается: Все6AC mapped actual methods/artifacts одного SHA, zero failures/errors/skips, прежние assertions/coverage не снижены. Baseline actual integration tree со всеми принятыми additions, не старый count/PASS. Missing-class новой функции не fake RED. Actual defect: first RED→cause→fix→fresh GREEN; no blind retry/skip/timeout raise.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

### CASE-020 / AC-06 / Delivery/rollback

Сценарий: Tester evidence и separate reviewer exact candidate; при разрешённом merge root проверяет actual authorized target/postmerge SHA/parents/tree/own checks. Ordinary revert новых controller файлов/tests на отдельном дереве.

Ожидается: Main/parent51/live/hardware не принимаются автоматически. Missing mandatory evidence оставляет AC open. Revert без переписывания истории/изменения validators/заметок/моделей, прежние regressions проходят. В этом precode task revert/merge/push/CI не выполняются.

Доказательство: JVM deterministic event assertions/raw XML; для source/API/retention дополнительно source audit exact SHA. command_id `android_check`, дополнительный `manual`. Статус: NOT_CHECKED.

## Принятие и выполнение

До кода независимый reviewer принимает exact C68/notes/P68 по canonical review. Существенная смена API/oracle повторно принимается до зависимого кода. Сейчас только план, без receipts/самоприёмки. После кода tester фиксирует actual methods/evidence/ограничения каждого case; новый candidate требует fresh checks/CI/review. Future adapter отдельно доказывает singleton/Tick/lifecycle/revision/real exit и dispatch-after-key-read. Эти supplied facts не превращаются в platform PASS.

## Read bindings

| Путь | SHA-256 |
| --- | --- |
| `AGENTS.md` | `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403` |
| `agents/tester/INSTRUCTIONS.md` | `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353` |
| `agents/tester/TOOLS.md` | `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f` |
| `agents/templates/handoff.md` | `fc73dc1361ff95fad6bd8c18910fc5e7da74165df71eaa51511a9492e651eb61` |
| `agents/templates/test-plan.md` | `ca2cd4fd1fa53d43a5d8bc8f95cb07b2af4f96fa71f988eb929d807e6549a0c7` |
| `docs/specs/051-web-search.md` | `545586903f35f39b9cf9549eed651170a8c20c9828708e009825fbce50cb24ec` |
| `docs/process/051/test-plan.md` | `e19f3d1d4aa66f55db731c0dc5de4b41ca3e6cf1281ae7cf730eb7cb5884c5a6` |
| `docs/specs/068-web-search-controller.md` | `5e7513ba14d8a3cba72f8b04a8370349a624aa9c7813d9d35bcb245624eb6637` |
| `docs/process/068/spec-notes.md` | `266275862c759de51846f0b8357ef0a547a901a6a382c70736731c143a1417de` |
