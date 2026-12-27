# #64: передача спецификации

- Роль: технический писатель; исполнитель: `back_spec`.
- Issue: [#64](https://github.com/Poltava49/stella_android/issues/64).
- Исходный полный SHA: `4f1ee4203ee8a01d5c14413df542fd9fa356847a`.
- Ветка: `chore/64-back-observation`.
- Worktree: `/Users/trofimchukden/Desktop/projects/samantha-back-observation-worktree`.
- Прочитаны AGENTS.md, agents/technical-writer/INSTRUCTIONS.md, TOOLS.md, agents/README.md, канонические spec/handoff/evidence templates на исходном SHA.
- Область записи: только `docs/specs/064-shell-back-observation.md` и этот файл.
- Спецификация: [версия 1.1](../../specs/064-shell-back-observation.md).
- План отдельного тестировщика: [test-plan.md](test-plan.md); его авторство и принятие не заявляются писателем.
- Архитектурный контракт передан основным агентом. Известная причина отказа — UNKNOWN; гонка остаётся гипотезой.

## Текущее изменение v1.1 — до принятия

База документации: `d3e512042cd3c8595b4fca61eccbfbf66aec56e4`.
Роль этого этапа — writer, только spec064 и notes064. Код, план тестировщика,
CI, Gradle, эмулятор и сеть на этом этапе не менялись/не запускались.

По переданному интегратором результату run 52174126333 на этой базе завершился
SUCCESS (244/0, все 7 fixtures PASS), но target logcat сохранил 372 System.out
строки и оборвал JSON после record 28 без закрывающих ]}. Reviewer подтвердил
неполноту; verifier BLOCKED, уровень потери UNKNOWN. Писатель не выполнял
новую проверку сырых артефактов и не присваивает им несуществующие хеши.
Предыдущий source GREEN не доказывает artifact retention PASS.

S64 v1.1 меняет именно transport: один export-only executeShellCommand после body
и существующей попытки cleanup пишет PREFIX+compact JSON в фиксированный файл
screenshot-каталога. Схема v1, cap 64 records, 2 Back, assertions, WAIT_MS,
forwarding, guards/ASR и CI не меняются. Никаких новых body waits/shell calls.
Один shell вызов содержит фиксированные mkdir/rm/printf '%s'/cat, readback должен
совпасть без trim. Payload cap 32768 UTF-8 bytes; closed-schema и apostrophe,
control/non-ASCII guards выполняются до вызова. Нет fallback JSON в stdout/Logcat.

Основные риски: baseline executeShellCommand не имеет отдельного hard deadline
или предела чтения аномального stdout; ограничения размера относятся к payload,
команде и штатному readback. Архитектор подтвердил этот residual bound: hard
export timeout в данный срез не входит. Навигация и её бюджет не меняются.
Shared external storage допускает изменение файла после readback; точный run/job
artifact provenance, весь schema parse до EOF и хеш файла обязательны. SUCCESS
теста не заменяет проверку извлечённого файла.

AC-01..04 сохраняются. AC-05 расширен transport guard/readback/failure fixtures;
AC-06 требует полную проверку файла из текущего artifact. Новые AC пока НЕ ПРОВЕРЕНЫ.
Изменение принято писателем только как проект документа, независимого принятия
v1.1 ещё нет. Следующие получатели: отдельный tester asr_repeatability_reviewer
для P64 v1.1, затем независимый reviewer точных doc SHA/хешей. Sink code запрещён
до принятия. #64 и исходный RED остаются открытыми.

Проверки текущего этапа: diff и границы записи проверены; `git diff --check`
прошёл. Проверки нормализации текста и существования локальных ссылок обоих
документов через Python stdlib прошли. Тесты реализации v1.1 не выполнялись.
Полный commit и SHA-256 передаются отдельно после docs-only коммита.

## История v1.0 (статусы относятся к первоначальному этапу)

## Исходное доказательство

