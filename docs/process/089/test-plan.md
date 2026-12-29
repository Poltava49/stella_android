# Независимый план единого голосового экрана #89 — 1.1

Tester `/root/unified89_tester` не пишет проверяемую реализацию. Прочитаны AGENTS.md,
`agents/tester/INSTRUCTIONS.md`, `TOOLS.md` и handoff на базе
`c147dd263406bd2d55f8b191e0856eebf0076327`. Вход —
[спецификация](../../specs/089-unified-voice.md) S89v1.2, writer commit
`361b6fe7c4b07f4c5fb7a3db991d8255a9e5546b`, SHA-256
`e4ed46c396ac8e05440499afcfc10c378947bcd84424a0fe3f7a7f40e5ce8026`;
[решения writer](spec-notes.md), SHA-256
`b9b2051a625ee1c2246f9ea9ea81b7db67aee3c5f49e7ca7379aaf6d4a37fe2f`.
База корректирующего плана — RED candidate
`ca81f5a6daca6960ffd7a4076625b29677cd24ad`. Исходная база продукта выше сохраняется.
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
| CASE-013 | AC-06 | Stop, permission deny, onStop→resume и recreation очищают context обоих route. Давление памяти действует строго по совместимой current-route матрице ниже: local MEMORY сохраняет CONNECTING, local QUESTION и global очищают при LOW/выше/null. | Runtime lifecycle и полная pressure matrix |
| CASE-014 | AC-06 | Old LLM stream/final/TTS callback после Stop/выхода не восстанавливает результат и не меняет следующий request. Secure весь host/debug; recreation без private state/consent. | Runtime + source Bundle/IME/Intent audit |
| CASE-015 | AC-07 | Старые entry/ID/guards работают, выбранный режим понятен текстом, общий Stop доступен, target≥48dp. Offline local flow не добавляет сеть. | Runtime + old UI/source |
| CASE-016 | AC-07 | Только выбранный controller/один комплект IDs. Old question onPause ДО stop/unsubscribe/remove снимает refresh; после switch старые действия не оживают. Пины/workflow/старые assertions неизменны; разрешена только описанная synthetic screenshot setup и корректировка нового pressure case. | Ручной source/lifecycle audit + runtime held-actions |
| CASE-017 | AC-08 | Exact SHA проходит local gates и собственный unchanged full CI; tester/reviewer принимают тот же SHA. Новые PASS не заменяют failed suite. | Обязательные gates/raw evidence |
| CASE-018 | AC-07 | Все восемь legacy screenshot evidence получают настоящие PNG и прежние size/signature assertions. Synthetic instrumentation setup проверяет target/debug/allowlisted surface/presecure; finally восстанавливает и проверяет secure flag на том же host. | Raw PNG, существующие assertions, source setup/exception-path audit |
| CASE-019 | AC-06 | MEMORY→QUESTION→MEMORY и direct QUESTION→MEMORY используют текущий route, не initial extra: local Activity LOW/above/null отменяет только текущий QUESTION; global отменяет оба. Ниже LOW не отменяет ни один. | Focused controlled current-route regression + unchanged legacy trace matrix |
| CASE-020 | AC-08 | Exact RED ca81:253/9 остаётся FAIL. Коррекция меняет только согласованную setup/guard/новые pressure assertions; старые девять failing assertions/oracles неизменны. Новый exact SHA проходит full gates/own CI без retry unchanged. | Exact diff и independent raw RED/GREEN audit |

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

CASE-010 соответствует явной S89v1.2 source/runtime матрице: private service snapshot,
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

## Корректирующий срез 1.1: первичный RED и пределы изменения

Первичный candidate `ca81f5a6daca6960ffd7a4076625b29677cd24ad`, own CI
52307431198/attempt1: 253 unique tests, 9 failures, 0 errors/skips, все16 новых PASS.
Original ZIP SHA-256 `3f94a0d1a8162c95daf574638fef07f6dca659c05695887d7fddec7d35ecfeda`;
XML SHA-256 `a6d30ae6a7204891181a120d9adfb0560f7084ec9ed4d7fe325cad13e6b1b35a`.
Восемь legacy PNG имеют0bytes; precise screencap errno/stdout UNKNOWN. Девятый отказ:
VoiceAdmissionTraceTest:296, expected CONNECTING, actual CANCELLED. Контрпример кода
контролируемый, не предположение о race/ambient trim или ASR. Полный independent report
`89-ca81f5a-tester-runtime-failure.json` хранится вне принимаемого коммита.

Старые исходные отчёты/FAIL не переписываются. Предыдущий source audit пропустил
совместимость screenshot helpers и detailed pressure matrix; этот пробел признан.
Не требуется повторять исходный run. Старые size/PNG/phase/trace/business assertions,
проверяемые данные, source of truth и expected counts сохраняются. Нельзя skip/ignore,
подменять screenshot PNG заглушкой, сменить test expectations или менять timeout/guards
ради GREEN. Первичный отказ и последующий изменённый candidate имеют разные SHA/run.

