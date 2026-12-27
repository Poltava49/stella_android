# Передача спецификации диагностики #55

Версия: 1.2. Автор редакции1.2: отдельный `main_transfer_v2_writer`; исходные редакции: отдельный `voice_admission_spec_writer`. Исходный S: `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`; ветка `chore/55-voice-admission-diagnostics`, worktree `samantha-voice-admission-diagnostics-worktree`. Архитектор/интегратор — root, разработчики — root и android_process_developer, отдельный tester — full_speech_v11_test_planner, независимый reviewer — main_transfer_reviewer.

Прочитаны AGENTS.md, agents/technical-writer/INSTRUCTIONS.md, agents/technical-writer/TOOLS.md, agents/README.md, agents/templates/handoff.md и docs/spec-template.md из точного S. Изменяемая область автора — только `docs/specs/055-voice-admission-diagnostics.md` и этот файл. Код, tests, tooling/workflow, CI, GitHub, phone и formal journal автор не меняет. На этом этапе разрешены только будущие документы в `/tmp/samantha55-v12-docs/`. Проект, Git, API и formal journal не меняются; commit/push не выполняются.

## Первичные входы и пределы

Контрпример: C53 `6e0320262d94653a69a936365755062d51966352`, CI52025477877 attempt1. Full199 UI:198PASS/1FAIL/0error/skip. Единственный line150 wait120 failure не доказывает медленный Qwen decode. Raw endpoints172/632 доFIRSTPAUSED636, PID20961/Activity8c50aac: review PASS, затем CANCELLED/hiddenUI и Qwen0/0. Create-counter расположен после трёх assertions. Admission, verify, factory entry и cancel origin не наблюдались прямо. Причина UNKNOWN.

Read-only источники:

- Independent reviewer `/tmp/samantha53-C53-independent-failure-review-v1.md`, SHA256 `a383d02d790bd9a3d9b5861ff4ed3b71eb36948ac22d77d7352ddd39d5031720`.
- Independent tester `/tmp/samantha53-C-independent-failure-audit-v1.md`, SHA256 `fbdd237d2a8032405c5a418641ceacfbfcd0609e387ba1eb08d9c043df002be0`.
- Researcher `/tmp/samantha55-cancellation-causal-map.md`, SHA256 `cef779e9efacbbc1adbd409e38a5be72944eff8dd48d8967d5a202f3370e7ede`.
- Raw XML SHA256 `413c1bc01c6595c16321fea7a4cc443bab240ab8a9af4684b0e3c32e66fc05cf` и runtime log SHA256 `67b45487bab80983f9e9d6ccbad81b3cb26f908d05a8aa4710bb031d49da4b73` из сохранённых `.git/process-53-c-ci-artifacts/ui`.

Локальные пути служат provenance для текущей команды, не обещанием их наличия в clean clone. External evidence не коммитится как фиктивное принятие. Writer не повторял CI и не переносил исторический PASS49 на новый C53.

## Решение архитектора до реализации

Root разрешил минимальные typed trace hooks в пяти существующих main files: SamanthaApplication, VoiceInputActivity, VoiceQuestionActions, LocalLlmCoordinator, DictationCoordinator. Shared types отдельно. Debug variant содержит bounded opt-in buffer без logger/обратных callbacks; release variant no-op без clock/keys/tag/buffer. AndroidTest активирует, сериализует и выводит trace. Main guards/решения/сроки/locks/cleanup не меняются. Это разрешение подготовить проверяемый контракт, не precode implementation grant.

Приняты параметры draft-контракта для независимого review: ровно21 literal key, включая process-local generation; 62ordinary+first-post-review-cancel+terminal slots, максимум64×512B/32768B. `host` — signed32 ephemeral identityHashCode, null global/unbound. Null boolean значит not observed. First marker неизменяемый и отделён от startup clear/secondary cleanup; он не доказывает causal root при гонке. REVIEW_READY идёт после исходного review snapshot/assertion. Terminal/finally доFIRST_PAUSED, disarm обязателен. Old41-key contract полностью отдельный и неизменный.

## Историческое уточнение 1.1 до реализации

