# S78: дельта единого голосового host — проект 0.5

## Статус и входные версии

DRAFT, не implementation grant. Writer `/root/unified89_writer` прочитал AGENTS,
technical-writer INSTRUCTIONS/TOOLS и текущие источники. Архитектор/интегратор root;
отдельный tester обновляет P78, отдельный reviewer принимает exact комплект до кода.
Это дополнение к S78v0.2, а не самостоятельное разрешение неполной реализации.

Source-read база — `c8044048d8526e38b243c1054a8adad8cb36d8f5`: интеграционный
candidate73 с main89. По передаче root software CI312/0 и reviewer acceptance
имеются, tester final pending; **фактический merge73 в main этим документом не
подтверждён**. Эти сведения не выдаются за новую удалённую проверку writer.

Прочитаны S78/P78v0.2 в worktree78 и authority revision
`586ab187f97f2fe21760a4861c230e1af2c88a3e`:
S78 SHA-256 `d72e25f75bd608452cd131a69fbd590a1b839a1215a318e7b3c45f93919e9ef7`,
P78 SHA-256 точных bytes в authority586ab
`5a0a0e7fa6d0d893ac49f51a23f448a24e216887e5f5d86e2d22110e03eb598f`.
Прежняя запись3a8a2142 относилась к другим локальным bytes и не была pin
P78 на authority586ab; эта provenance ошибка исправлена через git show.
Next-search proposal revision `4d9713e07c25eaa05c48689c7629aa0c3df4f270`,
SHA-256 `f3988e4edb445d1fc99dc58b7e1fe1ec1f04195ffc6786b539b18974edba79b6`.
Actual coordinator73 SHA-256
`d955dab3b1c7d97e85fc47170ebf095c4275537432a118db0c321765642c63b9`.

Условие будущего grant: root подтверждает принятие и фактический merge73/89,
фиксирует новый base SHA, tester/reviewer принимают точные S78+дельта+P78.
Закрытие59 не является новой предпосылкой; обязательные exactSHA gates остаются.
При изменении источников документ актуализируется, а не применяется вслепую.

## Реальные API и границы

WebSearchCoordinator уже имеет Session, ViewState(Core.State,busy), attach(listener),
detach, edit(session,String), review, confirm, cancel, sourceUri(session,item),
state/settingsStatus, observeStatus, replaceKey(CharArray):Boolean, deleteKey():Boolean.
Они main-only. sourceUri проверяет current session и item identity; равный URL
не создаёт полномочия. mutate применяет Credentials и может запустить IO до publish.
Поэтому observer после publish не защищает ранее выданное предложение речи.

WebSearchActivity пока сама строит Draft/Review/results. WebSearchPanel,
VoiceSearchActions, SourceAuthority, WebSearchSpeechBinding и WebSearchNarration
из S78 — будущие интерфейсы, не доступный код. Их нельзя считать готовыми на базе73.
Новые transport/store/manager/singleton не создаются; endpoint/provider/limits,
настоящий worker/closer-exit barrier и core68 сохраняются.

VoiceInputActivity89 имеет MEMORY/LOCAL_QUESTION, actionsGeneration и один
активный controller. SearchWeb поступает только в MEMORY. Поиск — подветвь этого
controller/контейнера; память и web review не активны одновременно. Нельзя создать
второй параллельный owner/controller, дублирующий набор ID либо новый route extra.
LOCAL_QUESTION остаётся без memory/search actions. Unknown/Invalid не идут к LLM/сети.

## Входы и переходы

Typed вход — current завершённый DictationSession и finalText:String, повторно
разобранный CommandParser в SearchWeb(query). Действует actionsGeneration89,
source identity/canPresent, active+resumed+focused+unlocked, прежние voice permissions,
ASR/capture settled cleanup, Audio/Inference quarantine и search-worker barrier.
Текст и полномочия не передаются в Intent/Bundle, логи или saved state.

Последовательность: предложение → отдельная «Подготовить поиск» → Draft →
редактирование → Review точного нормализованного query и прежнего provider →
отдельный Confirm → один existing73 request → максимум пять безопасных результатов
→ отдельный выбор current item → отдельное full-speech согласие49 → literal речь.
Ни ASR, импорт, edit, Review, results, выбор item, resume, настройка ключа либо
выбор гарнитуры не дают права на HTTP/TTS сами. Полная выдача/страницы не нужны.

