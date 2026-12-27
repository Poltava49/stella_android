# #74: голосовой вызов через гарнитуру при заблокированном экране

Версия исследования 1.0, 28.12.2026. Parent #52; база `b07989bedbf9e0f2eaec0701ac0bacc8baf4c70f`, ветка `docs/74-locked-wake-research`. Роль: исследователь `activation_test_planner`, не тестировщик реализации. Это source evidence и рекомендация для master #72, не разрешение менять app/core/guards. Аппаратная приёмка отложена.

Прочитаны AGENTS.md, README, S52 1.1 и S69 1.2. Каталог `agents/researcher` отсутствует; поиск INSTRUCTIONS/TOOLS не нашёл отдельную роль исследователя. Применены явное задание интегратора и AGENTS, новые инструкции не создавались.

## Вывод

Минимальный кандидат — заранее включённая пользователем microphone FGS-сессия, которая продолжает захват в фоне, а match передаёт ограниченному service-only сценарию. Сохранение работоспособности при screen-off/keyguard на ASUS пока UNKNOWN. Запуск приложения по фразе после смерти процесса, вечное ожидание и DSP не обещаются.

Альтернатива — полноценный выбранный пользователем VoiceInteractionService и связанный SessionService. Это отдельная архитектура, а не переименование текущей ACTION_ASSIST Activity или получение роли ради обхода ограничений. Поддержку конкретной прошивки/гарнитуры нужно доказать.

## Наблюдаемое в источниках и выводы проекта

«Подтверждено» ниже означает содержание официальной документации, а не запуск на устройстве. Страницы просмотрены 28.12.2026. Прямых цитат нет.