Предоставлен read-only отчёт `/tmp/samantha-shell-postmerge-research.md`.
Источник: run 52161239869, attempt 1, exact main
`fc4a197e46f4af6be5195151f2b3a458b0cc4810`; исходный log SHA-256
`d42fb76a1e5adc0ced33bf3656b1b3c42c37147d7649a1be2d0010d00541587a`.
Писатель не выполнял повторный запуск CI, сетевую сверку, сборку, эмулятор или
проверку исходного log. Воспроизведение не выдаётся за проведённое писателем.

Контрпример сохранён: второй shell Back совпал по миллисекунде с Settings RESUMED,
но wait Home завершился отказом через прежний timeout. Key/focus delivery в raw
исследовании не установлены. Window callback не станет доказательством OS origin,
consumption или отсутствия delivery.

## Карта AC и статус

| AC | Контракт и ожидаемая проверка | Фактический статус на этапе документов |
| --- | --- | --- |
| AC-01 | Прежний маршрут, 2 команды, assertions, 15 s, no new waits | Определён; будущая реализация не проверена |
| AC-02 | Прозрачная делегация всего Window.Callback API и non-BACK privacy | Определён; нужен независимый all-method fixture |
| AC-03 | Closed schema, null, main seq/source timestamp, независимый focus | Определён; нужны schema/marker fixtures |
| AC-04 | Cap 64, честные dropped/overflow/INCOMPLETE, bounded retention | Определён; нужны boundary fixtures |
| AC-05 | Ownership-safe finally, primary failure, ограниченный export | Определён; нужны fault/cleanup fixtures |
| AC-06 | Один обычный full UI suite, первый исход, INCONCLUSIVE при невоспроизведении | Определён; запуск не выполнялся |

## Уточнения архитектуры до кода

Вопрос писателя: синхронные main markers перед shell создают новый barrier.
Решение основного агента: только неблокирующие 4 markers; timestamp/PID захватываются
на test thread, seq задаётся main при приёме. Snapshot/install выполняются внутри
уже существующих waitForScreen/onResumed main-barriers. Command lifecycle/focus
равны null. Недоставленный к export marker означает INCOMPLETE. Нельзя ждать
доставку, flush очередь или выдавать cached focus за факт в момент send.

Вопрос писателя: снятие listeners без нового barrier не гарантирует cleanup.
Уточнение основного агента до принятия v1.0: после body outcome, перед existing
ActivityScenario.close разрешён один cleanup-only main post + bounded await ≤5 s
на instrumentation thread. Никаких новых waits внутри body. Gate закрывается до
post; поздние markers остаются dropped/INCOMPLETE независимо от cleanup. Timeout,
post/restore failure дают cleanup failure и FAIL; primary failure сохраняется.
Ожидание не служит полноте trace и не меняет navigation timeout.

Любой конфликт с passivity, privacy или полным API delegation требует остановки
зависимой реализации и решения архитектора. Нельзя обходить контракт sleep,
barrier, handler, retry, raw dump или производственным изменением.

## Проверки и передача

Перед коммитом писатель проверяет diff, `git diff --check` и точную область записи.
`git diff --check` завершился с кодом 0. Прочитан полный diff новых документов;
проверки `git diff --no-index --check /dev/null <file>` не вывели ошибок пробелов
(код 1 означает наличие новых строк). Попытка `python3 checks.py` остановилась
с `ModuleNotFoundError: yaml`, код 1; `.venv/bin/python` отсутствует. Установка
зависимостей и `make check` не выполнялись: сетевой запуск не входит в задание.
Эта проверка документов остаётся открытой до доступной среды интегратора.
Сборки Android, CI и эмулятор не запускались.

Полный commit SHA и SHA-256 обоих документов передаются отдельным сообщением после
коммита; самоссылочный SHA в принимаемые документы не записывается.

Независимое принятие ещё не получено. Следующие получатели: отдельный тестировщик
для плана, затем независимый ревьюер для точных версий обоих документов. Код
заблокирован до их принятия. #64 автоматически не закрывается. Аппаратные AC,
исходный RED и прежние блокеры сохраняются.