Сохраняются S78 types VoiceSearchImportResult Imported/Rejected и точный приоритет
ошибок STALE_SOURCE, ACCESS_LOST, CLEANUP_UNKNOWN, BUSY, INVALID_QUERY. Импорт
consume-before-copy main-only, один раз, без yield. Query проходит WebSearchQuery,
не расширенный parser; новое редактирование не становится командой. Без ключа
SetupRequired/network0. Double/stale action не повторяет import/request/речь.
Ручной73 не получает voice permissions или зависимость от микрофона.

## Source authority до speech binding

Полный pre-invalidation контракт S78v0.2 обязателен **до** speech binding, включая
registerSourceAuthority(session,item,onRevoked):SourceAuthority?, unregister,
непрозрачный redacted lease с thread-safe monotonic true→false isValid.
Регистрация только для current settled Results, exact session/item/Results identity,
revision и отсутствия busy/error/sticky. Она не выдаёт HTTP/TTS consent и не делает IO.

Любая принятая invalidating операция сначала проверяет eligibility; затем retire
регистрации и делает **все** leases false до первого callback; пробует каждый
callback один раз; лишь после полного успешного sweep выполняет прежние effects/IO.
Это относится к edit/cancel/detach/новому owner, смене результата, error/sticky,
credential replace/delete из любого host, в том числе invalid replaceKey,
меняющему storageError. Неeligible/stale/read-only/no-op не отзывают свежий источник.
Обычный poll/publish не считается invalidation.

Callback throw или reentrant coordinator call дают fail-closed typed состояние
Core.State.RestartRequired / Core.Code.RestartRequired существующих state/status;
нет нового search/store IO/dispatch/owner/offer. Lease остаются false; остальные
callbacks пробуются; CharArray replaceKey стирается. Прежние работающие owners
допускают только scoped cancel/cleanup через старый barrier. Reentrant attempt
фиксируется независимо от caught exception внутри callback, без raw private
Throwable в UI/log. Во время sweep допустимо читать только lease.isValid;
panel/binding revoke не обращается назад к этому coordinator. Точный запрет и возвраты заданы нормативной матрицей ниже; независимый
P78 проверяет эту семантику, а не определяет её. Нельзя реализовать только часть
entry points с обещанием закрыть позже.

Binding actual-send additionalAccess читает только thread-safe cached access &&
lease.isValid; никаких Views/coordinator calls/IO с audio worker. До отмены/очистки
panel синхронно снимает source/cache/offer, затем unregister/detach. После resume
нужны новое предложение/selection/consent, старый lease не переармируется.

## Нормативная матрица отзыва 0.4

Эта секция заменяет прежнюю неопределённость возвратов, не меняет подписи
существующих методов и действует только в новом source-authority механизме.
Новое internal API:
`enum class SourceAuthorityFailure { REENTRANT_ACCESS, REVOCATION_FAILED }`;
`class SourceAuthorityException(val reason:SourceAuthorityFailure)` — наследник
IllegalStateException, message равен reason.name, без cause/suppressed/raw callback
Throwable/private данных, toString содержит только тип и reason. Объект не даёт
полномочий и не сериализуется. Это typed exception, не sentinel Session/успех.

Sweep — main-only фаза после eligibility до завершения всех callbacks. Перед
первым callback все затронутые lease false. Любой запрещённый entry сперва
безусловно ставит sticky sweepFault, затем бросает
SourceAuthorityException(REENTRANT_ACCESS), даже если callback потом перехватит
исключение. Каждый новый вызов получает такой же reason, не сбрасывая latch.

