# План проверки Bluetooth и допуска голосового ввода

Задача: #120. Версия P: 0.2. Статус: независимый план для content review; исполнение и приёмка отсутствуют.
Автор: mvp_scenario_acceptance, tester; продуктовый код не изменяет.
База исходников: `adfb991e4251f504d72b5b5860a991562f6499ab`.
Спецификация S0.2: `408eb2d9f2426ae1aa8b432e661974a1675ca2d1`,
`docs/specs/device-bluetooth-voice-admission.md`, SHA256
`ff2b8c0e1ca06e7ddfdf06291db54fff7d03bc8250de5519ec10fe5f6a7b0a43`.
План не разрешает реализацию или runtime без последующих независимых gates.

## Наблюдение и граница доказательства

Пользователь ASUS сообщил: Xiaomi Bluetooth подключены, разрешения выданы;
верхний список захвата пуст, Start выключен; нижний список «Чтение в наушниках»
содержит ASUS_I005DA. Это два отдельных списка. Имя ASUS не доказывает фильтр
по марке; Bluetooth CONNECTED не доказывает доступность communication/HFP input.
Фактические типы/роли портов ASUS, профиль Xiaomi и аппаратная причина UNKNOWN.

В базе `VoiceInputActivity.refreshDevices()` читает communication catalog только
при onStart, результате permission request и ручном Refresh. Цикл update проверяет
кэш available; onResume не перечитывает его. Backend регистрирует callbacks уже
при захвате. Поэтому возможен воспроизводимый логический отказ: onStart получает
пустой каталог, затем foreground получает поддержанный SCO output, но кэш остаётся
пустым. Нижний FullSpeechControls читает каталог отдельно при resume. Этот
контрпример не является уже полученным runtime RED на ASUS или эмуляторе.

## Конечные группы и оракулы

Каждая строка — одна конечная группа. Перечисленные варианты обязательны; это не
разрешение на бесконечный перебор профилей, моделей или повторные попытки.