До кода отдельный reviewer принимает exact S89v1.2 и этот P89v1.1. Разрешённый scope:
VoiceInputActivity pressure guard; synthetic screenshot setup внутри четырёх existing
instrumentation helper файлов AssistUiTest, SpeechUiTest, VoiceInputUiTest,
VoiceMemoryUiTest; новые focused regression assertions для current-route pressure и
проверки защитных setup/restoration. New independent pressure case P1.0, ошибочно
требовавший Activity MEMORY clearing, приводится к явно принятой матрице. Другие
производственные пути/guards, native, модели, зависимости, CI/workflow и прочие
старые assertions/oracles не изменяются. Нового production/debug bypass нет.

## Снимки: точные допуски и неизменные проверки

Временное изменение window flag допустимо только из instrumentation в debug APK
для заранее известного синтетического target surface, по принятой S89v1.2. Перед
изменением проверяются package/component приложения, debug flag, точный Activity
identity, ожидаемый MEMORY stopped/review/result surface и whitelist текстов/состояния
памяти. Capture/real speech/LLM не работают. Нет произвольного dump/вопроса/заметки,
выбора имени файла или реальных данных. Assist settings screenshot сам по себе
не требует исключения: ограничение относится к конкретному stopped Voice artifact.

Прямо перед временным clear на main thread обязателен assert FLAG_SECURE. Старые
artifact paths/имена и shell capture остаются; старые size≥8, PNG signature и decode
assertions исполняются внутри защищённого try. finally на main thread восстанавливает
FLAG_SECURE и подтверждает его на том же host, включая исключение/assertion в capture.
Первичная ошибка не скрывается cleanup/restoration failure. Доступность release guard
и обычного debug guard в product не зависит от теста/extra/preferences/особого файла.
Source audit проверяет absence нового production entry для bypass.

Проверяются все9 voice-host имён: assistant-voice-stopped; speech-saved-no-headset;
speech-search-no-headset; voice-empty; voice-no-headset; voice-review-note;
voice-note-saved; voice-memory-results; voice-unsupported (расширение png сохраняется).
voice-note-saved — обязательный latent path: прошлый запуск прервался раньше него.
Десятое allowlisted имя assistant-settings остаётся отдельной unchanged Settings
ветвью без снятия secure с VoiceInput/чужого окна. Восемь прежних failing методов
сохраняют свои бизнес assertions до/после screenshot. В raw ZIP каждый из9 соответствующих voice-host
PNG непуст, имеет корректную signature и ненулевые декодируемые dimensions; старые
runtime assertions size/signature не ослаблены. Разрешение только synthetic setup
не считается разрешением снимать реальные личные данные или отключать FLAG_SECURE
в product. Существующий question helper остаётся самостоятельным baseline pattern.

## Давление памяти: полная совместимая матрица

Для каждого случая используется новый контролируемый retained owner в CONNECTING,
без microphone/native/фактического захвата. Level: RUNNING_LOW−1, RUNNING_LOW,
RUNNING_LOW+1 и null (onLowMemory). Дополнительно retained=false по legacy trace.

| Источник | Текущий route | LOW−1 | LOW / LOW+1 / null |
| --- | --- | --- | --- |
| Application callback | MEMORY | CONNECTING | CANCELLED |
| Application callback | QUESTION | CONNECTING | CANCELLED |
| Activity callback | MEMORY | CONNECTING | CONNECTING |
| Activity callback | QUESTION | CONNECTING | CANCELLED |

Прежний VoiceAdmissionTraceTest.ownMemoryOriginsKeepExistingGuards, включая acts,
phase expectations и trace counts/order, исполняется неизменённым. Минимальный
контрпример RED — Activity, current MEMORY, retained=true, LOW: expected CONNECTING,
а candidateca81 синхронно cancelAndClear. Green не достигается редактированием acts.

Focused regression проходит route transitions MEMORY→QUESTION→MEMORY и initial
EXTRA QUESTION→MEMORY; затем каждый callback/level проверяет текущий mode, identity,
фазу owner и отсутствие повторного исполнения. Начальный extra не заменяет current
route guard. После контролируемого случая owner отменяет fixture-владелец и ждёт
подтверждённый cleanup; stale/double cancellation не получает чужой lease.
Stop/onStop/lock/permission-loss и очищение старого question context при switch
сохраняют прежние свойства. Смена route никогда не переносит private question.

## Принятие нового результата

Tester сравнивает точный diff с ca81: old failing assertions неизменны, изменения
только в разрешённой setup/guard/новых focused проверках. Source-ready не runtime PASS.
Root выполняет serial mandatory local gates и собственный CI changed SHA. Tester
лично парсит original XML/ZIP: все9 прежних failures устранены по прежним oracles,
новые regression cases и прежние16 проходят, full suite0failure/0error/0skip.
Один только PASS9илиPASS16 не принимает whole candidate. Новая ошибка сохраняется,
не классифицируется как flake без evidence и не вызывает blind rerun. ASUS OPEN.
