# Скачать и подключить модель на телефоне

## Назначение

S0.1 DRAFT, NOT ACCEPTED. Writer `search92_semantic_contract`, architect/integrator ROOT, tester `resource86_gap_tests`, reviewer `build_reuse_review`. База `adfb991e4251f504d72b5b5860a991562f6499ab`. Пользователь сообщил об отказе browser download и запросил загрузку внутри приложения. Это новое явно запрошенное расширение [025](025-local-llm.md); прежние SAF, storage/privacy/cleanup и [027](027-voice-local-answer.md) сохраняются. Код начинается после независимого принятия точных S/P.

## Пользовательский путь

На LocalAnswerActivity основное действие при отсутствии модели — «Скачать модель · 1,28 ГБ». До Start показаны размер, свободное место, бесплатность самой модели и предупреждение о возможной стоимости трафика оператора. Одно явное актуальное нажатие → progress «Подключение / получено X из1282439264 / Проверка» → проверенный private install → «Модель готова». После этого пользователь может явно выбрать существующий «Голосовой вопрос» либо текстовый вопрос; микрофон/inference/TTS/поиск автоматически не запускаются. Existing «Выбрать файл модели» и browser help остаются альтернативами.

Загрузка не требует аккаунта/ключа/платного API. По умолчанию используется только текущая unmetered сеть; если доступна только metered сеть, до первого network effect требуется отдельное явное подтверждение указанного объёма/возможной оплаты трафика либо Cancel/SAF. После положительного metered dialog он закрывается, а перед dispatch повторно проверяются actual UI guards; stale positive не начинает job. Разрешение metered действует только для этой попытки, не сохраняется. Переход на metered без такого согласия отзывает попытку; отсутствие сети даёт понятную ошибку, не автоматический платный fallback. Приложение не обещает тариф оператора/нулевой физический трафик после смены сети. Никаких подписок, billing или автоматических списаний сервиса.

## Модель, сеть и конечные пределы

Единственная модель — Qwen3-1.7B Q4_K_M, Apache-2.0; revision `daeb8e2d528a760970442092f6bf1e55c3b659eb`, размер1282439264 bytes, SHA256 `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`. Immutable initial URL:

```text
https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf
```

Одна попытка содержит один logical download, максимум3 HTTPS redirects/4 request exchanges и только одно принятое final200 body. Manual redirect handling, без встроенного follow/retry/Range/resume/alternate URL;301/302/303/307/308 допускаются, остальные non200 — error. Разрешены только exact hosts `huggingface.co`, `us.aws.cdn.hf.co`, порт443/default, без userinfo/fragment/downgrade. Relative Location разрешается относительно предыдущего URL, затем проверяется весь новый URI; Location≤8192 characters, суммарные response headers≤65536 bytes. Signed query допускается на разрешённом host, не логируется/не сохраняется. Нет cookies/Authorization/user credentials/custom TLS bypass. Каждый connection использует обычную платформенную TLS certificate+hostname verification; неожиданный CDN host — безопасная ошибка, не wildcard allow.

Единственная source-only HEAD-проверка writer: initial host302 → `us.aws.cdn.hf.co`200, Content-Length1282439264, encoding отсутствует;2 HEAD exchanges,3518 header bytes, body read0,0.86s. Это metadata witness, не успешная загрузка на телефоне. Runtime предварительный HEAD не нужен и не добавляется к попытке.

Accept-Encoding identity; nonidentity Content-Encoding запрещён. Известный Content-Length обязан совпасть с pinned size; отсутствие допускается для bounded stream. Фактически читается максимум size+1 byte, overflow/EOF раньше size/hash mismatch — отказ. Буфер≤65536 bytes; нет целого body в RAM. Connect timeout15000ms/read timeout15000ms и абсолютный download-job deadline1800000ms с accepted Start; redirect, progress, частичные данные не продлевают его. Это новый предел только network download; старые SAF install/answer/delete deadlines120000ms не увеличиваются. Deadline включает сеть, копирование, hash и commit eligibility. Его истечение запрашивает cancel; held platform IO/close удерживают busy до actual settlement, не считаются остановленными по таймеру.

## Один installer и actual ownership

Публичная app-internal entry — `LocalLlmCoordinator.download(owner: Long): Boolean`, main-thread caller с actual current subscriber epoch. Она проходит тот же process-owned start/admission/inference lease/publication/serial worker, что install(uri); новый private download-job получает только свой deadline. Existing import/delete/inference и download взаимоисключены; double tap/другой экран/SAF/Delete при busy не создают второй job/transport. URI/query/LLM text не выбирают download URL.

Минимальный injectable production-used transport contract в app package:

```kotlin
internal interface DeviceModelDownload : java.io.Closeable {
    fun open(onBytes: (Long) -> Unit): java.io.InputStream
}
```

Coordinator получает constructor factory `downloadFactory: () -> DeviceModelDownload` с default fixed HTTPS implementation; factory construction не выполняет network. Actual object публикуется как собственный Closeable в job ДО open/connect. close идемпотентен, закрывает именно свои response stream/connections/disconnect и запрещает поздний новый hop/open после cancel. Это resource port, не issuer admission/success. Worker use(current), source publication, once-only closer и cleanup barrier025 сохраняются. Guard/epoch/cancel проверяются до каждого connect/hop, после blocking read, перед data/progress publication и внутри прежнего final commitGate. Late factory/open после revoke закрывается без body read/commit. Смена/исчезновение допустимой сети отзывает resource по тому же пути, без нового job.

