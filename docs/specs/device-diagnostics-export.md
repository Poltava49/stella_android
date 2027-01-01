# Сбор и экспорт диагностики устройства

Версия 0.2, DRAFT. База: `adfb991e4251f504d72b5b5860a991562f6499ab`.
Задача: [#122](https://github.com/Poltava49/stella_android/issues/122).
Автор: `stream99_precode_acceptance`; тестировщик: `policy12_writer`;
ревьюер: `mvp_blocker_check`; разработчик: `search92_semantic_contract`.
S/P ещё не приняты. Код, проверки Android и аппаратная приёмка не выполнены.

## Цель и пользовательский сценарий

Пользователь собирает безопасный технический журнал, сохраняет ZIP и вручную
прикладывает его к сообщению об ошибке. Настройки → «Диагностика» → «Начать сбор»
→ воспроизвести ошибку → «Остановить» → «Сохранить ZIP». До начала видно:
«В журнал попадут технические состояния приложения. Речь, заметки и запросы
не записываются. Отправьте архив вручную, если хотите передать диагностику».

Начальное состояние OFF. Начать из OFF/STOPPED очищает предыдущую сессию;
повторный Start в RECORDING ничего не сбрасывает. Stop прекращает приём событий,
оставляет журнал в памяти и работает повторно без побочных эффектов. «Очистить»
останавливает сбор и удаляет журнал. Видны состояние, число событий и число
пропусков. Переход на другой экран не останавливает добровольно начатый сбор.
После смерти процесса журнал исчезает, сбор снова OFF. На диске журнал не хранится.

Экспорт доступен для остановленной непустой сессии. Один snapshot создаётся при
нажатии, привязывается к одному pending SAF запросу; последующие изменения
состояния не меняют его. Пока picker/export pending, Start/Clear/повторный Export
заблокированы только для этой диагностической панели; остальное приложение
не получает новых запретов. Cancel/recreation/process death отзывают pending
экспорт; поздний результат старого запроса не пишет новый файл/снимок.

Используется `ACTION_CREATE_DOCUMENT`, `CATEGORY_OPENABLE`, `application/zip`,
нейтральное имя `samantha-diagnostics.zip`. Пользователь выбирает документ через
[Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files#create-file).
Приложение само ничего не отправляет. URI не попадает в журнал. SAF-провайдер
может быть локальным или выбранным пользователем облачным провайдером; приложение
не выбирает получателя и не выполняет скрытую загрузку. Никаких READ_LOGS,
storage/Bluetooth runtime-разрешений или shell/logcat для этой функции нет.

## Источники и пределы изменения

На базе `SettingsActivity` уже содержит карточку инструментов и переход в
аудиодиагностику. Новый сбор/экспорт добавляется сюда отдельными кнопками и
статусом; существующая аудиодиагностика остаётся отдельной операцией.

Существующие владельцы capture/TTS/wake/download публикуют только уже полученные
факты на своих реальных границах. Существующие действия Settings (например, web status) не объявляются
нулевой работой: запрещены именно новые побочные эффекты diagnostics.
Это не опрос через старт service/recorder/model,
не lazy-создание координатора ради экспорта и не конфигурация маршрута.
#118/#119/#120 разрабатываются параллельно: этот документ не меняет их поведение,
разрешения, контракт допуска или область записи исполнителей. Авторы этих
областей добавляют свои typed события по принятому общему API отдельными коммитами.

## Закрытый API и схема данных

Все типы `internal`. Один `DeviceDiagnostics` принадлежит production
`SamanthaApplication` на процесс; Settings и инструментированные пути используют
этот экземпляр. Никаких Intent extras, экспортированных методов, factory/reset
аудиовладельцев или замены Application для включения логирования.

```kotlin
internal interface DeviceDiagnosticSink {
    fun record(event: DeviceDiagnosticEvent)
}
internal class DeviceDiagnostics(
    build: DiagnosticBuildInfo,
    monotonicMillis: () -> Long,
) : DeviceDiagnosticSink {
    fun start()
    fun stop()
    fun clear()
    fun state(): DeviceDiagnosticState
    fun snapshot(): DeviceDiagnosticSnapshot
    override fun record(event: DeviceDiagnosticEvent)
}
internal fun writeDiagnosticZip(
    snapshot: DeviceDiagnosticSnapshot,
    output: java.io.OutputStream,
)
```

`DiagnosticBuildInfo`: только `appVersionName: String` (≤64 UTF-8 bytes),
`appVersionCode: Long?` (≥0 или null), `sdk: Int?` (>0 или null), `deviceModel: String` (≤128 UTF-8
bytes). Источник — версия пакета и `Build.MODEL/VERSION.SDK_INT`, без serial,
Android ID, Build fingerprint или пользовательских имён. Удаляются управляющие
символы, некорректные строки заменяются фиксированным UNKNOWN, числа — null; обрезка только
по границе UTF-8 code point. Эти две строки не являются свободным message API.

`DeviceDiagnosticState`: `recording: Boolean`, `eventCount: Int`,
`droppedCount: Long`; счётчик насыщается на Long.MAX_VALUE.
`DeviceDiagnosticSnapshot`: sealed immutable тип, concrete implementation выдаёт
только `DeviceDiagnostics`; deep copy без ссылок на mutable producer-списки.
Snapshot включает schemaVersion=1, build, фактическое recording на момент снимка, elapsed duration,
счётчики и события. Снимок пустого/активного журнала не запускает сбор; UI не
экспортирует его как законченную сессию. Диагностический snapshot не является
capability для capture, inference, route или действия пользователя.

Закрытые enum:

- `DiagnosticFlag`: YES, NO, UNKNOWN.
- `DiagnosticArea`: CAPTURE, TTS, WAKE, DOWNLOAD, SEARCH.
- `DiagnosticFamily`: SCO, BLE_HEADSET, WIRED_HEADSET, USB_HEADSET, A2DP,
  BUILTIN, OTHER. Неизвестный платформенный тип → OTHER, не SCO.
- `DiagnosticGate`: LIFECYCLE, PERMISSIONS, UNLOCKED, SELECTED_ROUTE,
  DIAGNOSTIC_IDLE, MEMORY_IDLE, SEARCH_SETTLED, AUDIO_IDLE, INFERENCE_IDLE,
  AUDIO_CLEAN, INFERENCE_CLEAN, CONFIRMATION_CLEAR.
- `DiagnosticStage`: IDLE, CATALOG, CONNECTING, CAPTURING, RELEASING, DECODING,
  AWAITING_CONFIRMATION, SPEAKING, DOWNLOADING, SEARCHING, SETTLED, CANCELLED, FAILED, UNKNOWN.
- `DiagnosticCode`: NONE, READY, NO_DEVICE, DEVICE_LOST, ACCESS_DENIED, LOCKED,
  BUSY, QUARANTINED, ROUTE_REJECTED, SILENCED, TIMEOUT, USER_STOP, IO_ERROR,
  SECURITY_ERROR, INVALID_DATA, CLEANUP_UNKNOWN, RATE_LIMITED, PROVIDER_UNAVAILABLE,
  REQUEST_REJECTED, UNKNOWN.
- `DiagnosticRead`: SUCCESS, DENIED, FAILED, UNKNOWN.
- `DiagnosticFailure`: NONE, IO, SECURITY, TIMEOUT, HTTP, INVALID_DATA, OTHER.

`DeviceDiagnosticEvent` — sealed interface, только эти пять data-вариантов:

| Вариант | Поля (других полей нет) |
| --- | --- |
| Context | `microphone`, `bluetooth`, `notifications`, `locked`: DiagnosticFlag |
| Catalog | `area`: DiagnosticArea; `read`: DiagnosticRead; `devices`: List<DiagnosticDevice> |
| Gate | `area`: DiagnosticArea; `gate`: DiagnosticGate; `allowed`: DiagnosticFlag |
| Stage | `area`: DiagnosticArea; `stage`: DiagnosticStage; `code`: DiagnosticCode; `busy`: DiagnosticFlag |
| Download | `stage`: DiagnosticStage; `receivedBytes`: Long; `totalBytes`: Long?; `httpStatus`: Int?; `failure`: DiagnosticFailure |

`DiagnosticDevice`: ровно `id: Int`, `family: DiagnosticFamily`,
`isSource: Boolean`, `isSink: Boolean`. ID — текущий числовой порт Android,
не MAC/адрес/постоянная идентичность. Каталог сохраняется в исходном порядке,
не более 64 элементов; если больше, snapshot указывает усечение и увеличивает
число пропусков. Ошибка чтения не сериализуется как SUCCESS с пустым каталогом.
Download bytes неотрицательны, total неизвестен как null, HTTP только 100..599
или null; невалидный event отвергается с увеличением droppedCount. No total
не становится нулём/успешной загрузкой. Имена классов исключений отображаются
в закрытый `DiagnosticFailure`; message/stack/cause/Throwable не передаются.

Каждому принятому event logger добавляет порядковый номер и `elapsedMs` от
начала сессии по monotonic clock. Это время наблюдения журнала, не новый timestamp
фактического route proof и не продление deadline. Ошибка/откат часов даёт пропуск
события; исключения logger/clock/serialization не меняют продуктовую операцию.
В OFF/STOPPED `record` ничего не сохраняет и не читает clock/платформу.
Инструментирование fail-safe: оно не заменяет исходный Throwable, не пропускает
cleanup и не переводит UNKNOWN в успех. Logger не вызывает producer callback.

## Бюджеты, сериализация и ошибки

Ring содержит ≤256 событий; суммарное ring storage для канонических UTF-8
записей и индексов ≤256 KiB. Реализация резервирует в этом бюджете индексы,
а не считает только число Kotlin объектов. Максимум одной записи 8192 UTF-8
bytes. При переполнении удаляются старейшие записи до соблюдения обоих лимитов;
слишком большая/некорректная запись отбрасывается целиком. Счётчик пропусков
включает eviction/rejection/truncation. Строки не режутся посередине JSON/UTF-8.
Это бюджет ring, не заявление об измеренном общем JVM heap: snapshot и ZIP
имеют отдельные конечные буферы. Нет неограниченной очереди/нового producer pool.

Snapshot захватывает данные под короткой синхронизацией, освобождает lock до IO.
Export не держит producer lock при SAF/ZIP. Ровно две ZIP-записи:
`manifest.json` и `events.jsonl`, без каталогов, произвольных имён, комментариев,
extra fields или путей. Manifest содержит только перечисленные metadata/stats,
truncated flag; JSONL — только схему выше. ZIP ≤1 MiB включая служебные данные,
лимит контролируется при записи, а не только после заполнения памяти/документа.
Не сжимать/прикладывать файлы приложения, модели, preferences или базы.

`writeDiagnosticZip` синхронно пишет готовый snapshot, заканчивает ZIP и не
закрывает переданный output. SAF owner закрывает ровно свой stream во всех
исходах; успех показывается только после успешных ZIP finish и stream close.
Ошибка write/finish/close → «Не удалось сохранить архив», не success; исходная
ошибка сохраняется внутри операции, в диагностику идёт только закрытый код.
Частичный документ провайдера может остаться: UI честно предлагает удалить его
в выбранном приложении, не удаляет чужой URI и не повторяет export автоматически.

Одна bounded export-задача; file/SAF IO не выполняется на UI/producer потоке.
Никакой повторной записи после cancel/recreation/отозванного pending запроса.
Закрытие своего stream пытается прервать IO. Если провайдер завис и подтверждения
окончания нет, статус «Сохранение не завершено», новый export не начинается до
известного завершения; не выдавать выдуманный успешный cancel и не запускать
бесконечные workers/retries. Диагностика не останавливает audio/native workers.

Запрещены во всех event/ZIP: PCM, аудио, transcript, заметки, текст/результаты
поиска, URL/URI/host, keys/tokens, BT names/address, serial, полные paths,
Throwable message/stack, raw logcat, shell dumps. Нет generic map/JSON payload,
`toString()` объектов, arbitrary message или вложений. Экспорт — пользовательский
файл; Clear удаляет лишь память, не ранее сохранённый ZIP.

## Приёмка, неизвестное и откат

| AC | Конечная проверка | Доказательство |
| --- | --- | --- |
| DG01 | Actual Settings Start → другой экран → Stop → Export; повторный Start/Stop, Clear, recreation/process restart | Состояния/счётчики и OFF после смерти процесса; ни автоэкспорта, ни сохранённого private журнала |
| DG02 | Все пять typed вариантов, UNKNOWN/ошибки, metadata Unicode/границы, запрещённые sentinel строки в окружающих product данных | Декодированный ZIP имеет только allowlist schema; ни речь/URL/имя BT/Throwable message/путь не попадают в bytes; map/string escape hatch отсутствует |
| DG03 | 256/257 событий; ring bytecap−1/= /+1 отдельно от count; 8192/+1 event; >64 устройств, UTF-8 multi-byte, malformed counters | Конечный ring/ZIP, eviction/rejection counters, целые JSON/UTF-8; ≤1 MiB вместе с ZIP overhead; snapshot неизменен после stop/new session |
| DG04 | Actual ACTION_CREATE_DOCUMENT, cancel, успешная запись, open/write/finish/close failure, late old result, Stop/Clear/export повторно, зависший output с последующим release | Ровно один addressed snapshot/output; фиксированные две entries; truthful status/no retry, stream closure attempted; не требовать реального cloud/provider зависания для controlled test |
| DG05 | Инструментирование фактических blocker/catalog/stage/download paths, OFF и logger failure; snapshot/export во время чужого ресурса | Порядок/enum соответствуют actual facts; error identity/cleanup не меняются; no new native/model/route/focus/capture/authority operation от logger/export, producer lock не удерживается при IO |

Необходимы независимые P и ревью exact S/P до кода. Тестовые clock/output/facts
подменяют только соответствующий IO/время/данные, не выдачу владельцев ресурсов.
API/ZIP tests не доказывают качество модели или физический маршрут ASUS.
Точечная аппаратная проверка полезности архива остаётся OPEN до получения
реального пользовательского файла; нельзя объявить причину ошибки по одному enum.

Откат — отдельный коммит diagnostics UI/backend/instrumentation, без удаления
моделей/заметок/экспортированных файлов и без изменения guards. Старые дефекты
#118/#119/#120, их RED и границы acceptance этим документом не закрываются.
