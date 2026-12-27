# #52: основания спецификации и передача

Версия 1.1; база `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`. Документ дополняет [спецификацию](../../specs/052-voice-activation.md). Статус: подготовлено до кода, не принято. Автор назначен архитектором и техническим писателем; тестировщик и независимый ревьюер — отдельные роли. Точные doc hashes и commit SHA передаются внешним отчётом, без самоссылки.

## Read bindings и наблюдения исходников

Прочитаны `AGENTS.md`, `agents/README.md`, оба файла INSTRUCTIONS/TOOLS ролей architect и technical-writer, `docs/spec-template.md`. Также прочитаны действующие `docs/specs/005-audio.md`, `013-offline-asr.md`, `017-speech-output.md`, `049-full-speech.md` (SPEECH/CAPTURE/DICTATION и quarantine правила). Привязка — дерево базы, не результаты прежних CI.

- `AudioRuntime`, `AudioOwnership` и `InferenceOwnership/Runtime`: общий сериализованный audio cleanup, identity leases и sticky quarantine. Новая активация получает собственные kind, не притворяется DICTATION.
- `ModelAssets` проверяет 14 файлов pinned модели; `VoskOfflineDecoder` — complete-buffer dictation adapter с прежним 20-секундным лимитом. Новый wake streaming не меняет этот лимит.
- `AudioDiagnosticService` и `DictationCoordinator`: маршрут гарнитуры, focus/silencing, owner tokens, pending cleanup и single native worker. Их действующие пути не захватываются новым service.
- `VoiceInputActivity.begin()` уже проверяет permission/unlocked/headset/shared busy и резервирует существующую диктовку. Узкая trusted in-process invocation вызывает этот же путь один раз; прежние ручной Start/review/Send сохраняются.
- `AssistEntryActivity` принимает ACTION_ASSIST и открывает остановленный экран. Это Activity, а не VoiceInteractionService/session. Его внешний вход не получает новую способность авто-записи.
- `SettingsActivity` только запрашивает состояние ROLE_ASSISTANT и открывает системные voice settings. `HomeActivity` сам микрофон не включает. `SamanthaApplication` уже отзывает native задачи на low memory.
- Manifest уже содержит RECORD_AUDIO, BLUETOOTH_CONNECT, POST_NOTIFICATIONS, FOREGROUND_SERVICE и FOREGROUND_SERVICE_MICROPHONE; отдельный microphone service требует собственного объявления. minSdk 33, target/compile 36 не равны runtime 36 проверке.

Pinned archive SHA-256: `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4`. В архиве полного совпадающего hash граф `Gr.fst` содержит UTF-8 символ `саманта` (14 байт, offset 5596783, перед ним длина 14). Это наблюдение байтов словаря, не акустическая и не native API проверка. В публичном API фактического pinned AAR Vosk 0.3.75 через read-only javap обнаружены потоковые acceptWaveForm/getResult/close; публичного Model.findWord нет. Не добавлять выдуманный API/JNI или новую модель. Существующий лицензированный WAV SHA-256 `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8` подходит для native streaming/negative проверки; его нельзя назвать положительной записью «Саманта».

## Android: проверенные официальные источники

Просмотрено 27.12.2026. Ссылки дают основания проектирования; runtime проверок здесь нет.

