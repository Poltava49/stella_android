# Независимый план единого голосового экрана #89 — 1.0

Tester `/root/unified89_tester` не пишет проверяемую реализацию. Прочитаны AGENTS.md,
`agents/tester/INSTRUCTIONS.md`, `TOOLS.md` и handoff на базе
`c147dd263406bd2d55f8b191e0856eebf0076327`. Вход —
[спецификация](../../specs/089-unified-voice.md) S89v1.1, writer commit
`2273c9d48d0e1162c5b39469f216b9ce01846d7d`, SHA-256
`e071e3dfff5d3f1ee6107a37ed971ff942940adab23cf5a2fb8ce025d9aaf0de`;
[решения writer](spec-notes.md), SHA-256
`be9d7cfe0e0b7c6812689d68391e3c2aa99309ca1da697c40a078cc14e2ce7aa`.
Exact commit/hash итоговых документов хранятся во внешнем журнале root.
План NOT EXECUTED / NOT ACCEPTED до отдельного precode review; код пока запрещён.

## Среда и проверяемые seams

Штатная instrumentation Orchestrator sandbox, синтетические данные. Один journey
начинается package launcher intent в Home; реальные кнопки ведут в Voice. Lifecycle
monitor только находит resumed instance, не заменяет навигацию прямым запуском.
Отдельный compatibility case использует прежний EXTRA_LOCAL_QUESTION.

Existing DictationSession/bindSession/showProposal моделируют completed ASR;
штатные переходы обязательны, PCM обнуляется finally, start/capture не нажимается.
Память настоящая AndroidMemoryStorage: пустая до journey, без seed. Fake Engine через
existing LocalModelStore/LocalLlmCoordinator/setForTests считает prompt/generate/cancel;
трёхбайтовый synthetic model fixture имеет собственный SHA-256, JNI не вызывается.
Existing FullSpeechEnvironment/headsetReader/factory и SpeechDriver fake проверяют
production Spinner/consent, exact chunks, factory/stop/cleanup counters. Для generic
сообщения доступны instance speechFactory/speechHeadsetReader.

Три permission до grants denied; permissioncontroller не открыт. UiAutomation grants
только setup, не приёмка grant UX. Existing instance permissionReader даёт denial без
убийства UID. Latches/barriers и UiDevice Condition имеют прежние bounds: ≤15s UI,
≤5s explicit fake cleanup/barrier. Нет sleep, увеличения timeout или retries до PASS.
Логи только ID/enum/boolean/счётчики/SHA, без payload/PCM.

Fixture: marker `саманта89маркер`, note `Купить чай саманта89маркер.`, question
`Синтетический вопрос 89`, edited `Запомни: синтетический вопрос 89`, answer
`Синтетический локальный ответ 89`. Edited специально command-like.

## Матрица до реализации

| Case | AC | Ожидаемый результат и проверка | Метод |
| --- | --- | --- | --- |
| CASE-001 | AC-01 | Launcher→Home→«Сказать» открывает stopped MEMORY, оба route ID/текстовый выбор. Capture/factory/generate0, permissions denied, нет permission UI. | Runtime journey |
| CASE-002 | AC-01 | Idle switch без прав пассивен, не запрашивает permissions. Direct EXTRA=true открывает stopped QUESTION без memory panel; нет private Intent payload. | Runtime entry + source |
| CASE-003 | AC-02 | Review save не пишет; confirm doubletap/duplicate proposal даёт одну note. Новый confirmed search возвращает ту же exact ID/text, snapshot неизменен. | Runtime real repository |
| CASE-004 | AC-02 | MEMORY Unknown/Invalid/SearchWeb не вызывают LLM/сеть/запись; Stop transcript отменяет. | Runtime counters + source no-network |
| CASE-005 | AC-03 | Тот же instance idle→QUESTION удаляет memory panel/IDs. Новый proposal редактируется; до ask generate0, после exact edited prompt ровно1. | Runtime same-host journey |
| CASE-006 | AC-03 | Command-like question не меняет память, duplicate owner/tap не генерирует повторно. Same-mode tap сохраняет review/owner и не отменяет работу. | Runtime counters/snapshot |
| CASE-007 | AC-04 | После fake answer read требует headset и consent: до confirm factory0; cancel0; fresh read+confirm→factory1 и joined chunks==answer. Нет автоозвучивания. | Runtime production consent/fake TTS |
| CASE-008 | AC-04 | Общий Stop при fake речи очищает text/offer, stop/cleanup ACK освобождает свой audio owner. Late callbacks/held consent confirm не добавляют речь. | Runtime latches/counters |
| CASE-009 | AC-05 | Busy reservation, queued cleanup, held inference/audio leases, fake generate/TTS запрещают switch синхронно: route/panel/owner/counters неизменны. | Runtime existing leases/latches |
| CASE-010 | AC-05 | Каждый guard predicate и полная call chain проверены отдельно. Service-only running, memory-worker-only busy, lock-only имеют source evidence; не runtime PASS. | Ручной source audit |
| CASE-011 | AC-05 | Audio/inference quarantine, inactive host, modal блокируют held route performClick. Cancel modal сам не переключает маршрут. | Runtime fresh processes/lifecycle/consent |
| CASE-012 | AC-06 | Idle switch в обе стороны отзывает old owner; late proposal/held old confirm/ask/read не показывают текст, не пишут/генерируют/говорят. Новый owner работает. | Runtime old-ref callbacks/counters |
| CASE-013 | AC-06 | Stop, permission deny, onStop→resume, recreation и explicit trim/low memory очищают context; late owner не восстанавливает его. Нужен новый owner/confirm. | Runtime обоих route/lifecycle |
| CASE-014 | AC-06 | Old LLM stream/final/TTS callback после Stop/выхода не восстанавливает результат и не меняет следующий request. Secure весь host/debug; recreation без private state/consent. | Runtime + source Bundle/IME/Intent audit |
| CASE-015 | AC-07 | Старые entry/ID/guards работают, выбранный режим понятен текстом, общий Stop доступен, target≥48dp. Offline local flow не добавляет сеть. | Runtime + old UI/source |
| CASE-016 | AC-07 | Только выбранный controller/один комплект IDs. Old question onPause ДО stop/unsubscribe/remove снимает refresh; после switch старые действия не оживают. Пины/tests/workflow неизменны. | Ручной source/lifecycle audit + runtime held-actions |
| CASE-017 | AC-08 | Exact SHA проходит local gates и собственный unchanged full CI; tester/reviewer принимают тот же SHA. Новые PASS не заменяют failed suite. | Обязательные gates/raw evidence |

