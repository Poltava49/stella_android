# Память в одном сервисном цикле

## Назначение и версии

Версия 0.2 DRAFT, NOT ACCEPTED. Заменяет 0.1 `a83fe91efb851135f6501d67938afbb8b8394b4d` только уточнением effect guards и actual settlement ниже. Writer — `search92_semantic_contract`, архитектор — ROOT; независимые tester/reviewer назначаются отдельно. База: `ad1ed6550dd74e9c94b740060a0fd7883f65b6a4`. Это узкое дополнение к [113](service-voice-search-cycle-draft.md), [015](015-voice-memory.md), [009](009-memory.md), [049](049-full-speech.md) и [продукту72](072-product-mvp.md). Код и запуски не разрешены этим документом.

## Цель и установленная граница

Маршрутизировать существующие SaveNote/SearchMemory после COMMAND в том же application-owned ServiceVoiceCycleCoordinator, с теми же Session/Turn, FGS и Stop. Web Search остаётся прежней веткой. Личная память требует видимого разблокированного экрана: это голосовой ввод с прежними явными действиями UI, а не новый locked hands-free доступ.

В базе CommandParser уже распознаёт «запомни …», «моя память [запрос]», «найди в интернете …», «стоп». VoiceMemoryActions.present/execute уже выполняет review → кнопка Save/Search → MemoryCommandSession. AndroidMemoryStorage/MemoryRepository — действующее хранилище. MemoryActivity.render выбирает конкретную запись через offer(note,note.text); FullSpeechControls.consent открывает отдельное согласие049 перед TTS. Но ServiceVoiceCycleCoordinator.onCaptureReady принимает только SearchWeb. Поэтому целого service-memory пути в базе нет.

Новых команд чтения, номеров заметок, удаления, синонимов, RAG, автоматического выбора первого результата или tools из текста заметки нет. LocalAnswerPolicy и локальная LLM не меняются и не вызываются для точного поиска/сохранения памяти. Личная заметка не становится web-query либо LLM context. Полностью голосовой выбор записи и согласие вместо существующего UI остаются отдельным будущим контрактом.

## Контракт

### Вход и единственный владелец

После actual final108 с известным paired cleanup COMMAND один раз разбирается тем же CommandParser. До memory read/write, preview личного текста и регистрации memory-job проверяются actual resumed+focused+interactive+unlocked UI host, current Session/Turn/registration, permissions/admission и прежняя гарнитура/selection authority. Повторная проверка нужна непосредственно перед каждым эффектом после blocking reads. Service start/распознанный текст не дают права на память при lock. Если UI не виден, цикл заканчивается нейтрально, без чтения repository, личного TTS, Activity launch и отложенного восстановления.

Новый UI binding принадлежит текущему циклу и не выдаёт/не подделывает DictationSession, 069 или049 capability. Поведение review/выбора/диалога сохраняет guards существующего UI; вызов VoiceMemoryActions с фиктивным source запрещён. Конкретную минимальную production API поверхность принимает отдельное review до кода.

Каждая storage/output leaf получает отдельную адресованную registration до возможного callback. Ledger удерживает реальную задачу до actual завершения/cleanup, даже если current уже отозван. Boolean success или отсутствие callback не равны settlement. ASR/recorder полностью освобождены до storage/output; новый capture одновременно с TTS не допускается. Следующий цикл требует нового visible Start.

### Уточнение 0.2: guard проходит до реального эффекта

Source counterexample: MemoryCommandSession.run(isAuthorized) проверяет доступ только до operation(); MemoryRepository.save затем может ждать общий lock, читать storage, а AndroidMemoryStorage.write ещё раз читает/шифрует и выполняет startWrite/write/finishWrite без новой проверки. Отзыв во время любого ожидания сейчас не останавливает последующий commit. Прежнего run guard недостаточно для AC-M4/M5; это не подтверждённое исправление.

Минимальная additive core-поверхность для нового service branch:

```kotlin
enum class MemoryEffectBoundary { READ, KEY_CREATE, START_WRITE, FINISH_WRITE, PUBLISH }
enum class MemoryEffectDecision { CURRENT, DENIED }
interface MemoryEffectGuard {
    fun check(boundary: MemoryEffectBoundary): MemoryEffectDecision
}
interface GuardedMemoryStorage : MemoryStorage {
    fun read(guard: MemoryEffectGuard): List<MemoryNote>
    fun write(notes: List<MemoryNote>, guard: MemoryEffectGuard)
}
```

MemoryRepository добавляет overload `all(guard)`, `search(query, guard)`, `save(note, guard)`. Их общий transaction lock и алгоритмы validation/idempotency/verification сохраняются. Они требуют actual GuardedMemoryStorage; нет fallback к unguarded write/read и нет default CURRENT. Существующие manual API/MemoryStorage контракты не меняются. MemoryCommandSession получает отдельный constructor overload с последним `guard: MemoryEffectGuard`; новый service всегда использует его и передаёт тот же guard во все repository calls, включая единственный permitted reconcile read. Старый constructor/run(isAuthorized) остаётся совместимым; исходный run guard не удаляется. Service guard — immutable instance, закрыто связанный с actual addressed registration и текущим UI binding; note text/parser/Intent его не создают. Это решение допуска, не поддельный storage outcome или DictationSession.