| Вопрос | Подтверждено источником | Вывод или неизвестное |
| --- | --- | --- |
| Уже работающий microphone FGS | Тип предназначен для продолжения захвата в фоне; нужны RECORD_AUDIO и соответствующие FGS declarations. [Типы FGS](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone). | Разумная основа foreground opt-in → background listening. Из этого не следует гарантия lock-screen работы любой OEM-прошивки. |
| Новый запуск из фона | Android 12+ ограничивает background FGS start. Android 14+ проверяет while-in-use/type prerequisites при создании; PERMISSION_GRANTED сам по себе недостаточен. Документация перечисляет отдельное исключение для приложения с VoiceInteractionService. [Ограничения старта](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start). | Для первого варианта начать FGS/capture в visible Activity после согласия, до ухода в фон. Не полагаться на перезапуск нового mic service из locked состояния; точный lifecycle нового контракта ещё нужно принять. |
| Запуск Activity | Для BAL действуют самостоятельные ограничения. [Activity security](https://developer.android.com/guide/components/activities/secure-bal). | Обычному FGS не приписывать право открыть VoiceInput из фона. Service-only handoff не требует фоновой Activity; уведомление остаётся ручным входом в UI. |
| Системный voice path | Выбранный пользователем VIS поддерживается системой; тяжёлую работу документация отделяет в SessionService. Есть отдельный keyguard callback с metadata prerequisite. [VoiceInteractionService](https://developer.android.com/reference/android/service/voice/VoiceInteractionService). | Роль и VIS — проверяемая интеграционная задача. Keyguard callback относится к системному affordance, не доказательство произвольного wake word. Нельзя считать UI поверх keyguard разблокировкой. |
| Роль assistant | ROLE_ASSISTANT — системная роль; API содержит проверку доступности и запрос роли. [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager). | Проверять наличие/выбор пользователя и фактический системный вызов. Само наличие роли не доказывает DSP, privileged capture или кнопку конкретной гарнитуры. |
| Низкое энергопотребление | AOSP связывает AlwaysOnHotwordDetector с enrollment, SoundTrigger HAL и аппаратной поддержкой. [AOSP integration flows](https://source.android.com/docs/automotive/voice/voice_interaction_guide/integration_flows). | Источник относится к Automotive; его автомобильные кнопки/allowlists нельзя переносить на телефон. Он показывает аппаратные prerequisites, но не наличие DSP-пути для «Саманта» на ROG5. |
| Одновременный захват/звонок | Приоритеты ввода могут дать silence; ordinary apps не получают произвольное совместное capture. Привилегированный предустановленный assistant рассмотрен отдельно. [Sharing audio input](https://developer.android.com/media/platform/sharing-audio-input). | Sideloaded Саманта с ролью не объявляется эквивалентом предустановленного assistant. Silencing, звонок/VoIP и конкурирующий recorder требуют fail-closed обработки и runtime проверки. |
| Гарнитура | setCommunicationDevice выбирает доступный communication sink; matching source назначает система. Выбор снимается при disconnect/clear/process death. [AudioManager](https://developer.android.com/reference/android/media/AudioManager#setCommunicationDevice(android.media.AudioDeviceInfo)). | Нужны подтверждение фактического маршрута/микрофона и отсутствие speaker fallback. Bluetooth permission, SCO/LE/проводной маршрут, multipoint и качество музыки проверяются отдельно. |
| Питание и остановка | Doze откладывает CPU/network; foreground service учитывается отдельно в правилах App Standby. Пользователь Android 13+ может остановить FGS-приложение. [Doze](https://developer.android.com/training/monitoring-device-state/doze-standby), [User Stop](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping). | FGS не бессмертен. Не обещать wake lock как обход Doze/OEM. После user Stop/kill не восстанавливать прослушивание автоматически; расход и режим Battery Saver остаются UNKNOWN. |

## Android 13 и targetSdk 36

README задаёт ASUS ROG Phone 5/8 ГБ и Android 13 как ориентир, а не подтверждённую установленную сборку. Сначала снять фактические OS/build/patch сведения при будущей проверке. targetSdk 36 не превращает Android 13 в Android 16 и не доказывает runtime 34–36.

На Android 13 всё ещё важны ограничения background start и microphone capture; исключение ранней проверки Android 14 не означает разрешённый микрофон из фона. На Android 14+ проверять type permissions и while-in-use при старте. Для Android 15+ target35+ audio focus требует top app либо FGS; отказ focus не обходить. [Audio focus](https://developer.android.com/media/optimize/audio-focus). Для 36 сохранять самостоятельную проверку BAL/permissions и не включать blanket BAL opt-in. Не применять BOOT, overlay, root, скрытые API или автоперезапуск как решение.

## Минимальная рекомендуемая архитектура — до отдельной спецификации

1. Видимый экран объясняет длительность, микрофон, батарею, locked-политику и Stop. Пользователь явно включает ограниченную сессию на выбранной гарнитуре. Разрешения/уведомление/маршрут проверены до начала захвата. Согласие не становится бессрочным persisted enabled state.
2. Один process coordinator и уже работающий microphone FGS владеют capture. Wake decoder ограничен по очереди/времени/памяти. Сохранить shared audio/inference leases, подтверждённую очистку, sticky quarantine и запрет overlap; 8 ГБ не дают права держать LLM и ASR бесконтрольно.
3. После match service-only coordinator последовательно прекращает wake и подтверждает его cleanup, затем при действующей service-session authority переходит к короткому приёму команды. Сохранение самой FGS при смене capture phase — кандидат для исследования; оно не доказывает законность любого нового сервиса/микрофона после паузы. Не передавать старый PCM как команду, не использовать #69 как locked token.
4. Пока locked, разрешать только отдельно согласованный минимальный набор действий и нейтральный сигнал готовности в проверенной гарнитуре. Голос не считать аутентификацией. Личные заметки/их чтение, приватные ответы, веб-передача и изменение данных требуют действующих отдельных согласий; по умолчанию приватный сценарий останавливается до разблокировки и явного подтверждения. Новая запись команды при lock тоже требует заранее принятого scope, это не разрешено данным исследованием.
5. Для действий с экраном — уведомление и пользовательский вход; если нужна аутентификация, использовать системный keyguard flow, а не снимать блокировку самостоятельно. [KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager#requestDismissKeyguard(android.app.Activity,%20android.app.KeyguardManager.KeyguardDismissCallback)).
6. Stop, user kill, permission/mic privacy revoke, headset loss, silencing, известный call mode, memory pressure или неизвестный cleanup завершают сессию без тайного resume. OEM suspension/Doze/network loss отражаются честным статусом; неизвестное не считается успехом.

Это проектное предложение, не проверенная реализация. VIS/SessionService имеет смысл принять отдельным этапом, если нужен системный headset affordance/другой lifecycle. Его добавление не отменяет consent, routing и lock privacy.

## Отличие от #52/#69

S52 намеренно останавливает ожидание на lock/screen-off и в фоне даёт notification-only ручной ввод. S69 — pure in-process foreground capability: fresh facts требуют resumed/unlocked/interactive, а consume/final begin ещё trusted target ack. Он не реализует ни FGS, ни locked capture. Их программная приёмка не означает достижение конечного locked сценария.

Нужен новый принятый контракт service-session authority: явный scope opt-in, границы lock/privacy, lifecycle/TTL, revoke, leases и cleanup, разрешённые команды, audible readiness и Stop. Нельзя ослаблять старый guard unlocked/resumed или менять S52 задним числом ради заявления о готовности. Notification-only остаётся полезным fallback, но не эквивалентом hands-free конечной цели.

## Открытые runtime проверки

| Проверка | Среда | Сейчас |
| --- | --- | --- |
| Visible opt-in → Home → screen-off → secure/insecure keyguard; capture не переключается на телефон | API33 и последующие34–36; затем фактический ASUS build | NOT_CHECKED |
| Wake → cleanup → service command без Activity launch; одинаковый Stop/expiry на каждом этапе | Детерминированные software fixtures + instrumentation после принятия нового контракта | NOT_CHECKED |
| Реальная «Саманта», пауза/первые слова команды, ложные срабатывания/пропуски | ASUS/гарнитура/тишина/музыка/карман | NOT_CHECKED |
| Call/VoIP, конкурирующий recorder, mic toggle, отозванные permissions, disconnect/multipoint | Фактические устройства и доступные emulator fault cases | NOT_CHECKED |
| Bluetooth route/качество музыки/только headset output; жест системного assistant при lock | ASUS и выбранные наушники; VIS отдельно | NOT_CHECKED |
| Screen-off час, Doze/Battery Saver/OEM policy, нагрев/RAM/убийство браузера/мессенджера, user Stop/restart | Основной телефон позднее, с явной аппаратной приёмкой | NOT_CHECKED |

Неопределённость OEM/потребления/акустики сохраняется, а не заменяется обещанием always-on. До этих измерений не задавать гарантированные часы ожидания или процент готовности final voice MVP.

## Шесть критериев research-передачи и откат

| AC | Результат исследования |
| --- | --- |
| AC-01 | Разделены старт и продолжение microphone FGS, официальные ограничения приведены. |
| AC-02 | VIS/роль/keyguard и DSP prerequisites отделены от текущей ACTION_ASSIST и phone runtime. |
| AC-03 | Android13 device target и targetSdk36 рассмотрены отдельно; BAL не используется для service-only пути. |
| AC-04 | Минимальная архитектура дана как inference с сохранением consent/unlock privacy/leases/cleanup, не product PASS. |
| AC-05 | Call/headset/battery/OEM и открытая runtime матрица явно NOT_CHECKED. |
| AC-06 | Только docs research; отдельное review перед любым product изменением. Откат — обычный revert этого docs-коммита, без данных/миграций/установки APK. |

Следующий адресат — master #72 writer и root: согласовать новый service-session контракт и независимый тест-план, затем review до реализации. Это исследование не закрывает #52 и не меняет его safeguards.