## Связный маршрут, отрицательные случаи и cleanup

CASE-001/003/005/007/008 — один новый journey с одним launcher launch. После реальных
Home→Voice, grants и refresh start не нажимается. Save и search требуют разных owner
и отдельных confirm. Зафиксированы фактический note ID/text и instance Voice.
QUESTION выбирается после завершения worker без пересоздания host. Question правится
и отправляется явно; read cancel и fresh confirm проверяются раздельно. Full note
reading остаётся в MemoryActivity с existing AlphaMemoryJourneyTest; короткое generic
Saved/SearchCount нельзя считать чтением полного текста заметки.

CASE-009: reserve и existing captureEnqueued с точным owner; cancel не освобождает
pending cleanup. До matching captureCleanupComplete switch запрещён, после success ACK
новый tap разрешён. InferenceKind DICTATION/LLM и AudioKind DIAGNOSTIC/DICTATION/SPEECH
held leases проверяются раздельно, освобождаются только владельцем fixture. Настоящие
микрофон/decoder не запускаются. Same-mode tap отдельно no-op даже при busy.

Каждый отрицательный runtime case сравнивает route/panel/action refs, owner-capability,
repository и factory/generate counts непосредственно до/после held performClick:
это handler assertion, а не только isEnabled/poll. Modal блокирует route/общий Stop
по прежним правилам; Cancel/Back не выполняет deferred switch.

CASE-010 соответствует явной S89v1.1 source/runtime матрице: private service snapshot,
private memory worker и Keyguard lock-only не подменяются reflection/new hooks/native
или сменой device policy. Проверить EACH predicate и всю цепочку вызовов. Реальный
lock/гарнитура остаются ASUS AC; source evidence не записывать как runtime PASS.
Остальные перечисленные controlled runtime representatives обязательны.

Deliberate audio/inference matching complete(false) даёт quarantine в отдельных fresh
Orchestrator processes. Завершить процесс штатно, без resetForTests/замены gate/force
release для обхода sticky state. Это не новый reset-протокол и не решение #86.

finally отменяет свою session/fakeLLM, открывает controlled latch, дожидается
workerBarrier/close, отписывает свои observers, закрывает достигнутые activities/launcher.
Снять FullSpeechEnvironment seams и вернуть instance factories/readers.
setForTests(null) допустим после остановки своего fixture и подтверждённого освобождения,
не для обхода busy/quarantine. Cleanup UNKNOWN сохраняется отдельно, первичная ошибка
не скрывается. Новую работу при неподтверждённом cleanup не начинать.

## Исполнение и пределы подтверждения

Это новая функция; отсутствие selector/test не RED. Обнаруженный product defect
сохраняет exact SHA и первый raw failure; исправление требует причины и принятого scope.
#88/main CI52296162006 остаётся FAIL, прежние #59/73 отказы не переписываются.
Новых native экспериментов нет. Tester не исправляет проверяемый код.

Root последовательно выполняет make android-check, make check, git diff --check HEAD,
затем один собственный CI exact candidate. Tester сам читает raw XML новых cases и
whole suite, failure/error/skip counts/SHA/log/hash; source/self-report/screenshot не
заменяет runtime. После значимого изменения новый SHA требует актуализации проверок
и reviewer. Неизменённый rerun ради GREEN запрещён; missing evidence оставляет AC OPEN.

Fake ASR/LLM/TTS подтверждают связность Android-контроллеров, не настоящий русский ASR,
модель, звук/BT/микрофон/wake, задержки/память/батарею ASUS. Эти AC OPEN. PASS новых
cases не равен принятию whole candidate, #72 или полного MVP. До кода отдельный reviewer
принимает exact spec/plan. План сам по себе не является результатом тестов.
