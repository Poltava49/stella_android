# P78: план дельты единого голосового host

Версия UVP78v0.3, DRAFT / READY_FOR_PRECODE_REVIEW, не developer grant и не приёмка реализации.
Тестировщик `unified89_tester` не пишет проверяемую реализацию.
Прочитаны AGENTS.md, tester INSTRUCTIONS.md/TOOLS.md, S78/P78v0.2 authority revision
`586ab187f97f2fe21760a4861c230e1af2c88a3e`, writer delta
`957158e87cd4d997238abbdb2dbb7efd998327f7` и actual coordinator на
`c8044048d8526e38b243c1054a8adad8cb36d8f5`.
Этот план дополняет прежние V01–V30, не отменяет их и восемь исходных AC.

## Входы и блокирующая неоднозначность

По передаче интегратора software73 принят: семь AC и ownCI312/0; PR77 merged,
main `eee7425a108c28af47766a47b2fe8c9335f494ce`. Main CI ещё PENDING, не PASS.
#89 принят/интегрирован, его254PASS не результат будущего #78.
Source candidate c804 остаётся неизменным историческим входом; актуальный base до кода фиксирует root.

Writer0.5 SHA256 `f2fbf8c1c607aab64dc1784f0ecc4f16e61f3059c8f3d5812fb7b6090cc1a69b`.
Лично проверен git show authority586ab P78 SHA256
`5a0a0e7fa6d0d893ac49f51a23f448a24e216887e5f5d86e2d22110e03eb598f`.
Предыдущий blocked план сохранён commit d3c703cf261d16f309c0fb53c4ab524e75b9e318.
GAP-01 CLOSED в0.4: sweep REENTRANT_ACCESS и direct outer REVOCATION_FAILED.
GAP-02/03 CLOSED нормативной0.5: отдельный sourceFault только failed нового sweep,
полная postfault матрица и containment internal scheduled boundary заданы писателем.
Исторические blocked версии d3c703 и ff4cc46 сохранены в Git; runtime PASS не заявлен.
Все actual active-sweep entries имеют REENTRANT_ACCESS приоритет над postfault matrix.

## Минимальная per-entrypoint матрица

Для каждой строки нужны normal/stale/ineligible/busy/sticky и callback-reentry ветви,
где они достижимы через существующие интерфейсы; нельзя подделывать runtime для недостижимой ветви.
Полные guard chains проверяются source audit, runtime — controlled representative states.
Все запрещённые reentry сначала latch, затем typed SourceAuthorityException(REENTRANT_ACCESS).
Getter lease.isValid разрешён; исключение не содержит raw cause/suppressed/private payload.

