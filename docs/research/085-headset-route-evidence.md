# #85: вход микрофона и выход выбранной гарнитуры

Исследование1.0, 28.12.2026, parent #83/B1. База
`1496cd46401cfaba02ca0171614cfdade2d5c7c4`, ветка `docs/85-headset-route-contract`.
Роль route85_researcher: первичные источники и предложение контракта, не реализация
и не её независимая приёмка. **DRAFT / NOT ACCEPTED / NO IMPLEMENTATION AUTHORITY**.

Прочитаны AGENTS.md, [research74](074-locked-screen-activation.md), actual
AudioDiagnosticService.kt:123–129 и independent scope review83. Отдельного каталога
agents/researcher нет; применены явное задание интегратора и AGENTS. Продукт/тесты/CI
не менялись, Android/микрофон/native/эмулятор не запускались.

## Результат

API позволяют проверить, какой **input descriptor сообщает текущая запись**.
В проверенных источниках нет универсального публичного отношения «этот output port
и этот input port — одна физическая гарнитура» по одному type, id либо address.
Для BT_SCO/BLE_HEADSET/wired/USB такой cross-direction profile пока **UNKNOWN**.
Это не утверждение, что Android не маршрутизирует гарнитуру: неизвестна достаточность
этих полей для более сильного S83-контракта именно выбранного физического микрофона.

Полезный программный срез возможен: пользователь отдельно выбирает INPUT и OUTPUT,
verifier сравнивает input↔input и output↔output в свежем наблюдении. Положительный
результат — `REPORTED_ROUTE_CONSISTENT`, не физический `HEADSET_PAIR_PROVEN`.
Такой новый UX/API и точная software-гарантия требуют решения архитектора, новой версии
спецификации, отдельного плана и review. Нынешний S83 Ready этим не доказан; B1 нельзя
закрыть переименованием, physical headset/no-phone-PCM и hardware AC остаются OPEN.

## Подтверждённое публичным контрактом

Страницы Android Developers проверены28.12.2026, обновлены17.12.2026. Они могут описывать
API новее Android13; API level ниже — доступность метода, не проверка ASUS. Прямых цитат нет.