| Entry point, включая существующий return type | Поведение при вызове внутри sweep |
| --- | --- |
| state():ViewState | Latch+typed throw; не возвращает snapshot. |
| settingsStatus():SettingsStatus | Latch+typed throw; без snapshot. |
| observeStatus(listener):()->Unit | Latch+typed throw; listener не регистрируется/не вызывается. |
| Возвращённая observeStatus unsubscribe closure | Latch+typed throw; не снимает регистрацию внутри sweep. После sweep обычный повтор допускается. |
| attach(listener):Session | Latch+typed throw; не создаёт Session, owner или listener registration. |
| detach(session):Unit | Latch+typed throw; не отсоединяет даже stale session. |
| edit(session,value):Unit | Latch+typed throw; не меняет Draft. |
| review(session):Unit | Latch+typed throw; не создаёт review token. |
| confirm(session):Unit | Latch+typed throw; нет dispatch. |
| cancel(session):Unit | Latch+typed throw; не вызывает повторный sweep/cleanup. |
| sourceUri(session,item):String? | Latch+typed throw, не null и не URI. |
| replaceKey(value:CharArray):Boolean | Latch, wipe value до throw; никакой валидации/IO/pendingMutation. |
| deleteKey():Boolean | Latch+typed throw, не false-success и не IO. |
| registerSourceAuthority(...):SourceAuthority? | Latch+typed throw; lease/callback не регистрируются. |
| unregisterSourceAuthority(authority):Unit | Latch+typed throw; не изменяет даже foreign/stale registration. |
| SourceAuthority.isValid:Boolean | Единственное разрешённое instance чтение; thread-safe, без callback/IO/перевооружения. |

Companion get(context) — **исключённый accessor**, не instance action и не source
registration: сохраняет прежнюю singleton lookup/initialization семантику, не
создаёт Session/owner/IO и не снимает sweepFault. Проверка constructor/get source
обязательна: если обнаружено изменение с IO, этот пункт возвращается на принятие.
Любой subsequent instance call полученного coordinator подчиняется таблице.
Не вводить main-only requires для get, нарушающий прежних callers. Nonpublic
constructor не является обходом, новая регистрация/смена singleton запрещена.

### Внешняя операция, sweep которой завершился отказом

Любой callback Throwable либо sweepFault: продолжить каждый remaining callback
ровно один раз; все leases остаются false, callback refs retire; исходная операция
**не выполняется**. До возврата coordinator ставит sticky RestartRequired,
стирает непринятый incoming/pending secret и запрашивает только прежнюю scoped
отмену существующего search owner; store/transport/closer handles не освобождаются
преждевременно. Никакого нового worker/IO/session/token/offer. Старый cleanup
barrier сохраняется до подтверждённого worker/closer exit. Новое состояние видно
после выхода из sweep как Core.State.RestartRequired/Core.Code.RestartRequired.

Внешний caller получает SourceAuthorityException(REVOCATION_FAILED) независимо
от обычного return type (Unit/Boolean/nullable/nonnullable). Bool false не скрывает
эту ошибку; raw exception callback не возвращается. В частности outer attach
не создаёт/не возвращает активную или sentinel Session. Старый UI owner не даёт
новых действий; его listener может получить terminal RestartRequired только
после sweep, обычным publish, без нового источника. Попытка повторного действия
не сбрасывает sticky состояние. Вне нового sourceFault пути существующая blocked/stale семантика методов
сохраняется. Точные post-sourceFault outcomes заданы ниже, отдельно от legacySticky.

Каждый новый/адаптированный panel/Activity/settings caller обязан catch только
SourceAuthorityException, синхронно очистить local source/offer/private context и
показать локальный typed RestartRequired. Failed attach оставляет local session
null; не заменять его фиктивным owner и не повторять attach автоматически.
Обработка не обращается к coordinator внутри revoke callback. После unwind разрешения определяются отдельной post-sourceFault матрицей ниже;
не новый request/мутация. Существующие
пользовательские consent/права не ослабляются. Реализация должна включить handlers
в WebSearchSettingsActivity/observeStatus unsubscribe callers, а не только panel.

### После unwind: sourceFault отдельно от legacySticky

Отдельный process-instance sourceFault latch ставится **только** при failed новом
revocation sweep (callback Throwable или caught/uncaught reentrant attempt).
Он не ставится при прежних73 transport/store/core ошибках, timeout, обычном busy,
stale action, invalid key без failed sweep или legacy sticky RestartRequired.
SourceFault монотонен до нового процесса, без нового UI reset. Прежний sticky
RestartRequired остаётся видимым typed исходом; внутренний sourceFault различает
только разрешения новой fault-ветки. Не усиливать old requires и не переносить
новый postfault запрет на обычные legacySticky paths.

