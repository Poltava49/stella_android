# #81: план независимых проверок до реализации

## Версия и независимость

Issue [#81](https://github.com/Poltava49/stella_android/issues/81), parent #72.
P81 v1.0, DRAFT / NOT ACCEPTED. Тестировщик `mvp_acceptance_planner` не пишет реализацию.
База `34d4f6ee94234b6cdea6e8954c72d86a210dd694`, ветка `test/81-service-session-plan`.
Прочитаны AGENTS.md, tester INSTRUCTIONS/TOOLS и канонический template.
Область записи — этот план и [tester-notes](tester-notes.md). Ревьюера назначает root.

Вход: [S81 v1.2](../../specs/081-wake-service-session.md), frozen writer commit
`c2f90424efb029b0c100cba8a7c7aa83e5833f36` после docs commits
`0e7c53373a5658fc7d8606c58276c62bd404e6ed` и `5a9c8652f3192ad6c4d0776cb7a0bdee8addee03`.
Spec SHA-256 `7a1efd41c2d0848ecb8442b3fb7b36cf2142f54e6f2da0b8ff861a7de78293b0`;
[notes](spec-notes.md) SHA-256 `d44ec1cfc3bbd81fecd6e4d752ad0161931166f49761fbbaddb24c4f58da961f`.
Exact bytes лично прочитаны и сверены после docs-only cherry-picks в clean worktree.
SHA плана/root pins фиксируются вне принимаемого коммита.

Все AC-01…AC-08 реализации OPEN / NOT_EXECUTED. План не PASS, отсутствие нового класса/API
не RED. Hardware/FGS/locked capture/native/ASUS/MVP-02 OPEN / NOT_CHECKED.
Typed Started/RELEASED и facts fixtures не являются платформенным доказательством.

## Матрица AC

| AC | Нормальный результат | Граница / ошибка / отмена | Проверка после кода | Доказательство |
| --- | --- | --- | --- | --- |
| AC-01 | Fresh foreground explicit admission | Каждый guard;1000/1001ms; future/negative | F01,F02 | Literal facts, decision, full snapshot, reads, следующая generation |
| AC-02 | Один owner;g1→g2 после RELEASED | Foreign/old/duplicate/BUSY/counterMAX | F03,F04,F12,F13 | Identity assertions, bounded state/API audit |
| AC-03 | Claimed Start+typed Started; LISTENING continuation | Context loss/hazards/priority/Stop/Match | F04…F07 | Full transitions, ordered metadata,0 command effects |
| AC-04 | Revoke Start до единственного Stop | Queue/replay/timeout precedence | F08…F10 | Controlled caller trace, identity/reason/deadline |
| AC-05 | Только timely RELEASED claimed Stop→OFF | UNKNOWN/FAILED/late ack/clock/overflow | F09…F12 | Literal clock scripts, exception identity, preserved Stop/latch |
| AC-06 | Нет069/app/private authority | Guard/test/deps mutation/issuance bypass | F13 | Exact source/API diff, unchanged regression inventory |
| AC-07 | Controlled clock, immutable outputs | Лишние reads/effects/jobs/callbacks | F01…F14 | Read-count spy, retained snapshots, bounded trace |
| AC-08 | Exact candidate, pure-policy evidence | Чужой CI/пропуск/hardware claim | F13,F14 и порядок ниже | Exact-SHA отчёт, raw failures, runtime OPEN |

## Среда и oracle

Будущие fixtures — pure JUnit4 core, без Android/native/audio/network/sleep/jobs/wall time.
Исполнение только после принятия exact spec/plan и предоставления candidate SHA.
Сейчас только checks.py и git diff --check; full make check root выполнит отдельно.
Clock возвращает заданный Long и считает reads; для inert input бросает sentinel Error
при неожиданном чтении. Eligible spy выдаёт разные successive values: snapshot должен
использовать первый now, reads=1. Clock callback не вызывает policy.
Caller serialized/non-reentrant по S81: проверяем queued callbacks между завершёнными
вызовами и отсутствие core consumer callbacks, без recursive clock→handle oracle.

A: EXPLICIT_ENABLE,SESSION_SCOPE_ACCEPTED,RESUMED,UNLOCKED,INTERACTIVE, permissions READY,
notifications READY,SELECTED_READY,resources IDLE,interruption CLEAR. E — те же поля без
consent/action. observedAt всегда literal. P/Q — instance, S1/T1 — Session, A1/B1 — Start,
C1/D1 — Stop; equality проверяется identity, не g/value. Никаких PCM/личного текста.
Oracle не импортирует production constants для1000/30000/600000/5000ms. Ветви — отдельные
fixtures, не clock reset в живой instance. Записывать decision, full snapshot, ordered effects,
kind/id/session/reason, identity и reads. Context-only EnvironmentChanged в LISTENING:
проверяем гарантированное сохранение session/deadline и0 effects, no-change decision
не используем как разрешение исполнения. Consumer gate не доказывает Android action.

## Конечные fixtures

### F01 — admission без наследования согласия

Новая P: OFF/null/null/null; Tick IGNORED,0 reads/effects.
Start A now1000/observedAt1000: ACCEPTED,g1,STARTING/null/deadline31000,S1,
ровно один START_WAKE(kind START_WAKE,id1,session===S1,reason=null),1 read.
При now2000 отдельно observed2000 и1000 принимаются;999 (age1001),2001 и−1:
DENIED,OFF/null/null/null,0 effects,1 read. Следующий valid Start всё ещё g1.
now0/observed0 допускается. После RELEASED Start без action или без consent DENIED;
новая instance OFF без auto-start. Предыдущий opt-in не сохраняется.

### F02 — каждый guard

now2000/observed2000: изменить ровно одно поле A: ABSENT action; ABSENT consent;
OTHER foreground; LOCKED lock; OFF screen; MISSING permissions; MISSING notifications;
MISSING headset; BUSY resources; QUARANTINED resources; CALL interruption;
AUDIO_INTERRUPTED interruption. Каждая из12 строк DENIED/OFF,0 effects,0 increment,1 read.
All-invalid дополнительно, но не вместо12 cases. Closed types запрещают raw bool/string/
Intent и default-true обход admission; source/API audit не добавляет production bypass.

### F03 — identity и generation

Принять P.S1/A1 и Q.T1/B1 с g1. P не принимает Q handles для claim,Started,StartFailed,
Stop,Match,EnvironmentChanged,Cleanup: inert,0 reads/effects,snapshot неизменен.
Отдельно foreign Start/Stop в подходящих фазах: одинаковые g/id не дают прав.
После RELEASED принять P.S2/A2 с g2; replay S1/A1/C1/old cleanup не меняет/не освобождает S2,
0 reads. Новая Q не принимает P handles после «process restart».
Start в STARTING/LISTENING/STOPPING BUSY,0 reads/effects; в ERROR DENIED,0 reads/effects.
Snapshot handles не раскрывает. Duplicate claim/ack inert. Session/Effect public constructor/
copy/issuer/serialization отсутствуют; readonly metadata не позволяют изготовить handle.

### F04 — claim и typed ack

Start1000→A1/deadline31000. Started(A1)/StartFailed(A1) до claim IGNORED,0 reads/effects.
claim(A1)1001 AUTHORIZED,1 read,0 effects; повтор DENIED,0 reads.
Started(A1)1002→LISTENING/g1/null/601002,1 read,0 effects; повтор ack inert/no read.
Отдельно claimed StartFailed1002→STOPPING/ADAPTER_FAILURE/6002,one Stop id2/S1/reason
ADAPTER_FAILURE. Это не RELEASED. Wrong-kind A1 в Cleanup и C1 в Started/StartFailed:
если запрещены типом — compilation/source evidence; иначе IGNORED/no read/no effects.
Session/raw g не заменяют effect. Cleanup до Stop claim не даёт OFF; typed outcome не boolean.

### F05 — context loss и freshness

Из STARTING с current fresh E: OTHER,LOCKED,OFF отдельно и вместе→STOPPING/
START_CONTEXT_LOST,one Stop,deadline=now+5000; A1 неclaimable. Возврат контекста не resume.
Из LISTENING/g1/deadline601002 при now2000/observed2000 те же изменения сохраняют
S1/g1/phase/reason/deadline,0 effects,1 read. Возврат при3000 также не продлевает601002,
не выдаёт Start/command/Invocation069/private authority. В обеих активных фазах observed1000
при now2000 свеж;999,2001,−1 дают context candidate и при остальных valid E итог
STOPPING/START_CONTEXT_LOST. Старый Session с неверным timestamp inert/no reads:
stale callback не создаёт current fault. Hazard priority проверяется отдельно F06.

### F06 — hazards и priority без раннего context return

Из STARTING и LISTENING fresh E: MISSING permission→PERMISSION; MISSING notification→
NOTIFICATIONS; MISSING headset→HEADSET; CALL→CALL; AUDIO_INTERRUPTED→AUDIO_INTERRUPTED;
QUARANTINED→QUARANTINED; BUSY→BUSY. LISTENING lock/background не маскируют hazard;
STARTING context loss не маскирует старший hazard. Каждая строка one Stop/S1/reason причины,
deadline от now. Конечная таблица совместно представимых пар проверяет порядок
PERMISSION > NOTIFICATIONS > HEADSET > CALL > AUDIO_INTERRUPTED > QUARANTINED > BUSY >
START_CONTEXT_LOST. CALL/AUDIO_INTERRUPTED и QUARANTINED/BUSY в одном enum одновременно
не представимы; impossible inputs не создавать. Для остальных пар причина старшая.
All-invalid representable snapshot дополнительно даёт PERMISSION.

Обязательные S81v1.2 literal cases в обеих активных фазах: now10000, observed8999 либо10001,
permissions MISSING, остальные E baseline→STOPPING/PERMISSION/deadline15000,one Stop reason
PERMISSION. Те же timestamps при прочих valid facts→START_CONTEXT_LOST/deadline15000.
Отдельно observed−1+MISSING permission→PERMISSION. В STARTING fresh E с context loss и
MISSING permission тоже PERMISSION. Context candidate не запускает ранний return.

### F07 — Stop/Match не становятся командой

В обеих активных фазах Stop(S1)→STOPPING/USER_STOP; Match(S1)→STOPPING/MATCH.
Один Stop id2,0 иных effects; S1 остаётся только адресом cleanup. Stop не принимает Reason:
подмена MATCH/другой причины невыразима, source/API audit обязателен. Match не выполняет
decoder,command capture,Activity или069 invocation. После STOPPING повтор Stop/Match/
Started/StartFailed/EnvironmentChanged inert,0 reads/effects, исходные reason/deadline
неизменны. Успешная cleanup не rearm.

### F08 — queued Start и последовательный повторный вход

Consumer сохранил unclaimed A1. Stop(S1)1000→deadline6000/C1. claim(A1) после Stop
DENIED/no read; Started(A1)/StartFailed(A1) IGNORED/no read. C1 доступен в результате Stop.
Отсутствие исполнения Start не заменяет RELEASED. Повторить с claimed A1, но queued Started:
replay не оживляет S1. После claim(C1)+RELEASED принять S2/A2, доставить старые success/
failure/cleanup callbacks: inert, S2 не освобождается. Новый Start при S2 BUSY.
Повторить queue в STOPPING/ERROR. После любого completed transition нет одновременно
claimable Start и Stop: сначала A1 отозван, затем C1 доступен. Source audit: core не вызывает
consumer callbacks. Реальная Android race между claim и action этим не доказана устранённой.

### F09 — startup/listening deadline до входного события

Start0→startup deadline30000. Отдельно claim Start29999 AUTHORIZED;30000/30001 DENIED
и STOPPING/TIMEOUT, новый Stop прямо в ClaimOutcome/deadline35000/35001. A1 неclaimable.
Claimed Started29999→LISTENING/deadline629999;30000/30001→только STOPPING/TIMEOUT и новый
Stop в Transition. Для StartFailed,Stop,Match,EnvironmentChanged,Tick при30000 тоже TIMEOUT,
даже при hazard/MATCH;1 read, входное событие дальше не исполняется.
LISTENING fixture Start+claim+Started0→deadline600000. Tick599999 сохраняет LISTENING,
IGNORED,0 effects. Tick/current Stop/Match/EnvironmentChanged600000/600001→STOPPING/
TIMEOUT/deadline605000/605001,one Stop, не event-specific reason. Stop/Match599999 сохраняют
свою reason. Delayed Tick700000→cleanup deadline705000, не605000. Claim/context restore
срок не продлевают. Expected deadlines literal, не production constants.

### F10 — cleanup boundary и preserved pending Stop

Start0;Stop1000→STOPPING/USER_STOP/deadline6000,C1 id2.
Cleanup(C1,RELEASED/FAILED/UNKNOWN) до claim IGNORED/no read/no effects.
claim(C1)1001 AUTHORIZED,1 read,0 effects; повтор DENIED/no read.
Отдельные claimed Cleanup5999: RELEASED→OFF/null/null/null; FAILED/UNKNOWN→ERROR/g1/
CLEANUP_UNKNOWN/null. При6000/6001 каждый исход→ERROR; RELEASED latch не снимает.
«Stop отправлен» не соответствует RELEASED.
Pending unclaimed C1: claim5999 AUTHORIZED;6000/6001 DENIED/ERROR,0 effects, тот же C1
остаётся unclaimed. Следующий claim(C1) в ERROR ровно один раз AUTHORIZED/0 reads/0 effects,
только cleanup. C1 kind/id/session/reason неизменны: C1.reason USER_STOP, snapshot.reason
CLEANUP_UNKNOWN. Повтор DENIED/no read. Любой ack после аварийного claim не снимает ERROR,
не разрешает Start. Если C1 уже claimed до expiry, Tick6000→ERROR; повтор claim DENIED,
нового Stop нет. Stop2000/5000 не меняет6000 и C1. До timely ack Start BUSY; в ERROR DENIED.

### F11 — clock failure, emergency и fatal identity

OFF Start с clock−1, non-Error Throwable, sentinel Error. В STARTING/LISTENING/STOPPING
eligible event/claim/Tick с clock−1, backwards(previous1000→999), non-Error Throwable
и sentinel Error. Каждый returning fault→sticky ERROR/CLEANUP_UNKNOWN/null deadline,
Start/listening authority отозвана. Exception text/cause не хранится.
Если Session существует и Stop ещё не выдавался — один emergency STOP_WAKE в Transition/
ClaimOutcome. Claim в ERROR AUTHORIZED без clock, только cleanup; ack latch не снимает.
OFF fault без session не создаёт Stop. При уже issued/claimed Stop второго нет.
Equal clock1000→1000 допустим.
Особая B3 ветвь: first claim pending C1 при clock fault DENIED/ERROR,0 effects, сохраняет
тот же unclaimed C1 и исходные readonly metadata. Следующий ERROR claim AUTHORIZED/0 reads,
повтор DENIED. Проверить negative/backwards/non-Error/fatal Error. Для fatal Error сначала
snapshot fail-closed и сохранение C1, затем тот же sentinel по identity. После catch C1 допускает
один cleanup claim без clock. При fatal Error до выдачи Stop не требовать emergency descriptor:
S81 не гарантирует возвращение effect. Non-Error Throwable не пробрасывается/не сохраняется.
Foreign/duplicate/phase-ineligible input не вызывает throwing clock. Невалидный observedAt при
valid now — input fault F01/F05/F06, не clock ERROR. Хорошее время/late RELEASED latch не снимают.

### F12 — finite overflow без wrap

Long.MAX_VALUE=9223372036854775807. Отдельные fixtures:
Start now9223372036854745807 (+30000=MAX) арифметически допустим;
now9223372036854745808→ERROR,0 Start/effects без session.
Started now9223372036854175807 (+600000=MAX) допустим LISTENING;
now9223372036854175808→ERROR/emergency Stop при живой session.
Предшествующий Start/claim на1000ms раньше обеспечивает неистёкший startup deadline.
Первый Stop now9223372036854770807 (+5000=MAX) допустим deadlineMAX;
now9223372036854770808→ERROR/emergency Stop. Предшествующее Started при
9223372036854175807 создаёт LISTENING deadlineMAX, так что это cleanup overflow,
не listen timeout. Emergency Stop claim в ERROR без clock допускает только cleanup.
Счётчик MAX−1: последний accepted Start даёт gMAX; после RELEASED следующий Start sticky
ERROR без session/new effects, без wrap. Конечная test-only private-state reflection fixture
разрешена root; production seed/reset/issuer API запрещён. Fixture проверяет инварианты
подготовленного состояния; циклов доMAX нет. Если finite fixture без смены контракта невозможна,
вернуть gap root, не подменять executed test source-аудитом. Это не RED отсутствующего класса.

### F13 — source/API compatibility и bounded immutable state

Exact diff с базой: новый pure policy, принятые docs, отдельные новые tests.
ActivationLifecycle.kt,WakeInvocationPolicy.kt, прежние tests,S52/S69 и unlock/privacy guards
побайтно неизменны. Нет Invocation069 import/use, app wiring, Android/native, Manifest/build/
deps/CI/model/oracle changes. Старые native gates неизменны; новых native calls для pure core0.
Прежний core inventory сохраняется; его GREEN не закрывает59/failed73.
Нет I/O/network/jobs/threads/consumer callbacks/storage/logging/audio/text payload,
singleton/registry/persistence/reset. Единственный вызываемый supplier — clock.
Session/Effect private-issued final; Effect readonly kind/id/session/reason корректны/не mutable.
Максимум1 Session/pending/claimed, ids1/2, нет history/queue. Retained snapshots/lists/metadata
не меняются после следующих transitions; caller не может мутировать effect list/выдать handle.

### F14 — read counts, эффекты и отчёт

В каждом F01…F12 записать reads до/после вызова: OFF Start/eligible event/active Tick1;
current pending claim1; current unclaimed Stop claim в ERROR0; inert foreign/stale/duplicate/
phase-ineligible0; BUSY Start0; ERROR Start0; Tick OFF/ERROR0. Refused-facts Start читает1;
old handle с невалидными facts0; clock fault не повторяет supplier. На owner максимум Start id1
и Stop id2; Tick/повторный input не переиздаёт unclaimed descriptor. Ни error, ни transition
не дают command/UI/TTS effect. Full snapshot/reason/deadline/identity обязательны, success недостаточен.
Первый отказ после кода сохраняется с exact SHA/inputs/actual snapshot/effects/причиной;
expected values не меняются ради реализации. Все runtime/hardware claims отдельно NOT_CHECKED.

## Принятие и выполнение

До кода: личная сверка pins/source, checks.py через разрешённый существующий env,
`git diff --check`, независимое review exact spec+plan. Новых platform claims/источников
план не добавляет; issue URLs из writer input. Full make check root выполнит позже.
В этом docs-only шаге tests/build/native/emulator/CI/live0.
После кода и отдельного задания: exact candidate SHA/fixture inventory, pure tests, raw evidence/
первые отказы и source audit; независимое review того же SHA. Root выполняет полный gate/CI
отдельно по разрешённому порядку. Изменение контракта/существенного плана возвращает precode review;
изменение candidate требует новых evidence. Автор не принимает себя; обязательный AC без proof OPEN.
Будущий Android adapter отдельно проверяет actual platform prerequisites непосредственно перед
действием, сериализует gate→action без yield и доказывает capture/route/cleanup/FGS/OEM/ASUS/
locked/audio/resources. Этот план таких доказательств не даёт. Аппаратную проверку отложили,
но не отменили. Откат — revert документов; product/data/migrations не менялись.