| Источник | Решение |
| --- | --- |
| [Microphone FGS type](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone), [background restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start), [launch](https://developer.android.com/develop/background-work/services/fgs/launch) | Mic while-in-use и type permission; запуск обычного service из visible Activity, корректная FGS notification; background granted check не даёт старт. |
| [Notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission) | OS не требует POST grant для создания FGS. Обязательные уведомления — явная политика нашей функции. |
| [Background Activity launch](https://developer.android.com/guide/components/activities/secure-bal) | FGS не даёт общего права Activity launch. В фоне notification tap, без self-send и обходов; при foreground handoff проверяется lifecycle ack. |
| [VoiceInteractionService](https://developer.android.com/reference/android/service/voice/VoiceInteractionService), [VoiceInteractionSession](https://developer.android.com/reference/android/service/voice/VoiceInteractionSession), [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager) | Current user-selected service/session — иной компонентный контракт. Роль зависит от доступности и согласия; существующий ACTION_ASSIST не обеспечивает этот lifecycle и privileged hardware hotword. |
| [Sharing audio input](https://developer.android.com/media/platform/sharing-audio-input) | Обычная программа может получить silenced input; вызов приоритетен. Проверяются callbacks/focus/route, не обещается универсальное обнаружение всех вызовов. |
| [User stopping FGS](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping) | System Stop может завершить процесс без callback. Next process OFF; не обещается app cleanup callback при kill. |
| [Android 15 FGS changes](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-boot-completed), [Android 16 changes](https://developer.android.com/about/versions/16/behavior-changes-16), [FGS timeout](https://developer.android.com/develop/background-work/services/fgs/timeout) | Нет BOOT/overlay/JobScheduler обходов. 10 минут — наш бюджет; правила 6 часов dataSync/mediaProcessing нельзя переносить на microphone. |
| [Vosk adaptation](https://alphacephei.com/vosk/adaptation) | Ограниченная grammar не создаёт отсутствующие слова. Выбран unrestricted streaming и точный final match, без обещания акустической точности. |

## Разделение реализации

Core worktree `feat/52-voice-activation-core`: новые VoiceActivation*/Wake* domain файлы, состояния, generation, match, bounded queue policy, single-use invocation/offer, сроки и cleanup protocol. Только append VOICE_ACTIVATION в shared audio/inference kinds согласуется с интегратором.

Android worktree `feat/52-voice-activation-android`: собственные service/activation screen/entry/stop receiver/platform adapter/streaming decoder, prefix-specific resources. Shared стыки, которые должен контролировать интегратор: Manifest (non-exported компоненты, microphone type), одна Settings секция, Application lifecycle observer/low-memory stop, узкий VoiceInput consumer и общий путь begin(), добавления shared kind. Home passive status только при необходимости и отдельно согласованным маленьким изменением. Не редактировать параллельную #51 web секцию. Core не редактирует Android UI; Android не переписывает core контракт.

Test worktree `test/52-voice-activation`: отдельный план до кода и независимые core/platform/lifecycle/native-streaming проверки. Fixture decoder seam не становится публичным Intent/debug bypass. Инструментация может заменять adapter в контролируемой test boundary, но не усиливает продуктовые permissions/lease gates. Использовать собственные осмысленные снимки, не копировать #49 custom case counts. Существующие 199 UI сценариев остаются regression inventory, их прежний PASS не относится к #52.

## Открытые проверки и ограничения

Все AC-01…AC-08 ещё NOT_CHECKED. Необходимы отдельный план и независимое принятие exact spec/plan. Текущая работа не разрешает код, сборку, CI, устройство или merge. Здесь выполнены source/API research и подготовка документов; model/AAR read-only проверка не является запуском приложения.

Положительное распознавание реального голоса «Саманта» на ASUS, гарнитурах и шуме, реальный background/lock/call route и батарея остаются аппаратными задачами. API 34–36 runtime также не проверен. Software fake keyword + real native negative streaming честно доказывают разные границы и не закрывают акустическое качество. Первая поставка foreground auto-capture + background tap/manual Start не даёт полного hands-free MVP и не увеличивает автоматически процент завершённости голосового продукта.

Основные риски: false positive/negative общеречевой модели; время подготовки и нагрев; blocked native cleanup; фоновые OEM ограничения; гонка Activity visibility. Ответы: exact final standalone word, одноразовая сессия/лимиты, quarantine, никакого background activity promise и capability expiry. Новая модель или default assistant требуют отдельного изменения принятого контракта.

## Уточнения 1.1 до реализации

Основание: preliminary independent review `/tmp/samantha52-precode-S52-preliminary-review.md`, SHA-256 `d162093c60bb60a26c6b3e1ad4edebe613458b10955030e704e4f2f64cc377a0`, и вопросы отдельного тестировщика. Исходная версия 1.0: commit `5f361e76d5f7c544dd6973b75add9fc427e3321b`. Решения согласованы интегратором до кода; это уточнение границ, не выполненные проверки.

- P52-01: load 8 секунд не должен ошибочно попадать под LISTENING 5-секундный watchdog. Startup имеет общий 30-секундный бюджет, route 5 секунд внутри; cleanup имеет отдельные 5 секунд от Stop. Streaming stall даёт sticky quarantine сразу. На границе now >= deadline срок истёк.
- P52-02: duplicate text/wrong type/partial-only/trailing objects ранее допускали неоднозначный oracle. Теперь принимается только endpoint getResult после acceptWaveForm true, строгий bounded JSON с единственным text:string и проверкой неизвестных полей; EOF/Stop final не восстанавливает отозванный match.
- P52-03: consume в 4.9 секунды и begin в 5.1 секунды запрещены; source pause ожидаемого trusted перехода отличается от посторонней навигации. В базе modal guard находится только в manual Start listener, не в begin. В #52 общий actual-start boundary обязан проверять этот guard для обоих путей. Видимый modal означает окончательный отказ auto, без queued/deferred start.
- P52-04: foreground match, затем уход в фон во время cleanup понижает полномочие; background match не повышается при возврате. Home/Settings/control переходы разрешены, системный Home/Back в фон сохраняет notification-only listening, вход аудиоэкрана останавливает. OFFER/expiry/ack получили явные точки отсчёта и состояние без native owners; исходный OFF generation может быть null.
- Accessibility: node/tree/focus и fontScale 2.0 — software evidence; настоящий TalkBack runtime остаётся NOT_CHECKED. Ни один mock/fake не объявляется физической/акустической проверкой.

Версия 1.1 всё ещё ждёт exact-SHA плана тестировщика и независимого принятия обоих документов. Состав из 8 AC и продуктовая область не расширены.
