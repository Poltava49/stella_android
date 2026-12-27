# Системный вызов Саманты — v2

Задача [#23](https://github.com/Poltava49/stella_android/issues/23). Функциональная база
PR22, SHA6b5b63c24bcd37380cad57c445cfcd686da92b9b. Main831fbcc уже входит в базу.
Контракт фиксируется и принимается независимым ревьюером до реализации.

## Цель и границы

Позволить выбрать Саманту системным помощником Android и открыть остановленный голосовой
экран системным действием. Это шаг к жесту наушника. Конкретный жест, выключенный экран
и прошивка ASUS проверяются отдельно. Ручная кнопка захвата сохраняется.

Нет wakeword, фонового прослушивания, VoiceInteractionService, перехвата media buttons,
новой FGS, overlay, boot receiver, LLM, сети или озвучивания личных записей.
Нет новых зависимостей, разрешений или загрузок моделей. Аудио/речь в разработке не генерируются.

## Выбор помощника

В Settings добавляется карточка «Системный помощник»: фактический статус ROLE_ASSISTANT,
кнопка «Выбрать помощника Android» и объяснение ручного старта записи.
Статус читается через публичные RoleManager.isRoleAvailable/isRoleHeld при onResume.
Недоступность или ошибка показываются честно, без утверждения об успешном назначении.

Только явный tap открывает новый Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).
ACTION_ASSIST квалифицирует Activity для роли, но ROLE_ASSISTANT в AOSP Android13 не requestable.
Поэтому createRequestRoleIntent и автоматическое назначение не используются.
При ActivityNotFoundException/SecurityException показывается объяснение; отдельная существующая
кнопка общих настроек Android остаётся доступна. Возврат перечитывает фактический статус.
Не записывать secure settings и не использовать скрытые API в production.

## Внешний вход и приватность

Новая exported AssistEntryActivity принимает только Intent.ACTION_ASSIST с CATEGORY_DEFAULT.
Она использует Theme.NoDisplay и всегда синхронно завершается в onCreate.
Она не launcher; Home остаётся launcher. Voice/Memory/Settings остаются exported=false.
Не объявлять ACTION_VOICE_COMMAND, deep link или произвольные команды.

Внешний Intent недоверенный. Считывается только action для точного сравнения.
Extras, текст, URI, ClipData, grants, caller context, screenshot/AssistStructure не читаются,
не отображаются, не логируются, не сохраняются и не копируются в следующие Intent.
Gateway не обращается к памяти, ASR-модели, TTS или аудиозапуску.
Новые внутренние Intent создаются с явными собственными компонентами.

Порядок допуска:

1. Неподдерживаемый/null action отклонить, завершить gateway без перехода.
2. KeyguardManager.isDeviceLocked либо isKeyguardLocked: отклонить, завершить gateway,
   сообщить только публичное «Разблокируйте телефон и вызовите Саманту снова».
   Не вызывать dismissKeyguard/showWhenLocked/turnScreenOn и не запоминать отложенный вызов.
3. AudioRuntime quarantine либо busy, diagnostic running либо dictation busy: отклонить,
   сообщить публичную причину, не создавать новую голосовую сессию и не сбрасывать lease.
   Существующие onStop-защиты могут остановить прежний ввод при смене Activity; их не обходить.
4. Иначе открыть Home и новый VoiceInputActivity, затем завершить gateway.

После разблокировки отклонённый вызов сам не продолжается. Новый вызов проверяется заново.
Проверка блокировки относится к моменту допуска; приватные экраны сохраняют прежние guards
и стандартное поведение Android без показа поверх lockscreen.

## Повторный вызов, стек и состояние

Нормальный путь использует startActivities: Home с NEW_TASK|CLEAR_TASK, затем новый Voice
без флагов повторного использования. Это осознанно сбрасывает только стек Activity Саманты.
Gateway завершается. Он сам не читает и не пишет файлы заметок, ключи, настройки
и выданные разрешения. Уже подтверждённая пользователем операция хранения может завершиться
по прежним правилам; переход её не откатывает и не дублирует.
Прежние несохранённые draft/review очищаются существующими onStop/destroy guards.

