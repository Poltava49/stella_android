# Передача спецификации диагностики #55

Версия: 1.1. Роль: отдельный `voice_admission_spec_writer`. Исходный S: `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`; ветка `chore/55-voice-admission-diagnostics`, worktree `samantha-voice-admission-diagnostics-worktree`. Архитектор/интегратор — root, разработчики — root и android_process_developer, отдельный tester — full_speech_v11_test_planner, независимый reviewer — main_transfer_reviewer.

Прочитаны AGENTS.md, agents/technical-writer/INSTRUCTIONS.md, agents/technical-writer/TOOLS.md, agents/README.md, agents/templates/handoff.md и docs/spec-template.md из точного S. Изменяемая область автора — только `docs/specs/055-voice-admission-diagnostics.md` и этот файл. Код, tests, tooling/workflow, CI, GitHub, phone и formal journal автор не меняет. Commit документов разрешён; push не выполняется.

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

## Уточнение 1.1 до реализации

По независимому precode-review уточнён только first-marker classifier: same gen, строго после REVIEW_READY и до TERMINAL, event CANCEL либо эффективный UI_CLEAR, current ровно true и host ровно bound target. Это одновременная конъюнкция, не эвристика по PID или близости во времени. Null/foreign host и current false/null никогда не занимают first-marker slot; доступны лишь как ordinary chronology с честным UNKNOWN. Application/global callback с host null не выдаётся за событие целевой Activity. Первый подходящий marker неизменяем; startup/secondary cleanup не заменяют его и не доказывают root cause.

Исходный draft plan находится в родительском preliminary D55 `627fcab008feaca1d1cd5a49b0e993c91bd4d9b7`. Writer меняет только spec и notes; отдельный tester обновит свой план после этого коммита, затем требуется новое независимое принятие точных docs. Зависимый код не начат. Остальные схема21, API, лимиты, allowlist, AC и ограничения сохранены.

## Карта передачи

- AC01: границы и сохранённый контрпример → tester exact source/raw binding.
- AC02: закрытые типы/схема/поколения/бюджеты → независимые contract/negative tests.
- AC03: точки admission/verify/create/cancel/first marker → source causal map и ordering checks.
- AC04: no-op/defaultOFF/privacy/nonthrow/cleanup → source и фактические APK/variant checks.
- AC05: original167/199/41 и обязательные commands/full CI → exact inventories/logs/XML.
- AC06: классификация либо UNKNOWN без исторического fixclaim → actual trace/run + independent decisions.
- AC07: сохранность/права/основные ветки/hardware → actual before/after evidence root.

Всё исходно НЕ ПРОВЕРЕНО. Следующий получатель — отдельный tester: он пишет `docs/process/055/test-plan.md`, точные CASE/AC/commands/negative boundaries и additive methods до кода. Затем независимый reviewer принимает точные docs SHA. При неоднозначности API/полей/точек, необходимости другого файла или изменения oracle writer/architect меняют версию и снова передают на precode review. Нет разрешения устранять неизвестный сбой повышением timeout или новой попыткой до зелёного.
