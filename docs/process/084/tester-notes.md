# #84: заметки независимого тестировщика

Tester `parser84_tester`, P84v1.0 до кода. Worktree `samantha-84-parser-plan-worktree`,
ветка `test/84-wake-result-parser`, входной docscommit
`368b855fbfed95839e488040d67419d54c07b3d6`. Прочитаны AGENTS, tester INSTRUCTIONS/TOOLS/template,
полные S84v1.0 и spec-notes, S52clause6. Spec SHA-256
`44e4ad57d3fc97069a7c5170f7ba7021e502353a72ec6b21f847db61d6876688`, notes SHA-256
`8154902eda3ac6bba09e68d7eb7c2aee2a724608f247316837e6ef79788ad6ca` проверены лично.

[План](test-plan.md) задаёт14 обязательных F-групп и matrix всех8AC. Это independent expected
values, а не отчёт выполнения. Product implementation/executable tests ещё не писались.
План не принимает себя; требуется отдельный independent reviewer exact S84/P84.

## Проверка контракта до кода

- S52 token rule совпал: BEGIN/END/NAME/primitive1, colon/comma0. Формула fixture N+7 даёт
 505→512 и506→513. Вектор507zero +bad string действительно начинает513-йtoken, а missing comma
 обнаруживается до charge. Нет расчёта expected через будущие production constants.
- Base11bytes;4085ASCII,2042я+1ASCII,1021supplementary+1ASCII и1361U+0800+2ASCII дают4096.
 Текстовые680escapes×6 +5ASCII +base11 также4096. Это независимые арифметические oracles.
- Rootdepth1+15childarrays=16; primitive не добавляет depth. Object/mixed paths добавлены отдельно.
- Raw UTF16 preflight предшествует grammar; escaped-Unicode валидируется в lexer. Их причины
 и early overflow не смешиваются. Wrongtexttype отложен до fullvalidation, включая собственное
 non-string text value. Strict escape-pair cases сохранены в точности по S84.
- ASCII-only numbers, все4 JSON whitespace и32rawcontrols, case-sensitive decoded duplicate keys,
 отсутствие NFC normalization, supplementary key aliases включены независимо от writer examples.
- Bounded allocation нельзя доказать только быстрым тестом. F13 требует личный source audit,
 oversized fixtures и статeless/concurrency checks; upstream already-allocated String не входит.

На прочитанной точной версии блокирующей неоднозначности не найдено. Это заключение tester о
проверяемости, не precode acceptance и не разрешение кода. При reviewer finding план уточняется
отдельным коммитом до кода, без подмены старых expected values под реализацию.

## Разделение доказательств

Parser software только: no native decoder result/cleanup guarantee, acoustic keyword proof,
headset route, FGS/locked runtime/ASUS/nativeRAM/full B3/MVP. Hardware остаётся OPEN.
Source/API audit дополняет JVM execution; gates/logs/XML/hash требуют exact candidate.
No fake RED отсутствующего класса; настоящие failures сохраняются. Никаких Gradle/native/audio/
emulator/CI/network/userdata операций в этой подготовке. Только fast docs/diff checks.

## Передача

Адресат root→independent reviewer. После precode принятия programmer пишет только новую
реализацию/авторские tests, отдельный tester выполняет независимые fixtures и сверяет raw outputs.
Формальные prepare_checks/mark_tested возможны только после точного integrator bundle и свежего
журнала; они не выполнены этой подготовкой. Точные doc hashes/commit переданы вне файлов.