`check` синхронно читает actual current/revoked/host lifecycle/lock/permissions/selection facts и, последним после potentially blocking reads, actual clock/все исходные deadlines. Он не ожидает main callback, не захватывает repository lock повторно, не обращается к storage/LLM/TTS. CURRENT разрешает только непосредственно следующий указанной границей вызов: нет кэширования, переноса или grant по snapshot. Платформенное изменение после последнего чтения физически не исключается; не обещается атомарная транзакция с Android lock screen. Есть гарантированный новый guard после каждого уже завершившегося blocking этапа, без очереди/yield перед защищаемым вызовом. UI и Stop не ждут repository lock; отзыв всегда доступен независимо от worker.

Обязательные placements:

1. Repository — после получения общего transaction lock и непосредственно перед каждым storage.read/write; adapter — после своего lock и непосредственно перед readLocked. После каждого read — новая проверка до использования/публикации результата и до следующего эффекта. READ denial означает отсутствие следующего чтения; уже прочитанное очищается/не публикуется.
2. Android adapter — READ guard перед существующим защитным readLocked; после него — новая проверка; KEY_CREATE guard ставится внутри key path после blocking KeyStore.load/getKey непосредственно перед generateKey, если ключ действительно отсутствует. После encode/key/crypto blocking work — START_WRITE guard непосредственно перед AtomicFile.startWrite. После actual stream.write — FINISH_WRITE guard непосредственно перед finishWrite. Отрицательный guard не исполняет этот защищаемый вызов; все уже открытые ресурсы проходят existing failWrite/close/finally wipe, не forced rollback committed note. Guard checks не выносятся перед ожиданием lock или read/crypto. finishWrite — неделимый внешний вызов AtomicFile: после входа его внутренние fsync/close/rename не перехватываются новым hook. Отзыв во время него не обещает отсутствия commit; последующие readback/publication остаются guarded, результат без подтверждения UNKNOWN.
3. Repository verification read после write и session reconcile read также guarded. После cancel их нельзя принудительно продолжить для получения success. PUBLISH guard выполняется после последнего blocking чтения перед UI/readback offer; actual TTS сохраняет отдельные guards049. Idempotent existing-note return также проходит fresh publication guard.

Внутренний typed `MemoryAccessRevoked` сохраняется через adapter/repository exception wrapping и отдельно обрабатывается guarded session. До начала startWrite — CANCELLED/no write. После начала записи denial/error не даёт Saved; неизвестный commit остаётся UNKNOWN, без повторного write. Если finishWrite уже произошёл, отзыв не отменяет сохранённую заметку; отсутствие разрешения на readback оставляет исход неподтверждённым. Ни общий STORAGE catch, ни reconciliation не превращают denial в unguarded read или success.

Storage-job создаётся с registration в ledger до enqueue; executor slot и job принадлежат именно ему. Production runner в finally освобождает реально удержанный slot/resources, затем выпускает закрытый одноразовый `MemoryCompletion`, связанный с registration и фактическим завершённым job. Adapter `takeOutcome(registration, completion)` возвращает результат/settlement только один раз для этой пары; constructor/issuer completion недоступен UI/tests/command text. Callback может прийти до возврата reservation: pending сохраняется, ownership не теряется. Exception без такого finally-completion, held worker/cleanup и timeout не считаются Known. Отзыв current отменяет публикацию, но не удаляет ledger до actual completion. UNKNOWN операции сохранения и UNKNOWN cleanup различаются: завершившийся job может иметь known cleanup при неподтверждённом commit; это не Saved, не разрешение retry. Неизвестный cleanup сохраняет ERROR/quarantine AC-M5.

Дополнение к проверкам прежних AC-M4/M5, без новых AC: held shared-lock → revoke → release (storage calls0); held repository read → revoke (write0); held adapter защитный read/key/crypto → revoke (startWrite0); held stream.write → revoke (finishWrite0, failWrite/close/wipe observed); held readback → revoke (Saved/UI/TTS0); known actual completion после cancel и неизвестный cleanup/timeout проверяются отдельно. Fake ports проверяют эти placements, но не заменяют реальный AtomicFile/Keystore integration. Между guard и защищённым вызовом нельзя вставить новый blocking effect, не добавив fresh guard после него.

### Последовательности и данные

| Final input | Разрешённый путь и результат |
| --- | --- |
| «запомни Молоко» | REVIEW точного «Молоко» → прежняя явная кнопка сохранения → один request/run MemoryCommandSession → Saved только после repository verification. Без кнопки write0. UUID/time выделяются один раз для этой команды. |
| «моя память молоко» | REVIEW точного query → прежняя кнопка поиска → один repository.search → текущий список совпадений; порядок createdAt descending/id, contains без учёта регистра. |
| «моя память» | Тот же подтверждаемый поиск с пустым query, все записи; не автоматическое чтение всех записей. |
| Выбор найденной записи → «Читать» → положительный диалог049 | Только exact выбранный immutable note id/time/text и свежая прежняя гарнитура → один actual FullSpeechCoordinator job. Выбор без диалога, отрицательный ответ/Back дают TTS0. Согласие на сохранение/поиск не есть согласие внешнему system TTS. |
| «запомни», «запомни:: текст», argument4001/query257, Unknown, Stop | Прежний parser error/neutral Stop, memory effects0. «найди в интернете …» целиком остаётся в113, без memory read. |

