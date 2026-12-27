# Явный интернет-поиск: спецификация #51

## Назначение и версии

Версия S51 1.1, проект «Саманта». Задание: [issue #51](https://github.com/Poltava49/stella_android/issues/51).
База: `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`, ветка `feat/51-web-search`.
Технический писатель и архитектор: назначенный агент `full_speech_final_writer`.
Статус: **DRAFT, не принято, реализация не разрешена этим документом**.
Отдельный тестировщик и независимый ревьюер назначаются интегратором. Точные версии S51,
плана проверок и их SHA-256 будут связаны внешним решением до зависимого кода.
Это не самоприёмка; собственный commit SHA хранится во внешней передаче без самоссылки.
Использован [канонический шаблон](../spec-template.md); основания и прочитанные версии —
в [заметках](../process/051/spec-notes.md). Формат передачи: [handoff](../../agents/templates/handoff.md),
плана: [test-plan](../../agents/templates/test-plan.md). Пока отдельный план не принят, AC открыты.

## Цель и границы

Первая поставка позволяет вручную ввести запрос, подтвердить его передачу поисковому
провайдеру и получить до пяти результатов с HTTPS-источниками. Есть отмена и понятные ошибки.
Без ключа приложение показывает настройку; фикстуры не подменяют реальный сетевой адаптер.
Это часть web MVP. Сводка Qwen по источникам, TTS результатов, голосовой запуск, wake word,
автоматический поиск, история, пагинация и загрузка страниц не входят в #51.

Никакие заметки, распознанная речь, аудио или локальные ответы не подставляются в запрос.
`CommandIntent.SearchWeb` остаётся предложением парсера без полномочий исполнения.
Человек может сам ввести чувствительный текст; подтверждение предупреждает о передаче.
Поиск раскрывает провайдеру запрос, IP и ключ аккаунта. Отмена не отзывает уже отправленный
запрос и не исключает списание у провайдера. Аппаратные проверки отложены пользователем;
их отсутствие не маскируется результатами эмулятора и не блокирует эту software-поставку.

## Контракт

### Провайдер и запрос

Выбран Brave Search API с собственным ключом пользователя (BYOK). Это документированный
HTTPS API; scraping и неофициальные прокси запрещены. Тариф проверяет пользователь вне
приложения. Бесплатная квота и доступность без оплаты не обещаются; приложение не создаёт
аккаунт и не меняет биллинг. Без ключа результат `SetupRequired`, сетевых обращений нет.
Официальные основания и дата проверки приведены в заметках.

Вход — новая строка из поля поиска. Нормализация: `trim { it.isWhitespace() }`, без иных
замен, сокращений или исправления орфографии. После trim допустимы 1..256 кодовых единиц
UTF-16, не более 1024 байт UTF-8 и 75 слов (непустые последовательности между
`Char.isWhitespace()`). Непарные суррогаты и символы Unicode категории Cc запрещены.
Проверки выполняются до сети; границы включительны. Пустая строка даёт `InvalidQuery`.

«Найти» открывает подтверждение с точным нормализованным запросом, именем Brave и текстом
о передаче/возможной оплате. Только отдельное нажатие «Отправить запрос» создаёт одноразовое
разрешение на этот запрос и текущую версию ключа. Back/«Отмена» не отправляют запрос.
Изменение текста, ключа, уход с экрана или повторное создание Activity отменяют разрешение.
Повторные нажатия не создают второй запрос. Повтор после ошибки требует нового подтверждения.
Набор текста, вход в настройки и сохранение ключа не выполняют сетевую проверку ключа.

Реальный адаптер использует `HttpsURLConnection`, системную проверку сертификатов и имени
узла; без новых сетевых зависимостей и без собственного TrustManager. Единственная цель:
`POST https://api.search.brave.com:443/res/v1/web/search`, URL без query, userinfo или fragment.
Endpoint не редактируется пользователем. JSON содержит только:

```json
{"q":"<confirmed query>","count":5,"offset":0,"country":"ALL","search_lang":"ru","safesearch":"strict","spellcheck":false,"text_decorations":false,"result_filter":["web"],"extra_snippets":false,"enable_rich_callback":false,"operators":false}
```

Заголовки приложения: `X-Subscription-Token`, `Accept: application/json`,
`Content-Type: application/json; charset=utf-8`, `Accept-Encoding: identity` и фиксированный
`User-Agent: Samantha-Android`. Нет координат, device/account identifiers, cookies, referrer,
истории, заметок, диагностического контекста и дополнительных полей. Ключ находится только
в заголовке этого allowlisted запроса. Все 3xx отклоняются без перехода; HTTP запрещён.
HTTP cache и сохранение cookies отключены; запроса к страницам результатов нет.
Нет fallback-провайдера, автоматического повтора, фона, WorkManager или сервиса.

### Ответ и внешние ссылки

Лимит тела — 1 048 576 байт, включая неизвестную длину и chunked transfer: чтение обрывается
на первом лишнем байте. `Content-Length` выше лимита отклоняется до чтения. Принимаются
только HTTP 200, JSON media type и UTF-8 (отсутствие charset означает UTF-8).
`Content-Encoding` отсутствует либо `identity`; сжатие отклоняется, распаковки нет.
JSON читается с глубиной не более 32 и суммарно не более 4096 токенов, включая неизвестные
и пропускаемые данные. Depth — число одновременно открытых object/array; корневой object
имеет depth 1, primitives глубину не добавляют. Один token даёт каждое событие
`BEGIN_OBJECT`, `END_OBJECT`, `BEGIN_ARRAY`, `END_ARRAY`, `NAME` и каждое primitive значение
`STRING`, `NUMBER`, `BOOLEAN`, `NULL`. Имя считается только как NAME, без второго STRING.
Whitespace и END_DOCUMENT не считаются. 4096 включительно допустимо, 4097 — fatal.
Каждое имя/строка JSON ограничены 16 384 кодовыми единицами UTF-16 включительно.

Корень — объект с обязательным `type="search"`. Отсутствующий/null `web` означает пустой
список; присутствующий non-null `web` — объект, его отсутствующий/null `results` — пустой
список, иначе массив не более 20 записей включительно.
Fatal для всего ответа: malformed JSON/UTF-8; превышение общих bytes/string/depth/token
лимитов; неверный root/type/web/results container; более 20 элементов results; дубликат
schema-known ключа. Known keys считаются по непосредственному контейнеру: root `type`/`web`,
web `results`, result item `title`/`url`/`description`. Дубль такого ключа fatal даже внутри
уже невалидной записи. Unknown keys и их значения полностью учитываются в общих лимитах;
дубли unknown keys сами по себе не являются known-key ошибкой. Known-key правило не
распространяет имена полей рекурсивно на произвольные unknown вложенные объекты.

Невалидная отдельная запись пропускается: non-object item, отсутствующие или неправильного
типа title/url, пустые title/url, превышение их field caps, неправильного типа/пустой/слишком
длинный description либо небезопасный URL. Для title field cap 300 UTF-16, для url 2048,
для description 1000, все включительны. Description может отсутствовать или быть null;
если это строка, она должна быть непустой. Все данные невалидной записи, включая вложенные,
всё равно обходятся с общими лимитами и fatal known-key правилом. Превышение общего
16 384 string cap остаётся fatal, даже если меньший field cap уже нарушен.
Ошибка media type/charset/content encoding, malformed JSON/UTF-8, schema/container/type
или known-key duplicate даёт `InvalidResponse`; превышение общих bytes/string/depth/token
лимитов или 20 элементов даёт `ResponseLimit`. Обе ошибки исключают частичный результат.
Выводятся первые пять допустимых
уникальных URL в порядке провайдера; дубликаты определяются по итоговой ASCII URI.
Ноль исходных записей — `EmptyResults`; только отклонённые записи — `NoSafeResults`.
Смешанный набор показывает допустимые записи и количество пропущенных, без сырого ответа.

Допустимая ссылка — абсолютная HTTPS URI, ASCII DNS host с минимум двумя labels,
без userinfo, управляющих символов и порта кроме отсутствующего/443. Unicode host,
IP literals, localhost и суффиксы `.localhost`, `.local`, `.internal` запрещены.
Пустые labels и некорректный DNS syntax запрещены; IDN допустим только в ASCII punycode.
DNS для фильтрации не разрешается. Это фильтр URI, не обещание проверки содержимого сайта
или защиты внешнего браузера от DNS rebinding. App никогда не загружает страницы сама.

Заголовок, описание и полный URL отображаются как обычный текст, без HTML, WebView,
автоссылок, remote images и выполнения инструкций из ответа. Отдельная кнопка
«Открыть источник в браузере» повторно проверяет URL текущего результата и выполняет
`ACTION_VIEW`/`CATEGORY_BROWSABLE` только по этому нажатию. Передача браузеру включает
только выбранную URI, без ключа, query extras, URI grants или прочего private payload.
Нет обработчика — `BrowserUnavailable`. Возврат из браузера не восстанавливает результаты.
Результат — выдача провайдера, не подтверждение достоверности или свежести страницы.

### Состояния, лимиты и жизненный цикл

Предметная модель в core: `Draft`, `Review`, `Searching`, `Results`, `EmptyResults`,
`Error`, `Cancelled`, `Stopping`, `RestartRequired`. Типы ошибок закрытые; приватные строки
в `toString`, exception messages и диагностических payload запрещены.
У каждой попытки есть непрозрачный generation token и версия credential. Completion
меняет UI только при совпадении token, версии и активного lifecycle владельца.
Ни одна отменённая/старая попытка не может открыть браузер, восстановить текст или результаты.

Одна сетевая операция на процесс. Connect timeout 5 с, read timeout 5 с; общий deadline
20 с от положительного подтверждения включает доступ к ключу, connect, чтение и parse.
Счётчик времени монотонный. Сеть и Keystore/file IO не выполняются на main thread.
При отмене/дедлайне UI немедленно инвалидирует token, очищает private payload и инициирует
закрытие stream/connection. Физическое прерывание DNS/TLS не обещается: serial barrier
остаётся занят до фактического завершения worker. Пока он занят — `Stopping`, второй
worker/запрос не запускается. Если через 5 с cleanup worker не завершён — `RestartRequired`:
поиск заблокирован до перезапуска процесса, старый late success/finally не снимает блокировку
и не меняет владение новой сессии. Не создаются замещающие бесконечные workers.
При обычном завершении cleanup barrier освобождает только его владелец, затем возможна
новая попытка с новым подтверждением. Замена/удаление ключа соблюдает тот же barrier.

Back, `onStop`, recreate, background и переход в настройки отменяют попытку и очищают поле,
Review, результаты и ключевой ввод; callback старой Activity игнорируется. Новая Activity
начинает с пустого Draft, без autoquery. Ничего приватного не сохраняется в saved state,
ViewModel, Intent, preferences или базе. Новые Activity `exported=false`, без deeplink
и входящих extras. `FLAG_SECURE` ставится до private UI, включая подтверждение.
Input saving, autofill, suggestions и personalized learning отключены где доступны.
Это ограничивает приложение, но не гарантирует удаление копий у сторонней клавиатуры.
Нельзя обещать нулевые копии Java String в heap; mutable временные буферы стираются best effort.

### Ключ и ошибки

Отдельный `WebSearchCredentialStore`: Android Keystore AES-256-GCM, новый случайный IV
на запись, отдельный alias и атомарный bounded ciphertext-файл в `noBackupFilesDir`.
Нельзя использовать alias/файл заметок. Существующие backup exclusions и allowBackup=false
сохраняются. Ключ не попадает в ресурсы, исходники, сборку, логи, crash diagnostics, clipboard,
Intent, saved state или backup. Из шифрованного файла читается не более 4096 байт.
Неверный формат/ключ/тег/отсутствующий Keystore alias при существующем ciphertext —
`CredentialStorageError`, без молчаливой перезаписи или автосоздания нового ключа поверх данных.

Настройки показывают только «Ключ настроен/не настроен» и пустое masked поле замены.
Допустим ввод 1..512 ASCII символов 0x21..0x7E, без trim; пробелы, пустой ввод и CR/LF
отклоняются без изменения старого ключа. «Сохранить» явно создаёт/заменяет ключ, без сети;
«Удалить ключ» — отдельное подтверждаемое действие, без backup. Успешная замена/удаление
увеличивает credential revision и инвалидирует все текущие согласия/результаты.
Failed write/delete сохраняет фактический старый статус либо `CredentialStorageError`;
успех не заявляется без проверки записи. После ухода из настроек ввод очищается.

Ошибки: `InvalidQuery`, `SetupRequired`, `CredentialStorageError`, `AuthenticationFailed`
(401/403), `RateLimited` (429), `ProviderUnavailable` (5xx), `RequestRejected` (прочие 4xx),
`RedirectRejected` (3xx), `NetworkError`, `TlsError`, `Timeout`, `ResponseLimit`,
`InvalidResponse`, `BrowserUnavailable`, `Busy`, `RestartRequired`. Сообщения локальные,
без тела ошибки провайдера, заголовков, URL запроса, query, ключа или сырых исключений.
Пользователь видит причину и доступное действие. 429 не запускает retry по Retry-After.
Неизвестный исход отправки означает возможный расход у провайдера; сверки через API нет,
повтор возможен только вручную после нового предупреждения и подтверждения.

### Архитектура и интеграция

Общие domain interfaces фиксируются до параллельного кода:

- `WebSearchQuery` создаётся только валидатором из нормализованной строки.
- `WebSearchCredentialStatus(configured: Boolean, revision: Long)` не содержит ключ.
- `AuthorizedWebSearchRequest(query: WebSearchQuery, generation: Long, credentialRevision: Long)` создаётся controller только из актуального Review после положительного consent.
- `WebSearchResult(title: String, url: String, description: String?)` содержит только проверенные поля; `WebSearchOutcome` — закрытый success/empty/error/cancel result.
- `WebSearchTransport.execute(request: AuthorizedWebSearchRequest, cancellation: WebSearchCancellation): WebSearchOutcome` — blocking worker-only port; production adapter проверяет revision перед IO. `WebSearchCancellation` предоставляет thread-safe `isCancelled` и регистрацию закрытия connection; не содержит Android types.
- `WebSearchClock.elapsedMillis(): Long` — monotonic clock port. `WebSearchController` принимает явные input/confirm/cancel/credential/lifecycle/completion события и выдаёт состояния/одноразовые start/cancel effects, без IO. Worker barrier принадлежит одному process coordinator, не Activity.

Секрет и его persistence принадлежат Android adapter: constructor получает отдельный
`WebSearchCredentialStore`; `status`, `replace`, `delete`, `readForRevision` — worker-only
операции с закрытыми success/error результатами. `readForRevision` не возвращает ключ в
core/controller/UI и fail-closed при смене revision. Core не импортирует Android types; Android adapters используют и реализуют core ports.
Точные Kotlin файлы/visibility и тестовые фабрики закрепляются foundation после pre-code review;
смысл port, входы, outcomes и ownership нельзя менять без новой версии контракта.
Новые core `WebSearch*` задают валидаторы, модели, cancellation/ownership. Новые Android `WebSearchActivity`, `WebSearchSettingsActivity`,
`BraveWebSearchAdapter`, `AndroidWebSearchCredentialStore` реализуют платформенные границы.
Тестовые endpoints/credentials доступны только test wiring; production endpoint неизменяем.
Не связывать новый domain с MemoryRepository, ASR, TTS, LocalAnswer или auto command executor.

Home получает отдельную кнопку «Поиск в интернете». Settings получает отдельную секцию
«Интернет-поиск»: провайдер, статус ключа и переход в новые настройки. Интернет-поиск не
требует разрешения микрофона/Bluetooth/notifications, запуска аудио или изменения assistant role.
В Manifest добавляется только permission INTERNET и две nonexported Activity; восемь
существующих Back-флагов не меняются. Для двух новых Activity задаётся
`enableOnBackInvokedCallback=false`, нормальный Back проверяется отдельно на API 33.
UiStyle/OS1 palette используются без смены глобальной навигации. Поля и кнопки доступны
при fontScale 2.0, имеют понятные labels и минимум 48dp touch targets; IME не закрывает действия.

Конфликтные общие файлы: HomeActivity, SettingsActivity, AndroidManifest, resources IDs/strings
(если нужны). Их меняет один интегратор после принятия документов; независимые исполнители
получают новые WebSearch/core файлы в отдельных worktree. UiStyle, CommandParser, memory,
аудио, native/model, SDK/dependencies, #49 evidence и старые install kits не меняются.

## Критерии приёмки

Каждый AC обязателен для software scope #51; пока все **NOT_CHECKED**.
Отдельный тестировщик определит точные команды, fixtures и bindings до кода.

| AC | Дано / когда / тогда | Проверка и ожидаемое доказательство |
| --- | --- | --- |
| AC-01 | Ввод граничного/невалидного запроса и подтверждение/отказ: нормализация точна; без нового согласия нет сети; double tap даёт одну попытку. | Core boundary cases UTF-16/UTF-8/75 слов/controls/surrogates и UI Review/Back/edit; счётчик transport 0/1, exact confirmed body. |
| AC-02 | Нет ключа, замена, пустой ввод, удаление, повреждённый storage: typed status, атомарность, revision, отдельное шифрованное хранение без утечки. | Actual Android Keystore/noBackup instrumentation плюс fixtures corrupt/failed IO; редактированные evidence без ключей, byte checks ciphertext и alias separation; audit no backup/log/Intent/secret persistence. |
| AC-03 | Подтверждён запрос с ключом: production adapter формирует ровно allowlisted HTTPS POST, без перенаправлений/лишних данных/retry. | Transport boundary fixture через реальный adapter с controlled HttpsURLConnection, exact method/headers/body/count; production endpoint/TLS source audit. Live API отдельно NOT_CHECKED без ключа. |
| AC-04 | Ответ нормальный/пустой/враждебный/слишком большой/сжатый: bounded parse, до пяти безопасных результатов, различение Empty/NoSafe/ошибок. | UTF-8, bytes/depth/tokens/string/entry boundaries, unsafe URI/duplicate fixtures; plain text UI и отсутствие дополнительных fetch. |
| AC-05 | Cancel/deadline/blocked IO/late callbacks: немедленная invalidation, один worker, barrier и RestartRequired, без stale result/ownership loss. | Детерминированные event/clock tests connect/read/parse/cleanup и late success/finally, включая replacement ключа; счётчики запросов и owners, без sleeps как oracle. |
| AC-06 | Stop/recreate/Back/settings/browser/process restart: private state не восстановлен, старое разрешение не используется. | Activity lifecycle tests, explicit browser tap/нет handler, FLAG_SECURE до content, запрет saved state/extras/autofill; Android screenshot fixtures только с синтетическим текстом; sentinel audit no query/results persistence. |
| AC-07 | Auth/rate/HTTP/TLS/offline/timeout/unknown outcome: закрытые ошибки и понятные действия, ни утечки, ни auto retry. | Fixtures всех error branches, no raw provider body/exception/secret/query в UI errors/logs, новый consent перед manual retry. |
| AC-08 | Home/Settings вводят в отдельный поиск при запрещённом микрофоне; другие функции не запускают поиск. | UI navigation/Back API33/fontScale2.0/IME/touch labels; manifest audit INTERNET+2 false-exported activities, восемь прежних Back flags сохранены; parser/ASR/memory zero-call regression. Полные применимые make check/core/Android/UI, прежние 167 core и 199 UI без ослабления; нужные новые web images/oracles задаёт независимый план, без ритуального копирования CASE/PNG gate #49. Exact candidate/own CI/tester/reviewer; live/hardware отдельно NOT_CHECKED. |

## Независимая проверка и откат

До кода независимый ревьюер принимает точные S51 и отдельный план тестировщика.
Изменение контракта/значимого плана требует нового принятия; нельзя ослабить AC ради GREEN.
После кода авторские проверки дополняются независимым tester report и независимым review
того же candidate с его собственным CI. Ни этот документ, ни fixture PASS не подтверждают
доступность live Brave, оплату/лимиты конкретного аккаунта или работу на ASUS.
Live smoke — отдельная добровольная проверка пользователя с его ключом и синтетическим
запросом; без ключа честный NOT_CHECKED допустим для software AC-03, но не «live PASS».
#49, аппаратные issue и перенос main не принимаются/не закрываются этой задачей.

Откат — отдельный проверенный revert #51 без переписывания истории и без затрагивания
заметок/аудио/моделей. Удаление web-функции прекращает доступ к её credential; оставшийся
отдельный encrypted noBackup-файл не используется другими модулями. Удалить ключ можно
явно в настройках до отката; стирание заметок, uninstall, downgrade старым APK и телефонные
действия не являются автоматическим rollback. Проверка отката: нет web entry/network,
остальные функции и хранилище заметок сохранены. Аппаратная процедура — будущий этап.