После полного unwind при sourceFault=true и отсутствии нового active sweep:

| Entry | Точный post-sourceFault outcome |
| --- | --- |
| state():ViewState | Возвращает State.RestartRequired и фактический busy прежних cleanup owners. |
| settingsStatus():SettingsStatus | Возвращает прежние configured/revision, фактический busy и Code.RestartRequired; без IO. |
| observeStatus(listener):()->Unit | Throw SourceAuthorityException(REVOCATION_FAILED), без регистрации/callback. |
| Уже выданная unsubscribe closure | Обычное удаление только своей регистрации, Unit, без callback/sweep/IO. |
| attach(listener):Session | Throw REVOCATION_FAILED, без нового Session/owner/listener. |
| detach(session):Unit | Только scoped detach текущего старого owner и прежняя cleanup cancellation; stale harmless Unit. Нет нового owner/worker/IO. |
| cancel(session):Unit | Только scoped отмена старого owner; stale harmless Unit. Прежний barrier не освобождается досрочно. |
| edit/review/confirm:Unit | Throw REVOCATION_FAILED, без изменения Draft/token/request. |
| sourceUri(session,item):String? | null, без browser authority. |
| replaceKey(value):Boolean | Wipe incoming value, затем throw REVOCATION_FAILED, без validation/storageError/IO. Это только sourceFault ветка; прежний validation-before-admission вне неё сохраняется. |
| deleteKey():Boolean | Throw REVOCATION_FAILED, без IO. |
| registerSourceAuthority(...):SourceAuthority? | null, без lease/callback registration. |
| unregisterSourceAuthority(authority):Unit | Только retire/remove своего уже false lease, без callback; stale/foreign harmless Unit. |
| SourceAuthority.isValid | Обычное thread-safe false для отозванных leases. |
| Companion get(context) | Прежний исключённый accessor, не снимает sourceFault; instance calls следуют этой таблице. |

При sourceFault=false прежние методы73 сохраняют свою blocked/stale/invalid-key
семантику **включая legacySticky**: например attach может вернуть прежнюю inactive
Session и observeStatus — зарегистрировать observer как прежде. Это не меняется
общим запретом sourceFault и не называется новым разрешением source authority.
Новая registration всё равно требует settled current Results без error/sticky.

### Posted pump/recheck: закрытая граница исключения

Для direct public operation, инициировавшей failed sweep, после полного fail-closed
cleanup/callback sweep caller получает REVOCATION_FAILED как указано выше.
Для существующих internal Handler posted pump.run/recheck/advance delivery этот
же outcome **содержится внутри scheduled entry boundary**: catch только
SourceAuthorityException, закончить установку sourceFault/typed terminal state,
запросить только прежний scoped cancel/cleanup и terminal publish, затем return
из Runnable. Нельзя выпускать новый exception в Looper, повторять исходное
событие, создавать owner/request/мутацию/IO или подменять отказ успехом.

Terminal publish после sweep передаёт имеющимся listeners RestartRequired;
не создаёт новых subscriptions. Каждая имеющаяся terminal delivery вызывается
не более одного раза для данного перехода, вне coordinator locks. Exception от
такого terminal listener содержится в этой новой terminal boundary (без private
Throwable в UI/log), ошибочный listener снимается; остальные существующие
listeners получают свой terminal исход. Не запускать новый sweep/IO из обработки
ошибки terminal delivery. Не менять обычный publish/legacy callbacks вне нового
sourceFault пути. Уже scheduled обычные сообщения при sourceFault выполняют лишь
только cleanup/status задачи, без нового source/IO; разрешён существующий bounded
pump наблюдения фактического завершения owners/closers, а не retry запроса.

Независимый план проверяет обе границы в UV-02. Если конкретная internal fault
ветка недостижима на текущем API, предоставляется точный source-proof call chain;
это не выдуманный runtime PASS. Синтетически доступный scheduled путь проверяется
существующими seams, без production hook/нового native эксперимента. Все active
sweep calls имеют приоритет REENTRANT_ACCESS из предыдущей матрицы; эта секция
не допускает обхода через postfault getter/cleanup во время sweep.

