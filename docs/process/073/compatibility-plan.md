# #73: предварительный план совместимости с #89

Версия CP73v1.0. Роль: independent tester `unified89_tester`.
Статус: PROPOSED / документы до интеграции; не приёмка реализации.
Прочитаны AGENTS.md, agents/tester/INSTRUCTIONS.md и TOOLS.md.
Проверяемую реализацию #73 тестировщик не писал.

## Входы и решение

- Существующий #73: `f235cedbe1cddc474ad0e5e2b27ca6321dcd6ff7`.
- Принятый #89: `fb88eb76daa64462152fff5cf72bfd2b4643ac84`.
- Общий предок: `b07989bedbf9e0f2eaec0701ac0bacc8baf4c70f`.
- S73v1.2: docs/specs/073-web-search-android.md,
  SHA256 `52c2ce924232831e7e8eb00b504dc882ca11fd3acf76e4903edf631c0c6a798b`.
- P73v1.2: docs/process/073/test-plan.md,
  SHA256 `99e5102835ef7c2c46923d9ffa5d6097e1538531c234137c0fe57cac5dbfdfba`.

Обычная интеграция #73 на актуальную main с принятым #89 допустима как новый кандидат.
После независимого source review и успешных обязательных проверок этого SHA можно принять
программную область #73. Само объединение ещё не выполнено и не разрешается этим документом.
Отдельное доказательство причинного исправления #59 не является обязательством S73/P73.
Причина прежнего ASR-отказа остаётся UNKNOWN; исторический отказ не аннулируется новым PASS.

Нормативные основания:

- S73 строки194–198: «AC-07: unchanged core68/old tests/eight Back flags/notes/audio/ASR/guards;
  full exactSHA checks и own CI», «exactSHA regression обязателен».
- S73 строки14–15 исключают voice-web и ASR/model/oracle/guard изменения.
- P73 строки54–55 требуют own unchanged full UI CI exact candidate,
  «zero failure/error/skip и все обязательные gates, первый отказ сохраняется отдельно».
- AGENTS.md: «Невоспроизведённую причину не объявляй устранённой».
  Это запрет недоказанного вывода об исправлении, не дополнительное требование закрыть #59.
- Исторический независимый source review `samantha-73-f235ced-full-source-review.json`:
  «No ASR59 cause/fix claim; closure59 not a new prerequisite».

## Прочитанный исходный RED и source compatibility

Лично прочитан исходный XML CI52249531728/attempt1 для f235ced:
295 уникальных test IDs, 1 failure, 0 errors/skips; все58 web methods PASS.
XML SHA256 `cc7173826d89ffefc0d6acc537c8c221bb68ff0ae36d5f10d4b25684383b24ed`.
Единственный отказ: VoskOfflineDecoderTest.bundledModelRecognizesRussianAndReopensWithoutStoringPcm,
строка41, exact equality двух независимых native instances на одном PCM:
«углублении» против «углубление». Причина не установлена.
Formal73 blocked revision35 относится к этому exact f235ced, AC07 остаётся BLOCKED.
Это не основание объявлять исторический кандидат принятым задним числом.

Лично сравнены полные списки changed paths от общего предка: их пересечение пусто.
#73 добавляет web production/debug/test/resources/docs и меняет только HomeActivity,
SettingsActivity, main manifest из существующих файлов.
#89 меняет VoiceInputActivity, четыре старых screenshot helpers, добавляет unified tests/resources/docs;
на принятой ветке также присутствуют независимые core #81/#84 и документы продукта.
Это предсказание отсутствия текстовых конфликтов, не выполненный merge и не доказательство runtime.
VoskOfflineDecoderTest, VoskOfflineDecoder, VoiceQuestionRuntime, app/build.gradle.kts и
.github/workflows/check.yml между f235ced и fb88 не имеют diff.
Никакая причинная связь старого native отказа с web/unified изменениями из этого не следует.

Интеграционные точки для обязательного ревью нового source diff:
Home сохраняет прежний shell_say_button и web_home_search; Settings снимает web observer onPause;
manifest сохраняет все действующие Back flags, microphone FGS и экспортные ограничения;
#89 route/lifecycle guards, FLAG_SECURE и approved synthetic-only screenshot setup сохраняются.
Web tests используют собственный View.draw без снятия FLAG_SECURE и compositor controls;
их нельзя заменять подходом legacy screenshot helpers из #89.

