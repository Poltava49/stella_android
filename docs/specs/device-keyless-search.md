# Поиск с телефона без ключа

## Назначение и версии

S0.1 DRAFT, NOT ACCEPTED. Issue [#119](https://github.com/Poltava49/stella_android/issues/119). Writer — `capture97_publisher`; архитектор/интегратор — ROOT; независимый tester — `stream99_independent_tests`, reviewer — `policy12_writer`. Base: `adfb991e4251f504d72b5b5860a991562f6499ab`. [Задание и передача](../../agents/templates/handoff.md); отдельный P — `docs/process/device-keyless-search-test-plan.md` (готовит tester, не считается выполненным). Exact commit/SHA документа передаются отдельно, без самоссылочной приёмки.

Владелец требует поиск только с телефона, без собственного сервера, обязательного API key, регистрации оплаты и списаний. Прежняя привязка production factory к Brave не выполняет этот пользовательский путь. ROOT выбрал архитектурный вариант **Mwmbl Anonymous** для устранения обязательного Brave key; имя провайдера и передача запроса явно показываются пользователю до подтверждения. Независимое принятие S/P требуется до кода. Другой источник потребует нового точного контракта, а не скрытой замены.

## Цель и границы

Обычный APK без сохранённого Brave key позволяет проверить запрос, явно отправить его бесплатному источнику, увидеть до пяти ссылок с кратким текстом и запросить существующее локальное резюме/озвучивание. Интернет нужен только для получения выдачи; резюме делает прежняя локальная модель. Собственный сервер, платный fallback, удалённая LLM, загрузка страниц результатов и новая команда не добавляются.

Предлагается один фиксированный keyless transport Mwmbl. Brave adapter/store сохраняются для совместимости и отдельных явно выбранных настроек; существующий key не выбирает Brave автоматически. Этот S не включает подключение платного режима Brave и не считает наличие key доказательством отсутствия списаний. DuckDuckGo HTML/Instant Answers не становятся скрытым fallback.

### Основание выбора: официальные источники, проверены 2027-01-01

- [Mwmbl API](https://developer.mwmbl.org/) описывает anonymous доступ без key/аккаунта/карты: 1000 запросов в месяц на IP и 1 запрос/с. Общий NAT может исчерпать лимит раньше; приложение не обещает остаток квоты.
- [OpenAPI v2](https://api.mwmbl.org/api/v2/openapi.json) прямо допускает unauthenticated `GET /api/v2/search/?q=…`; возвращает `results` с `title`, `url`, `content`. Это поиск индекса Mwmbl, не Instant Answers. Качество/полнота русского поиска и доступность с ASUS **UNKNOWN**.
- [Условия Mwmbl](https://developer.mwmbl.org/terms/) одновременно содержат общее требование регистрации/key и таблицу Anonymous. Это явная неоднозначность документа, не доказанный запрет anonymous и не гарантия разрешения. Выбор опирается на конкретные публичные API/Anonymous инструкции; ROOT выбрал anonymous на основании этих конкретных инструкций; generic фраза не скрывается и не превращается в запрос ключа. Условия объявляют results CC BY-NC-SA 4.0, сохраняют права исходных авторов и не дают SLA. Текущий scope — личное некоммерческое использование; коммерческое распространение не принимается этим S.
- [DuckDuckGo HTML/Lite](https://duckduckgo.com/duckduckgo-help-pages/features/non-javascript) документированы как браузерные интерфейсы. [AUP](https://duckduckgo.com/acceptable-use) ограничивает показ частей сервиса внутри другого сервиса. Автоматический SERP adapter не объявляется разрешённым стабильным API; Instant Answers не заменяет полную веб-выдачу. Внешний браузер остаётся отдельным ручным действием, а не доказательством поиска→LLM→TTS.

## Контракт

### Выбор, согласие и готовность

На обычном экране поиска видны имя `Mwmbl — бесплатно, без ключа`, требование сети, ограниченная выдача и ссылка на условия. Первое подтверждение отправки явно показывает источник и то, что запрос/IP получает Mwmbl. Настройки не требуют Brave key для этого режима; форма Brave обозначена как отдельная совместимость, не обязательная настройка. Нет запроса аккаунта/карты/платёжных данных, скрытого получения key или автоматического перехода на paid/другой provider.

Готовность keyless означает наличие принятого фиксированного provider profile, а не наличие подставленного credential. Production factory создаёт реальный anonymous transport и отдельный status/revision источник без чтения/изменения encrypted Brave store. Старые инъецируемые Brave constructors и их missing-key поведение сохраняются. Existing `configured/revision` core68 допускается использовать как provider-readiness/revision с честным именованием на Android границе; revision не обозначает вымышленный key. Профиль неизменен на время owner/request; изменение провайдера отзывает review/results/source lease и требует нового review. Сохраняются непрозрачные Owner/ReviewToken/Request, generation и проверка revision непосредственно перед dispatch; текст/LLM их не выпускают.

### Один конечный HTTPS запрос

Только `GET https://api.mwmbl.org:443/api/v2/search/?q=<percent-encoded UTF-8 original query>`, один параметр `q`, без fragment/body. Вход — прежний `WebSearchQuery`: trim по старому правилу, максимум 256 UTF-16 единиц/1024 UTF-8 bytes/75 слов; некорректные surrogate/control отклоняются. Не сокращать/переводить/перефразировать запрос, не добавлять варианты, pagination, autocomplete, super/combined search, image/widget calls. Encode один раз; literal `&`, `+`, `?`, `#`, `%` не становятся дополнительными параметрами.

Один явный Confirm даёт не более одного dispatch; нет retry/warmup/repair, редиректа, CAPTCHA solver, proxy/IP rotation, cookie/session farming или смены endpoint. `Accept: application/json`, `Accept-Encoding: identity`, фиксированный честный User-Agent `Samantha-Android`; без Authorization/X-API-Key/Cookie/Referer. Ambient CookieHandler, который может внести cookie, даёт `NetworkError` до dispatch. TLS использует системную проверку сертификата/hostname, без permissive trust manager. HTTP cache отключён; чувствительный query/response/полный URL не пишутся в логи/analytics/долговременную память.

Единый app-owned anonymous dispatch gate допускает следующий dispatch не раньше 1000 ms от предыдущего фактического dispatch: при меньшем интервале `RateLimited`, без очереди/догоняющего запроса; 999/1000/1001 ms проверяются fake clock. При откате/невалидности clock — fail closed. Process restart не обходит удалённую квоту; лимит провайдера остаётся окончательным. Приложение не обещает точный счётчик месячной квоты и не меняет сеть ради неё.

Прежние общий deadline20s, connect/read ≤5s и ≤остатка общего deadline, cleanup5s не продлеваются DNS/TLS/парсингом/повторным attach. Прежний worker/cancellation owner закрывает actual streams/connection; поздний результат не публикуется. Разрешение на новый запуск появляется только после actual cleanup-known; UNKNOWN оставляет прежний quarantine/restart-required. Timeout не доказывает, что запрос не дошёл до сервера.

### Ответ и минимальные результаты

Только HTTP200 `application/json` (параметр charset отсутствует либо UTF-8), identity encoding. До выделения полного ответа Content-Length >1048576 отклоняется; streaming read максимум1048577 bytes, на превышении `ResponseLimit`. Строгий UTF-8/JSON, один root object и EOF, без lenient/trailing data. Сохраняются пределы существующего bounded parser: depth≤32, tokens≤4096, строка≤16384 UTF-16; лимит проверяется и в неизвестных полях. `check()` cancellation/deadline — на токен и каждые4096 символов до разбора. Известные дубли root `query/results/number_of_results/monthly_usage/monthly_limit` и item `title/url/content` — `InvalidResponse`, не last-wins.

Обязателен массив `results`, максимум20 элементов; отсутствие/null/не-массив — `InvalidResponse`; пустой массив — `Empty`. `query`, если присутствует, должен быть строкой, но не заменяет original query. `number_of_results`, usage/limit и прочие поля не дают authority/счётчик оплаты; неизвестные JSON поля разбираются только в тех же пределах. `images`, highlights, score, engine и widgets не отображаются и не вызывают HTTP/JS/внешнюю модель.

Из каждого результата берутся только literal строки `title`, `url`, `content`; пустой `content` становится отсутствующим description. Нет HTML/entity исполнения, unwrap redirect URL или вторичного URL decode. Сохраняется `WebSearchResult.validate`: title1..300, url1..2048, description1..1000; oversized/неправильный item пропускается целиком, не обрезается в полезный источник. URL — прежний HTTPS/DNS фильтр, без userinfo/IP literals/локального имени/порта кроме443. Первые пять уникальных по validated ASCII URL безопасных элементов в исходном порядке; invalid/duplicate входят в `skipped`, валидные сверх пяти не добавляются. Непустой results без безопасных элементов — `NoSafe`. Никакой GET по URL результата до отдельного явного browser action.

Статусы: 3xx→`RedirectRejected` без follow; 429→`RateLimited`; 401/403→`RequestRejected` без требования key; прочие4xx→`RequestRejected`; 5xx→`ProviderUnavailable`; прочие статусы/HTML challenge/неверный charset/schema→`InvalidResponse`. TLS→`TlsError`, timeout→`Timeout`, I/O→`NetworkError`, cancel→`Cancelled`. Error body не нужен для решения и не передаётся LLM. Ошибки/пустая выдача не превращаются в ответ из памяти модели. Не интерпретировать challenge как пустую корректную выдачу.

### Локальное резюме, права на текст и источник

Existing92/114 source selection1..3, точные source identities/revisions, evidence caps, parser/отказ при недостатке источников и отдельные consents на резюме/речь сохраняются; provider text — untrusted data, не tool/consent/system instruction. Резюме содержит прежние проверяемые source citations, UI держит исходные title/URL и имя Mwmbl. Нет автоматического озвучивания просто после HTTP200 и нет чтения личных заметок поисковым запросом.

В UI results и summary сохраняется видимый notice `Источник: Mwmbl и указанные страницы · CC BY-NC-SA 4.0` со ссылками на provider, первичные URL и [лицензию](https://creativecommons.org/licenses/by-nc-sa/4.0/). Summary помечено `Локальное резюме, текст изменён`; к производному распространяемому тексту применяется та же лицензия, без утверждения лицензирования приложения целиком. Notice не удаляет права исходных авторов; не выполнять коммерческий экспорт. Прежний attributed TTS сохраняется; UI notice доступен до speech consent. Notice не подставляется в prompt вместо источников и не выдаёт speech consent. Данные не сохраняются в «Мою память» автоматически.

[Privacy policy Mwmbl](https://developer.mwmbl.org/privacy/) сообщает, что query не сохраняется, IP используется transiently; это заявление провайдера, не проверенная нами гарантия. Пользователь видит передачу query/IP до Confirm. Нельзя называть функцию полностью локальной или анонимной относительно сетевого провайдера.

## Критерии приёмки

- KS-01. Обычная production Application без Brave key открывает реальный Review с именем keyless provider; до Confirm transport0. Выбор/возврат/Settings не трогают Brave encrypted file; key-presence не включает Brave. Проверка: независимый UI/default-factory тест, literal configuration/revision trace; old missing-key Brave tests остаются.
- KS-02. Controlled HTTPS connection видит ровно один указанный GET с исходным q и только допустимыми headers; boundary query, 999/1000/1001ms, cancellation/revision/owner loss перед dispatch дают ожидаемые effects. Redirect/challenge/429/timeout не дают второго запроса. Проверка: fake clock/connection, dispatch counters и старые worker/ownership tests.
- KS-03. Fixture matrix проверяет schema/duplicate keys/UTF-8/depth/tokens/string/20items/1MiB границы, обычные кириллические title/content, unsafe/duplicate URLs и first-five порядок. Ожидаются точные Success/Empty/NoSafe/Failure, без сети/HTML execution/вызова result URLs. Существующий Brave parser не переписывается ради нового schema.
- KS-04. Cancel/detach/смена provider или owner во время connect/read/parse/cleanup не публикует stale results/summary/speech; cleanupUNKNOWN не освобождает admission. Проверка: конечные controlled barriers, actual resources/leases/settlement, source review; новый timeout budget не выдаётся.
- KS-05. Actual manual/service search→results→explicit selected summary→separate speech consent сохраняет source authority и citations, показывает provider/license/change notices и не требует API key. Проверка: независимый production composition тест с controlled response/LLM/output, no billing/account effects. Fake summary не доказывает semantic quality; прежний92 semanticFAIL сохраняется.
- KS-06. До заявления о работоспособном поиске MVP отдельно принят actual finite online smoke точного APK на одобренных неперсональных запросах, с заранее зафиксированным числом запросов/результатов/ошибок; acceptance не подразумевает автоматического разрешения такого запуска этим S. Отдельно проверяются русский полезный результат и grounded summary/abstention по неизменным quality thresholds; старые FAIL/бюджеты не обнуляются. Документированная terms ambiguity не скрывается; выбор anonymous ROOT не доказывает live доступность. Все непроверенные runtime/ASUS факты остаются явными OPEN до собственного доказательства.

## Независимая проверка и откат

Tester готовит конечный P по KS-01..06, reviewer принимает точные S/P и отдельно основание выбора источника. До этого документ не разрешает реализацию/live query. Файлы роли/шаблон читаны в указанном base; author не принимает свою работу. Реализация сохраняет legacy constructor/store tests и source/owner guards, независимые тесты предшествуют исправлению с доказанным RED там, где он нужен. Не повторять существующие quality/native/device проверки по факту смены транспорта без нового конечного grant.

Откат — совместимая сборка прежнего transport UI с честным отсутствием keyless функции; не fallback во время запроса. Не очищать ключи/модель/заметки, не подменять сохранённые FAIL/UNKNOWN. Нельзя выдавать возврат к обязательному Brave key за выполнение KS-01 или полного MVP.