По независимому precode-review уточнён только first-marker classifier: same gen, строго после REVIEW_READY и до TERMINAL, event CANCEL либо эффективный UI_CLEAR, current ровно true и host ровно bound target. Это одновременная конъюнкция, не эвристика по PID или близости во времени. Null/foreign host и current false/null никогда не занимают first-marker slot; доступны лишь как ordinary chronology с честным UNKNOWN. Application/global callback с host null не выдаётся за событие целевой Activity. Первый подходящий marker неизменяем; startup/secondary cleanup не заменяют его и не доказывают root cause.

Исходный draft plan находится в родительском preliminary D55 `627fcab008feaca1d1cd5a49b0e993c91bd4d9b7`. Writer меняет только spec и notes; отдельный tester обновит свой план после этого коммита, затем требуется новое независимое принятие точных docs. На историческом этапе1.1 зависимый код ещё не был начат. Остальные схема21, API, лимиты, allowlist, AC и ограничения сохранены.

## Карта передачи

- AC01: границы и сохранённый контрпример → tester exact source/raw binding.
- AC02: закрытые типы/схема/поколения/бюджеты → независимые contract/negative tests.
- AC03: точки admission/verify/create/cancel/first marker → source causal map и ordering checks.
- AC04: no-op/defaultOFF/privacy/nonthrow/cleanup → source и фактические APK/variant checks.
- AC05: original167/199/41 и обязательные commands/full CI → exact inventories/logs/XML.
- AC06: классификация либо UNKNOWN без исторического fixclaim → actual trace/run + independent decisions.
- AC07: сохранность/права/основные ветки/hardware → actual before/after evidence root.

Всё исходно НЕ ПРОВЕРЕНО. Следующий получатель — отдельный tester: он пишет `docs/process/055/test-plan.md`, точные CASE/AC/commands/negative boundaries и additive methods до кода. Затем независимый reviewer принимает точные docs SHA. При неоднозначности API/полей/точек, необходимости другого файла или изменения oracle writer/architect меняют версию и снова передают на precode review. Нет разрешения устранять неизвестный сбой повышением timeout или новой попыткой до зелёного.


## Редакция1.2: новый сохранённый отказ и отдельная граница теста

Read-only C2: `9b849e047976eb40617273704eaf752ebe1982a1`, CI52034799102 attempt1. Raw XML215/214PASS/1failure/0error/skip: FullSpeechIndependentUiTest.newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer, assertFalse line333. Причина UNKNOWN; stale accessibility — гипотеза. Raw XML и test log прочитаны автором. Поздние stalePositive/BUSY/ERROR/noSpeech/generation3 oracles не достигнуты.

В том же run VoiceQuestionRuntimeTest.licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen PASS29.053s; old41 review/test_exit outcome pass, Qwen0→1; new21 trace37records, terminalSUCCESS/dropped0, PID22771/gen1/host35281578 доFIRST_PAUSED. Это не acceptance55/53 и не доказательство historicalC53 cause. Причины обоих отказов остаютсяUNKNOWN. Main и integration не изменены.

| Прочитанный raw источник в common Git metadata | SHA-256 |
| --- | --- |
| process-55-c2-ci-artifacts/ui/outputs/androidTest-results/connected/debug/TEST-emulator-5554 - 13-_app-.xml | f4f1ffb515b8f1fbf275f8da225cda95084d102c09c0a72a93cb9199213330cd |
| .../emulator-5554 - 13/logcat-com.samantha.assistant.FullSpeechIndependentUiTest-newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer.txt | cf489f653e3a6278df4363846a4fc8a6034e98b66b49a2824579edf2e85a2a9d |
| .../emulator-5554 - 13/logcat-com.samantha.assistant.VoiceQuestionRuntimeTest-licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen.txt | e8f16a201d712d839f341522da3897ac29084fa7ef21d3caa1e54d7b69799f09 |

