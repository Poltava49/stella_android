# План проверки alpha memory journey #60 — 1.1

Tester `/root/asr_repeatability_reviewer` не пишет проверяемый test и не принимает свой план.
Вход: [spec 1.1](../../specs/060-alpha-memory.md) и [audit](scenario-audit.md), commit `7f5fa04c20ce7a940c732a9e165265679511ef03`; база main `9b153ba84e3866496f8857dd0050b9a6685c63eb`.
AGENTS/tester INSTRUCTIONS/TOOLS и шаблон прочитаны. NOT EXECUTED / NOT ACCEPTED; отдельный reviewer принимает exact docs commits/SHA-256 до кода.
Только будущий новый AlphaMemoryJourneyTest.kt, без product/core/старых tests/workflow/timeout/pins/guards изменений. Gap — связное покрытие, не доказанный дефект; missing class не RED.

## Матрица checkpoints одного journey

| AC | Нормальный checkpoint | Ошибка/отмена/граница | Доказательство |
| --- | --- | --- | --- |
| AC-01 | Один launcher intent→Home→реальная «Сказать»→stopped Voice | До grants start disabled, no permission dialog/audio | UI assertions, permission checks, resumed lifecycle instances, service/capture flags |
| AC-02 | Review не пишет; explicit save→одна note; confirmed search→та же note | Doubletap/repeated proposal не дублируют; late old owner не меняет новый review | Real AndroidMemoryStorage snapshots ID/text, confirm/callback/UI states |
| AC-03 | Memory reached через tab; read/cancel factory0; read+confirm→fake exact saved text | Выбор/read/open не implicit consent; повторный read требует нового consent | Fake factory/request counters, real coordinator/consent/repository unchanged |
| AC-04 | Stop закрывает fake route, seams и activities очищаются | finally выполняется и при assertion/async failure; no capture | Existing bounded latch/idling/poll, route ownership flags/close count |
| AC-05 | Только новый journey, exact-SHA independent checks | Fake ASR/TTS не native audio/hardware PASS | Source scope diff, XML/log/exit/candidate SHA, reviewer/tester reports |

## Данные и пошаговые ожидания

1. Existing orchestrator sandbox: repository.all()==empty, runtime RECORD_AUDIO/BLUETOOTH_CONNECT/POST_NOTIFICATIONS denied, audio/capture/service не работают, quarantine нет. Не uninstall/clear личного приложения и не seed repository.
2. Synthetic fixture: marker `альфа601маркер`, exact note `Купить чай альфа601маркер.`; один sandbox test исключает коллизию. Новая заметка только через review/save, её ID заранее не подделывать.
3. Единственный ActivityScenario.launch получает package launcher intent с Home component. Home без permissioncontroller window/звука. Нажатие «Сказать» приводит в реальный resumed Voice; до прав запись stopped, start disabled.
4. UiAutomation grants существующих трёх прав + существующее обновление reached screen — только setup. Не кликать start/capture и не называть это grant-dialog/denial UX PASS; denial покрыт отдельным PermissionLifecycleTest.
5. Existing completed DictationSession/bindSession/showProposal предлагает `Запомни: Купить чай альфа601маркер.`. Exact displayed review argument равен note; до confirm repository пуст, storage file не создан, executable action только один.
6. Explicit confirm дважды в одном main-thread turn + повторная доставка того же owner/proposal → saved status, repository содержит ровно одну persisted note с exact text. Сохранить snapshot saved=list(note) с фактическим ID; повторная доставка не меняет saved.
7. Новый completed owner предлагает `Моя память: альфа601маркер`. До отдельного confirm результатов/исполнения нет. Поздняя доставка старого save owner не заменяет новый query/review и не меняет saved. После confirm UI возвращает единственную исходную note, repository==saved; не seed вторую note.
8. Нажатие настоящего Memory tab, без direct ActivityScenario.launch/Intent в Memory. Найти marker в достигнутом Memory, выбрать именно saved ID/text. Проверить repository==saved и отсутствие начатого capture/автоозвучивания.
9. Установить только existing FullSpeechEnvironment fake headset/driver seams через реально resumed instance. Реальные storage/coordinator/consent сохраняются. До consent factory0/request0 при select/read/open; consent dialog содержит ожидаемую кнопку подтверждения.
10. Первый read→consent→Back/Cancel: dialog закрыт, factory0/request0, repository==saved. Старый consent сам не разрешает следующую попытку.
11. Новый read и отдельный confirm → ровно одна factory/один fake speakText с exact note.text. Дождаться controlled fake started, сравнить payload и сохранённый ID/text, без AndroidSpeechDriver/реального звука.
12. Explicit Stop → fake cleanup latch, AudioRuntime свободен, capture не стартовал; repository==saved. Если сценарий снова открывает read, до свежего confirm request count остаётся1; закрыть consent без второй речи.

## Асинхронность и cleanup

Lifecycle monitor только находит реально resumed Home/Voice/Memory для существующих seams; не заменяет навигацию прямым запуском целевых Activity.
Подтверждения/worker/repository/TTS наблюдать existing idling/poll/latch, с верхними границами соседних tests (в частности fake cleanup до5s); никаких Thread.sleep/увеличения timeout/retry до PASS.
Assertions снимаются после наблюдаемого completion, не по отсутствию исключения. Late callbacks старого owner/doubletap не создают новую note/речь; callback без authorization не действие.
В finally: остановить fake, дождаться освобождения route/ownership, reset FullSpeechEnvironment и всех установленных observers/seams, закрыть достигнутые activities и launcher scenario. Cleanup failure сохранять отдельно, не скрывать исходный assertion.
Исходный repository snapshot проверять после cancel/search/read/Stop, а не только в конце. Отмена не удаляет и не редактирует note. Никаких real audio permissions→hardware выводов.

## Команды и независимая поставка

До реализации reviewer принимает exact spec/audit/этот plan; root выдаёт code authorization. Fresh inventory baseline Android IDs фиксируется до изменений, старые UI tests не заменяются journey.
После создания класса root компилирует exact candidate и выполняет обязательную CI с неизменённой full UI Orchestrator suite. Локального эмулятора нет; class может исполниться в existing full suite, отдельный filtered run необязателен. При наличии окружения optional selector: `./gradlew --no-daemon :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.samantha.assistant.AlphaMemoryJourneyTest`.
Tester source review проверяет один launcher launch, реальные navigation/repository/controllers, отсутствие seed/bypass/AndroidSpeechDriver и finally resets; после run сам читает raw XML/logs/реальные assertions/counters для exact SHA.
Доказательство #60: XML нового метода exact candidate с 0 failures/errors/skips, всеми обязательными checkpoints и raw logs. Отказ full suite, включая #59, сохраняется отдельно; PASS нового метода не означает whole-candidate PASS.
Full обязательные проверки/own CI/merge и postmerge организует root по действующим правилам. Здесь команды продукта/build/CI не запускались.
Сохранить первый actual failure XML/log/причину; при product-дефекте остановить test-only scope до отдельного согласования, не ослаблять asserts/guards/старые tests. Скриншот не заменяет assertions.
Fake ASR/TTS/API33 journey не принимает native Vosk/микрофон/BT/ASUS/другие устройства/main-H/#51/#52; соответствующие AC открыты. Plan не объявляет product-ready/PASS.
