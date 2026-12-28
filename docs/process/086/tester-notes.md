# #86: заметки независимого тестировщика

Tester admission86_tester, P86v1.0. PLAN READY / NOT ACCEPTED / NOT EXECUTED.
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
EXHAUSTED Android callers требуют конечного допустимого fixture без нового production hook;
если это невозможно, subcase OPEN и root выбирает явно принимаемый способ до кода.

Здесь только два новых Markdown. Код/spec/старые tests/CI/deps/models не менялись.
Gradle/native/ASR/эмулятор/CI/network API и formal process transitions не запускались.
Доступны только static Markdown/link/diff checks, результаты и exact pins передаются вне коммита.
Root получает план для личного чтения; независимый reviewer ещё не назначен этому S/P.
Код #86 не разрешён. Все8AC и аппаратные/full83/fullMVPAC OPEN.
