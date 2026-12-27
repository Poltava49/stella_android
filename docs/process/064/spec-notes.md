# #64: передача спецификации

- Роль: технический писатель; исполнитель: `back_spec`.
- Issue: [#64](https://github.com/Poltava49/stella_android/issues/64).
- Исходный полный SHA: `4f1ee4203ee8a01d5c14413df542fd9fa356847a`.
- Ветка: `chore/64-back-observation`.
- Worktree: `/Users/trofimchukden/Desktop/projects/samantha-back-observation-worktree`.
- Прочитаны AGENTS.md, agents/technical-writer/INSTRUCTIONS.md, TOOLS.md, agents/README.md, канонические spec/handoff/evidence templates на исходном SHA.
- Область записи: только `docs/specs/064-shell-back-observation.md` и этот файл.
- Спецификация: [версия 1.0](../../specs/064-shell-back-observation.md).
- План отдельного тестировщика: [test-plan.md](test-plan.md); его авторство и принятие не заявляются писателем.
- Архитектурный контракт передан основным агентом. Известная причина отказа — UNKNOWN; гонка остаётся гипотезой.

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