Никакие private callbacks не вызываются под coordinator locks. Sweep и UI — main;
audio worker читает только cached access && lease.isValid, не Views/coordinator.
Новые coordinator monitors, удерживаемые во время callbacks, не разрешены.

### Порядок invalid key и busy: сохранить actual73

Reentrant-entry guard и wipe/throw из таблицы имеют первый приоритет. В обычном
replaceKey **валидация до mutate admission**, как actual73: invalid length/ASCII
стирает value, устанавливает storageError, publish и возвращает false без store IO.
Нельзя заменить её новым busy-first guard, оставляющим старый источник доступным.
Если invalid key реально инвалидирует live Sources, sweep происходит до установки
storageError/publish. Если coordinator уже busy/error/sticky и свежих Sources нет,
повторного/пустого revocation sweep и extra callback нет; storageError по-прежнему
устанавливается, false возвращается. При sticky сохраняется RestartRequired как
видимый приоритет. Если invalidating sweep отказал — общий REVOCATION_FAILED путь,
не обычный false. Busy не создаёт исключения сам по себе.

Для **валидного** key сохраняется существующий mutate guard:
blocked || storeWork!=null || pendingMutation!=null || credential==null даёт
wipe+false без отзыва свежих leases/нового IO. Search running отдельно не равен
этому guard: допустимая прежняя pending mutation сначала отзывает Sources,
запрашивает отмену search и ждёт прежний barrier до store IO. Сводный busy() не
подменяет mutate admission. Delete следует этому же прежнему mutate guard.
Accepted edit/cancel/detach/attach используют прежний owner/eligibility; stale/no-op
не дают sweep. Во всех случаях fresh-source registration невозможна при busy/
error/sticky, поэтому invalid+busy не требует лишних отзывов уже false lease.

Новый план обязан проверить каждую строку матрицы, outer attach failure, caught
reentry, invalid+busy/sticky/idle с проверкой trace/count/секретов и обоих host.
Тестировщик не выбирает return semantics. Это обязательные UV-02 проверки,
не новый runtime PASS и не разрешение к реализации.

## Lifecycle и совместимость89

Route switch/cancel/new capture, Stop/Back, actual pause/focus loss, lock,
permission loss и source/credential change отзывают search/speech authority до
передачи управления. Во время FullSpeechConfirmation selector/import/Review/
Confirm/edit/settings/browser/source-selection/capture проверяют modal guard в
обработчике, включая retained callbacks. Нет pending switch/import/capture retry.
Новый capture не начинается до search barrier cleanup; unknown даёт запрет.

Существующий canSelectRoute89 учитывает только прежние ресурсы. Интеграционный
packet обязан добавить в него settled search barrier и отменить current web
source в старом generation до разрешённой замены controller. Это не меняет
same-mode no-op, current-route MEMORY/QUESTION pressure matrix, always-secure,
no-private-state и scoped Stop89. Busy/quarantine не сбрасываются. Manual73
возвращается в пустой Draft по своему lifecycle; voice resume ничего не импортирует.

## Файлы и минимальные пакеты после precode

Все пути ниже относительно app/src/main/java/com/samantha/assistant, кроме core.

| Пакет/единственный владелец | Разрешённая область и зависимости |
| --- | --- |
| A: authority developer | WebSearchCoordinator.kt и новые узкие authority tests; typed SourceAuthority/revocation всех entry points. Не менять store/transport/core68/worker-exit semantics. Первый обязательный barrier для speech. |
| B: panel developer | Новый WebSearchPanel.kt и refactor WebSearchActivity.kt/WebSearchSettingsActivity.kt, соответствующие новые tests и typed-fault handlers. Сохраняет manual IDs/поля/consent/browser/privacy; использует A API после принятого интерфейса. Пока A не принят, не подключает voice speech. |
| C: core developer | core WebSearchNarration.kt и новые независимые literal tests по точному S78 шаблону/Unicode/caps/redacted types. Никаких Android/IO/LLM/notes/полномочий. Независим от A/B на уже имеющемся WebSearchResult. |
| D: voice integrator | VoiceInputActivity.kt, VoiceMemoryActions.kt, новые VoiceSearchActions.kt/WebSearchSpeechBinding.kt, выделенные resource IDs/strings и voice tests. Владеет generation/маршрутом/Stop89; зависит от принятого A+B+C. FullSpeechControls49 повторно используется без ослабления guards. |

