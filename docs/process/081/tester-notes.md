# #81: передача независимого тестировщика

P81 v1.0, DRAFT / NOT ACCEPTED. Роль `mvp_acceptance_planner`.
База `34d4f6ee94234b6cdea6e8954c72d86a210dd694`, ветка `test/81-service-session-plan`.
До docs-only cherry-picks worktree clean. Writer commits0e7c533/5a9c865/c2f9042 перенесены
отдельно; frozen [S81v1.2](../../specs/081-wake-service-session.md) и [notes](spec-notes.md)
лично прочитаны, exact SHA-256 совпали с root передачей и указаны в [плане](test-plan.md).
Полные SHA/pins плана передаются root вне принимаемого коммита.

Прочитаны AGENTS.md, tester INSTRUCTIONS/TOOLS, template, actual core ActivationLifecycle/
WakeInvocationPolicy. Ранее прочитаны S49/52/69/72,research74,CENTRAL CYCLE-STATUS для MVP GAP audit.
Тестировщик не автор реализации/spec; запись только plan/tester-notes. Старые052/069/tests/
unlock/privacy guards должны остаться побайтно неизменными; native calls для pure core0.

F01…F14: literal clocks/deadlines, каждый admission guard, identity/finite generation,
claimed typed ack, queued Start после Stop, stale/foreign/replay, reason priority, deadline
precedence, sticky cleanup, clock faults и bounded immutable state. Production constants не oracle.
Finite test-only reflection для counterMAX разрешена root, без нового production API/циклов доMAX.

B1: public readonly Effect metadata отдельно от private issuance. B2: Stop(session) без Reason.
B3: expired/clock-failed pending Stop claim DENIED→ERROR сохраняет тот же handle/metadata;
следующий ERROR claim один раз AUTHORIZED без clock, только cleanup;0 новых Stop, ack latch
не снимает. Fatal Error сохраняет Stop до проброса того же identity.
B4: literal now10000/observed8999 либо10001+permissionMissing→PERMISSION/deadline15000;
без hazards→START_CONTEXT_LOST. Проверяются обе активные фазы и STARTING context+hazard;
общий priority применяется без раннего context return.

Reentrancy запрещена serialized caller S81. Проверяем replay/queued consumer events между
completed calls и отсутствие core consumer callbacks, без recursive clock→handle oracle.
Claim с observed time не означает выполненного Android действия. Typed Started/RELEASED
моделируют boundary, не доказывают capture/release. Context-only LISTENING event сохраняет
session/deadline/0 effects; no-change decision не используется как полномочие действия.
MATCH только останавливает wake: нет command/handoff/private/BAL/auto-rearm. Замена policy
не доказывает снятие общего quarantine. Интеграции нужен отдельный принятый контракт.

AC-01…AC-08 реализации OPEN / NOT_EXECUTED; runtime/hardware OPEN / NOT_CHECKED.
Новая feature не требует fake RED из отсутствующего класса/API. Следующие адресаты root и
независимый reviewer: принять exact spec+plan до dependent code. Checks.py/git diff --check
выполняются для документов; full make check root позже. Build/native/emulator/CI/live0.
Product/старые oracles/CI/контракты не менялись, старые native gates сохраняются.
#73 own failed CI с58newwebPASS/oldASR59fail сохранён; #78 b35ba126 условные docs без реализации;
#79 INCONCLUSIVE diagnostic, не product PASS. ASUS отложен, не отменён.
Phone-only/free quota/zero charge/no own server сохраняются; live/billing этот план не разрешает.
