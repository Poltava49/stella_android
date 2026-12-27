# Заметки технического писателя #65

## Назначение и входные версии

Роль: отдельный технический писатель `terminal_spec`. Архитектор/интегратор: root.
База `4f1ee4203ee8a01d5c14413df542fd9fa356847a`.
Worktree: `/Users/trofimchukden/Desktop/projects/samantha-llm-terminal-observer-worktree`.
Ветка `fix/65-llm-terminal-observer`.
Задача: [#65](https://github.com/Poltava49/stella_android/issues/65).
Спецификация: [версия 1.1](../../specs/065-llm-terminal-observer.md).

Прочитаны `AGENTS.md`, `agents/technical-writer/INSTRUCTIONS.md`,
`agents/technical-writer/TOOLS.md`, `agents/README.md`, `docs/spec-template.md`,
`agents/templates/handoff.md` и `agents/templates/evidence.md` на базовом SHA.
Прочитаны базовые `VoiceQuestionRuntimeTest.kt`, `LocalLlmCoordinator.kt`,
`VoiceAdmissionTrace.kt`, `VoiceAdmissionTraceAssertions.kt`, `MemoryResourceProbeAssertions.kt`
и правила trace из спецификации #55.
Полномочия: запись только двух документов #65, локальный docs-коммит.
Код, тестовые исправления, сеть, CI и делегация не разрешены этому исполнителю.
Поэтому fetch и внешняя проверка issue/ссылок не выполнялись.

Входное архитектурное задание root требует passive subscribe, fresh isolation,
main-turn atomic arm перед click, отсутствие seenBUSY-предусловия, typed fail-fast
для всех неуспешных terminal и общий budget120s без изменения outer timeout300s.
Native success и весь прежний oracle обязательны. Никаких skip/retry или изменений guards.

## Источники и пределы доказательства

- `/tmp/samantha-trim-production-audit.md`: source/raw-log audit production pressure path.
- `/tmp/samantha-trim-test-audit.md`: независимый tester audit, включая existing subscribe.
- Исторический run `52163994745`, базовый SHA выше, XML 228/1/0/0:
  ожидание close120s упало после APP_TRIM15→VERIFY CANCELLED_CHECK→WORKER CANCELLED;
  create/generate0. Эти факты переданы аудитами, writer новый CI не запускал.
- Исходный `Engine.close` уменьшает latch в finally; coordinator переводит cleanup failure в ERROR.
  Поэтому success требует одновременно settled DONE/LIMIT и фактически полученный реальный close.
- `publish` создаёт State при delivery; queued callback способен уже видеть terminal.
  `State` не несёт request ID. Fresh/no-other-jobs — обязательная граница корреляции.
- `unsubscribe(token)` вызывает owner-cancel; observer удаляет только свой passive token.
  При отсутствии job или несовпадении owner это `CANCEL REJECT/current=false`.
  Его нельзя считать отменой Voice owner или первым effective cancellation marker.
- Внутренний finally базового runtime-теста сохраняет `test_exit`, затем trace terminal
  до `ActivityScenario.use.close` и первого PAUSED. `VoiceAdmissionTrace.mark` после ended
  не добавляет записи. Поэтому observer cleanup следует после finish в защищённом finally,
  включая ошибку export; прежние trace/memory схемы и assertions не менять.
- `workerBarrierForTests()` остаётся существующей отдельной проверкой; новый deadline относится
  к terminal и native close, не создаёт повторный close budget.

Разрешение противоречия closed.await: после settled success cleanup уже завершён,
поэтому проверять `closed.count == 0` до main UI flush. Если реализация сохраняет await,
использовать остаток общего deadline, затем те же строгие close/status assertions.
После неуспешного terminal close не ожидать. Искусственный countDown запрещён.

Источник trim UNKNOWN. Этот документ не устанавливает физическую нехватку памяти,
не изменяет production cancel и не объявляет native success достигнутым.
#53, #59 и аппаратные ограничения сохраняются. Existing edge0 cancellation PASS
не выдаётся за новый production RED. Новый observer проверяется functional fixtures;
его намеренно дефектную версию ради искусственного RED создавать запрещено.

## Уточнение версии 1.1 до реализации

Независимый reviewer разрешил пересмотр AC-06 по решению
`/tmp/samantha-065-ac06-precode-decision.json`:
SHA-256 `d722371356382b1fecb5a1c4b99e46e3a6f2b7243a28947c2e2f179711a7c745`.
Прочитанное решение относится к документам коммита
`dee5db5fa0ae395175fdc35ef425c066140d866b`; root подтвердил изменение.
Это разрешение уточнить документы, а не окончательное принятие spec/плана или кода.

Версия 1.1 убирает обязательный искусственный fresh RED нового helper.
Сохраняются actual baseline RED run52163994745/exactbase4f1ee420, XML/log и
source counterexample: завершение запроса CANCELLED до factory не вызывает Engine.close.
Native-success FAIL при отмене был правильным. Functional fixtures проверяют реальный
новый observer; missing class, копия старого latch и намеренно неполный adapter не подходят.
При новом доказанном дефекте существующего поведения обязателен его собственный
причинный RED→fix→GREEN. AC-01..05, native oracle, budgets и cleanup не изменены.
План тестировщика должен соответствовать 1.1. Точные revised документы возвращаются
на независимое принятие до зависимой реализации.

## Карта передачи и статус

AC-01..AC-06 сформулированы в спецификации; выполнение всех пока **не проверено**.
Это документирование контракта, а не реализация или приёмка.
Отдельный тестировщик должен указать конкретные functional fixtures, baseline evidence,
native command и доказательства по каждому AC. Затем независимый ревьюер принимает
точные версии спецификации и плана до кода. Их назначает root.

Полный SHA коммита и SHA-256 байтов обоих документов передаются root вне коммита.
Автор не может принять собственную спецификацию. Внешние ссылки не проверены
из-за запрета сети; интегратор сверяет issue/run и исходные артефакты.
Обязательные полные проектные проверки и CI в этой роли не запускались:
нет локальной `.venv`, установка требует сети, CI запрещён заданием.
`python3 checks.py` выполнен: отказ до проверки документов,
`ModuleNotFoundError: No module named yaml` (код 1). Это не успешная проверка проекта.
Отдельная локальная проверка нормализации Markdown, существования локальных ссылок
и наличия AC-01..AC-06 пройдена. `git diff --check HEAD` выполнен без замечаний.
Полные команды и итоговый SHA передаются отдельным отчётом writer.

Следующий адресат — root и отдельный тестировщик. Дальше — независимый ревьюер.
До принятия документов зависимая реализация остаётся закрытой.