| Источник и API | Подтверждено | Не следует из этого |
| --- | --- | --- |
| [AudioDeviceInfo](https://developer.android.com/reference/android/media/AudioDeviceInfo#getAddress()), getAddress API28; getId/getType/isSource/isSink API23 | Address — non-null строка специфичных для устройства параметров. Id — внутренний id; source/sink — направление порта; type — категория. | Общая identity входа и выхода, непустой address, вечная identity после reconnect, уникальность address между направлениями либо физическая проверка микрофона. |
| [AudioManager](https://developer.android.com/reference/android/media/AudioManager#setCommunicationDevice(android.media.AudioDeviceInfo)), API31 | Выбирается sink из available communication devices; matching source назначает платформа. Boolean означает принятие запроса. Есть приоритеты конкурирующих клиентов и снятие выбора при disconnect/clear/process death. | Что запрос победил все requests, что каждый AudioRecord с любым source следует выбранному sink или что getter sink удостоверяет источник PCM. |
| [AudioRecord](https://developer.android.com/reference/android/media/AudioRecord#getRoutedDevice()), API23; getActiveRecordingConfiguration API29 | Routed device сообщает текущий маршрут активной записи; вне записи null. Active configuration относится к этому recorder, возможен null. Preferred device не гарантирует фактический маршрут. | Успех конструктора или setPreferredDevice не является Ready. Отдельные getters не дают атомарный многополевой snapshot и не удостоверяют physical pairing. |
| [AudioRecordingConfiguration](https://developer.android.com/reference/android/media/AudioRecordingConfiguration#getAudioDevice()), API24; isClientSilenced API29 | Audio device — input этой recording, возможен null. Silenced сообщает заглушение framework по capture policy. | False не доказывает слышимый сигнал, правильную физическую гарнитуру, обнаружение всех звонков или acoustic wake quality. |
| [AudioRouting](https://developer.android.com/reference/android/media/AudioRouting#getRoutedDevices()), API36 | List current routed devices появился в API36. | Этот метод нельзя использовать как существующий API33 proof или переносить результат одного API36 устройства на ASUS/все ОС. |

## Закреплённая проверка AOSP Android13

Прочитан source tag `android-13.0.0_r1`. Это открытая реализация, не код прошивки ASUS
и не доказательство Android14–16/vendor поведения. Gitiles HTML не открылся в web tool;
те же официальные `?format=TEXT` получены по HTTPS, base64 декодированы и прочитаны.
Исходники не собирались и не исполнялись.

| Файл и проверенные строки | Наблюдение |
| --- | --- |
| [AudioDeviceInfo.java:412–446](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r1/media/java/android/media/AudioDeviceInfo.java#412) | Id берётся из port handle, address из port address, source/sink из port role. Общая physical-headset identity здесь не вычисляется. |
| [AudioRecordingConfiguration.java:252–273](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r1/media/java/android/media/AudioRecordingConfiguration.java#252) | Recording device находится через audio patch и первый source port, затем lookup inputs. Это обосновывает сравнение reported input id с другим input id, не sink id. Ошибки/исчезнувший patch дают null. |
| [AudioManager.java:7680–7735](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r1/media/java/android/media/AudioManager.java#7680) | setCommunicationDevice передаёт output id сервису; getCommunicationDevice ищет output port. Этот id не является id входа. |
| [AudioDeviceBroker.java:1785–1836](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r1/services/core/java/com/android/server/audio/AudioDeviceBroker.java#1785) | Активное SCO состояние влияет на preferred communication device; оно передаётся phone strategy. Это не публичный сертификат source association. |
| [Engine.cpp:467–554,747–781](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-13.0.0_r1/services/audiopolicy/enginedefault/src/Engine.cpp#467) | VOICE_COMMUNICATION выбирает SCO/BLE input по типу с пустым search address. Если SCO input отсутствует, предусмотрен default case, где возможен built-in mic. Preferred input и policy mix также участвуют в выборе. Requested sink не заменяет фактическое наблюдение input. |

Fallback в последней строке — наблюдение указанного AOSP branch, не воспроизведённый отказ
ASUS. `getDevice(type, emptyAddress, ...)` — аргумент поиска engine, не утверждение, что
каждый Bluetooth descriptor обязательно имеет пустой address. First source в patch не
является доказательством отсутствия любого vendor mixing или физической примеси сигнала.

Декодированные source pins для воспроизводимой перепроверки:

| Файл | SHA-256 |
| --- | --- |
| AudioDeviceInfo.java | `3d330a2836ab602516027eb67e65a255d8f9ea60212db675186bbd06bb571824` |
| AudioRecordingConfiguration.java | `32e9789a98a029ca0c015bc2a82bd6cce91d916618cd4fb03118b948efb938e1` |
| AudioManager.java | `c368c2e78f97d925922b2da3b85cfc4c08fc3594438b0c80c398910694757cac` |
| AudioDeviceBroker.java | `6d500bf2d3cc34c95467d05e9c59b38532a91ac0edb1b95bd239644cb9b650e6` |
| Engine.cpp | `0d14dd2693b61909eec98fd61c37b57e65ac69a2cbe637a20f599cf5ffe6fb66` |

## Матрица семейств

| Selected sink family | Программно наблюдаемое | Cross-direction pairing сейчас |
| --- | --- | --- |
| TYPE_BLUETOOTH_SCO | Current output — выбранный SCO sink; routed/config device — source разрешённой категории; их input ids совпадают. | UNKNOWN. Public address contract не даёт универсального paired identity; одна категория не proof. |
| TYPE_BLE_HEADSET | Те же reported checks; API31+ наличие family не доказывает поддержку конкретной гарнитуры/OS build. | UNKNOWN. Не переносить SCO relation на BLE, не угадывать MAC/group identity по строке. |
| TYPE_WIRED_HEADSET | Явно выбранный input из свежего enumeration; положительное input↔input сравнение возможно. | UNKNOWN. Одинаковые пустые addresses или единственный source не являются physical-pair relation. TYPE_WIRED_HEADPHONES без mic не становится headset input. |
| TYPE_USB_HEADSET/TYPE_USB_DEVICE | Presence и reported input/output ports, категории и индивидуальные ids. | UNKNOWN. Device-specific address нельзя без отдельного source-контракта парсить как общий card/device/physical id. |
| A2DP-only/headphones/speaker/earpiece/built-in mic/прочее | Явное несоответствие разрешённому external-input или sink scope можно отклонить. | Unsupported/UNKNOWN по будущему exact allowlist; speaker/phone fallback не положительный результат. |

Уникальность source, совпавшие type/productName/address и successful focus/request
не складываются автоматически в удостоверенную пару. Addresses, device names, input/output
ids и PCM не должны попадать в production logs, UI error или retained user evidence.
Пины выше относятся к публичному коду, а не к реальным устройствам пользователя.

## Предложение минимального pure verifier

Это предложение архитектору, не принятые API/схема и не усиление caller requires.
Не вводить вход `paired=true`: boolean из adapter/Intent не является доказательством.

1. Принимать bounded immutable descriptors выбранного sink, **отдельно явно выбранного INPUT**,
   current communication sink, routed input, own active configuration input и свежие enumerations.
   Новый input selection требует отдельного принятия UX/API. Не угадывать chosen input по
   первому совпавшему type. Null/unknown/duplicate — результаты, не исключённые предусловием.
2. Software snapshot связывается с текущим owner/session и enumeration epoch. Предложенная
   freshness наследует81: `0 <= begin <= end <= now`, `now - begin <= 1000ms`, checked arithmetic.
   Reconnect/route callback/epoch change инвалидируют snapshot. Нельзя считать старый port тем
   же устройством по совпавшему id после reconnect. Getters не атомарны: даже совпадение epoch
   не исключает неуведомлённой платформенной гонки. Нужна новая проверка перед PCM delivery.
3. Проверять source/sink roles, membership в текущих input/output sets, recorder recording state,
   own active recording/session и not-silenced. Null/доступ запрещён/неподдержанный метод,
   stale/future/negative timestamp, ambiguous enumeration → `UNKNOWN`; не false Ready.
   Id сравнивать только с id **того же направления** в том же наблюдении/epoch.
4. Built-in/неразрешённый input, actual input id не равен принятому chosen-input id,
   routed/config input ids расходятся либо current output отличается от выбранного sink
   → `MISMATCH`/отказ. Окончательный reason priority и API должен зафиксировать writer до кода.
5. При согласованных reported input↔input и output↔output возвращать только
   `REPORTED_ROUTE_CONSISTENT`. `pairing` остаётся `UNKNOWN` для всех четырёх семейств выше.
   Это положительный oracle для **ограниченной software observation logic**, не для нынешнего
   S83 selected-physical-pair Ready. Для более сильного исхода нужны отдельно принятые
   relation/profile и источники, без assumptions, подгоняющих контракт под код.
6. Record.read, владение PCM, маршрутизация, permission request, FGS или authority не входят
   в pure verifier. Он не меняет AudioDiagnosticService predicate. Подтверждение endpoint
   не становится физическим no-phone-PCM доказательством без hardware protocol.

Literal fixtures для будущего плана: sink10/source20 с пустыми addresses не подтверждает pair;
с одинаковым непустым address тоже не даёт physical proof. После принятия chosen INPUT20
routed20/config20/current OUTPUT10 дают только reported consistency. Routed21/config20 —
mismatch; null config или age1001 — unknown. Искусственные descriptors доказывают предписанный
выбор результата verifier, а не существование/пригодность физической гарнитуры.

## Приёмка исследования и передача

| AC | Результат этой передачи |
| --- | --- |
| AC-85-01 | Public API23/24/28/29/31/36 и pinned Android13 source разделены; ссылки, строки и hashes приведены. |
| AC-85-02 | B1 wildcard counterexample сохранён; type/id/address не названы универсальным cross-direction proof. |
| AC-85-03 | BT_SCO/BLE/wired/USB имеют UNKNOWN pairing и bounded software-only next cut. |
| AC-85-04 | Proposed observations/freshness/enumeration/UNKNOWN/MISMATCH и literal fixtures отделены от непринятого implementation contract. |
| AC-85-05 | Runtime/ASUS/physical headset/acoustic/lock/resources остаются OPEN; нет native экспериментов, product edits или готовности MVP. |

Research AC подготовлены для независимой проверки, не самоприёмка. Следующий адресат root:
выбрать точный software claim и основания positive relation; writer фиксирует новую S83 либо
отдельный verifier contract; tester задаёт oracle, reviewer принимает exact документы до кода.
Hardware связывает реальные output/input, проверяет акустику, disconnect/multipoint,
secure/insecure lock/OEM/Doze/calls/VoIP/silencing и ресурсы. Никаких процентов/часов always-on
по исследованию не объявляется. Откат — revert только этого документа.
