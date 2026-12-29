# #73: source audit, ports и передача

Writer/архитектор asr_repeatability_research; root orchestrates, independent tester/reviewer назначаются отдельно.
База `b07989bedbf9e0f2eaec0701ac0bacc8baf4c70f`, feat/73-web-search-android.
Прочитаны AGENTS, agents/technical-writer/{INSTRUCTIONS,TOOLS}.md, spec-template/handoff,
S51v1.1/P51 и WebSearchController/core68. API/worker binding — новый Android slice, не изменение core68.
Сейчас DRAFT/NOT ACCEPTED; plan и code не написаны. Никаких keys/live API/billing действий.

## Brave: первичные источники, проверено28.12.2026

- [Web service](https://api-dashboard.search.brave.com/documentation/services/web-search):
  оба метода GET/POST на /res/v1/web/search; POST принимает параметры в JSON body.
- [POST reference](https://api-dashboard.search.brave.com/api-reference/web/search/post):
  обязательны q и x-subscription-token, POST q≤600characters/75words, result_filter string array,
  count1..20, offset0..9, operators boolean, text_decorations boolean.
  Пример официального POST использует queryless URL и Content-Type application/json.
- [Authentication](https://api-dashboard.search.brave.com/documentation/guides/authentication):
  key в X-Subscription-Token. Локальный S51 лимит q≤256UTF16/75words не шире документированного POST.

S51 JSON result_filter:["web"] соответствует POST schema. Проверка не выявила GET-only противоречия.
GET examples не следует превращать в основание тайно менять queryless POST contract.
Свежий API evidence не объявляет S51 принятым и не доказывает live работу/оплату/квоту аккаунта.
Цена/аккаунт/план остаются пользовательским BYOK условием; не запрашивали ключ и не выполняли поиск Brave API.
Ссылки проверены web browse, не сторонней библиотекой/генератором. Endpoint/provider/JSON не заменялись.

## Source facts и обязательные интеграционные границы

core WebSearchController имеет Owner/ReviewToken/Request identities, Effect.Start/CancelWorker,
Event.Attach/Edit/Review/Confirm/Cancel/Detach/Credentials/Finished/Recheck/Tick;
Transition.dispatchAllowed только для current request Recheck. Outcome/Code уже закрытые — переиспользовать.
Controller сам не выполняет HTTP/Keystore/thread cleanup. Finished(cleanupKnown=true) supplied fact,
а не доказанный exit; process coordinator обязан доказать actual task/thread termination после close.
Request не фабрикуется Android адаптером: получен из единственного accepted Start effect.
Core validators WebSearchQuery/Result/Uri задают bounds/ASCII URI; response parser не ослабляет их.
WebSearchResult description cap1000UTF16, title300/url2048; не заменять эти числа UI лимитом.

Отдельный Keystore alias/noBackup envelope не меняет AndroidMemoryStorage. Durable revision хранится
и в encrypted delete tombstone, иначе process restart/reset revision может сделать stale consent двусмысленным.
Worker-only store ports не возвращают key core/controller/UI. readForRevision callback ограничивает lifetime,
но HTTP header String/OS heap не обещаются forensic wipe. Mutable arrays чистятся finally.
Status/query UI передаются на main только redacted typed states. Main-serialized Recheck не делает Keystore IO.
Key replacement/deletion ждёт process worker barrier; фоновая операция не продолжается со старым consent.
Cancel без actual exit не освобождает barrier, даже если Activity уничтожена или handler получил callback.
Новые сетевые зависимости/тестовый endpoint в production UI/пропуск TLS ради fixtures запрещены.
Test-only connection seam проверяет реальный adapter; fake results допустимы только instrumentation UI wiring.

## Параллельная работа и принятие

WebSearchPorts.kt закрепляется одним интегратором до parallel coding; одна задача/ветка/worktree #73,
непересекающиеся store/transport/UI файлы перечислены S73. Общие manifest/Home/Settings/resources — только интегратор.
Отдельный tester задаёт literal parser/HTTP/Keystore/coordinator/UI cases; writer не пишет test plan.
Reviewer принимает точные S73/P73 hashes; до root authorization никакого dependent implementation.
Не выдавать отсутствие новых классов за RED; настоящий дефект сохранять с первичным source/runtime evidence.
Проверки writer: checks.py и diff-check, без Gradle/CI/эмулятора/новых ASR экспериментов.
Software evidence real fixture-adapter/actual Keystore/UI не равны authenticated live API PASS без ключа.
Voice query/web speech/local summary — следующий slice master72; вручную работающий search сам не конечный voice MVP.
Откат изолированного Android slice ordinary revert, без удаления заметок, reset/forcepush/evidence loss.
Непроверенные Android runtime/ASUS/headset/live-provider ограничения остаются видимыми.

## Уточнение1.1: process restart и durability gate

Root запросил новый независимый S/P review до debug probe и durability delta. Product code не менялся writer.
AndroidWebSearchCredentialStore сейчас пишет через AtomicFile.finishWrite и authenticated readback;
это наблюдение source текущего HEAD46994e2, не доказательство успешного FD/directory sync.
Проверен [AOSP Android13 AtomicFile source mirror](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android13-release/core/java/android/util/AtomicFile.java):
finishWrite при false FileUtils.sync лишь логирует и продолжает close/rename; rename failure тоже логируется.
Это конкретный static counterexample к выводу readback⇒durable commit, НЕ executed RED/power-cut experiment.
Прямой android.googlesource URL оказался недоступен web tool; проверен raw AOSP mirror, без live API queries.
Требование: explicit FD.sync до finishWrite, parent directory fsync после rename, потом authenticated readback.
Fault seams internal/test-only syncfile/syncdir; любой failure не Success, reconcile read-only, без blind retry.
После rename фактическая revision может уже быть новой даже при Failure: не выдумывать rollback/старое значение.

Узкий debug-only Service/Messenger в :webStoreProbe использует same UID и реальные store/Keystore/noBackup
с отдельными fixed synthetic alias/file/key. Ни одного настоящего ключа или IPC аргумента для выбора цели.
Закрыты STATUS/SEED/READ_MATCH/DELETE/EXIT/PID, ответы только booleans/revision/PID/error enum.
Все IO через один worker; EXIT убивает только probe PID после IO, не main/test/package.
Actual death и новый PID подтверждают новый процесс; tombstone revision проверяется после второго restart.
Переоткрытие constructor или один PID reply не принимаются вместо этого доказательства.
Release manifest/dex/class probe absent — обязательный отдельный audit; CI/Orchestrator/clearPackageData не менять.
Scope расширен ровно debug Service/debug manifest и existing CredentialStoreTest/fault seams, без production
permissions/UI/controller/core/ASR/guards изменения. Реализация зависит от свежего independent S/P принятия.
Ни Gradle/CI/runtime probe/durability experiments writer не выполнял; проверки пока planned, не PASS.

## Явная привязка IPC reply перед precode

READ_MATCH использует существующее ok как boolean equality, error=OK; false+OK для absent key/tombstone
не является STORAGE_FAILURE. В остальных командах ok — command-success. Closed response не расширяется.
Same UID подтверждается ComponentInfo.applicationInfo.uid==Process.myUid() на test-side; IPC UID поле не добавляется.
Это уточнение S73v1.1 не меняет commands/доступ/полномочия. Новый delta code остаётся остановленным до precode.


## Уточнение1.2: прямой отказ записи и недостающие literal fixtures

База3dff9fba673c80d428bea8a6745426474b46b478, docs/73-write-fault-delta; AGENTS,
writer INSTRUCTIONS/TOOLS и template/handoff прочитаны. Только S73/notes; зависимый код остановлен.
Root final review нашёл AC-02/AC-07 coverage gaps при actual CI272/0: write/rename/readback faults,
read callback throw/Cancelled wipe, literal file4095/4096. Прежний зелёный запуск не доказывает эти случаи.
Это missing coverage NOT EXECUTED, не новый executed RED и не намеренно сломанный production.
Accepted1.1 разрешал только syncFile/syncDirectory: прямой write fault требует свежего S/P/precode.
Новая permission ровно internal constructor private writeEnvelope(FileOutputStream,ByteArray), default
stream.write(envelope), один вызов на прежнем месте до FD.sync/finishWrite/dirfsync/authenticated readback.
Только encrypted bounded bytes/worker; no UI/IPC/probe/network/reset/permissions/bypass/новых seams.
Fault fixture обязан получить IOException реальной write после partial write и FD close; Failure/no retry,
input wipe, отсутствие дальнейшего commit pipeline, прежний encrypted base сохранён.
Rename-block nonempty directory и tamper после настоящего dirsync используют existing seams/filesystem;
после неопределённой записи только read-only reconcile, без выдуманного rollback/revision восстановления.
Callback throw/Cancelled проверяет finally wipe реального выданного nonempty массива;4095/4096 malformed
within-cap и4097 oversize не подменяют schema/аутентификацию разрешением больших валидных ключей.
Семь AC сохранены; старые fixtures/limits/CI/guards/ASR/models неизменны. Independent tester уточняет план,
reviewer принимает новые pins до delta code. Writer не выполняет Gradle/CI/runtime; откат ordinary revert
узкого delta без удаления credentials/notes. Parent51/72 и live-key/hardware gates остаются открытыми.


### Уточнение границы write-fault cleanup перед precode1.2

Запрет после write fault относится только к store pipeline callbacks syncFile/finishWrite/syncParent
и authenticated commit readback. Existing AtomicFile.failWrite в catch остаётся bounded cleanup;
его попытки FileUtils.sync/close/delete .new даже с закрытым FD разрешены и не считаются продолжением
commit pipeline или durability/Success. Контракт не требует изменения production catch или отказа от cleanup.
