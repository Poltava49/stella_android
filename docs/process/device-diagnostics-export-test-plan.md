# Независимый план диагностики устройства

P0.1 DRAFT, issue [#122](https://github.com/Poltava49/stella_android/issues/122).
Tester `policy12_writer`; writer `stream99_precode_acceptance`; reviewer
`mvp_blocker_check`; developer `search92_semantic_contract`. Tester не пишет
проверяемый backend/UI. Base `adfb991e4251f504d72b5b5860a991562f6499ab`.
Точная [S0.2](../specs/device-diagnostics-export.md): writer commit
`71a76c54a139a0ff9101fff6351290b746e9333a`, SHA256
`ed39ec8831999de1fe0e3bb99a84194e0502b03497d4a966ee21c14de5274fae`.
Все DG01..05 NOT_RUN. Этот P не разрешает код, сборку, ADB, сеть или модель.

## Реальные поверхности и доказательства

Проверяем actual `DeviceDiagnostics(build, monotonicMillis)`, его record/start/
stop/clear/state/snapshot, `writeDiagnosticZip(snapshot, output)` и реальный
production Application→Settings→кнопки→SAF. Подменяются только clock, исходные
platform facts и официальный OutputStream/документный провайдер. Не подменять
Application ради default proof, private snapshot issuer, resource owners,
cleanup receipts или authority. Один production logger на процесс проверяется
source composition и наблюдением событий от actual producer boundary.

ZIP читается независимым стандартным reader: точные entry names/schema/UTF-8,
значения, порядок и счётчики проверяются отдельно от writer implementation.
Прямой logger fixture доказывает codec/state; только actual Settings/producer
сценарий доказывает wiring. Статический поиск запрещённых строк дополняет actual
sentinel assertions, не заменяет их. Старые Settings web-status действия
сохраняются; отсутствие НОВЫХ diagnostics effects не означает отсутствие всей
прежней работы Settings.

## Конечные семейства

| ID | AC | Вход/граница | Ожидаемый результат и независимое наблюдение |
| --- | --- | --- | --- |
| D01 | DG01 | Actual Settings: OFF→Start→другой экран→Settings→Stop; повторные Start в RECORDING и Stop; новый Start из STOPPED; Clear. | До Start явное privacy предупреждение; статус/count/drop соответствуют actual state. Повторный Start не стирает активную сессию; Stop idempotent, новые события не принимаются; новый Start очищает прежнюю. Clear→OFF/empty. Другой экран сам не прекращает сбор. Ни одна кнопка не включает audio/native/network. |
| D02 | DG01,DG04 | Recreation при сборе и отдельно picker pending; новый процесс; late result старого Activity; retained старые кнопки. | Process-owned сбор не включается заново из saved state. Recreation отзывает pending export, старый result пишет0; смерть процесса→OFF/empty, без journal disk state. Отдельная future process проверка не требует pm-clear/удаления пользовательских данных. |
| D03 | DG02 | Все пять вариантов Context/Catalog/Gate/Stage/Download; каждый enum включая UNKNOWN/SEARCH/SEARCHING/RATE_LIMITED/PROVIDER_UNAVAILABLE/REQUEST_REJECTED; empty catalog SUCCESS vs FAILED/DENIED/UNKNOWN. | Только declared keys/types в manifest/events; порядок устройств сохранён, ошибка чтения не становится SUCCESS. Новое поле/message/map/Throwable/объектный toString не принимаются API/source. После write/read независимый oracle сравнивает literal fields. |
| D04 | DG02 | Metadata: UTF-8 63/64/65 и127/128/129 bytes, кириллица/emoji на границе, controls/malformed surrogate; code−1/0/1/null и sdk−1/0/1/null. | Строки ограничены code-point boundary; controls удалены/invalid→фиксированный UNKNOWN по S; нет broken UTF-8. Invalid числа→null; code0 допустим, sdk0 нет. Только package version/SDK/model, без fingerprint/ID/serial. |
| D05 | DG02,DG05 | Sentinel transcript/note/query/URL/key/BT-name/path/Throwable message в окружающих product fixtures; actual typed blocker/catalog/stage/download events. | Ни один sentinel не содержится в ZIP/log/state/UI-saved payload. Каталог экспортирует только id/family/source/sink; Download только числовые bytes/status/closedfailure. Producer передаёт уже полученные facts, без повторного чтения/нового platform work ради logger. |
| D06 | DG02,DG03 | Download received−1/0/Long.MAX, total null/−1/0/Long.MAX, status99/100/599/600/null; enum failure NONE/HTTP/OTHER. | Невалидный event целиком отвергнут/drop+1, принятие valid не превращает unknown total в0/успех. Никаких новых соотношений received≤total или nonempty catalog, которых нет в S. |
| D07 | DG03 | 0/1/256/257 обычных events; независимо большой допустимый Catalog64, повторяемый до byte eviction; 63/64/65 устройств. | Event cap256, newest retained в исходном порядке, drop включает eviction/rejection/truncation. 65-й catalog element усечён, snapshot truncated; exact increment для discarded entries проверяется по буквальной S без выдуманной нумерации. Не выдавать число объектов за budget bytes. |
| D08 | DG03 | Actual canonical encoding и index reservation: capacity−1/= /+1, максимальный typed record; UTF-8 multibyte. | Ring encoded records+indices≤262144, event≤8192; освобождаются oldest до обоих limits. Source accounting проверяется отдельно от exported bytes. Точные8192/8193 и ring±1 исполняются только если достижимы через принятую typed поверхность/serializer, иначе доказать недостижимость closed schema и проверить реальный max/source limit guard; не добавлять generic payload hook ради теста. Snapshot/ZIP отдельны от ring; heap/RAM PASS не заявляется. |
| D09 | DG03,DG05 | Snapshot в OFF/RECORDING/STOPPED; исходный mutable device list затем изменяется; после snapshot Stop/Clear/newStart/новые events. | recording отражает момент снимка; deep copy остаётся byte-equivalent при последующем export. Snapshot не запускает сбор и не выдаёт capability. UI не экспортирует empty/active snapshot как завершённую сессию. |
| D10 | DG03,DG05 | OFF/STOPPED record с clock spy; RECORDING equal/increasing/rollback/negative/throw clock; logger failure на actual product Error+cleanup. | OFF/STOPPED clock/platform calls0. Accepted ordinal/elapsed фактические и последовательные; ошибка/откат→drop, без изменения product deadline/owner. Same original Throwable и attempt-all cleanup сохраняются. Logger не вызывает producer callback; droppedCount не переполняется (saturation — source arithmetic proof, не 2^63 iterations/hidden setter). |
| D11 | DG04 | Actual stopped nonempty→Export; inspect ACTION_CREATE_DOCUMENT OPENABLE/application-zip/neutral filename; picker Cancel и null/old result. | Единственный addressed immutable snapshot; до выбора stream/write0. Start/Clear/Export блокированы только в своей панели pending, остальной продукт не получает нового запрета. Cancel/recreation/old result не пишет новый файл, нет auto-export/отправки/URI logging. |
| D12 | DG03,DG04 | Синхронный writeDiagnosticZip с counting stream, затем actual SAF controlled output success. | Ровно manifest.json/events.jsonl без extra/comment/directory/arbitrary paths; ZIP≤1048576 включая headers/central directory. Helper finishes ZIP, caller stream не закрывает; SAF owner закрывает свой stream, только затем показывает success. No app/model/prefs attachments. |
| D13 | DG04 | Open denied/null; first write/середина/finish/close выбрасывают distinct sentinel IOException/SecurityException; retained pending snapshot и повторный Export. | Нейтральная ошибка без URI/message, не success; исходная ошибка остаётся в операции, logger получает только enum. Собственный stream close attempted во всех открытых исходах, no retry/new snapshot. Частичный внешний файл не удаляется автоматически; UI сообщает возможность ручного удаления. |
| D14 | DG04,DG05 | Output write held→cancel/recreation→release; close held; producer record одновременно с export; repeated Cancel/Stop/Clear/Export. | Пока IO не завершён, «Сохранение не завершено», второй worker/export0. После revoke нет следующей записи/нового success; late result не пишет current snapshot. Close пытается прервать свой IO; без exit нельзя объявить cleanup-known. Producer lock освобождён до IO: реальный record завершается при held output, без sleep/типового Boolean как proof. |
| D15 | DG05 | Actual existing capture/TTS/wake/download/search boundaries, по одному accepted/rejected/catalog/stage/error факту; diagnostic idle/foreign busy ресурсы при snapshot/export. | Events соответствуют фактически полученным enum/facts и порядку; instrumentation не создаёт recorder/model/service, не меняет route/focus/permissions/leases и не останавливает чужую работу. Event-to-boundary mapping проверяется source и controlled counters. API logger PASS не закрывает отсутствующий producer wiring. |
| D16 | DG01..05 | Source/manifest/storage audit и actual UI start/stop/export: permissions, disk files, no saved state; rollback. | READ_LOGS/storage/BT requests/shell/logcat/network calls0 от новой функции. Process logger только volatile memory; не сохраняет URI/журнал/модельные данные. Clear не удаляет уже сохранённый ZIP; rollback не удаляет модели/заметки/экспорт. Существующие guards/ошибки118..120 остаются. |

## Выполнение и пределы

До source зависимой реализации reviewer принимает точные S/P. После source review
ROOT фиксирует selectors/count/команды/actual source+APK+runner и отдельный grant.
Предлагаемые finite managed tests≤120s, controlled Android selector≤60000ms;
это не runtime разрешение, не новый product deadline. Held streams освобождаются
fixture finally, без зависания реального cloud provider/реальных личных данных.
Не создаются модели, PCM, сетевые запросы или ресурсные бомбы.

Для каждого actual результата сохраняются exact method/inputs, raw command/exit/XML,
skips, before/after hashes и decoded ZIP schema/bounds. Первый FAIL сохраняется;
fixture/compile/precondition failure не выдаётся за product RED. Общий callback
не доказывает закрытие IO. Offline fixtures не доказывают полезность реального
архива на ASUS: аппаратный файл и источник ошибки остаются OPEN.

DG01→D01/02/11/16; DG02→D03..06/10; DG03→D06..10/12;
DG04→D02/11..14; DG05→D05/09/10/14..16. Все5AC покрыты планом,
ни один не объявлен выполненным. Непроверенные/недостижимые runtime границы
отмечаются явно, без усиления requires, private setters или ослабления лимитов.
