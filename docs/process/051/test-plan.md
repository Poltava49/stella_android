# План независимых проверок #51

## Версия и независимость

- Issue: [#51](https://github.com/Poltava49/stella_android/issues/51).
- Тестировщик: `full_speech_v11_test_planner`, роль process-tester; проверяемую реализацию не пишет.
- Версия P51 1.0; полный коммит и SHA плана выдаются внешней передачей после фиксации.
- Спецификация: [051-web-search.md](../../specs/051-web-search.md), S51 1.1, commit `198486b3a8b20a11cd23f3025fe285e0653d51eb`, SHA-256 `545586903f35f39b9cf9549eed651170a8c20c9828708e009825fbce50cb24ec`.
- Notes: SHA-256 `cb1c434033ecc9406f5b524198c897cc6d8f62fce6a37fb3c9cc9a5f7427f423`, тот же S51.
- Исходная реализация: U49 `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`; план создаётся поверх S51 в отдельном `test/51-web-search` worktree.
- Прочитаны AGENTS.md `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403`, tester INSTRUCTIONS `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353`, TOOLS `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f`, agents/README и канонические test-plan/handoff templates.
- Независимый ревьюер назначается root. Этот документ не принимает себя, не разрешает код и не является TESTING_PASS.

## Матрица проверок до реализации

Все строки НЕ ПРОВЕРЕНО. Команды ниже предназначены для будущего исполнения на точном candidate, сейчас не запускаются.

| AC | Нормальный сценарий и ожидаемый результат | Граница, ошибка или отмена | Команда либо ручные действия | Доказательство и среда |
| --- | --- | --- | --- | --- |
| AC-01 | CASE-001–004: точный query, отдельное одноразовое согласие | InvalidQuery, edit/Back/double tap | JVM + UI Review, capture request count | XML, actual UI и exact body fixtures |
| AC-02 | CASE-005–008: actual отдельный AES-GCM store, revision | Invalid input, corrupt, missing alias, failed IO | Android Keystore + storage fault fixture | XML, redacted storage/backup audit |
| AC-03 | CASE-009–011: production adapter exact POST | Redirect, TLS, unauthorized fields/cache | Controlled HttpsURLConnection + source audit | Exact method/header/body/count predicates |
| AC-04 | CASE-012–016: bounded parser/безопасная выдача | Byte/JSON/URI limits, Empty/NoSafe | JVM tables + actual adapter/parser/UI | Boundary XML, plain-text assertions |
| AC-05 | CASE-017–020: immediate invalidation/один owner | Blocked IO, equal deadline, late finally | Deterministic clock/latches + app worker | Owner/request counters, main-turn UI |
| AC-06 | CASE-021–023: lifecycle/secure UI/browser | Recreate, stopped owner, no handler | ActivityScenario + actual API33 Back/Intent | XML, flag/order/state/closed extras audit |
| AC-07 | CASE-024–025: closed errors/manual retry | Every HTTP/network branch, unknown outcome | Adapter faults + UI errors/log sentinel audit | XML, no secret/query/raw exception leakage |
| AC-08 | CASE-026–028: отдельная навигация/регрессии | Denied audio permissions, largefont/IME | UI + manifest/source + full applicable checks | Own exact CI, old/new IDs, 4 web PNG |

### Команды и нормализуемые evidence IDs

Только существующие `command_id` из tools/process/schema.py: `android_check` = `make android-check` для JVM/core и Android build/lint, `ui_check` = `make ui-check` для A/H instrumentation, `make_check` = `make check`, `manual` для source/merged manifest/APK/visual audit и отдельного явно записанного fresh `./gradlew --no-daemon :core:test --rerun-tasks`. Последний не называется новым registry command_id; raw argv/exit/log/XML архивируются отдельно. При разделении case на unit/UI/manual fixtures сохраняется общий expected, нормализованный case использует автоматизированную проверку с дополнительным manual evidence. Формальные операции не выполняются этим планом.

## Среда, риски и пределы

JVM17/JUnit4.13.2 и JaCoCo branch>=0.70 без снижения порога. Android min33/target36, существующие AndroidX runner/core/UiAutomator/orchestrator pins сохраняются. Mandatory software UI на API33; тесты не требуют ASUS, реальной гарнитуры/звука, live модели или native TTS. Микрофон/Bluetooth/notifications не нужны для поиска. Hardware и live Brave без пользовательского ключа отдельно NOT_CHECKED, не блокируют этот software scope. #49 и main не принимаются данным планом.

Уровни доказательства: **JVM** — input/state/clock tables; **A** — actual Android UI/Keystore/process coordinator; **H** — реальный BraveWebSearchAdapter с controlled HttpsURLConnection/test-only connection factory, не иной fake implementation; **S** — source/DEX/merged manifest audit; **L** — добровольный live smoke отдельно. H проверяет production method/headers/body/limits/close/timeout calls, но fake connection не доказывает live TLS handshake. Системные TLS/hostname defaults и отсутствие TrustManager/HostnameVerifier bypass проверяются S; failures инъецируются H, не именуются live TLS PASS. Production endpoint неизменяем, test wiring не даёт пользователю endpoint/trust bypass. Actual Keystore нельзя заменить fake store для CASE-006. Контролируемые store faults дополняют actual round-trip.

Фикстуры используют только синтетические query/key/results. Outbound/body/secret assertions происходят внутри tests, XML/log/PNG не содержат ключа. Артефакты фиксируют booleans/enums/counts, не private строки/hash/token. Чужой пользовательский key не нужен. Сеть и Keystore/file IO проверяются вне main thread фактическими thread assertions; StrictMode alone не доказывает весь путь.

20s total от consent и 5s cleanup проверяются virtual monotonic clock без sleeps: границы ниже/ровно/выше; controlled latches дают worker/read/parse races. Это product deadlines, не новые CI timeouts. Существующий bounded UI wait не поднимается ради GREEN. Каждый blocked fixture обязан иметь finally release/close; настройки fontScale/IME сохранять и restore finally на одноразовом эмуляторе. Не менять основной телефон. Полный процесс restart тестировать явным test harness с fresh process/rebind, а не только Activity.recreate; RestartRequired не снимается recreate.

### CASE-001 / AC-01 / QUERY

Сценарий: ASCII/кириллица/emoji, Unicode whitespace вокруг и внутри; 1/255/256/257 UTF-16, 74/75/76 words, пусто, Cc и unpaired surrogates в разных позициях.

Ожидается: Только trim(Char.isWhitespace), внутренние символы без исправлений. Включительные caps 256units/1024UTF8/75words; invalid до сети. UTF8<=1024 проверяется отдельно как инвариант: при valid<=256UTF16 он избыточен, искусственного unreachable valid1025byte случая не требовать. Control после trim внутри отвергается; отрезанные края не возвращать.

Доказательство: JVM independent input→expected tables; exact accepted normalized values и request0 для invalid. Метод: automated; command_id: `android_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-002 / AC-01 / CONSENT

Сценарий: Find, Review, explicit Send; Back/Cancel/edit/credential revision/уход/recreate до Send; replay retained Send после новой Review.

Ожидается: Review показывает exact normalized query/Brave/передачу и возможную оплату. Без актуального Send0requests; retained consent не отправляет новую строку/ключ. Новое Send1request на точные query+revision.

Доказательство: A UI + JVM events; actual text assertions, H counter/body; не direct clear oracle. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-003 / AC-01 / ONCE

Сценарий: Double Find/Send, повтор completion, ошибка→повтор Find/Send; сохранение ключа и набор текста.

Ожидается: Одноразовое permission, <=1attempt для double Send. Manual retry требует fresh Review; key save/typing0requests.

Доказательство: JVM/A event-order tables и H exact counts. Метод: automated; command_id: `android_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-004 / AC-01 / NOAUTO

Сценарий: Синтетические sentinels в Memory/ASR/local answer/clipboard, parser SearchWeb; открыть search и послать другую вручную введённую строку.

Ожидается: Все исходные действия0webcalls; выбранный запрос не дополняется private источниками. Нет автоматического browser/Qwen/TTS/page fetch.

Доказательство: A integration + S dependency audit + H exact outbound; sentinels не писать в artifacts. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-005 / AC-02 / KEYINPUT

Сценарий: Key length0/1/511/512/513, ASCII0x21/0x7E, space/CRLF/nonASCII; save/delete cancel/confirm.

Ожидается: Без trim. Invalid сохраняет старый key/status/revision; input masked/пуст при входе, нет network validation. Delete только explicit confirm; успешная replace/delete увеличивает revision и инвалидирует consent/results.

Доказательство: A actual settings + store outcome/revision assertions/H count0. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-006 / AC-02 / KEYSTORE

Сценарий: Реальная AndroidKeystore запись→readForRevision→повторная запись того же test key→повторное открытие store.

Ожидается: AES256GCM отдельный alias от Memory, noBackup path, новый IV/разный ciphertext, bounded encrypted bytes без plaintext; same plaintext round-trip и mismatched revision failclosed; key не возвращается в core/UI.

Доказательство: A actual Keystore/file bytes + S alias/backup audit; только safe boolean evidence, не дамп key/ciphertext. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-007 / AC-02 / CORRUPT

Сценарий: Ciphertext length4095/4096/4097, bad format/tag, missing alias при existingfile, truncated/random file.

Ожидается: Читает<=4096bytes, typed CredentialStorageError, existing ciphertext не overwritten, не autocreate alias поверх данных. Отсутствие key без corrupted state=SetupRequired.

Доказательство: A files/actual alias removal + bounded read spy/fault fixtures; counts/enums only. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-008 / AC-02 / ATOMIC

Сценарий: Fault write/temp/commit/readback/delete, interrupted replacement, cancel настроек/уход.

Ожидается: Не заявляет success без проверенной записи; фактически старый status либо CredentialStorageError, без ложного configured/deleted. Input очищен после ухода, backup exclusions прежние, failed operation не выдаёт новую authority.

Доказательство: A controlled file/store failures + actual old-key roundtrip; S noBackup/dataExtractionRules/allowBackup. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-009 / AC-03 / REQUEST

Сценарий: С key и fresh consent выполнить actual adapter с controlled connection.

Ожидается: Ровно POST https://api.search.brave.com:443/res/v1/web/search без query/userinfo/fragment. JSON exact keyset/values S51 включая result_filter array и только confirmed q; header key только X-Subscription-Token, Accept/Content-Type/identity/fixedUA; no cookies/referrer/metadata.

Доказательство: H exact semantic JSON and app-set headers/method/URL/count assertions; S fixed endpoint/no production override. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-010 / AC-03 / REDIRECTTLS

Сценарий: Все3xx, downgrade/cross-origin target с secret echo, TLS exception/hostname failure, cookie/cache challenge.

Ожидается: RedirectRejected, connection redirects/cache/cookies отключены, destination requests0/key disclosure0. System certificate+hostname defaults сохранены, no TrustManager/hostname bypass. Нет page fetch/fallback/retry.

Доказательство: H branch/options/close capture; S production TLS defaults and compiled network policy. Live TLS/account недоказан fake connection. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-011 / AC-03 / WORKER

Сценарий: Block status/readForRevision/connect; credential меняется до IO; key store read fault.

Ожидается: Store/status/replace/delete/read и network не main; mismatched revision failclosed без outbound; key остаётся Android-side и в одном разрешённом header, не request.toString/model/UI.

Доказательство: A thread records + H noIOcount + JVM/S closed-type privacy. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-012 / AC-04 / BODY

Сценарий: Content-Length выше/ровно cap; absent/ложный length и chunked streams cap−1/cap/cap+1; split multibyte UTF8, malformed UTF8.

Ожидается: >1048576 Content-Length отклонён до чтения; чтение не потребляет дальше первого лишнего byte; cap accepted если JSON valid, malformedUTF8=InvalidResponse. Stream/connection закрыты при каждой ошибке.

Доказательство: H counting stream + valid padded JSON vectors и close assertions. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-013 / AC-04 / MEDIAJSON

Сценарий: 200 JSON/UTF8 charset absent/explicit; nonJSON/nonUTF8, compressed encodings; depth31/32/33, tokens4095/4096/4097, names/strings16383/16384/16385.

Ожидается: Только absent/identity encoding, без decompression; invalid media/charset/contentEncoding/malformedJSON/UTF8/schema/known duplicates = InvalidResponse. Global byte/string/depth/token и >20entries = ResponseLimit; ни одна fatal ошибка не отдаёт partial result. Depth = число открытых containers (root1, primitives0), tokens = каждый BEGIN/END container, NAME и primitive value; NAME отдельно не считается STRING, whitespace/END_DOCUMENT не tokens. Все поля включая unknown потребляют depth/tokens/strings budget; >cap ResponseLimit, structural errors InvalidResponse.

Доказательство: H/JVM hand-built valid fixtures с независимым подсчётом depth/tokens; точные cases frozen перед testcode, не generator того же production parser. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-014 / AC-04 / SCHEMA

Сценарий: Root wrong type/type!=search, duplicate known keys на root/web/entry, wrong known types; unknown nested fields; missing/null web/results; results20/21.

Ожидается: Invalid root/type/web/results containers, >20records, duplicate known keys и общие caps отвергают whole response; known keys: root type/web, web results, item title/url/description. Unknown bounded fields пропускаются, их дубли не known-key error. Имена type/web/results/title/url/description внутри произвольного unknown объекта не становятся schema-known рекурсивно; проверить это отдельно. Missing/null web/results и emptyarray=EmptyResults. Individual nonobject/missing/wrongtype/empty/fieldcap/unsafeURL запись пропускается; global limits и duplicate known keys остаются whole-response violation даже внутри invalid entry.

Доказательство: JVM/H schema tables incl malformed late entry, no partial success on global failure. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-015 / AC-04 / RESULTS

Сценарий: Title0/1/300/301, URL2048/2049, description absent/null/empty/1/1000/1001; mixedvalid/invalid, allinvalid, duplicates, >5safe среди<=20.

Ожидается: Первые5valid unique итоговыхASCII URI в provider order; invalid entries (включая present empty description) skip с количеством; onlyrejected=NoSafeResults, исходно0=EmptyResults. Нет rawresponse в UI/error.

Доказательство: JVM expected result list/rejected count + A rendered plaintext; independent literal expected fixtures. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-016 / AC-04 / URLTEXT

Сценарий: HTTPS ASCII DNS/punycode, :443/absent; unsafe schemes/userinfo/IP/Unicodehost/localhost/local/internal/emptylabels/invalidDNS/controls/non443; HTML/script/bidi instructions.

Ожидается: Только S51 safe URI, DNS lookup для filter0, страницы не загружаются. Plain title/description/fullURL без HTML/WebView/autolinks/images, недоверенная инструкция не действие.

Доказательство: JVM URI tables с exact ASCII duplicate equivalence + A TextView/tree/link flags + H fetchcount. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-017 / AC-05 / CANCEL

Сценарий: Cancel before worker/start, during store/connect/read/parse, completion races; newFind пока старый worker blocked.

Ожидается: Сразу invalid token/private UI cleared, connection close инициирован; Searching→Stopping, process-wide maxworkers1, no replacement IO до actual exit, stale completion0UI/browser.

Доказательство: JVM events+clock; A controlled blocked actual coordinator/connection/store, main-turn state/counters. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-018 / AC-05 / DEADLINE

Сценарий: От consent проходят19999/20000/20001ms; store/read/parse clock consumption, slow trickle/no reset; worker закончился до/на/после cleanup5000ms.

Ожидается: Общий20s включает key/connect/read/parse, connect/read5s настройки; при достижении deadline cancel/invalidation. При cleanup<5s обычное ownerrelease; при now>=5s и ещё живом worker sticky RestartRequired. Равный момент разрешается фактическим порядком worker-exit vs deadline event, не scheduling luck.

Доказательство: Deterministic JVM/H clock/latch order и счётчики; no sleeps as oracle. Метод: automated; command_id: `android_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-019 / AC-05 / OWNER

Сценарий: A отменён→actualexit→freshB, затем duplicate/late A success/finally; blockedA→RestartRequired→lateexit, Activityrecreate; fresh process.

Ожидается: Только текущий owner освобождает barrier, staleA не очищает B и не меняет UI; sticky RestartRequired не снимается latefinally/recreate, поиск доступен лишь в fresh process с freshconsent.

Доказательство: JVM explicit ordered completions + A process coordinator/recreate и fresh-process harness; не считать recreate restart. Метод: automated; command_id: `android_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-020 / AC-05 / KEYBARRIER

Сценарий: Replace/delete во время blocked read/IO; старый read/completion/cleanup возвращается после revision change.

Ожидается: Authority/results invalidated, revision проверяется передIO; replacement obeys тот же one-worker barrier/5sRestartRequired; read/newkey не запускает параллельный search. Latekey callback не возвращает старый UI/ownership.

Доказательство: A store/H latches + JVM revision/event tables, actual counters. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-021 / AC-06 / LIFECYCLE

Сценарий: Back/onStop/background/settings/recreate из Draft/Review/Searching/Results; callback старой Activity, process restart.

Ожидается: Отмена и private input/review/results/keyinput очищены; freshActivity пустойDraft/noautoquery; no private savedstate/ViewModel/Intent/prefs/database. Stopping barrier может пережить Activity, не privatepayload.

Доказательство: A lifecycle events/retainedcallback tests + synthetic storage/savedstate sentinel checks and S persistence paths. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-022 / AC-06 / SECURE

Сценарий: Оба новых Activity и Review; input type/flags до content, savedInstanceState/extras/autofill/clipboard, early finish.

Ожидается: FLAG_SECURE до private content; saving/autofill/suggestions/personalizedlearning отключены где доступны; нет incoming extras/deeplinks/exported entry; masked input не показывает storedkey. Не обещать очистку Javaheap/стороннейIME.

Доказательство: A window/input flags/tree + S order; actual compositor screenshot должен быть secure/blocked, не отключать FLAG_SECURE ради артефакта. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-023 / AC-06 / BROWSER

Сценарий: Нажать конкретный safe текущий результат, вне link, retained old link послеcancel/keychange, nohandler, возврат из browser.

Ожидается: Только explicit validcurrent tap: ACTION_VIEW+CATEGORY_BROWSABLE с URI и без privateextras/grants; stale0intent; nohandler BrowserUnavailable, return пустойDraft без результатов/autoquery.

Доказательство: A resolving/controlled browser handler и actual lifecycle; capture intent внутриtests, artifacts booleans only. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-024 / AC-07 / ERRORS

Сценарий: 401/403/429(all Retry-After forms)/5xx/other4xx/3xx/networkoffline/TLS/timeout/invalidresponse/size, key failures/Busy/RestartRequired/browsererror.

Ожидается: Соответствующие закрытые S51 enum/local action; нет rawbody/headers/exception/query/key/requestURL в error UI/toString/logs. Никаких auto retry/fallback/networkcheck.

Доказательство: H response/exception tables + A local errors + sentinel log/storage and typed model string checks. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-025 / AC-07 / UNKNOWN

Сценарий: Disconnect после send до outcome, server accepted но reply lost, explicit manual retry и отказ от retry.

Ожидается: UI не обещает отсутствие списания/отзыв запроса; возможный расход понятен, no reconciliation API. Retry только freshwarning+consent и один новый request; cancel0new.

Доказательство: H controlled uncertain response + A warning/review/count/state evidence. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-026 / AC-08 / NAV

Сценарий: Home search entry/Settings section, normalBack от search/settings API33, microphone/BT/notifications denied, assistantrole unchanged.

Ожидается: Отдельные экраны и статус провайдера/ключа; normalBack возвращает ожидаемый фактический stack, нет запуска audio/role prompts. Только INTERNET+2nonexported activities falseBackflags; исходные8Backflags без изменений.

Доказательство: A actual Home→Search→BackHome, Home→Settings→WebSettings→BackSettings; S mergeddebug/release manifest exactflags/permissions. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-027 / AC-08 / ACCESSIBLE

Сценарий: Small API33 viewport, fontScale2, visibleIME; Draft/Review/results/settings with longsynthetictext.

Ожидается: Labels понятны, все actions доступны, touch targets>=48dp; actual scroll даёт полностью видимые bounds/actions без nav/IME clipping, no accidental autoSend. Фактический render и no HTMLlinks.

Доказательство: A actual measured density/bounds/font/render; settings save/restorefinally; 4 personally viewed web fixtures описаны ниже. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-028 / AC-08 / REGRESSION

Сценарий: Точныйcandidate, baseline/new source methods и ownCI; обычные Memory/local/audio пути до/послеweb.

Ожидается: Прежние167core/199UI IDs и assertions сохранены без skip/weakening; новые осмысленныеtests реально executed. Webне трогает SDK/deps/native/models/oldkit/49evidence; no automatic SearchWeb executor. Все8AC evidence matched sameSHA.

Доказательство: S sourceinventory/diff + fresh localcore --rerun-tasks XML + makecheck/android-check + ownCI check/android/ui raw XML; independenttester/reviewer exactcandidate. Метод: automated; command_id: `ui_check`; дополнительные S/visual доказательства: `manual`. Статус: НЕ ПРОВЕРЕНО.

## Артефакты и фактическое исполнение

Ровно четыре **новых web** визуальных fixtures: `web-search-review.png`, `web-search-results.png`, `web-search-settings.png`, `web-search-large-font-ime.png`. Последний — actual fontScale2 + visibleIME + доступные actions после scroll; первые три показывают native plain text/labels с синтетическими данными. FLAG_SECURE не отключать и не ослаблять: для читаемых fixtures разрешён test-only `View.draw` native subtree после реального rendering/layout, явно помеченный как native-view capture, а не системный screenshot/security proof. Фактический secure window/compositor outcome проверяется отдельно CASE-022. Ключ ни на одном изображении не появляется, masked ввод синтетический; настройки первоначально не подставляют stored key. Лично просмотреть все четыре; capture обязан подтвердить ожидаемое runtime state и actual bounds в тот же момент. Изображение не заменяет request/state/Keystore oracle. При невозможности честного capture сообщить блокер до ослабления gate. Старые34 #49 PNG и прочие suite artifacts сохраняются по исходным tests; новые четыре не заменяют их и не называют новым whole-scope инвентарём сами по себе.

Перед выполнением сохранить expected source IDs по exact baseline167core/199UI и новомуcandidate; фактическое количество новых тестов не выдумывать заранее. Raw JUnit IDs равны всем expected IDs; zero failures/errors/skips, не только totals. Свежий core rerun с командой/exit/log/time и archived XML, полный make check/android-check и own exactCI mandatory, CI XML не подменять локальными. APK ZIP/DEX/merged manifest/privacy audit включает actual release/debug webactivities/permissions/secretabsence; source-only finding не называть runtime. Секреты и реальные private строки не сохранять в reports.

## Принятие и выполнение

До кода независимый reviewer принимает точные S51/P51. Foundation signatures допускается уточнить только без изменения port meaning/ownership; значимое изменение expected/контракта возвращается на pre-code review. Этот план не запускает код, process receipts и переходы не записывает. Root предоставляет разработчикам общие ports и раздельные worktree, не смешивая авторство независимых тестов с production code.

Для обнаруженного дефекта: сохранить первый actual RED с точным SHA/ID/сырым исключением в допустимом безопасном артефакте, описать причинный counterexample, независимый source review, исправление отдельным SHA, затем свежие релевантные проверки и обязательный ownCI всего новогоcandidate GREEN. Без blind retry/новых skips/поднятия timeout/уменьшения limits. Неисполненный обязательный oracle остаётся NOT_CHECKED и блокирует acceptance. В финальном tester report связать все28CASE/8AC с фактическими методами/артефактами/ограничениями, первыми отказами и independent review. Ни S51, ни P51, ни fixture PASS не подтверждают live Brave/account billing/hardware или приёмку #49/main.