| Entry point / обычный возврат | Eligibility и invalidation вне sweep | Запрет внутри sweep / ожидаемый возврат |
| --- | --- | --- |
| attach(listener):Session | Новый owner/session отзывает current registrations перед detach/Attach/status IO; stale owner не получает authority | Нет нового owner/listener/IO; typed REENTRANT_ACCESS |
| detach(session):Unit | Current отзывает до Detach/очистки; stale не трогает свежие leases | Нет рекурсивного sweep; typed REENTRANT_ACCESS |
| edit(session,value):Unit | Current eligible, authority-changing Edit отзывает; stale/no-op не отзывает | Нет mutation/IO; typed REENTRANT_ACCESS |
| review(session):Unit | Только eligible текущего state, неeligible Review без отзыва | Нет Review/offer; typed REENTRANT_ACCESS |
| confirm(session):Unit | Current fresh Review token, перед actual Start прежний порядок; duplicate/stale0 | Нет dispatch; typed REENTRANT_ACCESS |
| cancel(session):Unit | Current authority-changing Cancel отзывает до прежних cancel effects; stale no-op | Только разрешённый исходным outer failure cleanup после sweep; typed REENTRANT_ACCESS |
| sourceUri(session,item):String? | Read-only exact item/session identity, unsafe/stale null, fresh leases не отзываются | Нет выдачи полномочия; typed REENTRANT_ACCESS |
| state():ViewState | Read-only, ordinary poll не invalidates | typed REENTRANT_ACCESS |
| settingsStatus():SettingsStatus | Read-only, не invalidates | typed REENTRANT_ACCESS |
| observeStatus(listener):()->Unit | Обычная подписка не invalidates; initial ensureStatus может начать IO, это не считать read-only IO-free API | Нет регистрации/listener/status IO; typed REENTRANT_ACCESS |
| returned unsubscribe closure:Unit | Снимает только собственный observer, не invalidates | typed REENTRANT_ACCESS |
| replaceKey(CharArray):Boolean | Accepted valid и invalid→storageError переход отзывают все leases cross-host до effects/IO; failed busy/blocked admission без свежего отзыва; input wiped | Нет pendingMutation/store/IO, input wiped; typed REENTRANT_ACCESS |
| deleteKey():Boolean | Accepted отзывает все leases до Credentials/pendingMutation/advance/startStore; rejected неeligible не отзывает | Нет store/IO; typed REENTRANT_ACCESS |
| registerSourceAuthority(...):SourceAuthority? | Только settled exact Results/session/item/revision, no busy/error/sticky; иначе null без отзыва свежих | Нет нового lease/callback; typed REENTRANT_ACCESS |
| unregisterSourceAuthority(lease):Unit | Собственный lease false до remove, без callback; stale/foreign не меняет свежий | Нет рекурсивного sweep; typed REENTRANT_ACCESS |
| SourceAuthority.isValid:Boolean | Thread-safe monotonic true→false, no callback/IO | Разрешённое чтение без throw/latch |
| companion get(context):WebSearchCoordinator | Прежний singleton lookup, без IO/owner | Исключён из запрета: обычный возврат, без throw/latch; subsequent instance calls guarded |

Invalid replaceKey сохраняет validation-before-mutate: invalid+idle/busy/legacySticky
wipes input/storageError/publish/false, no IO; fresh live sources требуют pre-sweep,
уже недействительные не дают extra callbacks. Sticky видимо приоритетен над storageError.
Valid replace/delete admission — blocked||storeWork||pendingMutation||credential-null;
search-running сам не равен rejection: accepted mutation отменяет search и ждёт barrier.
Reentrant guard имеет первый приоритет/wipe/throw. При outer sweep failure вместо false
REVOCATION_FAILED; secrets wiped, pending не принят. Source audit фиксирует exact порядок.
Прежняя error precedence import — STALE_SOURCE→ACCESS_LOST→CLEANUP_UNKNOWN→BUSY→INVALID_QUERY.

## Проверки семи UV AC

