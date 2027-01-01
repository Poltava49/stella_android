# Независимый план: поиск с телефона без ключа

## Версии, роли и границы

P0.3 DRAFT, до реализации. Issue [#119](https://github.com/Poltava49/stella_android/issues/119).
Точная [S0.3](../specs/device-keyless-search.md): writer commit
`9108ebaedf894c4838fd2291f425d245cef2b7da`, SHA-256
`7cdac958b6bff15162e9356deff418e16ff2ae421e66c2ba69489433a9d90148`.
Исходная база `adfb991e4251f504d72b5b5860a991562f6499ab`.
Tester — `stream99_independent_tests`; writer — `capture97_publisher`;
developer назначается ROOT; независимый reviewer — `policy12_writer`.
Tester не автор проверяемой реализации. Все KS-01..06 сейчас NOT_RUN.
План не разрешает код, сборку, сеть, модель, ADB или новый quality budget.

ROOT выбрал Mwmbl Anonymous, явно видимый в Review. Проверяется JSON API;
DDG HTML, HTML selectors, CAPTCHA solver, `uddg` unwrap и другой provider не вводятся.
HTML/challenge вместо JSON проверяется как отказ, не как альтернативная выдача.
Документированная неоднозначность условий и личный некоммерческий scope S сохраняются;
контролируемый HTTP200 не доказывает разрешение коммерческого использования,
отсутствие списаний, доступность или качество русского поиска.

P0.2 меняет только pin и входной item cap20→100 по S0.2; все шесть KS и21 K
сохранены. Причина — разрешённый research получил31 результат вместо предполагаемых20;
receipt `/private/tmp/119-mwmbl-two-query-research-first/research-receipt.json`, SHA-256
`d7f02e3f3db2b3c7e54f091ed07c79ee88975b010bd0a9133811e0a912d2397d`;
raw31/14134 bytes SHA-256
`9e9a73202963dfdb8b2b4d441dc515033f1f0c15add10cca639e761574334ed8`.
Нового GET/повтора research для P нет. В synthetic31 fixture не копируются живые snippets.
100 — локальный защитный предел, не максимум API; endpoint имеет только `q`, не новый
`count/limit`. Прежние1MiB/4096tokens/depth32/string16384/first5 не меняются и могут
отказать раньше100. Проверяются bound100 candidate slots, отсутствие выделения по
provider `number_of_results`, decoded strictUTF8 text≤1048576 UTF-16; source audit
дополняет fixtures, без heap measurement/OOM guarantee. Research не закрывает KS-06,
semantic quality или hardware. Остальные oracles, включая baseline default no-key RED,
не изменяются; его отдельный test source сохраняется для GREEN.

P0.3 добавляет только literal core-profile closure к K09 и pin S0.3. Source
counterexample: старый core68 отвергает правильные parser100 результаты при skipped>20;
это source finding, не actual RED. Primary `WebSearchController(clock:()->Long,
inputResultLimit:Int)` и secondary `constructor(clock:()->Long):this(clock,20)` сохраняют
legacy `C { now }`, `C(::now)` и `C(clock = ::now)`; нет default Int после clock.
Допустимы только20/100;0/19/21/99/101/Int.MIN_VALUE/Int.MAX_VALUE→constructor
IllegalArgumentException до clock/effects. Mwmbl production использует100, Brave и старые
конструкторы20. Профиль — доверенная неизменная конфигурация конструктора, не поле HTTP,
query или LLM; provider count/usage не меняет его. Max output5/duplicate/URI/revision/
deadline/cleanup guards и все legacy20 oracles остаются. Не clamp/обнулять skipped.
После отдельного принятия этого delta parser→actual core проверяет(5,95) и(1,99):
Mwmbl100→Results, legacy20→InvalidResponse; (5,96) и(1,100)→InvalidResponse в обоих.
Эти вручную заданные Outcome-векторы сверх100 проверяют сам actual core; отдельные
естественные parser100 fixtures с5safe+95invalid и1safe+99invalid дают те же допустимые
пары. Нет101-item parser Success. Остальные21-family/6AC inputs и оракулы не меняются.

## Реальные границы и наблюдения

- Default `WebSearchCoordinator.get` должен строить production anonymous transport
  и отдельную честную provider-readiness/revision. В исходной базе он строит
  `AndroidWebSearchCredentialStore` и `BraveWebSearchAdapter`; core68 при
  `configured=false` переводит Review в `SetupRequired`. Это конкретный кандидат RED,
  а не missing-class/import failure. Legacy явно инъецируемые Brave constructors и
  их missing-key поведение сохраняются; core Owner/ReviewToken/Request не подменяются.
- `SearchTransport.execute(request, deadline, SearchCancellation, DispatchGate)` —
  существующая транспортная граница. Controlled `HttpsURLConnection` считает реальные
  `connect`, stream read/close, disconnect и captured URL/headers; запрещает IO на main.
  Fake clock и barriers относятся к внешним листьям, не к модели coordinator/cleanup.
  Финальное разрешение проверяется после последнего blocking work перед dispatch.
- Новый JSON parser проверяется собственными синтетическими bytes, через actual
  production parse entrypoint. `WebSearchQuery`, `WebSearchResult.validate`,
  `WebSearchUri`, source authority, core68 deadlines и существующая092 атрибуция
  используются настоящие. Если точная новая public/internal поверхность ещё не
  реализована, selector остаётся NOT_IMPLEMENTED; private reflection/Boolean-ready
  setters, поддельный default singleton и fabricated cleanup receipt не допускаются.
- Actual manual/service UI и natural owner/readers нужны отдельно от parser fixtures.
  Plain title/content, original source ordinal/URL/revision и displayed notices
  проверяются в настоящих views. LLM fake подтверждает wiring/вход, не entailment.

## Конечная матрица до реализации

Каждая перечисленная группа — конечный набор указанных входов. Existing пределы не
ослабляются. Строки с несколькими входами требуют отдельные assertions/receipts,
а не одного суммарного сценарного флага.

| ID | AC | Вход и причинный placement | Точный ожидаемый результат и доказательство |
| --- | --- | --- | --- |
| K01 | KS-01 | Fresh ordinary Application без сохранённого Brave key; actual Home→Search, synthetic query→Review, Cancel; отдельно Return/Settings. | Exact `SamanthaApplication`, реальный Review с Mwmbl/передачей query+IP и confirm control, не `SetupRequired`; до Confirm transport0. На исходной базе ожидается именно SetupRequired assertion RED. Положительный future HTTP не нужен для этого RED. No TestApplication/default-store override. Keyless default graph не конструирует/читает Brave store; default-factory source audit плюс ключевой file metadata before/after. Metadata само по себе не доказывает read0. |
| K02 | KS-01 | Один production default при отсутствующем и отдельно существующем Brave key; legacy direct Brave constructor с отсутствующим key; provider/profile revision change при удержанных Review/results/source. | В обоих default случаях выбран Mwmbl без обращения к key/подставного credential; legacy missing-key остаётся прежним отказом. Профиль/revision change отзывает старые token/source; нужен новый Review, без auto-Brave fallback. Чужой/повторный revision не даёт authority. Реальные user keys не удаляются ради fixture. |
| K03 | KS-02 | Query: trim; кириллица/emoji; literal `&+?#%=`; 255/256/257 UTF-16, 74/75/76 words, malformed high/low surrogate и control. | Только прежние valid query; один percent-encoded UTF-8 `q`, decode один раз равен точному validated original. Например `а &+?#%`→`%D0%B0%20%26%2B%3F%23%25`. Raw separators не создают параметры/body/fragment. Не переводить/обрезать. UTF-8≤1024 сохраняется; с valid Unicode и≤256 UTF-16 его превышение недостижимо, не фабриковать невозможную1025 query. |
| K04 | KS-02 | Actual controlled connection после fresh Confirm; double Confirm; edit/cancel до Send; rejected owner/revision gate; ambient CookieHandler. | Ровно `GET https://api.mwmbl.org:443/api/v2/search/?q=…`; body0, один connect максимум; TLS default, cache/follow redirects disabled. Только заданные Accept/identity/User-Agent, Authorization/X-API-Key/Cookie/Referer отсутствуют. До fresh gate dispatch0; CookieHandler→NetworkError/connect0. Нет warmup/pagination/варианта/автоповтора. |
| K05 | KS-02 | Shared app gate: первое actual dispatch t; отдельные свежие attempts при t+999/1000/1001; два разных owners/adapters используют тот же production gate; negative/backward/throw clock. | 999→RateLimited/connect0, 1000/1001→допустим ровно один actual connect каждый в отдельных fresh fixtures. Нет очереди/догоняющего вызова. Не допускается второй gate на каждый adapter. Invalid clock→fail closed/dispatch0; код ошибки не придумывается сверх S. No retry; process restart не объявляется способом обойти remote quota. |
| K06 | KS-02,KS-03 | Controlled status200; 301/302/307/308; 401/403/400/404;429;500/503;204. | 3xx RedirectRejected без follow;401/403/прочие4xx RequestRejected, не SetupRequired/AuthenticationFailed;429 RateLimited без retry;5xx ProviderUnavailable;204 InvalidResponse. Error body не нужен, read/error-body/LLM0; все открытые actual resources закрываются. |
| K07 | KS-02,KS-03 | Media application/json без charset, charset UTF-8; HTML challenge/text/html, non-UTF8 charset, gzip; Content-Length1048576/1048577 и streaming actual1048576/1048577. | Допустимая media/identity проходит parser. Challenge/неверные media/charset/encoding→InvalidResponse, не Empty. Заявленный >1MiB отказ до inputStream/full response allocation; stream cap читает максимум1048577 и возвращает ResponseLimit на превышении, без partial Success. Ничего не распаковывать и не решать challenge. |
| K08 | KS-03 | JSON root с results[]; query отсутствует/string/wrong type; results отсутствует/null/object; root array/scalar, два root/trailing bytes; unknown values. | Empty только корректный пустой массив. Неверный root/query/results/EOF→InvalidResponse. Provider query не подменяет original query. Unknown fields полностью проходят bounded traversal, не authority и не UI/widgets/HTTP. |
| K09 | KS-03 | Обычные Cyrillic title/content; empty content; отсутствующий/null/non-string title/url/content; 0/1/5/6/20/21/31/99/100/101 items; смешанные безопасные/небезопасные/дубли. | Literal title/url/content строки; empty content→description absent; missing/null/wrong type item→skip. Empty results→Empty; непустые только invalid→NoSafe. Первые5 unique safe ASCII URLs в provider order; invalid/duplicate учитываются в skipped, valid unique сверх5 не добавляются и не являются invalid. 101 elements→ResponseLimit, не partial first5. 21/31/99/100 допустимы только внутри прежних общих bounds; валидные сверх5 всё равно не выводятся. Actual parser→core: trusted Mwmbl100 принимает5safe+95invalid и1safe+99invalid, legacy20 их отвергает; explicit oversized Outcome pairs проверяются по P0.3 выше. |
| K10 | KS-03 | title300/301, URL2048/2049, content1000/1001; HTML/entity-looking title/content, nested non-string item fields. | Inclusive field caps; oversized item целиком skip, без полезной обрезки. Обычный текст `<script>`, `&amp;`, model/tool instructions остаётся literal untrusted text; никаких HTML/entity исполнения, скрытого fetch или command. Malformed strings не становятся строками через toString. |
| K11 | KS-03 | Каждая safe HTTPS/DNS URI и unsafe HTTP/javascript/file/data, userinfo, IP, local/internal/localhost, invalid DNS/port, malformed surrogate/control; `%252F`, provider redirect-like path; URL duplicates после ASCII normalization. | Только прежний `WebSearchUri`; без DNS, вторичного URL decode и redirect unwrap. Валидный redirect-looking HTTPS URL остаётся этой URI, не заменяется target query. Invalid skip; первые5 сохраняют исходные ordinal/URL semantics. Result URL GET0; browser только после нового явного tap/recheck. |
| K12 | KS-03 | Каждый root known key query/results/number_of_results/monthly_usage/monthly_limit повторён; item title/url/content повторён, в том числе в уже invalid item; unknown duplicate; known-like имя внутри unknown object. | Known duplicates→InvalidResponse для всего ответа, без first-wins/last-wins/partial. Unknown duplicates сами по себе не fatal; known context не распространяется рекурсивно в unknown containers. Usage/limit разных JSON типов не дают счётчик оплаты/readiness/capability. |
| K13 | KS-03 | Depth32/33; tokens4096/4097; strings16384/16385 UTF-16 в unknown key/value; valid первым item, затем fatal suffix; escaped equivalents и malformed/truncated UTF-8/JSON/surrogate; check callback на токен/4096символов. | Те же определения token/depth/string, что legacy bounded parser51: object/array begin/end, NAME и scalar tokens, whitespace/EOF не считаются. Inclusives проходят, превышения→ResponseLimit; malformed→InvalidResponse. Все unknown данные учитываются. Поздний fatal исключает ранний partial Success. Cancellation/deadline callback реально достигается в проходе/parser, не таймаут fixture. |
| K14 | KS-02,KS-04 | Controlled TLS failure/I/O/SocketTimeout; deadline общий t+19999/20000/20001, remaining connect/read≤min(5000,остаток); expiry во время held connect/read/parse. | TlsError/NetworkError/Timeout, cancel→Cancelled. Общий20s не renew, TLS/parse/attach не выдают новое время. При now>=deadline позднего результата нет; actual closed resources считаются. Timeout не является доказательством no remote request. |
| K15 | KS-04 | Before-dispatch barrier→cancel/detach/revision/owner replacement; after-dispatch held read→cancel→late Success; parser-held check→cancel; retained prior results→new owner. | Fresh dispatch recheck отказывает до connect; после dispatch поздний результат не публикуется. Query/results/source summary/speech authority отозваны до cleanup. Old Request/owner не может подтвердить новый send, open browser или восстановить source/summary. Настоящие coordinator/core/reader используются, fake только IO barriers. |
| K16 | KS-04 | Worker завершён/closer held; closer завершён/worker held; close throws; cleanup elapsed4999/5000/5001, обе очередности terminal/tick. | Только actual termination обоих threads/known resources допускает SETTLED; нельзя принять callback как exit. Held/throw/expired→прежний Stopping/UNKNOWN/quarantine/RestartRequired, второй dispatch0. Поздний cleanup не снимает sticky refusal. Старые search owner/cleanup tests переиспользуются, literal новое transport wiring покрывается отдельно. |
| K17 | KS-01,KS-05 | Actual manual UI от default readiness до Review/results и отдельно service adapter→same request/commit gate с controlled JSON; положительный Confirm дважды; displayed provider/terms/privacy wording. | Без key/account/card setup; не больше1 dispatch на confirmation. Видны Mwmbl, query/IP recipient, network requirement; нет «полностью локально». Exact original query и реальные result identities доходят до existing panel/selection. Controlled transport не заменяет production default graph; target Application проверяется точно. |
| K18 | KS-05 | Results→явный select1..3→summary consent; fake controlled LLM получает exact bounded source inputs; source содержит instructions; source lease/revision меняется во время pending summary. | Existing092 validator/citations строят original source indices/URLs, provider text не tool/system/consent. Обычный HTTP200 не запускает LLM/TTS автоматически, не читает заметки. Stale source→summary отказ/retirement; fake summary только wiring, не semantic PASS. Plain source open отдельный browser tap без private extras. |
| K19 | KS-05 | Actual results/summary UI, отдельно before speech consent; provider/license/primary URL/change notices и отдельные actions. | Видим `Источник: Mwmbl и указанные страницы · CC BY-NC-SA 4.0`, provider/primary/license links; summary `Локальное резюме, текст изменён`. Notice доступен до speech consent, не входит вместо evidence в prompt и сам не разрешает speak. Speech требует прежний fresh049 consent/route. Нет автоматического экспорта/памяти/коммерческого обещания. |
| K20 | KS-01..05 | Synthetic query/result/key sentinels в failure/toString/log/UI-saved-state; immutable source snapshots; cache/history/store side effects. | Не логировать query/full request URL/body/key, error body не сохраняется. UI plain text без WebView/auto-link/images; lifecycle стирает private UI/payload по старым guards. Brave store/model/notes не очищаются/не используются новым режимом. Связанные legacy core68/73/92/113 tests сохраняются; scope результата честно указан. |
| K21 | KS-06 | Отдельный будущий утверждённый online packet точного ordinary APK: заранее именованные неперсональные query, фиксированные attempts/results/status/budget и provider/terms version. | Сейчас NOT_RUN: P не разрешает ни одного live запроса. Перед запуском нужны actual APK/source/manifest/provider pins, согласованный конечный count и запрет retry/вариантов. Remote quota/429/empty/unavailable фиксируются как actual, не чинятся сменой IP/provider. Legacy92 quality FAIL/consumed budget остаются, semantic thresholds/abstention не снижаются. Русская полезность/grounded summary и ASUS route получают отдельные доказательства; adapter PASS их не закрывает. |

## Среда, проверки и предел результата

Finite fixtures локальные и синтетические: максимум100 нормальных items, отдельный101-й
для отказа, ASCII domains `example.com`/`example.org`, без HTTP к ним. Boundary JSON
строится по формальному счёту tokens/depth, без sleep/stack introspection для объявления
parser достигнутым. Test IO counts инкрементируются независимо от nullable callbacks.
Проверяем фактические вызовы и оригинальные исходы; fixture/import/compile failure не
выдаётся за продуктовый RED. Будущие tests сохраняют исходный RED и отдельный GREEN.

После принятия S/P ROOT раздаёт раздельные source grants parser/transport/default/UI
и independent tests. После code review: applicable source/format/docs checks, Kotlin
compile/test/lint/обязательный точный CI; один тяжёлый host lane. Managed target≤120s,
controlled Android selector≤60000ms с original20s/5s/5s; точное число selectors и общий
packet envelope фиксирует ROOT до запуска. Эти предлагаемые пределы не операционный
grant, не увеличение таймаутов и не обещание физически прервать DNS/TLS.

Переиспользовать неизменённые Brave tests, core68 query/URI/ownership/time и actual
`ServiceVoiceSearchIoIndependentTest` receipts по прежним exact source pins там, где
входы и код неизменны. Новый keyless default/transport/parser/attribution требуют
собственных actual доказательств, старый CI их не покрывает. Для каждого K сохраняются
exact source/APK/runner, method ID, command/exit/XML/skips/raw logs/hashes и scope.
Skip/BLOCKED/NOT_RUN не PASS; Android controlled fake IO не native semantic/hardware proof.

## Маппинг приёмки

KS-01→K01/02/17/20; KS-02→K03..07/14;
KS-03→K06..13; KS-04→K14..16;
KS-05→K17..20; KS-06→K21.
Все шесть AC покрыты планом и остаются NOT_RUN. Перед реализацией нужны независимое
принятие exact S/P и подтверждение literal новой поверхности, не fake authority hooks.
Откат сохраняет protected keys/model/notes и первый FAIL; отсутствие keyless после
отката не считается выполнением пользовательского поиска без ключа.
