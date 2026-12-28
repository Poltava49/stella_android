# #86: source notes и передача

Версия1.0. Proposal NOT ACCEPTED. Writer admission86_designer; final architect root.
База1496cd46401cfaba02ca0171614cfdade2d5c7c4. Только два Markdown.

AGENTS, agents/technical-writer/INSTRUCTIONS.md и TOOLS.md, spec-template и независимый
83-independent-scope-review.json прочитаны. Подтверждены check-clear/latch/acquire race,
cached LocalLlm gate, unchecked owner wrap и inability old scoped completion latch late unknown.

| Source базы | Наблюдаемое |
| --- | --- |
| core/AudioOwnership.kt14–37 | acquire(owner,kind):Boolean, owns, scoped completeCleanup/release; local quarantined owner остаётся current. Zero/negative owners допустимы по старым tests. |
| core/InferenceOwnership.kt18–29 | acquire(kind):lease?, identity complete; false matching completion очищает active/local quarantine. |
| app/AudioRuntime.kt10–15 | AudioOwnership() singleton, AtomicLong.incrementAndGet, одна audio HandlerThread. |
| app/InferenceRuntime.kt7–12 | replaceable gate через resetForTests; production getter/busy/quarantine. |
| AudioDiagnosticService.kt42/69/80/238 | Cached gate; owner allocation при instance creation, dispatcher с owner, diagnostic/dictation acquire на worker. |
| SpeechCoordinator.kt36/43/57–60/92/147–192 | owner/acquire, queued factory, route/speak, независимые cleanup steps. |
| FullSpeechCoordinator.kt33/35/49–55/84–90/144–195 | owner/acquire, cached callback authorization, route/speak, logical quarantine до native cleanup. |
| DictationCoordinator.kt65–67/142/188 | reserve inference, scoped releaseIfSettled; native decode outside monitor. Собственный token counter не AudioRuntime namespace и этим proposal не переопределён. |
| LocalLlmCoordinator.kt27/294/315–340 | Cached constructor gate, all job paths acquire; completeIfSettled удерживает lease до known worker+close. |
| VoiceAdmissionTraceTest.kt344–407 | В одном test quarantine complete(false), finally resetForTests, затем modal и accepted. Global auto-promotion сломал бы неизменный oracle. |
| ServiceCleanupFailureTest, InferenceAdmissionTest, VoiceQuestionUiTest | Дополнительные legacy resetForTests consumers; не новые разрешения global reset. |

Все production acquire найденные через rg: AudioDiagnosticService, SpeechCoordinator,
FullSpeechCoordinator, DictationCoordinator, LocalLlmCoordinator. Все AudioRuntime.nextOwner
callers: AudioDiagnosticService, SpeechCoordinator, FullSpeechCoordinator. Presentation checks
в Home/AssistEntry/VoiceInput/VoiceQuestion/LocalAnswer/speech controls не заменяют gate.
Production private authority для resource path запрещена contract inventory; test injection
не доказывает process wiring. Actual capture/route/native release этими source reads не проверены.

Root явно подтвердил separation legacy local quarantine и explicit global quarantineUnknown
future83 composite ledger/watchdog. Оба acquire проверяют global AND local под общей authority;
resetForTests получает ту же authority и не очищает global. Это не исправление всех исторических
manual unknown cases и не глобальная physical cleanup guarantee. Нельзя auto-promote каждый
legacy false, затем исправлять old oracle/global reset.

Root потребовал отдельно регистрировать in-flight attempt перед внешним call. Spec предлагает
opaque one-shot UseAttempt, один pending slot на gate, CURRENT/REVOKED/IGNORED и точную таблицу
early cleanup. Это предложение новых API/состояний, ещё не accepted. Физический start не атомарен
с latch: lock вокруг blocking native запрещён; late resource очищается старым owner.

MAX proof: private finite reflection fixture чистой authority допустима, production seed/reset/
small maximum не вводятся. Common monitor leaf не вызывает coordinator/native/callback;
нет callback registry/history. Immutable production authority общая для обеих runtime gates
и cached references. Process lifecycle не recovery. Другие counters не объявлены исправленными.

AC01–08 OPEN, final tester plan отсутствует, implementation не разрешена до independent review.
Root может отдельно принять split core primitive/app wiring; полный86 не закрывается pure-only
proof. Hardware/full83/fullMVPACOPEN, real native cleanup UNKNOWN.

Разрешены только статические Markdown/git diff checks. Native/Gradle/emulator/CI/networkAPI writes,
новые модели/deps, old tests/guards/source не выполнялись и не менялись. Exact commit/hash
и результаты checks.py/diff передаются вне принимаемого дерева. Следующий адресат root,
затем отдельный tester/reviewer. Откат двух docs — revert.