| Case / AC | Дано/действие | Строгий ожидаемый результат и доказательство |
| --- | --- | --- |
| UVT01 / UV-01 | Actual same VoiceInput MEMORY, завершённый synthetic DictationSession SearchWeb, settled owners; explicit import, edit, Review, Confirm | До import Draft не получает ASR; до Confirm HTTP0, no key HTTP0/SetupRequired. consume-before-copy main без yield; duplicate/retained/stale identity0. Confirm один request exact normalized query, не prefix/PCM/notes. LOCAL_QUESTION/Unknown/Invalid не идут к web/LLM. Actual parser/panel/coordinator+counter. |
| UVT02 / UV-02 | Actual coordinator settled Results; два leases/callbacks, в том числе из разных hosts; каждая eligible invalidation таблицы | Все leases false/registrations retired до callback1; каждый callback once; до полного successful sweep нет Credentials/pendingMutation/advance/startStore/thread.start/actual IO. Cross-host valid/invalid replace и delete имеют тот же порядок. Rejected/no-op/read-only не портят fresh lease. Controlled store/transport event log + source full chain, не post-observer fake. |
| UVT03 / UV-02 | Callback1 throws; отдельно пытается каждый public call и ловит его ошибку; callback2 still runs | Sticky typed RestartRequired, leases остаются false; remaining callbacks once, no recursion/new owner/offer/dispatch/IO; secret wiped, no pending secret/raw Throwable. Every forbidden entry REENTRANT_ACCESS даже при catch в callback; outer REVOCATION_FAILED любого return type, attach без Session. Panel/Activity/settings ловят только typed exception, очищают localcontext, failedattach session=null, no auto retry; unsubscribe handler включён. Postfault/Handler outcomes проверяются UVT11–13 ниже. После sweep разрешена только прежняя bounded cancellation/cleanup, не новый worker/reset. |
| UVT04 / UV-03 | Current exact source ordinal1..5, null/present description, ASCII URL/host/port, punctuation/HTML/instructions/Unicode | Exact literal `Фрагмент источника {ordinal}. {host}. {title}. {body}`; null body exact `Описание не предоставлено.`; no trim/decode/SSML/LLM/page fetch. Invalid ordinal/URI first INVALID_SOURCE, then blank/Cc/unpaired surrogate INVALID_TEXT. Literal independent expected strings, redacted wrappers. Max fields1579UTF16/4196UTF8 independently computed; defensive2048/8192 caps source-only, no invented runtime TEXT_LIMIT/private constructor. |
| UVT05 / UV-03,04 | Select source, fresh headset/Read, cancel modal; затем fresh positive; между частями revoke source/key/access | До positive driver factory/lease/send0, cancel0; fresh positive sends exact prepared text once via real49controls/fake driver. Actual-send каждой части checks cached access&&monotonic lease; worker не вызывает Views/panel/coordinator/IO. Cachefalse до clear/reference removal; late completion не resurrect. |
| UVT06 / UV-04 | Search held worker/closer/capture/inference owner, quarantine/unknown; retained selectors/import/Review/Confirm/settings/source/browser/capture во время speech modal | Switch/capture blocked synchronously без pending retry; same-route no-op и current-route pressure89 сохранены. Failed switch не создаёт controller. Modal handler guards блокируют каждый retained action; не только overlay. Реальный release/ACK до нового explicit action, sticky unknown не reset. Source-only недоступные predicates не объявлять runtimePASS. |
| UVT07 / UV-04,06 | MEMORY→QUESTION→MEMORY, новый capture, globalStop, speechStop, Back Review/modal, actualpause/focus/permission/headset loss/recreate | Old generation/source/import/consent synchronously revoked до paneldetach/controller swap, old question.onPause перед stop/remove. Pause private path empty; resume без import/offer/retry. GlobalStop очищает всё; speechStop может оставить visual current item, но требует new selection/consent. ReviewBack→emptyDraft0HTTP; modalBack отменяет только одно consent. Bundle/Intent/log/private fields/FLAG_SECURE invariants unchanged. |
| UVT08 / UV-05 | Existing controlled real adapter/parser/coordinator typed error/empty/noSafe/offline/quota/timeout/redirect/malformed fixtures | Сохраняются73 outcomes, max5safe sources, deadlines/barrier, no retry/paid fallback/no raw provider speech. Никакого live key/billing claim. Старые58cases не заменить copied fake parser; future exact inventory и raw XML. |
| UVT09 / UV-06 | Manual Home/Settings/search + оба voice routes и memory save/recall, question+fullspeech; font2/actualIME | Все старые IDs/actions/guards/pressure/secure screenshotsetup сохранены. Manual73 не требует voicepermissions. Bounds≥48dp, scroll/Read/Confirm/Stop reachable; четыре synthetic PNG voice-search-import/review/results/consent personallyviewed, View.draw label, secure flag не снимать. Compositor с bracketing positive controls отдельно, no screenshot-only proof IME. |
| UVT10 / UV-07 | Exact принятная база и затем объединённый candidate | Root подтверждает merge73/89 и состояние main CI; этот план не засчитывает pending как PASS. Serial full local makecheck/androidcheck/coregates, fresh ownCI unchanged suite: all jobsPASS/XML0failure/error/skip, source→UVT+V mapping; fresh debug/release manifest/APK/DEX isolation; independent tester/reviewer того же SHA. Старые failure evidence сохранены. |

## Post-sourceFault и containment: UV-02 дополнительные строки

Ниже exact0.5 outcomes после полного unwind при sourceFault=true; во время sweep
по-прежнему только lease.isValid разрешён, остальные instance calls REENTRANT_ACCESS.

