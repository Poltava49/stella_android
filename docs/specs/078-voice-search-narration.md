# Голосовой поиск и чтение выбранного результата: #78

## Назначение и версии

S78 0.2. **DRAFT; зависимый код не разрешён**.
Задача: [#78](https://github.com/Poltava49/stella_android/issues/78), родитель #51.
База документов: `34d4f6ee94234b6cdea6e8954c72d86a210dd694`.
Писатель next_voice_slice_spec; архитектор/интегратор root; тестировщик voice_search_test_plan; ревьюер voice_search_precode_review.
Разработчики: root, narration_core_developer, voice_search_android_developer, speech_source_developer.
Зависимость #73/PR77 не принята; S78/P78 не приняты. Разрешены только документы.
Основа — [шаблон](../spec-template.md), [передача](../../agents/templates/handoff.md).
Точные hashes связываются внешним precode-решением, без самоприёмки.

## Цель и границы

Локальная команда → явный импорт текущего аргумента → редактируемый Draft → отдельный Review/Confirm Brave → выбор результата → отдельное согласие #49 → чтение фрагмента через гарнитуру.
Один существующий VoiceInputActivity/Window. Это не Qwen-сводка/полная страница/фактчекинг; grounded summary остаётся обязательной следующей подзадачей MVP-03.
Нет wake/lock/background/hands-free, auto-search/auto-TTS, page fetch, LLM tool calling, новых моделей/deps/CI/privileges. Модели/provider/guards прежние, hardware OPEN.

## Контракт

### Один host и существующие владельцы

Обычный command mode VoiceInputActivity, не режим локального вопроса Qwen. Прежние ASR pipeline, permission/unlocked/headset/admission/model/cleanup проверки сохраняются. SearchWeb — предложение без права исполнения; память/Stop/Unknown/Invalid и локальный вопрос сохраняют поведение.
Ручной экран #73 и voice host используют общий WebSearchPanel, выделенный из UI #73, над тем же WebSearchCoordinator.get(applicationContext). Нет нового Activity, Intent payload, exported component, transport/worker/process singleton. Keystore/HTTPS/parser/core68/barrier повторно не реализуются. UI/session — main; network/Keystore/file IO — вне main.
FullSpeechControls/Confirmation/Coordinator применяются повторно. SpeechMessage.Saved/SearchCount не расширяется произвольным текстом.
ASR resource/finally cleanup и lease release предшествуют импорту/TTS. DictationCoordinator использует долгоживущий executor: окончания его Thread не требуется. Проверяются settled native/capture owners, прежние isBusy/Audio/Inference ownership/quarantine и controlled resource/barrier evidence, без нового ASR thread seam.
Новый capture сначала отзывает search/speech authority, затем возможен лишь при свободных owners и search barrier. Busy/unknown не ставит capture в очередь. Существующий authorized использует active(onStart/onStop) и недостаточен: новая ветвь дополнительно требует resumed+focused и явный отзыв на actual onPause.

### Явный импорт

showProposal передаёт VoiceSearchActions текущее завершённое DictationSession-предложение обычного режима, если повторный CommandParser.parse(finalText) вернул SearchWeb. Показываются команда, аргумент и «Подготовить поиск». Передача предложения не делает HTTP; до отдельного действия EditText поиска не получает ASR-текст.
Одна непрозрачная import identity связывает host/session/аргумент. На действии проверяются current owner/canPresent; resumed+focused/unlocked и прежние voice permissions/авторизация; отсутствие quarantine/неизвестной cleanup; свободные owners/search barrier; повторная WebSearchQuery validation. Supplied boolean не заменяет эти факты.
VoiceSearchImportError: STALE_SOURCE, ACCESS_LOST, CLEANUP_UNKNOWN, BUSY, INVALID_QUERY. При нескольких причинах приоритет в этом порядке. Отказ не копирует запрос и не вызывает HTTP/TTS. BUSY допускает новый явный клик ещё текущего непринятого предложения после освобождения, без отложенного импорта.
Успех потребляет identity до копирования в видимый Draft в одном main-событии без yield. Двойной клик/старая кнопка не импортируют повторно. Временная ссылка на аргумент удаляется; consumed owner не становится новым предложением при stale callback.
CommandParser сохраняет аргумент≤256 UTF-16 units. Импорт дополнительно сохраняет WebSearchQuery: trim по Char.isWhitespace,1..256 UTF-16 units,≤1024 UTF-8 bytes,≤75 слов, без Cc/unpaired surrogate. Это не code points. Ручная правка Draft проходит WebSearchQuery, не повторный разбор command prefix. ASR/CommandParser ради #78 не расширяются.
«Проверить запрос» открывает Review с точным нормализованным текстом, Brave и прежним предупреждением об отправке/квоте. Только отдельное Confirm даёт один HTTP и текущую credential revision. ASR/импорт/набор текста/выбор гарнитуры/настройка ключа сами не дают HTTP. Без ключа — SetupRequired без HTTP. Не отправляются transcript prefix/PCM/заметки/модельный ответ/context.

### Free-only и внешний сервис
Решение владельца 2026-12-28: бесплатный лимит сервиса, без списаний; no paid overage/top-up/auto-reload/paid fallback.
Account/key/billing UNKNOWN, live BLOCKED; нужны отдельные provider-side free-only evidence, не appcounter/checkbox. Controlled tests без реального ключа.
По [официальной FAQ Brave](https://api-dashboard.search.brave.com/documentation/resources/help-feedback), prepaid допускает prepay0 с free credits, auto-reload покупает credits, postpaid допускает оплату сверх бесплатного лимита; usage limit включает free credits.
Предпосылка live — prepaid без купленного баланса, prepay0, auto-reloadOFF и серверный limit, исключающий платное использование. Верификация карты может включать временный hold0/1USD; это отдельный ручной шаг, этим заданием не разрешён.
FAQ проверена 2026-12-28; конкретный аккаунт не проверен. Перед live настройки сверяются заново. Исчерпание лимита останавливает попытку с типизированным исходом #73, без автоматического retry. #78 не добавляет billing API и не переписывает #73 adapter. Если для enforceable billing guard понадобится код, его контракт принимается отдельно. Search response не доказывает тариф/отсутствие списаний.

### Общий search UI: app-интерфейсы

Все методы panel/actions ниже — main-only. Это будущие интерфейсы, не уже существующий код.

| API | Семантика |
| --- | --- |
| `WebSearchPanel(activity:Activity, layout:LinearLayout, coordinator:WebSearchCoordinator, hasAccess:()->Boolean, onChanged:(WebSearchCoordinator.ViewState)->Unit, onReadSource:((WebSearchPanel.Source)->Unit)?, onSourceRevoked:(()->Unit)?=null)` | Internal UI-компонент без нового manager/worker/transport. Constructor не делает HTTP и не принимает внешние query/consent. onSourceRevoked — синхронное local-only pre-revocation notification; manual host может оставить null, voice host связывает с binding.onSourceRevoked. У ручного host hasAccess сохраняет #73; у voice host проверяет новый доступ без ослабления ASR guards. |
| `onResume()` / `onPause()` | Resume отмечает host доступным, не восстанавливает private state. Pause сначала отзывает Source, затем detach/очистка. Ручной host после resume явно вызывает openDraft с пустой строкой. |
| `openDraft(value:String):Boolean` | Только доступный host без speech modal и занятого search barrier. False — без импорта. True — новая session, отзыв прежнего Source, видимый локальный Draft value. Не вызывает edit/review/confirm автоматически. Async credential status может сделать UI busy, но не даёт HTTP/consent. |
| `cancelAndClear()` / `val busy:Boolean` | Clear сперва отзывает Source/уведомляет binding, затем cancel/detach/очистка. Реальный barrier не снимается. Busy берётся из singleton coordinator. |
| `isCurrent(source:Source):Boolean` | Main-only проверка всех привязок ниже; audio worker не вызывает её. |
| `VoiceSearchActions.present(source:DictationSession, finalText:String)` / `hasPresented(source):Boolean` | Одно current proposal с повторным parser; без HTTP/TTS. Consumed owner не переоткрывается stale callback. |
| `importCurrent():VoiceSearchImportResult` | Только кнопка импорта. Imported либо Rejected(VoiceSearchImportError), redacted toString; проверки/consume-before-copy выше. |
| `VoiceSearchActions.onResume/onPause/onFocusChanged/clear` | Передаёт lifecycle panel/binding. Clear отзывает import/search/speech authority до async cleanup. Focus loss отзывает voice-derived путь. Ручной #73 не получает voice-permission требований. |

Source — непрозрачный immutable app-объект с закрытым для внешних вызывающих конструктором, redacted toString, без Parcelable/Serializable/Intent/Bundle. Связывает panel instance, точную Session, identity текущего Core.State.Results, identity выбранного item, ordinal1..5, credential revision и непрозрачную UI generation. Это не новый токен core68/search permission.
isCurrent требует доступный host, source.authority.isValid, текущую panel/session, тот же Results-объект, items[ordinal-1]===item, неизменную revision, отсутствие busy/error/sticky и повторный coordinator.sourceUri(session,item) с тем же safe URI. Равный текст/URL не заменяет identity.
До local смены session/источника panel синхронно отзывает Source и уведомляет binding. Для coordinator state/ключа применяется обязательный pre-revocation контракт ниже; post-change onChanged лишь обновляет UI. На source click проверка повторяется. Старые кнопки не хранят saved permission. Browser dispatch сохраняет URI recheck и точный ACTION_VIEW/BROWSABLE без private extras/grants #73. Ни Results, ни выбор записи не запускают речь.
Все panel actions (Review/Confirm/edit/settings/browser/source-selection/new query), import и capture проверяют FullSpeechConfirmation.blocksUserActions на actual action boundary, включая retained programmatic callbacks. Одного overlay interception недостаточно. Во время speech modal они ничего не выполняют и не откладываются; modal Confirm/Cancel/Stop следуют #49.

### Main-only отзыв search-derived authority (дельта 0.2)

Одного post-change `onChanged` недостаточно: в #73 `mutate` может запустить store worker до publish. Ни onChanged, ни polling не служат pre-revocation barrier. Будущая #78 меняет только узкую main-only delivery в существующем WebSearchCoordinator; core68, store/transport, настоящие worker/closer exits и singleton остаются прежними. **DRAFT: точный контракт требует независимого precode review.**

```kotlin
// Members of existing WebSearchCoordinator; main-only except the validity getter.
fun registerSourceAuthority(
    session: Session,
    item: WebSearchResult,
    onRevoked: () -> Unit,
): SourceAuthority?
fun unregisterSourceAuthority(authority: SourceAuthority)
class SourceAuthority /* opaque coordinator-owned constructor */ {
    val isValid: Boolean // thread-safe, monotonic true -> false
}
```

Registration не делает IO/HTTP/TTS и не меняет current session. Она выдаёт новый initial-valid lease только для текущих settled Results, exact session/item identity, unchanged credential revision и отсутствия busy/error/sticky. Скрытая привязка включает issuing coordinator, Session, Results identity, item и revision; произвольный boolean/равный URL их не заменяет. Иначе null без изменения свежих leases. Lease не имеет public constructor/arm/revalidate, redacted toString и не сериализуется. Он не даёт search/TTS consent. Unregister сперва делает только переданный собственный lease false, затем снимает его callback; callback не вызывает. Повторный/stale unregister и чужой lease не затрагивают свежий lease/session. Binding сам синхронно очищает свой cache/offer перед unregister; забытый unregister не восстанавливает authority.

Принятая invalidating operation выполняется в следующем main-порядке без yield:

1. Проверить current owner и eligibility, включая прежние busy/blocked/status guards; stale либо действительно не меняющее authority действие завершается без notification. Эти проверки не запускают IO.
2. Снять и retire/remove набор затронутых live registrations (callback references сохраняются только до конца sweep). Сначала сделать **все** их `isValid=false` с видимостью audio worker, до первого callback; lease больше никогда не становится true.
3. Попытаться вызвать **каждый** callback этого набора ровно один раз, даже если предыдущий бросил Throwable. Panel callback очищает local Source и вызывает onSourceRevoked; binding.onSourceRevoked синхронно делает cache=false, отзывает selected identity и вызывает controls.clear; не обращается повторно к этому WebSearchCoordinator. Отдельный speech coordinator остаётся прежним.
4. Только если весь sweep успешен, выполнить original mutation/state effects. Для valid replaceKey/deleteKey это обязательно **до** `apply(Credentials)`, `pendingMutation`, `advance`, startStore/thread.start и фактического store.replace/delete. Затем прежний publish сообщает новый UI state; publish не заменяет шаги2–3.

Callback failure либо попытка reentrant coordinator call отвергает исходную операцию и переводит coordinator в прежний sticky RestartRequired fail-closed путь: leases false, нет нового search/store IO, нового owner/offer/dispatch. Все remaining callbacks всё равно пробуются; error не содержит private текст/ключ/raw Throwable. Прежние активные owners допускают только cancellation/cleanup через существующий barrier, не новый worker или снятие quarantine. Входной CharArray replaceKey очищается и при этом отказе до принятия, включая отвергнутый reentrant replaceKey; не остаётся в pendingMutation. Ошибку нельзя подавить внутри callback: reentrant attempt запоминает failure независимо от перехвата exception. Во время sweep запрещены все публичные вызовы этого search coordinator, включая attach/detach/registration/unregistration/getters; разрешено лишь чтение уже выданного lease.isValid. Повторный callback/рекурсивный sweep не создаётся.

Scope invalidation: accepted edit/cancel/detach/новый attach/session, credential replace/delete из **любого** host/settings entry, invalid replaceKey, меняющий storageError, и реальные state/revision/error/sticky изменения, делающие текущие Results/source недействительными. Accepted credential mutation отзывает все live registrations coordinator, даже если действие пришло не через panel голосового host. Invalid replaceKey — error transition, не no-op; secret очищается до возврата. Failed busy/blocked credential admission, stale session action, неeligible Review/Confirm, read-only state/sourceUri/status/observer вызовы, успешная registration и idle Tick без изменения authority не отзывают свежий источник. Обычный poll/publish сам по себе не уведомляет. Для внутренней фактической ошибки Tick/advance отзыв выполняется до обработки effects/публикации нового состояния; нового core68 transition API нет.

Panel регистрирует lease при выдаче Source, хранит связь и передаёт binding readonly authority; при невозможности registration Source/offer не создаётся. До local source/lifecycle/edit/newcapture изменения panel/binding также делают прежний синхронный local revoke, а затем unregister. `additionalAccess` читает **только** thread-safe `(binding cached access && selected SourceAuthority.isValid)`: никаких Views/coordinator calls/IO. Поэтому даже throw первого callback не оставляет истинный actual-send gate у следующих bindings. Local cache=false перед IO подтверждается отдельно успешным callback sweep; failure path не запускает IO. Возврат в UI никогда не переармирует старый lease, resume требует нового явного source selection.

### Pure core narration

```kotlin
object WebSearchNarration {
    const val MAX_UTF16_UNITS = 2048
    const val MAX_UTF8_BYTES = 8192
    fun prepare(ordinal: Int, result: WebSearchResult): WebSearchNarrationPreparation
}
sealed interface WebSearchNarrationPreparation {
    class Ready(val text: String) : WebSearchNarrationPreparation
    class Rejected(val error: WebSearchNarrationError) : WebSearchNarrationPreparation
}
enum class WebSearchNarrationError { INVALID_SOURCE, INVALID_TEXT, TEXT_LIMIT }
```

Это объявления контракта, не реализация. Ready/Rejected имеют redacted toString, не data-class вывод private текста. Нет Android/IO/LLM/notes/callback/полномочий исполнения.
Порядок: ordinal вне1..5 либо повторная WebSearchUri validation не вернула точно тот же ascii URL→INVALID_SOURCE; title либо присутствующий description blank/whitespace-only/Cc/unpaired UTF-16 surrogate→INVALID_TEXT; затем составление/caps. WebSearchResult сам не гарантирует Unicode полей, поэтому prepare проверяет их. Trim/HTML decode/перефразирование запрещены. Description null допустима.
Host — URI(result.url).host.lowercase(Locale.ROOT) после safe URI проверки, без порта/DNS lookup.
Точный шаблон, без кавычек, перевода строки и дополнительного suffix:

```text
Фрагмент источника {ordinal}. {host}. {title}. {body}
```

Body — description без изменений либо точное `Описание не предоставлено.` при null. Разделитель ровно `. `; исходная пунктуация сохраняется, в том числе повторная точка. Full URL остаётся на экране. Инструкции/HTML — буквальный недоверенный текст без выполнения; SSML/Spanned не создаются. При одинаковом вводе строка одинакова.
После strict Unicode validation cap2048 UTF-16 units и8192 UTF-8 bytes включительно; превышение любого→TEXT_LIMIT, без truncation/частичного offer. Дополнительно применяется неизменный FullSpeechPolicy, включая512 units на часть и runtime cap TTS #49.
Для текущего validated result title300/description1000/host≤253 максимальный composite — **1579 UTF-16 units /4196 UTF-8 bytes**. Caps2048/8192 защитные и пока недостижимы через valid Source. Нельзя подделывать private constructor, расширять API plain fields или выдумывать runtime PASS на8192/8193. Проверяются actual maximum fields/exact strings/Unicode, независимый расчёт верхнего предела и source review defensive cap checks. Изменение field caps требует пересмотра контракта до кода. Недостижимый TEXT_LIMIT не объявляется исполненным runtime-кейсом.

### Speech binding и native boundary

Source предоставляет binding только read-only item:WebSearchResult, ordinal:Int, generation:Any, authority:WebSearchCoordinator.SourceAuthority; остальные owner/state/revision проверки остаются в panel.isCurrent. Поля не дают сами по себе authority.
Тонкий internal WebSearchSpeechBinding(activity,layout,panel) использует один неизменный FullSpeechControls(activity,layout,sourceKind=web-search-result,additionalAccess).
API: select(source:WebSearchPanel.Source):WebSearchNarrationError?, onSourceRevoked(), onSearchChanged(), onResume(), onPause(), onFocusChanged(Boolean), clear(). Все методы main-only. onSourceRevoked только очищает cache/identity/offer и не вызывает panel/coordinator, в том числе unregister/isCurrent; обычный post-change onSearchChanged сохраняет проверки. Select сначала отзывает прежний binding/offer (также при невалидном новом выборе), затем возвращает null только после current Source/Ready narration; stale→INVALID_SOURCE. Оно вызывает только controls.offer(source.generation,text), не start/lease/factory/send. Invalid narration оставляет визуальную выдачу, показывает локальный отказ и не создаёт offer.
Binding хранит selected identity и публикует отдельный thread-safe cached access flag и safely-published selected authority reference. До cache=true ссылка уже указывает на lease именно выбранного Source; при revoke cache=false предшествует очистке ссылки. При отзыве flag становится false до controls.clear и последующих действий. additionalAccess читает только cache и coordinator-owned SourceAuthority.isValid по контракту выше: никаких Views/panel/coordinator/Binder/IO на audio worker. Main разрешает cache только после panel.isCurrent и реальных host/owner/revision проверок; неизвестный доступ=false.
Смена state/source/revision, edit/import/new capture/session, Stop/pause/focus/access loss синхронно отзывает identity; 100ms polling не заменяет отзыв. Resume не восстанавливает offer, нужен новый явный выбор текущей записи.
После выбора пользователь отдельно выбирает гарнитуру, нажимает «Прочитать» и видит прежнюю same-window панель #49 о передаче текста системному TTS/возможности сети движка и утечки маршрута. Только отдельный positive после свежих guards создаёт speech lease/factory/send. Brave consent не даёт TTS consent и наоборот. Новый headset отменяет прежнее согласие/чтение.
На actual-send каждой части повторяются прежние voice/catalog/route/cached source checks; route refusal не даёт fallback на телефон. Нет речи для Draft/Review/Searching/Stopping/Error/Empty/NoSafe/Cancelled или partial provider result. Ошибки/raw provider payload не озвучиваются. «Текст готов» не означает «произнесено»: completion подтверждается прежними driver callbacks.

### Отмена, ошибки, сроки и приватность

HTTP/parse/status ошибки остаются закрытыми кодами #73; quota refusal останавливает без retry/платного fallback, неизвестный тариф не объявляется free. Search response не доказывает billing. Ошибки TTS/голоса/route/focus/access/cleanup остаются #49. UI даёт локальное действие: исправить Draft/настроить ключ/выбрать гарнитуру/новое согласие/Stop либо restart при sticky unknown; без raw exception/key/private text в диагностике. Нового фонового recovery/retry нет.
Search сохраняет20s total/connect-read≤5s/cleanup5s #73; ASR route5s/capture20s/decode30s; #49 init5s/route5s/chunk60s/whole1200s/cleanup5s. На deadline событие уже просрочено. Приоритет сроков/actual worker-closer exits/quarantine прежний.
Глобальный Stop голосового пути синхронно отзывает import/Review/Source/speech consent и очищает panel, затем просит owners очиститься. Существующий Stop внутри FullSpeechControls сохраняет #49: отменяет текущую речь/согласие, но актуальная визуальная запись может остаться для нового ручного выбора/свежего согласия. Старое execution permission не сохраняется; автоматического resume нет. Review Back→пустой Draft без отправки. Back вне Review/modal завершает host и отменяет путь. Back в #49 modal отменяет только одноразовое TTS consent; повтор требует нового согласия.
Actual onPause/onStop/recreate/restart/lock/permission/headset/focus loss voice host очищают private путь без autoresume. Modern Back callbacks регистрируются/снимаются штатно; manifest flags прежние. Не требуется ловить искусственный промежуточный Stopping в UI: проверяются немедленный отзыв полномочий и корректный конечный исход после фактического завершения owners.
FLAG_SECURE ставится до private voice/search UI также в debug. Saved state/Intent/preferences/ViewModel/logs/backup не содержат transcript/query/result/key/narration/consent. Новые private fields отключают saving/autofill/suggestions/personalized learning. На pause очищаются Views/ссылки/callbacks. Mutable buffers очищаются по прежним правилам; forensic wipe Java String/native/клавиатуры не обещается. Файлы/aliases памяти, credential storage #73 и модели не мигрируют.

## Критерии приёмки

Все AC OPEN/NOT_CHECKED; точный независимый P78 готовится отдельно. Обязательные программные AC не подменяют отдельный operational account prerequisite до live и hardware acceptance.

| ID | Проверяемый результат | Обязательное доказательство |
| --- | --- | --- |
| AC-01 | Current завершённый SearchWeb по явному импорту, затем свежий Review/Confirm даёт один HTTP. | Parser/query+actual VoiceInput/panel/coordinator; before-import/edit/Review network0; double import/held callbacks/stale/new owners и exact confirmed query. |
| AC-02 | Реальная ASR cleanup и owners/barriers исключают overlap/capture retry после busy/unknown. | Production coordinators с controlled decoder/audio/closer; cleanup/release/import/speech порядок, quarantine/late owner/старые admission guards. Licensed native gates сохранены, без новых ASR экспериментов/требования Thread.TERMINATED executor. |
| AC-03 | Все #73 ошибки/Empty/NoSafe/cancel/key mutation дают безопасный local outcome, без stale narration/auto-retry/paid fallback. | Typed outcomes/dispatch counters/pre-postdispatch cancel/revision/stale completion; actual replace/delete entry видит cache=false/lease=false до записи, cross-host/stale/no-op/throw/reentrant fixtures; operational free-only evidence отдельно доlive, без appcounter billing-verification claim. |
| AC-04 | Только selected current item даёт exact bounded narration с явным источником/strict Unicode. | Literal core ordinal/URI/host/title/description-null/blank/Cc/surrogates/redaction, maximum composite и независимое доказательство1579/4196; no page/LLM/HTML execution/truncation. |
| AC-05 | До отдельного TTS Confirm нет lease/factory/send; каждое чтение связано с current Source/voice/headset. | Actual Controls/Confirmation+controlled driver; retained modal callbacks/source/key/headset mutation/actual-send guards, no work beforeconsent, main-revoke→cachedworker gate. |
| AC-06 | Stop/Back/pause/recreate/lock/permission/focus/route loss немедленно отзывают authority; late callbacks не возвращают private UI/речь. | Core+actual API33 lifecycle/modernBack, bounded owners, source-before-clear порядок, Bundle/Intent/secure fields/отдельная compositor protection проверка. Fake/real различаются. |
| AC-07 | Один OS1 host показывает аргумент/Draft/Review/выдачу/выбор/Stop и обе панели согласия при fontScale2/IME. | Actual bounds/scroll/48dp/accessibility tree и личный просмотр native View.draw PNG: voice-search-import.png, voice-search-review.png, voice-search-results.png, voice-search-consent.png. FLAG_SECURE не снимается; compositor отдельно. TalkBack NOT_CHECKED. |
| AC-08 | Ручной #73, память, Qwen voice/text, #49 и guards не регрессировали; принят exact candidate. | Полные локальные проверки последовательно, actual APK/manifest isolation, completed ownCI/raw XML/PNG, independent tester/reviewer exact-SHA receipts/postmerge CI. Нет модели/provider/deps/CI/guard обходов и аппаратного PASS по эмулятору. |

## Независимая проверка и откат

Тестировщик готовит P78; независимый reviewer принимает точные документы/interfaces по [форме](../../agents/templates/review.md). Root отдельно фиксирует exact accepted #73 base до кода. Разработчики работают в отдельных worktree от одной принятой базы; изменённый контракт возвращается на precode review. Авторские тесты не заменяют независимую проверку. Тяжёлые локальные прогоны — по одному; CI/приёмка одного SHA. Hardware/live prerequisites не подменяются controlled tests.
Откат будущего среза — Stop/cleanup и reviewed revert #78, без миграции ключей/памяти/моделей. Manual #73/memory commands/локальный голосовой вопрос/#49 проверяются отдельно. #78 не закрывает #51/#52, grounded Qwen-сводку, hardware или весь MVP-01…08.