HTTP body передаётся непосредственно в существующий LocalModelStore.install; не в Downloads/второй model store. Его allowlist, hash/actual length, fixed noBackup/llm/qwen3.gguf, import.partial и atomic rename остаются authoritative. Перед началом network после создания только собственного fixed private store directory требуется existing storage availability check: доступно как минимум size+1048576 bytes сверх уже занятого (включая прежний GGUF); та же проверка остаётся в installer. Нельзя освобождать место удалением старой модели/заметок/чужих cache. Для deterministic disk tests допустим constructor instance port LocalModelStore `availableBytes: (java.io.File) -> Long` с default actual StatFs; оба preflight/installer используют этот же actual check. Отрицательный/нечитаемый/недостаточный результат отказывает до connect; это observation, не OS quota.

Progress — immutable actual job/owner/epoch observation: CONNECTING, RECEIVING и VERIFYING, bytes0..size, total=pinned size. Counting stream сообщает только фактически прочитанные bytes;100% не означает Ready до exact hash/commit и known cleanup. Обновления UI bounded: максимум одно pending publication, не чаще250ms, current subscription/epoch check перед показом; final status не теряется. Progress/URL/consent/partial attempt не сериализуются. Не подменять «готова» проверкой modelFile.exists: Ready этой попытки требует actual committed+settled install. Каждый последующий default inference сохраняет полный verify025, UI не выдаёт качество ответа за свойство download.

## Cancel, lifecycle, ошибки и данные

До Start должен быть actual visible/resumed/focused/unlocked экран и прежние permission/admission/FullSpeechConfirmation guards. Это foreground операция: UI заранее сообщает «Оставьте экран загрузки открытым». onStop/lock/explicit Cancel/process pressure отзывают job, закрывают actual HTTP и удаляют собственный partial после завершения worker. Нет background service/WorkManager/DownloadManager, wake lock, boot recovery или automatic resume; возврат лишь показывает текущее settlement, не повторяет запрос. Process death не восстанавливает download; существующее правило уборки import.partial перед следующей явной установкой сохраняется.

Обычные error/cancel до commit сохраняют прежний рабочий GGUF и заметки, показывают понятный класс отказа без signed URL/URI/path/stack. «Повторить» — только новая явная попытка после known cleanup и свежего consent; никаких автоматических retries, per-attempt counters/deadline не наследуются. Пока cleanup UNKNOWN/STOPPING, Retry/SAF/Delete/start запрещены прежними runtime gates. Cancel после atomic commit не удаляет новую модель: actual committed verified model остаётся Installed после settlement, без неявного rollback. Delete доступен отдельно только после busy=false и удаляет модель через прежний coordinator.delete, не заметки. «Отменить загрузку» никогда не означает «Удалить установленную модель».

## Критерии приёмки

- DD-01. Actual missing-model UI предлагает Download и SAF, показывает объём/трафик, без Start network0. Один current Start создаёт один admitted download; double tap/concurrent import/delete/inference дают transport0 для отказанных jobs. Проверка: natural Activity/singleton wiring, no fake capability; исходное отсутствие кнопки — отдельный causal RED до fix.
- DD-02. Fixed URL/host/TLS/redirect/header/encoding/body/time bounds сохраняются; known/missing Content-Length, wrong size/hash, downgrade/foreign host/redirect overflow/HTTP errors и недостаточный диск дают предписанный отказ. Проверка: finite fake HTTPS/clock/disk source ports, без реального GGUF GET. Actual live download — отдельный protocol/grant.
- DD-03. Actual counted stream даёт bounded current progress; valid full body проходит тот же installer/hash/commit в default store, Ready только после cleanup. Old file сохраняется при failure/cancel; notes/SAF остаются. Проверка: отдельный tiny fixture Spec для механизма не попадает в production allowlist; production source/path/pins проверяются независимо. Нельзя объявить synthetic body actual Qwen readiness.
- DD-04. Held connect/read/close, Cancel/onStop/lock/pressure, stale callback/epoch и commit-vs-cancel race не дают второй job/late publication/ложный OFF; actual finally/closer наблюдаются. Новая попытка только explicit после known settlement, committed model не удаляется Cancel. Проверка: finite controlled barriers, actual UI lifecycle и existing shared coordinator gates.
- DD-05. Состояния network/metered/error/retry/delete понятны; browser/SAF alternative работает, download не запускает voice/inference/TTS автоматически. Все old privacy/cleanup/native/semantic/hardware AC сохраняются. Проверка: compact UI regression и source audit; ни emulator, ни download pass не закрывают ASUS/качество92/114/Tiny/physical TTS.

## Передача и откат

Независимый P затем review точных S/P, после этого ROOT выдаёт source scope. Не требуется новое model acquisition ради тестов. Реальный download на телефоне/эмуляторе и новый build требуют отдельных finite grants. Откат отключает только automatic-download control/transport, сохраняет SAF/private модель/заметки и фактические failures. Любой unknown cleanup/data outcome остаётся открытым, не исправляется clear/uninstall/modelcopy.