A/B/C могут работать в отдельных worktrees параллельно только после принятого
точного общего интерфейса и плана; общие файлы/resource ownership не пересекаются.
D и финальный сквозной runtime идут после их интеграции. Все результаты проходят
independent tester/reviewer одного exact SHA, а не самоприёмку авторов.

## AC дельты для нового независимого P78

| AC | Результат и доказательство |
| --- | --- |
| UV-01 | MEMORY currentSearchWeb→explicit import→Draft→Review→Confirm даёт один request; до Confirm0, без ключа0, stale/double/Unknown/Qwen0. Actual coordinator+synthetic ASR fixtures, identity/generation counters. |
| UV-02 | Каждый public coordinator entry point покрыт eligibility/reentrancy/invalidation матрицей; cross-host valid/invalid key mutation отзывает все leases до IO. Callback throw/caught-reentrant fail closed, remainingcallbacks once, no newIO, secrets wiped. Event-order tests actual coordinator, не post-observer mocks. |
| UV-03 | Current exact item ordinal1..5 даёт bounded literal source narration по S78, Unicode/URL/пустота проверяются. До fresh speech Confirm factory0, cancel0, confirm exact text1. Core literals + real49 controls/fake driver. |
| UV-04 | Source/generation/key/route/lifecycle/access/modal change и late callback не показывают/не говорят старый текст. Busy search cleanup запрещает switch/capture без pending retry; unknown sticky запрет. Runtime retained-Views, held-worker/cancel/ack, actual-send lease checks. |
| UV-05 | Все typed73 errors/empty/noSafe/offline/quota/timeout/redirect/malformed безопасны без paid fallback/retry. Максимум5safe sources. Controlled HTTP/transport/parser fixtures без live ключа. |
| UV-06 | Manual73 и оба89 маршрута/IDs/private-state/pressure/Stop/PNG guards сохранены; fontScale2/IME/48dp и source/consent UI доступны. Source audit и полный unchanged regression suite exact candidate; ни новый bypass, ни assertions weakening не разрешены. |
| UV-07 | Фактические accepted merge73/89 проверены до developer grant; полный local/ownCI, release audit, rawXML/PNG и независимое exactSHA review до merge78. Source-only312/0 сведения не заменяют эти этапы. |

## Что остаётся открытым

Phone-only, no own server, free quota/no charges неизменны. Billing/key/free-only
provider evidence UNKNOWN, live request отдельно BLOCKED до разрешённого setup.
Нет provider switch, нового сервера, paid fallback или тарифа. Controlled software
приёмка не требует закрытия59; failed mandatory CI всё равно сохраняется и блокирует
приёмку exact candidate. Не повторять неизменённый run ради GREEN.

Qwen grounded summary остаётся отдельной обязательной подзадачей MVP-03: literal
фрагмент не является сводкой/фактчекингом. #83 background wake, реальные native
двигатели/ASUS/гарнитура/ресурсы и весь MVP остаются OPEN. Никаких новых native
экспериментов; стандартные обязательные existing suite сохраняются.
Следующий шаг — root подтверждает архитектурные интерфейсы, отдельный tester
обновляет P78 по S78+этой дельте, reviewer принимает pins. Откат future slice —
обычный revert без удаления заметок/моделей/ключа/исторических отказов.

## Состояние передачи 0.4

Root сообщил о фактическом merge73 в main; postmerge main CI ещё pending.
Эта передача не объявляет его PASS: source baseline этого документа остаётся
exact c8044048 выше. Полный merge SHA и результат проверок фиксирует интегратор
перед новым precode acceptance. Новые typed semantics и исправленный P78 pin
требуют нового независимого плана/ревью. Кода в этом документном worktree нет.