Расширение allowlist ровно одним androidTest путём FullSpeechIndependentUiTest.kt принято root как scope подготовки. Единственные будущие вставки: в том же onActivity сразу после submitQuestion immediate assertNull(findViewById<View>(consent_panel)); после исходного secondEntered.await — existing until15000ms на !device.hasObject(selector), затем исходный assertFalse; в том же исходном a.onActivity непосредственно до stalePositive.performClick добавить assertTrue(llm.snapshot().busy), сохранив сам click. Всего три вставки. Полное имя android.view.View либо необходимый import допустимы. Никаких иных изменений метода/helper/production files относительноC2. Сохраняются все старые assertions, finally, counts167/215, сроки и весь diagnostic1.1 contract. Это дополнительное наблюдение и синхронизация, не productfix/доказанная причина.

Preliminary reviewer scope agreement не является precode final acceptance. Нужен новый D12 с spec1.2, notes1.2 и отдельным tester plan1.2, точными внешними hashes/commit binding и независимым reviewer принятием. Только после этого I12 реализует узкую правку. D12 не должен содержать test implementation. Старые receipts/journal и raw failureC53/C2 не удаляются; root обновляет bindings по существующим схемам без изменения process API.

Передача tester: обновить CASE016–017 (исключение test-body equality, точные167/215, новая ownCI), добавить раздельные проверки main-thread assertNull, bounded accessibility absence и busy snapshot непосредственно перед stalePositive click, сохранить все lateroracles и negative branches: View остаётся→FAIL; accessibility не исчезла за existing15s→FAIL; worker уже ERROR/busy=false перед stale click→FAIL; later stalePositive/BUSY/ERROR/noSpeech/gen3 не достигнут→NOT_CHECKED/blocker. Исторический C2 — RED наблюдение только исходного assertFalse; новый assertNull на C2 не исполнялся. Нельзя утверждать его RED/GREEN задним числом. Отдельно выполнить все прежние CASE/AC диагностического scope1.1. План пишет tester, этот автор его не пишет и не принимает.

Новый candidate SHA требует всех обязательных sequential local checks/freshcore/APK и нового собственного полного CI check/android/ui без skip/filter/shard/timeout increase; sameSHA retry C2 не разрешён. Его tester и reviewer отдельно принимают exactSHA после фактических результатов. Неуспех нового assertNull/ожидания/любого исходного oracle сохраняется и требует causal review, а не расширения правки. Причинный UNKNOWN не заменяет успешность mandatory tests. Предыдущий runtime PASS не наследуется новым кандидатом.

Остаются неизменными: typed passive main hooks, closed21/old41,64×512B budget, generation/host/first-marker classifier, debugOFF/releaseNOOP/privacy/exclusions, source fixtures/timeouts, защищённые ветки/issue/история178/kit12/primary/hardware и вся политика доставки1.1. Формальное принятие55 и перенос53 по-прежнему открыты.


## Уточнение1.2 до precode-принятия: третья вставка BUSY

Первый D12doccommit `351a2b2` не принят; implementation I12 отсутствует. Human version остаётся1.2. Root, отдельные tester и reviewer согласовали усиление scope до трёх вставок; это не финальное принятие точных новых документов. Старые writer bytes сохранены внешними `.v1.md` копиями. Plan обновляет отдельный tester после новых spec/notes, затем reviewer принимает новый exact D12.

Existing accessibility until15000ms может пережить original second engine await10s. Поэтому третья вставка требует `assertTrue(llm.snapshot().busy)` в том же исходном `a.onActivity` непосредственно до неизменного `stalePositive.performClick()`. Если worker достиг ERROR раньше, тест честно падает; не ждать/восстанавливать BUSY и не пропускать click/поздние assertions ради PASS. Busy snapshot и click не атомарны: race после snapshot не объявляется исключённой. Никаких дополнительных locks/seams/timeouts/production changes. Все15paths,167core/215UI и исходные lateroracles/timeouts/finally сохраняются.

Две прежние вставки сохраняются. Новая проверка состояния не доказывает причину C2; обе historical causes UNKNOWN. Неуспех нового busy guard сохраняется как raw FAIL и блокирует acceptance. Mandatory local/full exact candidate CI и независимые решения требуются заново после acceptedD12/I12. Этот writer не менял project/Git/API/journal и не писал plan.