Максимумы прежние: transcript4096 UTF-16, note4000, query256,100 notes. Нельзя обрезать текст/подменять запрос, удалять старые записи для освобождения места или повторять write после UNKNOWN. Содержимое найденной записи, включая «запомни», «отправить поиск» и инструкции модели, — только данные. Голосового delete нет; отдельный manual delete MemoryActivity сохраняет свой диалог, аннулирует выбранную ревизию/чтение и не запускается этим cycle.

### Время, отмена и неизвестное

Абсолютный parent113 acceptedVisibleStart+900000ms не продлевается. Original108 capture/decode/cleanup и049 init/route/chunk/total/cleanup сохраняются; более ранний предел выигрывает. Новый UI-review/selection/consent этап ограничен60000ms с момента известного завершения предыдущего leaf; переходы/перерисовка не обновляют этот срок. Memory request/run получает deadline=min(parent, explicit-confirmation+60000ms). Это предел допуска/публикации, а не обещание прервать AtomicFile/lock wait. Чтение заметки также ограничено прежним113 output60000ms и policy049 без обрезки; просрочка отзывает вывод. Poll/control≤250ms; now>=deadline запрещает эффект.

Stop, lock, onPause/focus loss, смена host/source/selected note/route, потеря permissions, memory mutation и parent deadline отзывают UI offer/permits, скрывают личный текст и отменяют speech. Cancel не отменяет уже совершённую запись на диске. MemoryCommandSession сохраняет один reconciliation read после неизвестного save, без write retry. Поздний результат revoked owner не публикуется. STOPPING ждёт known actual own job completion и output acknowledgement; cleanup5000ms/неизвестный исход → ERROR/quarantine, не OFF и не новый memory job. Никакого forced worker reset или rollback заметки.

### Сохранение и приватность

Используются только существующие AndroidMemoryStorage, общий repository lock, AtomicFile, noBackup `samantha-memory-v1.bin` и AndroidKeyStore; формат/ключ/лимиты не меняются. Записывается только явно подтверждённая заметка. PCM, query/results, selection/permits/consent не сериализуются; process death их теряет, committed note остаётся. Заметки не попадают в logs, notification, network, backup или автоматический model context. System TTS получает только отдельно согласованный текст; offline/network voice ограничения049 сохраняются. Нового сервера, provider, оплаты и автоматической отправки нет.

## Критерии приёмки и следующий план

- AC-M1. Реальный final108 маршрутизирует два memory intent в тот же113 owner/FGS; web regression неизменна. Проверка: естественный cycle с controlled capture leaf и настоящим parser/MemoryCommandSession; Save/Search/empty query/invalid/Stop/web, effects и owner identities записаны. Это wiring, не качество TinyASR.
- AC-M2. Без UI confirmation write/search0; double tap/late callback дают максимум одну actual job. Проверка: repository fixture с точными входами,100/101 notes,4000/4001 и256/257, реальное reopen encrypted storage после Saved. Existing tests не выдаются за новую integration приёмку.
- AC-M3. Чтение только выбранного note+fresh049 dialog в прежнюю гарнитуру. Проверка: selection alone/negative/Back0; positive exact text once; mutation и выбор другой записи отзывают старый offer; содержимое-команда не вызывает tools. Actual system-TTS routing проверяется отдельно от controlled driver.
- AC-M4. Lock/background в точках до read/write/consent/TTS, Stop и чужой callback не раскрывают память. Проверка: real lifecycle/keyguard negative vectors, UI/network/log/file audit, repository calls0 при первоначальном отказе; без fake Activity facts.
- AC-M5. Held storage/TTS, отмена и60000/900000 boundaries не дают ложный OFF, повтор write либо late publication. Проверка:59999/60000/60001, held actual leaf completion/cleanup timeout, unknown-save reconciliation, ledger settlement и sticky denial нового job. UNKNOWN не маркируется success.
- AC-M6. Persistence/privacy сохраняются после recreation/process death: note остаётся, permits/consent/audio не восстанавливаются. Проверка: реальный private storage, отрицательный consent после restart, отсутствие PCM/личного текста в notification/network/logs. Аппаратные ASUS/гарнитура/RAM/lock гарантии остаются OPEN до отдельного протокола.

## Независимая проверка и откат

Следующий шаг — отдельный tester P с конечными placements каждого AC, затем независимое принятие точных S/P и API до реализации. Нужен настоящий UI binding и addressed storage/full-speech completion; наличие старых экранов не доказывает эту сборку. Откат отключает только новый memory branch113; ручная память и старый web branch остаются, storage/key не очищаются. Полноценный locked voice-only memory этим S не заявляется.