| ID / AC | Условие и действие | Проверяемый результат и доказательство |
| --- | --- | --- |
| DV01 / BV01 | Один текущий каталог: SCO/HFP, BLE_HEADSET, WIRED_HEADSET, USB_HEADSET; имена Xiaomi, ASUS, пустое и произвольное одинаковое имя при разных ID. | Подписи «Микрофон гарнитуры» / «Чтение в наушниках», тип подключения, нейтральное «Гарнитура» при пустом имени; capture и TTS различимы по экранным ID; подходящие sink outputs показаны по фактическому типу, а не имени. Identity — текущий port ID/тип/роль, не позиция или строка. Placeholder TTS не является capture-устройством. |
| DV02 / BV01,BV05 | A2DP-only, builtin speaker/earpiece/mic, wired headphones без микрофона, неизвестный тип, пустой каталог. | Нет допуска записи на неподдержанный маршрут; понятная причина/обновление, recorder/read/decoder=0. Наличие Bluetooth CONNECTED или TTS label не делает capture готовым. Поддержанный output до SCO setup НЕ обязан уже иметь активный input. |
| DV03 / BV02 | Actual VoiceInput в RESUMED: первый каталог пуст, затем добавляется SCO sink; отдельно тот же переход между onStart и onResume. Не нажимать Refresh и не пересоздавать Activity. | Верхний реальный adapter обновлён, статус и Start соответствуют новому каталогу; никаких reserve/service/audio/native эффектов до клика. Это основной unchanged RED→GREEN oracle. Нижний TTS не служит заменой верхнего adapter. |
| DV04 / BV02 | Ручной voice_refresh_button; background→resume; повторные added callbacks; сохранённый выбранный ID ещё существует; затем ID исчезает/возвращается с иным ID. | Текущая допустимая identity сохраняется; исчезнувшая не переносится по индексу/имени. Уход с экрана прекращает callbacks/отложенные UI записи; поздний callback старой Activity не меняет новую. |
| DV05 / BV02,BV03 | Catalog read throws SecurityException/RuntimeException; grant/deny→refresh; устаревшие callbacks после revoke. | UI не падает и не оставляет selectable старый adapter как разрешение записи. Явная причина, Start закрыт; grant и новое успешное чтение могут восстановить готовность без подмены разрешений. |
| DV06 / BV03 | По отдельности RECORD_AUDIO, BLUETOOTH_CONNECT, POST_NOTIFICATIONS denied; locked; service running; dictation/audio/inference/memory/search busy; quarantine; всё свободно. | Каждый фактический отказ выключает Start и даёт соответствующую реальную причину. Причина не противоречит disabled gate. Положительный baseline достижим; не добавлять SCAN/location или stronger requires. При нескольких blockers допустим приоритет S: quarantine→lock/permissions→busy/unsettled→catalog/selection. Состояния CAPTURING/release/decode не заменяются ready. Held View performClick при запрете не даёт эффектов. Старые consent/full-speech guards сохраняются. |
| DV07 / BV04 | Real UI выбрать поддержанный sink и нажать voice_start_button при действующих guards. Controlled backend подключён официальной Application factory. | Actual beginCapture→DictationCoordinator.reserve→реальный AudioDiagnosticService с этим DEVICE_ID и текущим DICTATION_TOKEN→actual CaptureDelegate. Ровно одна reservation/FGS/capture попытка. Backend видит тот же ID, selectOutput и recorder start; после actual подтверждённого route достигается CAPTURING. Один navigation Intent или showProposal/bindSession не заменяет доказательство. |
| DV08 / BV04 | После отображения до/внутри клика текущий порт удалён/заменён; отдельно permission revoke, busy или lock. Повторный клик во время первой попытки. | Fresh guards/catalog исключают захват устаревшего ID и дублирование владельца. Отказ/cleanup наблюдаемы; нет native decode, лишнего AudioRecord или phone fallback. Проверять счётчики фактического backend, не только выключенную кнопку. |
| DV09 / BV05 | Output выбран успешно, input появляется после setup; отдельно output selection=false, input builtin/foreign, неверная own recording configuration или silenced. | Допустимый delayed headset input допускает PCM только после actual route/config подтверждения. Все отрицательные варианты не передают телефонный/чужой PCM; штатный finite timeout/ошибка и own cleanup. Enum CAPTURING/label сами не доказывают route. |
| DV10 / BV05 | Disconnect выбранного порта или communication switch/focus loss во время захвата; callback/read удержан, затем возвращается после revoke. | Сессия закрывается; поздний PCM не добавляется/не озвучивается/не декодируется. Actual recorder release, callback unregister, focus/mode cleanup и подтверждение владельца. UNKNOWN cleanup сохраняет quarantine, без reset/clear владельцев. |
| DV11 / BV06 | После DV07 actual voice_finish_button; controlled finite PCM и official observed resource-free decoder boundary. | Actual capture release/ACK до decode; отдельно release UNKNOWN/throw — decoder вызовов 0, proposal нет, quarantine не сброшен; собственный CapturedPcm передан через реальный coordinator/supervisor. Для заданного результата появляется реальный proposal; PCM очищен по старому контракту. Controlled decoder не выдаётся за TinyASR quality PASS. |
| DV12 / BV06,BV07 | Отдельный фиксированный native TinyASR clip по отдельному grant (часть аппаратного/нативного BV07, не новое условие software BV06); фактический UNKNOWN; Cancel/Back до release или во время decode. | Реальный TinyASR путь без canned output/fallback; UNKNOWN объяснён, не даёт ложного успешного текста. Cancel/Back исключают late proposal и память/поиск/TTS эффекты, retain cleanup deadline/ledger. Старые native budgets не переносятся; запуск сейчас NOT_RUN. |
| DV13 / BV01,BV05 | Один actual catalog использован в capture и FullSpeech; затем refresh/remove. | Пересечение подходящих current sinks согласовано; отдельные selected IDs/consent не копируются между списками. Выбор в TTS не запускает microphone, capture не разрешает TTS без explicit consent. Error catalogue не оставляет видимую старую TTS запись как usable authority. |
| DV14 / BV07 | ASUS ROG5/Android actual version/Xiaomi: записать профили и только обезличенные type/source/sink/current port ID; открыть экран до и после подключения; Refresh; выбрать и Start→Finish. | Отдельные реальные сведения capture/TTS, фактическое headset input/config и результат звука/PCM, Stop/Back cleanup. Permissions/CONNECTED/скриншот сами не аппаратный PASS. Никаких MAC/сырой речи в public logs. Hardware OPEN до фактического результата. |
| DV15 / BV07 | ASUS disconnect/reconnect, блокировка/разблокировка и конкурирующее audio приложение в том же manual сценарии. | Нет записи/озвучки через телефон при потере гарнитуры; завершение/восстановление только по текущим guards и новой явной команде. Никакого обещания поддержки конкретного Xiaomi профиля без факта. |

## Реальные entrypoints и допустимые зависимости

Существующий положительный путь: `VoiceInputActivity` IDs voice_devices,
voice_refresh_button, voice_start_button, voice_finish_button, voice_cancel_button;
`AudioDiagnosticService` DEVICE_ID/DICTATION_TOKEN;
`SamanthaApplication.captureBackendFactory` → `CaptureDelegate.start` →
`CaptureRouteBackend.selectOutput`/reserveRecorder → actual recorder/config/PCM;
`DictationCoordinator` и actual supervisor остаются настоящими.
TTS: full_speech_headsets и FullSpeechControls/FullSpeechEnvironment.

Существующие UnifiedUserSmokeIndependentTest и ShellUiTest проверяют навигацию/
пустой маршрут; UnifiedVoiceUiTest/VoiceSearchJourneyTest подают готовые proposals.
Они не закрывают DV03/DV07. Их прежние IDs/оракулы не менять. Существующий
TinyAsrVoiceQuestionRuntimeIndependentTest имеет отдельные runtime/model бюджеты;
их нельзя считать разрешением этого плана.

