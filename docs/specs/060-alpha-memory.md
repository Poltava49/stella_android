# Альфа-сценарий памяти #60 — спецификация 1.1

База `9b153ba84e3866496f8857dd0050b9a6685c63eb`, ветка `feat/60-alpha-memory`. Technical writer `/root/asr_repeatability_test_plan`, архитектор/интегратор root. [Source audit](../process/060/scenario-audit.md), [передача](../../agents/templates/handoff.md). Отдельный tester готовит план; отдельный reviewer принимает exact commits/SHA-256 spec/плана внешним решением до кода. Сейчас NOT ACCEPTED/NOT EXECUTED; автор не принимает себя.

## Цель и границы

Один связный instrumentation regression journey launcherHome→voice review→сохранение→голосовой поиск памяти→Memory→explicit full-note consent→fake TTS. Все составляющие есть; product-дефект не доказан. Обнаружен integration-coverage gap: ShellUiTest, VoiceMemoryUiTest, FullSpeechUiTest начинают разные участки отдельно. Новая задача проверяет связность без изменения поведения приложения.

После принятия документов разрешён только новый `app/src/androidTest/java/com/samantha/assistant/AlphaMemoryJourneyTest.kt`; helpers внутри файла. Не менять production/core/старые tests/workflow/таймауты/пины/guards/models/storage/Keystore/consent. Нет новых debug bypass. #51 web search/#52 activation/ASR-исследования не входят. При найденном реальном дефекте сохранить RED и остановить зависимую правку до отдельного согласования scope.

## Контракт

- Existing orchestrator sandbox: пустая память, нет runtime audio permissions/capture/TTS/quarantine. Не трогать личные данные. Одна короткая синтетическая русская заметка с уникальным маркером, без реальных пользовательских данных.
- Единственный launch — package launcher intent в Home. Voice/Memory открываются реальными кнопками/навигацией, не прямым ActivityScenario.launch. Existing lifecycle monitor допустим для реально resumed instance и установки уже существующих seams.
- Home не запускает permission dialog/звук. «Сказать» открывает stopped Voice, start disabled до прав. Затем UiAutomation выдаёт существующие три права и обновляет существующий экран: это test setup, не приёмка настоящего grant dialog; denial UX проверен отдельно PermissionLifecycleTest.
- Synthetic completed DictationSession через existing bindSession/showProposal, как VoiceMemoryUiTest; реальный parser/review/authorization/worker/repository, без обхода controllers. Fake ASR boundary не доказывает микрофон/распознавание.
- Review ничего не сохраняет. Explicit save, doubletap/repeated delivery дают одну persisted note. Новый completed owner «Моя память: маркер» требует отдельного confirm; возвращает одну исходную note, repository snapshot неизменен.
- Через Memory tab искать тот же маркер и выбирать ту же note. Existing FullSpeechEnvironment fake headset/driver, реальные storage/coordinator/consent UI; не AndroidSpeechDriver. До подтверждения consent factory0: select/read/open/cancel не озвучивают. Повторный read+confirm даёт fake speakText ровно saved text, без мутации ID/text. Generic voice speech автоматически не запускается.
- Stop освобождает fake route/ownership; capture не начинается. Все seams/observers сбрасываются в finally; fake остановлен, activities закрыты. Existing idling/poll/latch с bounded waits как соседние tests, без Thread.sleep/timeout increase. Ошибку/unknown сохранять; не retry до удобного PASS.

## Критерии приёмки

| AC | Ожидаемое поведение | Проверка и evidence |
| --- | --- | --- |
| AC-01 | Clean launcher→Home→Voice без автозвука/permission dialog; stopped/disabled до прав | Один новый journey, UI/permission/service assertions; grants явно test setup |
| AC-02 | Review/save/doubletap/repeated proposal→одна note; confirmed search→та же note без мутации | Реальный AndroidMemoryStorage snapshots, UI results; нельзя seed note вместо save |
| AC-03 | Достигнутый через nav Memory: select/read/cancel→factory0; read+confirm→fake exact saved text | Consent UI, factory/request counters, same note ID/text; не direct Memory launch |
| AC-04 | Stop/выход/ошибка теста→cleanup seams/activities/fake route, отсутствие capture | finally cleanup + assertions/latches; repository не меняется от TTS/cancel |
| AC-05 | Только новый test, прежние tests/пины/guards неизменны; independent exactSHA checks | Source diff, author result, отдельные tester/reviewer reports; root существующая full suite/обязательные проверки |

## RED, независимая проверка и откат

Это новое regression coverage, не bugfix: отсутствие класса НЕ RED. Отдельный tester задаёт checkpoints до кода. Если actual execution обнаружит отказ, сохранить первый XML/log/exact SHA/причину отдельно; без ослабления asserts/старых tests. До зависимого кода reviewer принимает точные spec+план. После — root compile/checks, independent source review и обязательная CI exact candidate с неизменённым workflow/full UI Orchestrator. Локального эмулятора нет; новая class может исполниться внутри существующей full suite, отдельный filtered run необязателен. Доказательство #60: XML нового метода exact candidate с 0 failures/errors/skips, всеми обязательными checkpoints и raw logs. Отказ suite, включая #59, сохраняется отдельно и не скрывается; PASS нового метода не означает whole-candidate PASS. Скриншот не заменяет runtime assertions.

Fake ASR/TTS и эмулятор не подтверждают native audio/ASUS/другие устройства. Нет product-ready/hardware/main-H/#51/#52 acceptance. Документ не запускает build/CI/phone actions. Откат — обычный revert test-only commit по root процессу, без reset/force/удаления evidence или пользовательской памяти. Невыполненный AC остаётся открытым; изменение scope требует нового принятия.
