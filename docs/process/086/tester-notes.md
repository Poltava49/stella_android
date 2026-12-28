# #86: заметки независимого тестировщика

Tester admission86_tester, P86v1.1. PLAN READY / NOT ACCEPTED / NOT EXECUTED.
Вход c52ac81fd0c455b9a99fa9ba83b26f2b8d25b970; база приложения1496cd46401cfaba02ca0171614cfdade2d5c7c4.
Прочитаны AGENTS, tester INSTRUCTIONS/TOOLS, agents/README и templates/test-plan/evidence,
полные S86v1.0/source-notes. Tester не writer и не разработчик этой задачи; делегации не было.

Узкая read-only проверка базы:

- Core AudioOwnership сохраняет opaque0/negative owner и quarantined own cleanup identity;
  InferenceOwnership matching complete(false) без pending очищает active и ставит local quarantine.
- AudioRuntime содержит unchecked AtomicLong namespace; InferenceRuntime заменяет local gate
  через resetForTests. Новая immutable shared authority пока отсутствует.
- Найдены все3 nextOwner callers: AudioDiagnosticService, SpeechCoordinator, FullSpeechCoordinator.
  Service сейчас создаёт owner/dispatcher при instance creation, значит Denied нужен до них.
- Найдены5 acquire callers, общий LocalLlm start/job path и операции answer/install/delete,
  cached constructor gate; Dictation decode имеет собственные cancellation/finally boundaries.
- Лично прочитан VoiceAdmissionTraceTest344–407: один test проходит quarantine→reset→modal→accepted.
  P86 требует сохранить этот oracle; legacy local false не становится implicit global latch.

План F01–F12 покрывает8AC, точную pending-cleanup таблицу, первую global причину,
оба порядка acquire/latch, 0/negative compatibility, opaque identity/replay, MAX−1/MAX/exhaustion,
все3 Denied callers,5 production boundaries, cached/reset/lifecycle, privacy/cancel/cleanup и gates.
Сценарии external-call после pre-latch beginUse не выдают ложную physical atomicity.
Будущие runtime proof обязательно проверят отдельный process для irreversible global cases.
Root уточнил предложенный proof до кода: pure finite MAX → typed EXHAUSTED/sticky reason,
actual process-global QUARANTINED для всех3 Android callers → null/zero effects, затем independent
source proof единого Denied handler без reason-specific bypass. P86v1.1 включает этот вариант
как AWAITING INDEPENDENT REVIEW, не как PASS/Android MAX run или code grant. Android MAX
reflection/production seed/reset/finite-MAX hook запрещены. Если handlers разделены по reason,
EXHAUSTED caller subcase OPEN до нового принятого контракта. Tester не видит противоречия S86:
результаты всех caller Denied покрываются только при полной композиции и общем branch;
независимый reviewer ещё должен принять эту достаточность доказательства.

По отдельному вопросу root F05 отмечает OPEN delivery linearization: begin/fence/CURRENT до
latch не означают0 физических callbacks после latch. Нулевой oracle определён только для
latch-before-begin данного queued шага, late REVOKED не выдаёт новую authority. Точный
stream/terminal oracle уже допущенного шага и возможный S86vnext решает reviewer до кода;
S86 здесь не ослаблена, callbacks под monitor не разрешены.

Здесь только два новых Markdown. Код/spec/старые tests/CI/deps/models не менялись.
Gradle/native/ASR/эмулятор/CI/network API и formal process transitions не запускались.
Доступны только static Markdown/link/diff checks, результаты и exact pins передаются вне коммита.
Root получает план для личного чтения; независимый reviewer ещё не назначен этому S/P.
Код #86 не разрешён. Все8AC и аппаратные/full83/fullMVPAC OPEN.