## Предлагаемая ограниченная delta и критерии готовности

Исходные S73/P73 и их AC01..07/C01..07/R01..05/W01..06 сохраняются.
Этот документ уточняет только проверку нового integration candidate; новых функций, native опытов,
ослабления oracles, CI или обязательств causal59fix нет.
До реализации этот план должен проверить независимый reviewer и разрешить интегратор.

| ID | Проверка после разрешения | Строгий ожидаемый результат и доказательство |
| --- | --- | --- |
| CP01 | Зафиксировать actual main с #89 и новый integration SHA; полный diff к обеим веткам | Только обычная интеграция #73 с принятыми #89/#81/#84; любой содержательный конфликт/новая семантика возвращается на precode review. Не переносить старое test_report на новый SHA. |
| CP02 | Независимый source audit S73/P73 и S89/P89 нового SHA | Все старые контракты сохранены; 58 web methods и 17 unified methods присутствуют, assertions/limits/deadlines не ослаблены; core/ASR/models/native/workflow неизменны относительно принятой базы вне согласованной web delta. |
| CP03 | Serial make check и make android-check нового SHA; предусмотренные P73 core gates | Все обязательные команды PASS, реальные logs/digests/exact SHA. Старые local greens не заменяют новые. Не запускать тяжёлые проверки параллельно. |
| CP04 | Единственный обязательный full own CI нового SHA, неизменённый workflow | Все jobs SUCCESS; original ZIP/XML лично сверены, полное source→XML inventory, 0 failures/errors/skips, все baseline+58web+17unified. Count выводится из объединённого inventory, а не задаётся искусственным прежним числом. Любое падение блокирует whole acceptance. |
| CP05 | Повторная независимая literal mapping web AC01..06, C/R/W по exact source и raw evidence | Реальные store/Keystore/process-death/newPID, faults/wipe/bounds, adapter/parser, worker actual exit, UI consent/Back/IME/compositor проходят. Синтетические fixtures не превращаются в live claim. Четыре свежих web PNG валидны и лично просмотрены. |
| CP06 | Actual exact-head debug/release APK, manifest и DEX | Debug probe закрыт/non-exported/:webStoreProbe; release не содержит registration/class/четыре synthetic markers; разрешения, noBackup, FGS/Back flags сохранены. Старые APK audits только история. |
| CP07 | Отдельная запись старого RED и нового результата, независимые tester/reviewer | Старый f235ced/CI52249531728/295:1 остаётся BLOCKED. Новый PASS разрешает только software73 при выполнении всех AC; не означает repeatability/causal fix59. При новом FAIL сохранить raw и остановить приёмку, не rerun-until-green. |

CP04 — новый обязательный CI изменённого интеграционного кандидата, а не rerun старого SHA,
не целевой ASR/native эксперимент #79 и не выделение дополнительных native budgets.
Не добавлять native probes, targeted retries, sleeps, зависимые эксперименты или cleanup/reset bypass.
Если full CI вновь покажет native отказ, AC07 блокирован; причину и дальнейший diagnostic scope
интегратор согласует отдельно. Настоящего source compatibility diff достаточно для нового кандидата;
искусственно менять ASR ради отличающегося SHA запрещено.

## Границы итогового принятия

До новых source/runtime/release доказательств: CP01..07 OPEN, программная приёмка #73 OPEN.
Только их успешное завершение допускает exact-SHA test_report/code_review и решение интегратора.
Live Brave/account/key/free-tier/billing, ASUS/headset, power-cut и полный voice MVP NOT_CHECKED.
#59 UNKNOWN, #79 не реализован этим срезом; parent #51/#72 и аппаратные обязательства не закрываются.
Никакие старые отрицательные отчёты, formal journal или CI statuses здесь не переписываются.

## Выполнено в этом подготовительном блоке

Только чтение принятых документов, Git source diff и исходного raw XML, собственный docs-only worktree.
Ни product/test edits, ни rebase/merge реализации, ни build/native/API/CI запусков не было.
Документ не является формальным authorize или grant на приёмку кандидата.
