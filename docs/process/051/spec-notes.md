# #51: основания и передача S51 1.1

Статус: draft для отдельного тестировщика и независимого ревьюера, без приёмки и кода.
Рабочая база `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`, `feat/51-web-search`.
Разрешены только этот файл и `docs/specs/051-web-search.md`. Запись журнала, GitHub/CI,
provider account/billing, телефон, kits и старые отчёты не входят в задание.

## Проверенные официальные источники

Проверено через браузер 2026-12-27. Реальные поисковые запросы не отправлялись, ключи
не создавались. Выбран документированный API, не scraping.

- [Brave Web Search service](https://api-dashboard.search.brave.com/documentation/services/web-search): официальный HTTPS endpoint, GET и POST, ключ в subscription header, web results. Это основание выбора провайдера; не обещание доступности любого аккаунта.
- [Brave POST reference](https://api-dashboard.search.brave.com/api-reference/web/search/post): JSON body, required q и x-subscription-token; provider q limit 600 characters/75 words, count до 20, параметры поиска. S51 устанавливает собственные более узкие query/count limits и фиксированный набор параметров. POST result_filter имеет тип string[], поэтому используется ["web"], не GET comma string.
- [Brave GET reference](https://api-dashboard.search.brave.com/api-reference/web/search/get): дополнительная сверка семантики результатов; GET не используется в production контракте.
- [Brave pricing](https://api-dashboard.search.brave.com/documentation/pricing): доступ зависит от аккаунта/тарифа. Цены и бесплатные квоты в контракт не копируются и не гарантируются. Пользователь управляет аккаунтом вне приложения.

Надёжный бесплатный keyless общий web API в этом исследовании не подтверждён.
Это не утверждение, что таких API вообще нет. Выбор BYOK позволяет явный SetupRequired,
документированную интеграцию и отсутствие скрытой отправки через сторонний proxy.
Секрет приложения не встраивается в APK. Qwen synthesis/TTS остаются отдельной поставкой.

## Прочитанные привязки

Все файлы ниже прочитаны из указанной базы. SHA-256 точных байтов:

| Файл | SHA-256 |
| --- | --- |
| AGENTS.md | c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403 |
| agents/README.md | 3cdeb44d26e0858dd5a40e4a029c7c874a9f80499b9cd89be602269f34fac04c |
| agents/technical-writer/INSTRUCTIONS.md | c2810dbc639803a5d8803c9908e6eec8a99bb46f69ddbdda8022d9701988a0b7 |
| agents/technical-writer/TOOLS.md | 33d02e439a76917336a46f92afe56767105cac9386deb00e6aabcd16c96556af |
| docs/spec-template.md | 5b256cac023eb9b86cff4cc5905a36cd428936320df012796182730ea5dd308a |
| app/src/main/java/com/samantha/assistant/HomeActivity.kt | 50d834580b56486e32f841fc6541f4e0b8fff83a8b99f16a3a2b4a122fa71420 |
| app/src/main/java/com/samantha/assistant/SettingsActivity.kt | 7e6a6c50a609c1779a51fb8b27bbd444c816c76df3fd85e2087c822a69306895 |
| app/src/main/java/com/samantha/assistant/UiStyle.kt | 0bb5995b123d5f864a102ddd2919e407f20505b17a7c194ed6e52b2b718083cc |
| app/src/main/java/com/samantha/assistant/AndroidMemoryStorage.kt | 5fefffe4f453fc96f8d62abc67cc308f89151f0aae46857f762aec5f7799ee8e |
| core/src/main/kotlin/com/samantha/core/CommandParser.kt | 572a767b084795af9bc28a944f37fc23b8e6d1e0e7dee178ee7892b4ee5b9b33 |
| app/src/main/AndroidManifest.xml | f8d79731a9f30a0f0f95d82367531c4dcbae296fc27d9692f6edc7b0c65deda0 |
| app/src/main/res/xml/data_extraction_rules.xml | b0e88f2e1ffb1c8de5783db430a938f0bb86987ded7aca3b5cf77590247ae09d |

Home пока имеет voice/local-answer entry; новый web entry нужен отдельно. Settings имеет
секции permissions/voice/diagnostics/license, отдельная web section не существует.
CommandParser распознаёт SearchWeb, но не даёт разрешения на сеть. Manifest не содержит
INTERNET; восемь Back attributes исходной версии сохраняются. UiStyle уже задаёт OS1
palette/insets/48dp controls; менять глобальный navigation enum не требуется.
AndroidMemoryStorage показывает существующий Keystore/noBackup pattern, но его alias,
формат и данные переиспользовать для web credentials запрещено. Backup exclusions сохраняются.

## Передача и открытые основания

S51 содержит восемь AC, все NOT_CHECKED. Следующий получатель — отдельный тестировщик,
затем независимый ревьюер точных spec/plan SHA. Commit/spec/notes SHA выдаются внешней
передачей после записи; документация не содержит самоссылочного accepted receipt.
Открыты независимый план, pre-code review, реализация, все фактические AC/CI и live smoke.
Provider documentation не заменяет live ответ с пользовательским ключом. Fixture transport,
actual Android Keystore instrumentation и live network должны иметь разные evidence labels.

Риски для review: bounded JSON parser/response compatibility, total deadline при blocked
DNS/TLS, serial ownership после cleanup timeout, lifecycle при внешнем браузере, atomic
credential replacement, приемлемость обязательного BYOK. Никаких обещаний бесплатного
тарифа или недоказанного удаления всех heap/IME/provider copies. Общие Home/Settings/
Manifest/resources меняет один интегратор, после freeze контракта. Другие задачи могут
продолжаться параллельно в собственных worktree; PASS #49 не считается проверкой #51.

На этапе документации проверяются только diff/Markdown/local links. Полный make check,
Android build/CI и hardware здесь не выполняются по ограничению задания. Это не PASS
будущей реализации и не основание закрыть issue.

## Ревизия 1.1 до реализации

Родитель: S51 1.0 commit `cae0bdd24c4d7111a9b49180c0e57bb4adff9aed`.
Исходные SHA-256: spec `f9c27aeff170dbb5d9663d0149d3e2d6da9cb4520a96b2024882a5173f7ab656`,
notes `75f28076ac6468f4a73f5ab3c0ea2694ee573ada979e07bf7b8cc58134af7e25`.
История 1.0 сохраняется. Прочитан независимый предварительный review:
`/tmp/samantha51-precode-review-S51-preliminary.md`, SHA-256
`2cd45c2fa32b80d3f25a67e5b988fe0baadb41f6ab22139bfa3eb2ee9efa2d85`.
Решение review — NEEDS_CLARIFICATION, не приёмка spec/плана и не разрешение кода.

P51-01: разделены fatal ошибки всего ответа и пропуск отдельной записи по решению
архитектора. Контрпример: `results=[{"title":1,"url":"https://example.com"},
{"title":"Valid","url":"https://example.org"}]` при корректном search/web контейнере:
первая запись пропускается, вторая показывается; не whole InvalidResponse.
Дубль title/url/description внутри первой записи всё равно fatal. Unknown data обходятся
полностью с global limits; дубли unknown keys сами по себе не fatal known-key error.
Missing/null description остаётся допустимым, пустая присутствующая строка — invalid item.
P51-02: задан точный подсчёт BEGIN/END containers, NAME и primitives; NAME не удваивается,
whitespace/END_DOCUMENT не считаются; root depth1, primitives0, depth32 и tokens4096
включительны. Error mapping фиксирует InvalidResponse против ResponseLimit, чтобы план
не выбирал observable policy самостоятельно.

Architecture wording: core не импортирует Android; Android adapters используют core ports.
Watchpoints review сохраняются: fresh authorization после blocking credential access до
connection/write, cancellation-registration races, deadline с key access, blocked close без
main-thread IO, owner-only late cleanup, storage failure/фактический статус, повторная
проверка current result URI до browser dispatch, normal Back новых Activity. Это последствия
прежнего контракта, а не новые продуктовые функции. Документированный POST/BYOK и границы
live/hardware не меняются. Ровно восемь AC, все NOT_CHECKED. Отдельный exact plan и
независимое принятие по-прежнему обязательны. Ни кода, ни сетевого поиска в ревизии нет.