Согласованный literal seam S0.2:

```kotlin
internal data class VoiceDeviceFact(val id: Int, val type: Int,
    val isSink: Boolean, val productName: String)
internal interface VoiceDeviceCatalog {
    fun snapshot(): List<VoiceDeviceFact>
    fun register(listener: () -> Unit)
    fun unregister(listener: () -> Unit)
}
// VoiceInputActivity: internal var deviceCatalogFactory:
// (VoiceInputActivity) -> VoiceDeviceCatalog
```

Production AndroidVoiceDeviceCatalog(activity, mainHandler) при каждом snapshot
копирует реальные четыре поля из нового availableCommunicationDevices; исключение
не превращается в успешный пустой каталог. Added/removed — сигнал повторного полного
чтения, не payload-as-authority. Никаких audio/mode/focus/route/ownership эффектов.
Тест задаёт экземплярную фабрику до первого lazy чтения через настоящую Application
ActivityLifecycleCallbacks.onActivityPreCreated; Application остаётся production.
В finally снимается именно тестовый lifecycle callback; источник не протекает в
следующий Activity. Test-only каталог содержит данные и listeners, не алгоритм
допуска, готовность recorder или успешный cleanup.

DV04 проверяет новый listener/generation каждого onStart: сначала invalidate,
затем unregister с тем же callback identity; старый callback игнорируется даже
после повторного onStart того же Activity. Одного active Boolean недостаточно.
No reflection/fake AudioDeviceInfo/private available/adapter injection, нет
подмены beginCapture/coordinator/FGS. Worker не доверяет DTO как маршруту:
повторно разрешает selected ID и actual recorder/config в своём backend.
Контролируемые route/native leaves честно отделять от actual Android platform.
Отсутствие API оставляет соответствующий тест OPEN, а не разрешает фиктивный PASS.

## RED, исполнение и завершение

Причинный RED для существующего дефекта требует отдельного seam-only baseline,
а не изменения старого APK или фиктивной ошибки компиляции:

1. После independent S/P acceptance разработчик отдельным коммитом меняет только
   representation/read boundary на указанный DTO. Старые type-only filter без
   isSink, labels и refresh onStart/manual/perms остаются; register не вызывается,
   refresh onResume не добавляется. Независимый source reviewer подтверждает
   эквивалентность поведения pristine adfb991. Baseline SHA фиксируется отдельно.
2. Один actual instrumentation test DV03: production Activity RESUMED, первый
   каталог пуст; controlled source начинает возвращать SCO sink; actual
   ActivityScenario RESUMED→STARTED→RESUMED без onStop/onStart; проверить новый
   верхний adapter и Start при реально разрешающих остальных guards. В baseline
   намеренное stale-empty assertion — genuine RED. Это RED на reviewed seam-only
   SHA, **не pristine adfb991**. Lifecycle можно завершить без обязательного callback
   в старом коде; это не fixture failure отсутствующей подписки.
3. Отдельный behavior fix реализует S0.2; тот же test bytes и прежние оракулы дают
   GREEN. Foreground added-event вариант DV03 отдельно доказывает актуальную подписку.
4. Первый конечный testsource chunk также DV07 actual click positive, DV08 stale
   selection refusal и DV02 classifier negatives. Остальные группы — конечным
   chunk после source review, без изменения AC. Положительный выбор без клика не
   заменяет actual reserve/FGS/capture path.

Сохранить baseline/fix/test SHA и первый RED раздельно. Семантический отказ
актуальности каталога/Start — RED; setup, permission-dialog, другие запрещающие
gates, timeout или missingAPI compile failure не RED. Production fix выполняет
другой агент; без arbitrary retry, self-acceptance и ослабления unchanged теста.

Этот документ не даёт runtime grant. Перед каждым будущим запуском нужны exact
candidate/test/APK pins, отдельный finite root grant, один fresh process для sticky
ownership/quarantine cases, фиксированные методы/число попыток/общий deadline.
В controlled UI tests ожидания конечны: максимум 5 s на UI delivery после явного
fixture event (не новый продуктовый SLA); существующие setup/read/cleanup/decode
таймауты остаются неизменными. Timeout не успех и не разрешение retry. Не запускать
local full Orchestrator с clearPackageData=true. Не clear/uninstall/force-stop/modelcopy,
не сбрасывать владельцев; protected data/model/UID/APK до/после — по отдельному grant.

Для завершения: независимое S/P review; independent source tests review; genuine
RED/unchanged GREEN где применимо; exact compilation/CI и targeted actual runtime;
проверки сохраняемых старых guards; независимый actual audit. BV07 остаётся hardware
OPEN, пока ASUS evidence отсутствует. Software controlled PASS не закрывает BV07.