Причина изменения v2 до кода: в v1 Home CLEAR_TOP|SINGLE_TOP и Voice CLEAR_TOP не дают
обещанный Back при старом Voice-root без Home. Второй CLEAR_TOP удалит только что добавленный
Home. Контрпример найден независимым assist_review на spec74d2b8e, до реализации.
В v2 сохраняются сильные требования Home/Back/fresh/private; меняется внутренняя стратегия стека.

Новый Voice пуст, без pending command, результатов, запросов разрешений и автозапуска аудио.
Back возвращает Home; следующий Back выходит из приложения. Повторные вызовы не накапливают
Voice/gateway, в том числе при исходном legacy task с Voice-root без Home.
Реальный lifecycle уничтожения предыдущего Voice подтверждается тестом; старые proposal/callback
после уничтожения не создают команду/заметку. Кратковременный gateway не считается доказательством
onStop старого экрана. Locked/BUSY/quarantine отклоняются до любого сброса стека.

## Критерии приёмки

| AC | Ожидаемое поведение | Проверка |
| --- | --- | --- |
| 01 | Контракт принят до кода, первичные Android источники, отдельная ветка/PR | История/spec review |
| 02 | Фактический статус роли, только явный переход в Android Settings, корректный возврат | Реальная Activity/системные настройки, без автоматического изменения роли |
| 03 | Manifest разрешает ACTION_ASSIST, приватные Activity не экспортированы; внешние данные игнорируются | PackageManager и tainted Intent с синтетическим текстом/URI/ClipData, нет отображения/файла памяти |
| 04 | Назначение роли в disposable API33 и настоящий KEYCODE_ASSIST открывают пустой остановленный Voice, Back→Home | UI lifecycle и actual RoleManager.isRoleHeld; прежнее назначение восстанавливается в finally |
| 05 | Повторный вызов, включая Voice-root без Home, уничтожает прежний Voice и не переносит pending текст/команду; неправильный action отклонён | Actual instance/lifecycle, отсутствие изменений памяти и аудио |
| 06 | Locked/BUSY/quarantine не создают новую голосовую сессию; unlock не продолжает отклонённый вызов | Реальный emulator keyguard без PIN, fake lease без аудио, фактическое отсутствие нового Voice |
| 07 | Сохраняются OS1,48dp,16sp,font2.0/landscape, все54 прежних Android tests | Новые8 Android tests, суммарно62/0fail/0errors/0skips;21PNG (19+assistant-settings.png+assistant-voice-stopped.png) |
| 08 | Полные локальные проверки, exact review+CI, APK0.3.0/code3/min33/samecert/model/MIT |18Python,126core/Jacoco>=70%,lint/debug/test/release, XML/PNG, APK metadata/assets |
| 09 | ASUS и реальный жест гарнитуры/заблокированный экран | Ручной checklist, открыт до фактов; программные AC не доказывают hardware |

Тесты назначения роли и keyguard работают только на disposable CI emulator с Orchestrator.
Сначала сохранить прежнее назначение и настройку keyguard, затем изменить для проверки,
в finally восстановить и подтвердить восстановление.
Держатели роли читаются из фактического dumpsys role для user0 (0 или1 holder),
поскольку cmd role Android13 не имеет get-role-holders. Неизвестный формат — ошибка до изменения.
Назначение add/remove-role-holder использует flags1 DONT_KILL_APP только в тестах.
Для keyguard сначала подтвердить !isDeviceSecure(), сохранить locksettings get-disabled,
включить insecure keyguard через set-disabled false, затем sleep/wakeUp/wm dismiss-keyguard;
проверять фактические isKeyguardLocked/isDeviceLocked и восстановить прежний disabled flag. Не применять эти тесты к основному телефону.
Не добавлять PIN, device admin, root или обход квалификации роли. При неизвестном исходном
состоянии не менять его вслепую. Ошибка восстановления — ошибка теста, не skip.
Системные shell-команды допускаются только в androidTest, не в production.
Прежние assertions/таймауты/пороги не ослабляются. Native TTS и реальная запись не запускаются.

