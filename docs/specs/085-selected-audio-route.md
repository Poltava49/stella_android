# S85: выбранные INPUT и OUTPUT · v1.0

Статус: **DRAFT, до независимого принятия S/P зависимый код запрещён**.
База `09a492805dc05116e72b6662cf866a5a4e5e6fc6`; продуктовая база
`8617a728233bef504a0ade72e7be539563e7f59e`. Основание:
[предложение #85](../process/085/selected-input-output-proposal.md), исследование
`52522f2800fdc143e86dcdd01cd98a9d193ad451` / `docs/research/085-headset-route-evidence.md`.
Архитектор/интегратор — root; писатель — summary92_ui_developer.

## Цель, границы и совместимость

A: additive pure verifier и отдельная opaque selection authority. B: новый явно
выбранный INPUT+OUTPUT сценарий Android. Эти части имеют независимую приёмку;
принятие A не разрешает реализацию B без принятого UX delta и его плана.
Результат `REPORTED_ROUTE_CONSISTENT` означает только согласованные сообщения
Android о двух выбранных портах. `physicalPairing` всегда `UNKNOWN`. Это не
физическая связь устройств, no-phone-PCM proof, качество ASR или S83/B1 Ready.
Hardware/ASUS, акустика, lock/OEM/Doze/calls, ресурсы always-on остаются OPEN.

Существующие `AudioSession.start/confirmRoute`, `DEVICE_ID`, output-only diagnostic,
`VoiceInputActivity.begin`, Speech/FullSpeech APIs и их положительные/отрицательные
fixtures сохраняют контракты и сигнатуры. Их boolean не является результатом S85.
S85 не добавляет им requires, не отзывает старую валидную authority, не меняет
permissions, provider, модель, native, CI, deadlines или старые consent/lease guards.

Конкретный конфликт миграции: старый `begin` принимает выбранный OUTPUT10 при
отсутствии явно выбранного INPUT. Если заменить его новым входом, прежний допустимый
вызов будет отвергнут. Если автоматически выбрать INPUT20, нового явного согласия
нет. Оба обхода запрещены. **UX delta B на отдельное принятие:** добавить рядом с
существующим запуском отдельный сворачиваемый раздел «Выбранные вход и выход» с
двумя списками и кнопкой «Начать с выбранным микрофоном». Старый запуск и его ids/
порядок/доступность сохраняются; новый раздел по умолчанию свёрнут. Открытие раздела
не отменяет legacy-сеанс; его запуск проходит общий busy guard и не прерывает чужой.
Миграция/удаление старого запуска не входит в S85 и потребует отдельного решения.

## Literal API ядра: часть A

Ниже Kotlin surface нормативна. Все типы final; без subclass/serialization/Parcelable,
reflection/test-only фабрик, Android dependencies, I/O, callback или таймеров.
`List` копируются один раз в принадлежащие ядру immutable snapshots; далее проверка
не читает изменяемые коллекции caller. Enum `OTHER` принимает все прочие типы Android.
`Int` id допускает все значения; cross-direction id equality не несёт смысла.

```kotlin
enum class RouteRole { INPUT, OUTPUT }
enum class RouteFamily { SCO, BLE_HEADSET, WIRED_HEADSET, USB_HEADSET, OTHER }
data class RoutePort(val id: Int, val role: RouteRole, val family: RouteFamily)
class RouteEnumeration(inputs: List<RoutePort>, outputs: List<RoutePort>) {
    val inputs: List<RoutePort>
    val outputs: List<RoutePort>
}
class RouteOwner private constructor()
class RouteEpoch private constructor()
class RouteSelection private constructor() {
    val owner: RouteOwner
    val epoch: RouteEpoch
    val generation: Long
    val input: RoutePort
    val output: RoutePort
}
sealed interface RouteSelectionResult {
    data class Selected(val selection: RouteSelection) : RouteSelectionResult
    data class Rejected(val reason: SelectionReason) : RouteSelectionResult
}
enum class SelectionReason {
    STALE_OWNER, STALE_EPOCH, INVALID_ENUMERATION, PORT_UNAVAILABLE,
    UNSUPPORTED_PORT, EXHAUSTED
}
internal fun nextRouteGeneration(current: Long): Long?
class RouteSelectionAuthority {
    fun openOwner(): RouteOwner?
    fun enumerate(owner: RouteOwner, ports: RouteEnumeration): RouteEpoch?
    fun select(owner: RouteOwner, epoch: RouteEpoch, inputId: Int, outputId: Int): RouteSelectionResult
    fun isCurrent(selection: RouteSelection): Boolean
    fun revoke(selection: RouteSelection): Boolean
    fun closeOwner(owner: RouteOwner): Boolean
}
data class RouteObservation(
    val selection: RouteSelection?, val epoch: RouteEpoch?,
    val beginMs: Long, val endMs: Long, val ports: RouteEnumeration?,
    val recording: Boolean?, val ownConfiguration: Boolean?, val silenced: Boolean?,
    val communicationOutput: RoutePort?, val routedInput: RoutePort?,
    val configurationInput: RoutePort?
)
enum class RouteStatus { UNKNOWN, MISMATCH, REPORTED_ROUTE_CONSISTENT }
enum class PhysicalPairing { UNKNOWN }
enum class RouteReason {
    IDENTITY, TIME, ENUMERATION, RECORDING_UNKNOWN, NOT_RECORDING,
    CONFIGURATION_UNKNOWN, NOT_OWN_CONFIGURATION, SILENCING_UNKNOWN, SILENCED,
    ROUTE_UNKNOWN, FORBIDDEN_PORT, OUTPUT_CHANGED, INPUT_CHANGED,
    INPUT_DISAGREEMENT, NONE
}
data class RouteVerdict(val status: RouteStatus, val reason: RouteReason,
    val physicalPairing: PhysicalPairing = PhysicalPairing.UNKNOWN)
object SelectedRouteVerifier {
    fun verify(expected: RouteSelection, observed: RouteObservation, nowMs: Long): RouteVerdict
}
```

`RouteEnumeration` — обычный final class, не data class. Конструктор создаёт свои
копии обоих списков и публикует только read-only properties с unmodifiable wrappers;
mutable cast/операции Java List не могут изменить snapshot. Ссылки на исходные списки
не сохраняются. Копирование и любые обращения к произвольному caller List выполняются
до входа в monitor authority. Методы authority читают только собственные snapshots;
никакие caller List методы, включая size/iterator/get, не вызываются под leaf monitor.
Ошибка копирования не изменяет authority; уже созданный snapshot не меняется при
последующей модификации исходных списков. Согласованность во время конкурентной
модификации произвольного List не обещается; ошибка конструктора пробрасывается,
никакая частичная enumeration не публикуется.

Private constructors создаются только соответствующей authority; фактическое размещение
nested/internal типов может обеспечить Kotlin visibility без изменения surface/семантики.
Owner/epoch/selection сравниваются по reference identity, не equals полей. `verify` —
чистая функция immutable аргументов: не читает authority/clock/valid flags. Её verdict
не capability и не разрешение PCM. Живость проверяется authority отдельно на обеих
сторонах observation/delivery; чужой verifier success не обходит эту проверку.

### Authority: владение и переходы

Каждая authority имеет независимую private область, один текущий owner, epoch,
не более одной текущей selection и lifetime generation counter от0. Методы
линеаризуются под её monitor; внутри нет Android, callbacks или resource release.
`nextRouteGeneration` — production-used чистая internal функция без state writes:
для `0..Long.MAX_VALUE-1` возвращает `current+1`; для отрицательного current либо
`Long.MAX_VALUE` возвращает null. Нет wrap/reset/seed. Authority использует именно
эту функцию: `openOwner` проверяет наличие следующего generation, но не расходует его;
успешная `select` присваивает её результат counter и selection.generation ровно один раз.
Прочие операции counter не меняют. Counter authority никогда не отрицателен.

`openOwner` при counter<Long.MAX_VALUE создаёт свежий owner и отзывает прежний
owner/epoch/selection. При counter==Long.MAX_VALUE возвращает null без изменения
существующих owner/epoch/selection. `select` при исчерпании, если дошла до EXHAUSTED
по указанному ниже priority, отзывает только свою текущую selection; counter/owner/
epoch неизменны. Новый экземпляр authority не обходит общие audio guards.

Конечные тесты helper покрывают negative,0,1,MAX-1,MAX; независимый source review
подтверждает точную композицию helper и authority, присваивания counter и отсутствие
wrap/seed. Это не runtime-проверка достижения MAX всей authority за2^63 вызовов.
Reflection, test seed/factory и новое stronger requires ради этой проверки запрещены.

`enumerate` с чужим/закрытым owner возвращает null без изменений. С текущим owner
всегда отзывает selection и выдаёт новый opaque epoch, даже если числовые порты прежние.
Invalid enumeration также получает epoch, но selection при ней запрещена. Callback
reconnect/remove/add обязан выполнить enumerate: reuse id не сохраняет authority.
Обычная свежая проверка неизменных портов не вызывает enumerate; она формирует
Observation в существующей epoch. Изменение набора/семейства/роли обнаруженное poll
сначала вызывает enumerate и отзывает выбор. Порядок списка не считается изменением.

`select`: priority STALE_OWNER → STALE_EPOCH → INVALID_ENUMERATION → PORT_UNAVAILABLE
→ UNSUPPORTED_PORT → EXHAUSTED → Selected. Отказ с текущими owner+epoch отзывает его
прежнюю selection; stale/foreign вызов не меняет текущую. Успех отзывает прежнюю и
выдаёт свежую selection даже при повторном выборе тех же ids. Отдельные input/output
ids должны находиться ровно по одному разу в соответствующем enumeration.

`isCurrent` true только для живой selection этой authority, текущего owner и epoch.
`revoke` true ровно при первом отзыве её текущей selection; иначе false/inert.
`closeOwner` true ровно для текущего owner, отзывает его epoch/selection и закрывает
owner; старый/foreign вызов false/inert. Ни одна операция не освобождает audio lease.
OOM/другая ошибка allocation пробрасывается с сохранением прежнего состояния: новые
объекты и копии создаются до изменения publication fields. Не ловить Fatal как success.

### Bounds и порядок verifier

Enumeration валидна, если в каждом списке 0..128 элементов, роли соответствуют списку,
внутри направления нет повторных ids. Одинаковый id между направлениями разрешён.
128 — лимит нового bounded verifier, не ограничение старых APIs. При большем списке
новый путь UNKNOWN/недоступен, не обрезание/выбор первых128. `OTHER` допустим в списке,
но выбранный и фактический порт должен принадлежать одному из четырёх headset families.
INPUT/OUTPUT могут иметь разные разрешённые families: их равенство не доказывает пару.
Адреса/названия отсутствуют в DTO, не участвуют в проверке и не сохраняются ядром.

Первое истинное правило таблицы завершает verify. Никаких исключений для malformed
платформенных значений, fallback, partial success или сравнения input id с output id.

| Порядок | Условие | status / reason |
| --- | --- | --- |
| 1 | observed.selection !== expected либо observed.epoch !== expected.epoch | UNKNOWN / IDENTITY |
| 2 | Любое время <0; begin>end; end>now; now−begin>1000ms | UNKNOWN / TIME |
| 3 | ports null/невалидны; выбранные порты не присутствуют с теми же id/role/family | UNKNOWN / ENUMERATION |
| 4 | recording null / false | UNKNOWN / RECORDING_UNKNOWN либо MISMATCH / NOT_RECORDING |
| 5 | ownConfiguration null / false | UNKNOWN / CONFIGURATION_UNKNOWN либо MISMATCH / NOT_OWN_CONFIGURATION |
| 6 | silenced null / true | UNKNOWN / SILENCING_UNKNOWN либо MISMATCH / SILENCED |
| 7 | Любой из трёх actual ports null | UNKNOWN / ROUTE_UNKNOWN |
| 8 | Actual output не OUTPUT, любой actual input не INPUT, actual family OTHER | MISMATCH / FORBIDDEN_PORT |
| 9 | Actual output не равен expected.output по всем трём полям | MISMATCH / OUTPUT_CHANGED |
| 10 | routedInput != configurationInput по полям | MISMATCH / INPUT_DISAGREEMENT |
| 11 | Любой actual input не равен expected.input по полям | MISMATCH / INPUT_CHANGED |
| 12 | Все проверки пройдены | REPORTED_ROUTE_CONSISTENT / NONE |

После правила2 вычитание безопасно: `0<=begin<=end<=now<=Long.MAX_VALUE`.
Возраст1000 включён;1001 запрещён. У каждого результата physicalPairing UNKNOWN.
Повторный вызов с теми же immutable аргументами даёт тот же результат независимо
от текущей authority. Поэтому старый положительный verdict нельзя кэшировать как access.

## Android-интеграция: часть B, после отдельного принятия UX delta

Все UI операции выполняются main; аудиоресурсы остаются на AudioRuntime.handler.
Владелец нового раздела получает собственный RouteOwner. Enumerations берутся из
AudioManager INPUT devices и availableCommunicationDevices OUTPUT; роли и family
переводятся буквально. Списки UI используют labels, но authority хранит только DTO.
Оба списка первоначально «Не выбрано»; selection создаётся только после двух явных
действий пользователя. Открытие spinner/автовыбор adapter position0 не является выбором.

Новый entrypoint `beginSelectedCapture(selection: RouteSelection): Boolean` — внутренний
метод host. True означает только принятую попытку запуска, не Capturing/route success.
Сначала те же active/resumed/focus/unlocked/permissions/modal/busy/model/ownership
проверки текущего dictation flow, затем isCurrent и свежая enumeration. False не
создаёт capture, не меняет чужую selection/lease. Новый путь не вызывает legacy begin
и не делает selected INPUT из legacy output id. Permission request остаётся прежним.

Внутренняя handoff-заявка хранится только в памяти, не более одной pending на owner,
содержит selection reference и actual DictationSession/token. Intent может содержать
только одноразовый app request id; extras не конструируют selection/authority. Claim
сервиса atomically удаляет pending и сверяет current selection + живую DictationSession;
повторный/чужой/stale claim отклонён. Process death теряет pending; restart null/inert,
без восстановления выбора из Intent/Bundle. Ошибка старта удаляет свою pending,
завершает свою reserved session и не меняет чужой owner. Existing dispatcher/cleanup
ack semantics, AudioRuntime/InferenceRuntime admission и запрет overlap сохраняются.

AudioRecord создаётся и запускается под существующим audio lease, focus и route
request; chosen INPUT передаётся setPreferredDevice лишь как запрос. Его успех,
setCommunicationDevice и grant focus не являются verdict. Неуспех этих запросов
завершает попытку без fallback. Наблюдается свой конкретный recorder: recording state,
его activeRecordingConfiguration, routedDevice, текущий communicationDevice. Собственная
configuration подтверждается совпадением clientAudioSessionId с audioSessionId recorder;
null или исключение дают unknown поля. Silencing берётся из этой configuration,
не из отсутствия совпадения в общем списке других клиентов. Errors не логируют data.

Каждый PCM блок <=1600 PCM16 samples. До первого положительного наблюдения блоки
только probe, немедленно wipe, без decode/level/transcript. Route timeout остаётся
5000ms inclusive от запроса, session timeout600000ms; старые deadlines не продлеваются.
Во время Connecting UNKNOWN допускает только ожидание до deadline без выдачи PCM;
MISMATCH прекращает попытку сразу. После первого success любой UNKNOWN/MISMATCH
прекращает захват и выдачу; нового автозапуска нет. Обновление наблюдения не продлевает
deadline. Прочитанный блок очищается в finally на каждом выходе.

Для каждого блока до read проверяются живость/access/focus и после read собирается
новое bounded Observation; begin/end — реальные monotonic timestamps вокруг getters.
Перед append на том же audio looper повторно проверяются isCurrent, прежняя epoch,
access/focus/cancellation/session identity и verify с текущим now. Между этими checks
и фактическим append нет post/deferred callback/сохранения verdict на следующий блок.
Смена выбора/route/access Stop отзывает selection синхронно на наблюдающем потоке;
очистка собственных ресурсов ставится на audio looper. Уже начатый синхронный append
не объявляется отозванным задним числом; новая выдача после наблюдённого отзыва запрещена.
Это software boundary, не атомарная гарантия отсутствия платформенного route race.

Pause, loss focus, lock, owner close, permission loss, selection/epoch change и Stop
немедленно отзывают новый выбор и pending. Late acquisition/callback проверяет
identity и не оживляет попытку. Legacy diagnostic lock contract не меняется. Lease
освобождается лишь после существующего подтверждённого cleanup; revoke selection
не подтверждает physical release. Cleanup unknown сохраняет sticky quarantine.

UI route status: success «Android сообщает выбранные вход и выход»; UNKNOWN «Не удалось
подтвердить выбранный маршрут»; mismatch «Маршрут отличается от выбранного». Connecting
не показывается как success. «Остановить» доступно во время подготовки/захвата;
48dp, font2/320x640 scrolling, labelled INPUT/OUTPUT, TalkBack order и существующие
modal guards сохраняются. Новые views не сохраняют selection/draft/route в Bundle,
не включают autofill/learning; privacy/secure-window guards host сохраняются. Сырые
port ids/addresses/PCM не попадают в production logs/ошибки/retained evidence.
Output-only TTS и его отдельное согласие не наследуют capture selection или наоборот.

## AC, проверка и откат

| AC | Контракт и ожидаемая независимая проверка |
| --- | --- |
| AC-85-P01 | Два явных выбора и живые opaque owner/epoch/generation; authority factory/stale/foreign/replay/revoke/close/OOM/overflow matrix, actual host два списка. |
| AC-85-P02 | Selected input20/routed20/config20 + selected/current output10 дают только reported consistency, physical UNKNOWN; immutable fixtures, разный family/id между направлениями, no address proof. |
| AC-85-P03 | Все mismatch/priority rows проверены literal fixtures; старый empty-address/type wildcard counterexample не становится positive. Старые confirmRoute/output-only oracles неизменны. |
| AC-85-P04 | Null/duplicate/129ports/negative/future/overflow/epoch changes fail closed, freshness999/1000/1001. Чистота verifier отдельно от обязательной проверки живости; cached success не authority. |
| AC-85-P05 | Controlled adapter/barriers: probe wipe/no decode, перед каждым блоком новое наблюдение, loss/Stop/cancel/late acquisition, same lease until real cleanup, unknown quarantine; реальные аудио/native не нужны для этих software assertions. |
| AC-85-P06 | Actual host UX/48dp/font2/privacy/accessibility/consent guards; additive legacy compatibility regression. Нет новых permissions/provider/model/native и ни одного silent autoINPUT. |
| AC-85-P07 | Отдельные A/B/hardware статусы; A не включает B, B не включает S83 Ready. ASUS/physical pairing/no-phone-PCM AC OPEN до независимого аппаратного протокола. |

Первым принимается точный S/P для A, затем pure implementation + independent tests.
B ждёт явного принятия описанного UX delta и отдельной матрицы app/legacy entrypoints;
при конфликте прежнего oracle — остановка зависимой миграции и counterexample, не его
правка ради GREEN. Ни один непроверенный AC не закрывается наличием нового verifier.
Обязательные проверки определяются принятым P85 для exact candidate; здесь запусков
не было. Откат A/B — revert их отдельных изменений; старые APIs остаются рабочими,
автоматической миграции сохранённых данных нет. Этот DRAFT сам не авторизует код.