| Entry group | Строгий postfault oracle |
| --- | --- |
| state/settingsStatus | RestartRequired, actual cleanup busy, прежние configured/revision, no IO |
| observeStatus/attach | REVOCATION_FAILED; no registration/listener/Session/owner |
| returned unsubscribe | Unit, removes own observer only, no callback/sweep |
| detach/cancel | Scoped old-owner cleanup only; stale harmless Unit; no early barrier release |
| edit/review/confirm | REVOCATION_FAILED, no Draft/token/request change |
| sourceUri/registerSourceAuthority | null, no browser/lease/callback authority |
| replaceKey | Wipe incoming then REVOCATION_FAILED, no validation/storageError/IO |
| deleteKey | REVOCATION_FAILED, no IO |
| unregisterSourceAuthority | Unit retire own false lease only; foreign/stale harmless |
| lease.isValid/get(context) | false revoked lease / existing singleton, no reset |

UVT11 / UV-02: создать failed new sweep через callback throw и отдельно caught reentry;
после unwind проверить каждую строку postfault matrix, repeated calls и stale/foreign handles.
SourceFault monotonic до нового процесса, только failedsweep; нет reset/sentinel owner.
Сравнить с отдельными controlled legacySticky без failedsweep: attach сохраняет прежний
inactive Session return, observeStatus подписку; invalidkey validation-before-admission
false/wipe/storageError без extra sweep. Transport/store/coreerror/timeout/busy/stale/invalidkey
без failedsweep не устанавливают sourceFault. Эти ветви не получают новые requires/throws.
Источник false-vs-true distinction доказывается actual outcomes, не reflection/internal flag.

UVT12 / UV-02: direct outer operation после failedsweep вызывает все remainingcallbacks once,
ставит terminal state/oldcleanup, затем REVOCATION_FAILED. Для existing scheduled pump/recheck/
advance boundary тот же fault не выходит в Looper: terminal publish/cleanup, return Runnable,
no originalevent retry/newowner/IO. Already-posted events только bounded cleanup/status;
actual worker/closer exit всё ещё обязателен. Runtime только reachable synthetic cases через
existing seams. Для конкретного недостижимого пути — source exactcallchain и явное
SOURCE_ONLY_NOT_RUNTIME; не добавлять hooks/искусственные native fault experiments.

UVT13 / UV-02: existing terminal listener1 throws, listener2 получает terminal outcome;
each once per transition, badlistener removed, no raw Throwable/sweep/IO/retry. Это containment
только нового sourceFault terminal branch; обычные publish/legacycallbacks не меняются.
Adapted manual/voice panel, WebSearchActivity/WebSearchSettingsActivity и unsubscribe callers
ловят только typed exception после unwind, очищают source/offer/private context; failedattach
оставляет null и не retrys. Source audit всех callers дополнен actual reachable UI representatives.
Никакие callbacks не исполняются под coordinator monitor; worker читает только cache&&lease.

## Исполнение, данные и пределы

До exact S78+delta+P78 precode approval: только документы, никакого зависимого кода/исполнения.
Будущие runtime cases используют existing approved seams, real coordinators/repository,
synthetic PCM/session и bounded latches, deterministic callbacks; timeout FAIL, no fixed sleep/retry.
Event order/retained handles/counters фиксируются без query/key/private raw Throwable.
Snapshot/restore test environments и все owned resources в finally, primary failure сохраняется.
Не добавлять native hooks/experiments/guard bypass/reflection/production resets или новый singleton.
Новые ошибки реализации сохранять RED, исправление и GREEN раздельно, не менять oracle под код.

Сейчас UV01..07 runtime OPEN; все precode gaps закрыты writer0.5, план READY_FOR_PRECODE_REVIEW.
Независимое принятие ещё требуется; этот план сам не даёт code grant.
Исходные S78 AC01..08 и V01..V30 остаются обязательными после разрешения.
Hardware ASUS/headset/реальная маршрутизация/TalkBack/native engines, server-side free-only account
и live запрос NOT_CHECKED. #59 UNKNOWN, grounded Qwen summary/#83/полный MVP OPEN.
Новый обязательный CI не доказывает causal59fix и не даёт разрешения на targeted native experiments.

Проверки этого документа: checks.py через существующий84venv и git diff --check;
никаких product/tests/build/native/API/CI запусков. Передача: root фиксирует актуальный base; независимый reviewer принимает обновлённые exact pins до кода.