## Исполнение, доказательства и ограничения

Основной агент интегрирует, ведёт спецификацию/issue/PR, выполняет тяжёлые проверки и упаковку.
Разработчики получают независимые области gateway и Settings; тестировщик получает новый
AssistUiTest, ревьюер принимает контракт до кода, затем точный SHA и доказательства.
Никто не запускает параллельно тяжёлые Gradle и не делегирует фиктивные подзадачи.

Software AC01–08 и hardware AC09 принимаются отдельно. PR может быть готов программно,
но hardware остаётся открытым. APK выдаётся независимо от merge. Цепочка предков PR22
с аппаратными блокерами не переносится в main до их приёмки. Общая авторизация merge сохраняется.
Откат — прежний исходный код в сборке с большим versionCode и прежним сертификатом,
без удаления данных. Миграций и новых весов нет.

## Первичные источники

- [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager): публичный статус роли.
- [AndroidX ROLE_ASSISTANT](https://developer.android.com/reference/androidx/core/role/RoleManagerCompat#ROLE_ASSISTANT): Activity ACTION_ASSIST либо VoiceInteractionService.
- [Intent ACTION_ASSIST](https://developer.android.com/reference/android/content/Intent#ACTION_ASSIST): внешний контекст не используется.
- [Android13 roles.xml](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/tags/android-13.0.0_r1/PermissionController/res/xml/roles.xml): requestable=false.
- [Settings ACTION_VOICE_INPUT_SETTINGS](https://developer.android.com/reference/android/provider/Settings#ACTION_VOICE_INPUT_SETTINGS): явный публичный переход.
- [Intent FLAG_ACTIVITY_CLEAR_TASK](https://developer.android.com/reference/android/content/Intent#FLAG_ACTIVITY_CLEAR_TASK): явное создание нового стека вместе с NEW_TASK.

## Дополнение AC04/05/07: наблюдение синтетического стека

Первый CI51679909362 на2c16ee2 выполнил62 теста:60 прошли,2 остановились на ожидании
живого Java-объекта Home до первого Back. Это ошибочная метрика теста: Context.startActivities
документирует отложенное создание промежуточных Activity до их первого посещения.
RED logcat подтверждает DESTROYED прежнего Voice, RESUMED нового Voice и DESTROYED gateway;
Home ещё не получал PRE_ON_CREATE. Это не доказательство отсутствия его записи в стеке.

До исправления теста независимый assist_review принял следующие строгие наблюдения:

- До Back: публичный ActivityManager.AppTask.taskInfo для taskId текущего Voice содержит
  baseActivity=Home, topActivity=Voice, numActivities=2. Живой Voice ровно1, gateway0.
- До assist в legacy-case: baseActivity=topActivity=Voice и numActivities=1, без Home.
- После Back: фактически созданный и RESUMED Home ровно1, Voice0, gateway0;
  taskInfo.baseActivity=topActivity=Home и numActivities=1. Следующий Back выходит из приложения.
- Проверки свежего текста, stale callbacks, зашифрованных заметок, роли, keyguard,
  таймауты, число тестов/PNG и production-код не меняются.

Это уточняет наблюдение исходного требования Home→Voice→Back→Home→выход, а не снижает его.
Исправление допускается только после отдельного коммита дополнения и независимой приёмки.
Первичные доказательства: [Context.startActivities](https://developer.android.com/reference/android/content/Context#startActivities(android.content.Intent[],android.os.Bundle)),
[AppTask.getTaskInfo](https://developer.android.com/reference/android/app/ActivityManager.AppTask#getTaskInfo()),
[TaskInfo](https://developer.android.com/reference/android/app/TaskInfo).
