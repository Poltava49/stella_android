# #73: ручной интернет-поиск Android, спецификация 1.2

Issue #73, parent [#51](https://github.com/Poltava49/stella_android/issues/51), конечный voice MVP — #72.
База `b07989bedbf9e0f2eaec0701ac0bacc8baf4c70f`, feat/73-web-search-android. DRAFT/NOT ACCEPTED.
Writer/архитектор asr_repeatability_research; интегратор root, tester/reviewer отдельные.
[Источник и handoff](../process/073/spec-notes.md). Прочитаны AGENTS, writer INSTRUCTIONS/TOOLS, template/handoff.

## Цель и границы

Пользователь входит с Home, настраивает собственный Brave key, вручную вводит запрос, видит consent,
отправляет один настоящий HTTPS запрос и получает до5 результатов/ссылки/отмену/ошибки.
S51v1.1 и P51 сохраняются нормативными для ограничений/приватности; этот документ задаёт Android binding,
не объявляет старый DRAFT принятым. После независимого принятия S73/P73 root разрешает только этот срез.
Не входят voice-web, TTS, локальная сводка, history, notes/ASR queries, wake/FGS, live billing/account setup.
Нет fake production search, новых dependencies/SDK/CI/models/ASR/oracle/guard изменений.

Официальные [Brave service docs](https://api-dashboard.search.brave.com/documentation/services/web-search)
и [POST reference](https://api-dashboard.search.brave.com/api-reference/web/search/post) проверены28.12.2026:
POST с JSON на queryless /res/v1/web/search поддержан; q допускает600characters/75words,
result_filter — string array. S51 меньший query limit и ["web"] совместимы. GET-only конфликта не найдено.
Это source/API проверка, не live запрос, гарантия тарифа/квоты или доступности ключа пользователя.

## Область файлов и параллельные зоны

Все новые Android Kotlin файлы — app/src/main/java/com/samantha/assistant/:
- Shared boundary до parallel code: `WebSearchPorts.kt`; его закрепляет один интегратор.
- Store зона: `AndroidWebSearchCredentialStore.kt`, tests `WebSearchCredentialStoreTest.kt`.
- Transport зона: `BraveWebSearchAdapter.kt`, `WebSearchResponseParser.kt`, tests `BraveWebSearchAdapterTest.kt`.
- UI/coordinator зона: `WebSearchCoordinator.kt`, `WebSearchActivity.kt`, `WebSearchSettingsActivity.kt`,
  tests `WebSearchProductUiTest.kt`, `WebSearchCoordinatorTest.kt`.
Тестовые файлы — app/src/androidTest/java/com/samantha/assistant/; helpers внутри своих файлов.
Дополнительный debug-only scope1.1: app/src/debug/java/com/samantha/assistant/WebSearchStoreProbeService.kt
и app/src/debug/AndroidManifest.xml. Existing WebSearchCredentialStoreTest.kt проверяет этот probe;
новых permissions/CI/Orchestrator/clearPackageData изменений нет. В release probe отсутствует.
Один интегратор меняет HomeActivity.kt, SettingsActivity.kt, AndroidManifest.xml и новые ресурсы
app/src/main/res/values/web_search_strings.xml, web_search_ids.xml. Разные исполнители не редактируют общие файлы.
Core WebSearchController/Query/Result/Uri и старые tests неизменны; app theme/UiStyle не переписываются.
Новые Activity non-exported, enableOnBackInvokedCallback=false, INTERNET единственное добавляемое permission.
Восемь прежних Back flags, backup exclusions/allowBackup=false сохраняются.

## Общие ports: узкая граница до реализации

Все типы ниже в WebSearchPorts.kt; используют existing WebSearchController.Request/Outcome/Code.
`CredentialStatus(configured:Boolean,revision:Long)` без ключа; `CredentialResult<T>` только Success(value)
или Failure(Code.CredentialStorageError). `WebSearchCredentialStore.status()/replace(CharArray)/delete()` — worker-only.
`readForRevision(expectedRevision, use:(CharArray)->Outcome):Outcome` удерживает ключ только внутри callback;
нет ключа/другая revision/ошибка дают существующий typed outcome, callback не вызывается.
Callback не получает authority: adapter обязан отдельно recheck после получения ключа, непосредственно до dispatch.
`SearchCancellation`: isCancelled:Boolean, registerClose(close:()->Unit), throwIfCancelled(); повторный cancel идемпотентен.
Late register после cancel немедленно закрывает ресурс; callbacks ровноодин раз, исключение cleanup не означает exit.
`DispatchGate.allowed(request):Boolean`: synchronous serialized Event.Recheck текущего request, без UI/секрета.
`SearchTransport.execute(request,deadlineElapsedMs,cancellation,gate):Outcome` — blocking worker-only.
`BraveWebSearchAdapter(store,clock,connectionFactory)` реализует port; default factory открывает только фиксированный
S51 HTTPS endpoint. Test-only controlled HttpsURLConnection factory не превращается в пользовательскую настройку.
Parser получает bounded bytes и возвращает existing Outcome; helpers не меняют core API и не публикуют raw diagnostics.
Все boundary toString/ошибки redacted, без query/key/provider body/cause/URL запроса.

## Coordinator, lifecycle и worker barrier

Один process WebSearchCoordinator владеет одним WebSearchController68; события/обращения snapshot на main.
Controller core не меняется. Activity получает Owner только через Attach, stale callbacks не получают authority.
Worker для transport/store один на процесс; смена Activity не создаёт второй controller или worker.
Start effect захватывается однократно; queued dispatch не даёт запрос после Cancel/Detach/key revision change.
Перед key read проверяются cancel/deadline; сразу после key read worker сверяет readForRevision с request.revision; gate.allowed(request) проверяет current
coordinator credential revision и выполняет main-serialized Recheck. Gate не читает Keystore на main. Никакого dispatch из saved effect без recheck; после положительного recheck нет очереди перед
первым connect/getOutputStream. Отмена после начала IO не отзывает уже отправленный запрос.
Revision mutation обрабатывается через coordinator: сначала отзыв согласия/результатов и cancel текущей операции,
затем ожидание actual worker exit; до него ни нового поиска, ни записи/удаления ключа.
Main не блокируется join. Независимое наблюдение thread termination после finally/close, а не лишь callback
из finally, разрешает Finished(cleanupKnown=true). Worker outcomes публикуются только после actual exit;
unknown cleanup/close failure сообщает cleanupKnown=false и сохраняет sticky RestartRequired.
Один bounded main Tick pump действует при Searching/Stopping; Event.Recheck перед отправкой всегда проверяет now.
Connect/read5s, общий20s от Confirm включает key read/connect/read/parse. Cancel логически отзывает немедленно,
закрывает зарегистрированные streams/connection; физическое прерывание DNS/TLS не обещается.
Actual exit не подтверждён за5s от отмены →RestartRequired, не снимается поздним exit/новой Activity.
Не создавать заменяющий singleton в живом процессе. Throwable не публикует сырые сообщения;
fatal Error закрывает authority, actual cleanup остаётся обязанностью владельца.

## Store, HTTPS и parser

Keystore AES-256-GCM с отдельным alias `samantha.websearch.credentials.v1`, случайный fresh IV на replace.
Atomic bounded envelope `noBackupFilesDir/web-search-credentials-v1` содержит version/revision/configured/IV/ciphertext;
revision и configured аутентифицированы GCM, revision>=0 и checked increment без wrap. Пустое состояние имеет
revision0; delete атомарно сохраняет encrypted tombstone без ключа с новой revision, не сбрасывает счётчик.
Не переиспользовать storage/alias заметок. Cap всего файла4096bytes до parse; поля/schema bounded/exact,
неверный tag/format/alias при существующем envelope →CredentialStorageError, без silent reset/overwrite.
Status не выдаёт key; отсутствие файла означает SetupRequired. Проверенный successful replace/delete увеличивает
revision один раз; failure не изображает успех, следующий status отражает фактический durable state или error.
Durability требует explicit FileDescriptor.sync() на stream ДО AtomicFile.finishWrite и fsync parent directory
ПОСЛЕ rename/finishWrite. Только затем authenticated readback и Success. AtomicFile.finishWrite сам
не является подтверждением sync: его sync(false) лишь логируется; readback не доказывает durable commit.
Ошибка syncfile/syncdir/rename/readback даёт Failure; после rename нельзя обещать сохранение старой revision.
Reconcile только read-only: сверить доступный envelope/status либо error, без повторного write/delete,
подмены revision, сброса повреждения или объявления прежнего неуспеха Success по одному readback.
Разрешены internal fault seams syncFile(FileDescriptor)/syncDirectory(File) для deterministic tests;
production defaults выполняют реальные FD.sync и directory fsync (с закрытием directory FD).
Дополнение1.2: единственный новый seam — internal constructor private val
`writeEnvelope: (FileOutputStream, ByteArray) -> Unit = { stream, envelope -> stream.write(envelope) }`.
Вызов ровно один вместо прежнего stream.write(envelope), worker-only, на том же месте:
writeEnvelope → syncFile(stream.fd) → finishWrite → syncParent(directory) → authenticated readback.
Аргумент — только уже encrypted bounded envelope; production default и порядок записи неизменны.
Seams недоступны через UI/Intent/IPC/probe/настройки/сеть и не являются пользовательским bypass.
Новых permissions/reset/пользовательских параметров нет. Другие seams не разрешаются.

Обязательства fault-проверок1.2 (existing WebSearchCredentialStoreTest, отдельный synthetic alias/file):
- Write fault: seam реально пишет prefix envelope, закрывает FD и следующей реальной write получает IOException;
  заменить реальный отказ одним искусственным throw недостаточно. Результат Failure, no retry,
  replace input wiped; store pipeline callbacks syncFile, finishWrite, syncParent и authenticated
  commit readback после отказа не выполняются. Existing catch вызывает AtomicFile.failWrite для bounded
  cleanup: его FileUtils.sync/close/delete .new допустимы даже при закрытом FD. Это cleanup, не продолжение
  commit pipeline и не подтверждение durability/Success; менять production catch не требуется;
  прежний encrypted base и его revision/key сохранены, без plaintext в файлах.
- Rename fault: через existing syncFile после реального sync создать controlled nonempty directory
  на rename target; реальный finishWrite не может заменить его. Failure, no retry/Success,
  затем только read-only reconcile. Не обещать прежний base после уже изменённой filesystem state.
- Readback fault: existing syncParent выполняет настоящий directory fsync, затем портит новый envelope;
  authenticated readback даёт Failure, reconcile только read-only, никаких повторных write/delete/reset.
- readForRevision callback бросает заранее выбранное исключение или возвращает Cancelled:
  callback вызван один раз, его mutable key array стёрт finally; exception/Cancelled не заменяются Success.
  Проверяется сохранённая ссылка на nonempty array после выхода, не сравнение нового пустого буфера.
- Файлы ровно4095 и4096 bytes с заведомо неверным envelope дают storage Failure и callback0;
  это within-cap malformed fixtures, а не утверждение валидности файлов этих размеров.
  Существующая4097-byte oversize проверка и все прежние schema/bounds oracles сохраняются.
Input1..512 ASCII0x21..0x7E, без trim. Mutable input/key arrays стираются finally; heap String/Keystore wipe не обещается.

Метод, endpoint, exact JSON12fields и app headers строго S51; системный TLS/hostname verifier, no custom trust.
Без redirects/HTTP/cookies/cache/retry/extra query/страниц результатов. 401/403 auth,429 rate,5xx unavailable,
3xx redirect,прочие4xx rejected; неизвестная отправка может стоить денег, retry только новый consent.
Body≤1048576bytes, JSON media type/UTF8, identity encoding; oversize declared length отклоняется до body.
Strict streaming validation: depth32/tokens4096/string16384UTF16, duplicate known keys fatal, results≤20;
каждая запись через existing validators, максимум5 уникальных безопасных HTTPS URLs, Empty/NoSafe отдельно.
S51 целиком задаёт item caps/title300/url2048/description1000 и safe URL policy; никаких частичных результатов
при fatal error. Non-string/malformed Unicode и неизвестные containers учитываются в общем лимите.

## Debug-only подтверждение межпроцессного хранения

WebSearchStoreProbeService — non-exported Service в отдельном процессе :webStoreProbe, обычный тот же UID.
Никаких foreground/background production services или новых permissions. Release manifest и APK/dex
не содержат Service/class; instrumentation probe не расширяет production API и не вызывается UI.
Messenger commands закрыты: STATUS/SEED/READ_MATCH/DELETE/EXIT/PID. Message.what определяет команду;
request не несёт key/path/alias/query/endpoint/fault flags, data пуст, требуется replyTo; неизвестные команды отвергаются.
SEED использует только fixed synthetic key в debug source; alias samantha.websearch.test.process.v1
и noBackup file web-search-test-process-v1 заданы константами, отдельно от реальных credentials/notes.
READ_MATCH возвращает равенство фиксированному synthetic key в существующем поле ok, error=OK;
false+OK означает обычное несовпадение/отсутствие key/tombstone, не STORAGE_FAILURE. Key/hash/ciphertext не передаются.
Для остальных команд ok означает command-success; error=OK при успешной операции. Новых response полей нет.
STATUS и PID не передают private payload. DELETE пишет tombstone тем же реальным store, не сбрасывает revision.
Ответ — закрытый набор ok:Boolean,configured:Boolean,revision:Long,pid:Int,error:Int, без текста ошибок/extra fields;
Message.what повторяет command. Error закрытый enum OK/BUSY/INVALID_REQUEST/STORAGE_FAILURE.
Один worker делает весь store IO вне main; команды сериализованы, клиент держит один outstanding request,
переполнение отвергается BUSY. Перед EXIT worker заканчивает предыдущий IO; EXIT завершает только собственный
probe PID, никогда instrumentation/main process. Нет live сети, реального ключа, RESET или произвольного executor.
Тест использует bounded bind/Messenger/death callbacks: SEED→READ_MATCH/status→EXIT→Binder death→rebind;
новый PID обязан отличаться; same UID проверяется локально через ComponentInfo.applicationInfo.uid==Process.myUid(),
а не новым IPC UID полем. Новый store читает persisted key и ту же revision без SEED.
Затем DELETE→EXIT/death→rebind: configured=false, read-match=false, revision tombstone сохранена и >seed revision.
Повторная SEED после этого увеличивает revision, а не начинает с0. PID/IPC ack сами по себе не доказательство death;
нужен death/disconnect факт и новый PID, без retry-until-green/очистки package data/adb force-stop оркестратора.
После fixture остановить probe и удалить только его отдельные synthetic alias/file тестовым cleanup;
производственные credentials/заметки не трогать. NoBackup path/Keystore — реальные Android границы.
Это процессный restart, не power-cut simulation и не доказательство физической durability накопителя.

## Пользовательский сценарий

Home «Поиск в интернете», Settings секция Brave/статус/настройка. Нет запроса microphone/BT/notifications.
Settings: пустой masked key field, explicit save, отдельное подтверждение delete; не показывать прежний key.
Search: Draft→Review точного нормализованного query+Brave+предупреждение передачи/возможной оплаты→Confirm.
Back/cancel/edit/key revision/lifecycle invalidate consent, double tap один Start; Cancel виден во время запроса.
Results показывает title/description как plain text, HTTPS URL отдельно, пропуски и empty/errors с local actions.
Только отдельный tap внешней ссылки открывает браузер; повторный WebSearchUri validation, ACTION_VIEW+BROWSABLE,
без key/query extras/URI grants. BrowserUnavailable локально; автоматического открытия/загрузки страниц нет.
На pause/stop owner Detach, очищаются query/review/results/key input; recreate не возрождает поиск/consent.
FLAG_SECURE до private UI, disable input saving/autofill/suggestions/personalized learning; не сохранять private state.
OS1 palette, labels/touch targets48dp, fontScale2/IME/Back без clipping. Технический стек пользователю не показывается.

## Software AC

- AC-01: ручной путь Home→Search→Review→Confirm→results; без Confirm/key сеть0, doubletap1, ошибки typed.
- AC-02: actual Android Keystore/noBackup replace/delete/restart/revision/tombstone/corruption/failure,
  независимый alias, ciphertext вместо ключа, bounds и no secret leakage; stale consent не отправляет.
  Mandatory: debug probe actual death/new PID/same UID persistence и tombstone across restart;
  syncfile/syncdir/write/rename/readback fault fixtures дают Failure без retry и с read-only reconcile;
  literal4095/4096/4097 file bounds, callback throw/Cancelled wipe и explicit sync ordering обязательны.
  Constructor recreation не заменяет process restart; readback не заменяет sync.
  На базе3dff9fba own CI272/0 подтверждает прежние positive tests; новые1.2 fault obligations NOT EXECUTED.
- AC-03: real production adapter с controlled HTTPS fixture проверяет exact POST URL/headers/body/count,
  TLS/redirect/cache/cookie/cancel/timeouts/no-retry, recheck ПОСЛЕ key read и до dispatch. Не fake production output.
- AC-04: настоящий bounded parser на bytes/UTF8/media/encoding/depth/token/string/item/duplicates,
  existing validators/5safe links/empty/noSafe; literal boundary/fatal fixtures, не regex-only mocks.
- AC-05: actual coordinator+worker gates: cancel/detach/revision/delayed dispatch/blocked key read/IO/close,
  proof actual exit,20s/5s/late completion/stickyRestart/no overlap. Lifecycle и main/worker assertions.
- AC-06: actual UI grantless/manual-key/review/results/browser/cancel/errors/Back/recreate/font2/IME/privacy,
  screenshots meaningful и лично просмотрены; синтетические ключи/queries, fake transport только test wiring.
- AC-07: unchanged core68/old tests/eight Back flags/notes/audio/ASR/guards; full exactSHA checks и own CI,
  independent tester/reviewer; release manifest/class audit: probe absent, debug non-exported separate process,
  закрытый synthetic IPC без сетевых/credential capabilities. CI/Orchestrator/clearPackageData неизменны.
  Delta1.2 не меняет прежние oracles/лимиты/CI/guards/ASR/models; exactSHA regression обязателен.
  Live authenticated API и hardware отдельно NOT_CHECKED без ключа/ASUS.

Root получает separate tester plan и независимое precode до кода. Новые классы не fake RED отсутствием.
До принятия разрешены только эти docs. Откат ordinary revert Android slice, без удаления заметок;
формат отдельного credential envelope не мигрирует память. Unknown external writes сначала сверять read-only.
Parent51/72 не закрываются fake results или отсутствующим live-key тестом; voice/TTS — отдельный следующий срез.
