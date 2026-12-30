# P-CAP: независимый план capture backend · v1.2 · S1.2 lifecycle binding

Child issue: [#97](https://github.com/Poltava49/stella_android/issues/97), child86.
**DRAFT / NOT ACCEPTED / NO CODE GRANT**.
Тестировщик `route95_test_planner` не пишет проверяемую реализацию. Адресат:
root и независимый reviewer до кода. Исходный commit S:
`ac6de6c055f903948d6587ae32031d27b3f28d54`; текущая база после dependent fast-forward
`8e4205fe662c196a9f603703ffdac0ae7a69c26c` (writer S1.1, перенесена doc-only). Нормативная спецификация
[S-CAP v1.2](../specs/capture-backend-draft.md), SHA-256
`781fc53111c734e53c165d8b914b8479c3ecf563853ed9aff6eaff3994a8fb93`.
S прочитана после исправления G-CAP-01/02/03, host/wake bindings и ack-race question. Этот план ещё
не является принятым S/P. Производственная reference source:
`98067eeb182371cff26f9a31445b3cb585505d6c`, `AudioDiagnosticService.kt`.

Прочитаны `AGENTS.md`, `agents/tester/INSTRUCTIONS.md`, `agents/tester/TOOLS.md`,
`agents/templates/handoff.md` и `agents/templates/test-plan.md` из исходного commit.
Ветка `test/capture-backend-plan`, отдельный worktree
`/Users/trofimchukden/Desktop/projects/samantha-capture-backend-plan-worktree`.
Область записи: только этот новый файл. Primary checkout, S, production/test code,
старые fixtures, CI и deadlines не меняются. Запуски сборки/runtime не разрешены.
Проверки документа: `checks.py`, `git diff --check`, pins и локальные ссылки.

## Проверяемая область и среда

Все семь CAP AC обязательны. Delegate test доказывает orchestration на actual worker,
а не Service/Activity lifecycle. Factory, delegate и recorder facade в проверках —
те же production классы; управляемы только instance dependencies. Не подменять
проверяемый delegate/recorder собственной моделью. Реальные AudioRecord/native/ASR,
модель, сеть, Intent injection, reflection, global hooks и test-only authority factories
не нужны и не разрешены. Аппаратные и родительские AC остаются OPEN.

До кода нужно принять exact S/P, child issue и instance API из handoff. После кода
тестировщик получает exact candidate, самостоятельно проверяет source и artifacts.
Host dependencies — свежие local ownership/admission/DictationSession instances,
без process-global замены. В тесте один настоящий HandlerThread/Handler; исключение:
два delegate изолируются в одном actual AudioRuntime-подобном worker, чтобы проверить
совместную очередь. Main/test controller не блокирует production main.

Синхронизация — CountDownLatch/barriers и FIFO sentinel, без sleeps/poll-to-pass.
На ожидание теста: максимум2s, на один scenario максимум10s, teardown обязательно
открывает held barriers и завершает HandlerThread с bound2s. Это лимит тестового
harness, не новый production timeout/watchdog. Timeout теста — FAIL/неизвестный
продуктовый outcome, а не доказательство release. Не запускать одновременно тяжёлые
пакеты; каждая попытка и original failure сохраняются.

В журнале только синтетические event ids, thread ids, owner/session identity aliases,
boolean/counter и исключения-маркеры; без адресов реальных устройств, PCM, transcript.
Источник fake PCM — массив1600 shorts с детерминированным ненулевым sentinel;
после проверки содержимое не сохраняется в evidence. Проверяется wipe в памяти.
`RuntimeException r1/r2` и собственные `Error f1/f2` — разные заранее созданные
экземпляры; assertions Throwable всегда `===`, suppressed — упорядоченные references.
Не инициировать настоящий OOM процесса ради failure injection.

## Точные trace oracles

Обозначения: `B(op)` — успешный beginUse; `D(op)` — beginUse denied;
`E(op)` — effect; `L(handle)` — публикация адресованного handle в ledger;
`F(op,CURRENT|REVOKED)` — finishUse; `V(owner)` — наблюдённый revoke;
`C(resource)` — cleanup attempt; `CC(owner,bool)` — completeCleanup;
`ACK(token,owner,bool)` — captureCleanupComplete. Это наблюдательные метки,
не новое API/authority и не дополнительная production instrumentation.

- Обычная operation: `B(x),E(x),L-if-needed,F(x,CURRENT)`. Нет effect под ownership
  monitor; beginUse/finishUse не группируются вокруг нескольких platform actions.
- Denied operation: `D(x)`; отсутствуют `E(x)` и повторный acquire. Предыдущий свой
  ledger очищается обычным addressed cleanup, чужие handles не трогаются.
- Reserve: `B(reserve),E(reserve),L(recorder),F(reserve,CURRENT)`, затем отдельные
  `B(construct),E(construct),F(construct,CURRENT)`. Reserve/factory без platform effects.
- Revoke во время reserve: `B(reserve),E(reserve),V(o),L(recorder),F(reserve,REVOKED)`;
  construct не вызывается, reservation.release подтверждает отсутствие созданного
  ресурса, затем остальные собственные cleanup и ровно один addressed ACK.
- Held construct: после `B(construct),E(build-enter),V(o)` очередь cleanup может
  быть поставлена, но до build-settlement нет release/CC(true)/ACK(true)/нового owner.
  При возврате handle сначала сохраняется driver/facade ledger, потом completion,
  затем `C(recorder)` и остальной cleanup. Held-call timeout не освобождает lease.
- Held read: `B(read),E(read-enter),V(o),E(read-return),F(read,REVOKED)`;
  нет append/level/decode после наблюдённого revoke, samples wipe в finally;
  cleanup допускается только после read settlement и до нового owner.
- Полностью приобретённый cleanup: remove poll, recorder check/stop/release,
  unregisterDevices, unregisterCommunication, clearOutput, restoreMode, abandonFocus,
  wake.isHeld/release, wipe, `CC(o,released)`, addressed ACK. Пропущены только
  действительно не приобретённые позиции ledger; не «throw значит не acquired».
- Partial effect: conservative flag/callback/focus request сохранены до потенциально
  частичного platform action. Если action бросил после effect, его собственный
  unregister/abandon/restore всё равно присутствует в trace.

Trace сравнивается по обязательному порядку и точному количеству адресованных effects;
не требует вызова getter, которого прежняя ветка не выполняла. Host snapshot/error,
handoff и access guards сравниваются с reference source oracle, а не с новой fake моделью.

## Конечный набор: 104 scenario identities до кода

Это число запланированных проверяемых сценариев, не заявленное число выполненных
JUnit methods. При реализации можно объединять methods, но отчёт перечисляет все104
идентичностей отдельно. Параметры перечислены замкнуто; скрытого fuzz/unbounded loop нет.

| AC | Идентичности | Число | Доказательство |
| --- | --- | --- | --- |
| CAP-01 | L01–L08 | 8 | Source-equivalence map и literal adapter mapping checks; старые controlled fixtures |
| CAP-02 | I01–I06, T01–T24 | 30 | Same production delegate/factory + actual worker, effects counters |
| CAP-03 | A01–A07 | 7 | Local S86 gates, deterministic reserve/construct barriers и ledger trace |
| CAP-04 | R01–R20 | 20 | Same production OwnedCaptureRecorder + controlled instance RecorderDriver |
| CAP-05 | P01–P08 | 8 | Actual delegate/worker held-read/callback/access traces, wipe/append counters |
| CAP-06 | C01–C14, K01–K12 | 26 | Attempt-all/exception identity/ack/completeCleanup traces |
| CAP-07 | S01–S05 | 5 | Diff/source/API/policy inventory и незакрытые parent статусы |

## CAP-01: legacy source-equivalence и literal adapter

L01: CapturePort сохраняет все шесть полей id/type/source/sink/address/label буквально,
включая synthetic empty address, одинаковый type и разные ids. Defensive list snapshot
не меняется после изменения platform-source collection; orchestration не получает
AudioDeviceInfo. Нет логирования DTO/PCM и hidden filter внутри communicationOutputs.

L02: service headset allowlist, DEVICE_ID/output-only Intent и stale/missing id oracle
равны source980. Отсутствующий id отказывает прежним способом; никакого first-like
fallback, нового INPUT choice/requires или автоматического выбора по address.

L03: PCM16/mono/16000/VOICE_COMMUNICATION; minimumBufferBytes literal platform result;
construct передаёт `maxOf(minimum,3200)`. Проверить minimum1599/3200/3201 и0/-1 как
подслучаи одного замкнутого mapping scenario:0/-1 идут старым failure path без construct.

L04: read READ_NON_BLOCKING с теми же destination reference/offset/count; результаты
0,-1 и1600 возвращаются буквально. Caller bounds не усиливаются; exact existing
valid nonzero offset/count и нулевой count сверяются с прежним contract/source.
Array не удерживается backend и не передаётся другому потоку.

L05: activeConfigurations копирует sessionId/input/silenced; собственный session id
сопоставляется прежним общим silencing predicate. Additive ownConfiguration null
не меняет legacy gate. Exception getter пробрасывается тем же reference, не null/empty.

L06: focus GAIN_TRANSIENT/VOICE_COMMUNICATION/SPEECH, mode, listeners и clear mapping
буквальны reference source. selectOutput разрешает id в актуальном enumeration;
исчезнувший id даёт прежний отказ, не похожий device.

L07: source980 poll100ms, route5000ms inclusive, session600000ms, wake610000ms,
лимит1600samples, прежние admission/access/error/cancel/cleanup predicates сохраняются.
Не добавлять sleeps для проверки этих констант; старые clock fixtures не переписывать.

L08: все preexisting legacy test/fixture bytes сравнить с source980 Git blobs;
исключения ограничены точным whitelist S1.2 lifecycle binding и отдельно принятым
P01 correction plan, указанными ниже. Другие правки oracle — блокер. Production изменения допускаются только в принятой
extraction/root-wiring области; для перемещённого service кода требуется semantic
source-equivalence map, а не ложное заявление, что изменённый файл byte-identical.
Запуск неизменённых положительных/отрицательных legacy controlled tests на exact
candidate по отдельному grant; source mapping126–142,299–310,317–368,383–470 сверяется
строка/ветка → новая location → oracle. Новая структура не считается semantic delta.
Android platform/native effects L01–L06 подтверждаются source mapping отдельно;
controlled driver не доказывает, что AudioRecord на ASUS освободился.

## CAP-02: instance factory, worker и callbacks

I01: immutable application instance property создаёт production factory; onCreate
передаёт его ровно один раз своему delegate. Нет mutable/companion/global setForTests,
Intent/Bundle provider, нового manifest runner, хранения Activity context.
I02: два delegate используют разные backend/ledger instances; cleanup старого не меняет
новый. Общая actual worker queue соблюдает old cleanup before replacement start.
I03: factory/create/reserve trace содержит0 focus/route/mode/listener/wake/AudioRecord
acquisitions. Ошибка create/reserve — original Throwable, не null/empty success.
I04: callback доставка выполняется на worker в порядке enqueue; callback не исполняется
под ownership monitor, что проверяется независимым gate operation на controller.
I05: поздние device/communication/focus callbacks старой service incarnation после revoke
не меняют новый owner/session/snapshot и не вызывают новые acquisition/append.
I06: worker-only positive calls вызывают по одному соответствующему driver/backend
method; getter exception identity и nullable genuine-null отличаются от exception.

T01–T15: вне worker отдельно вызвать каждый CaptureRouteBackend method в порядке
surface S: communicationOutputs, communicationOutput, activeConfigurations, mode,
setMode, requestFocus, abandonFocus, registerDevices, unregisterDevices,
registerCommunication, unregisterCommunication, selectOutput, clearOutput,
minimumBufferBytes, reserveRecorder. T16–T24: construct, initialized, sessionId,
recording, start, read, routedInput, ownConfiguration, release. Каждый даёт
IllegalStateException **до** действия, platform/driver effects0, ledger unchanged.
Factory.create не включён в эти24: S требует worker для backend/recorder, не задаёт
новый main-thread requires factory creation.

## CAP-03: reservation и revoke barriers

A01: обычный trace reserve/ledger/finishUse и отдельный construct operation; один build.
A02: beginUse denied до reserve → reserve0, build0; ACK согласно addressed старой
captureQueued/resourcesAcquired ветке, чужие cleanup0.
A03: revoke после входа reserve, до возврата reservation → handle опубликован до
finishUse(REVOKED), construct0, reservation.release один раз; нет потерянного ledger.
A04: revoke после finishUse reserve, до beginUse construct → denied construct0;
cleanup reservation NOT_STARTED=CONFIRMED, повторная release без effects.
A05: revoke внутри held construct с последующим успешным handle: до settlement
новый owner denied/no CCtrue; после возврата handle saved-before-return и released.
A06: тот же barrier с RuntimeException build, partial outcome UNKNOWN, original error
identity и addressed cleanup; no acktrue/newowner, sticky quarantine.
A07: held construct без settlement до конца наблюдения: нет fabricated release/ACKtrue,
не добавляется watchdog/автоacquire. Harness finally открывает barrier и проверяет
конечный cleanup отдельно; bounded test observation не объявляет native hung-call fix.

## CAP-04: production recorder state machine

Проверяется SAME production `OwnedCaptureRecorder(worker:Handler,
driver:RecorderDriver)`, а не fake CaptureRecorder с собственной таблицей. Нормативный
RecorderDriver содержит construct, hasHandle, initialized, sessionId, recording, start,
read, routedInput, ownConfiguration, stop, release. Driver выделяется до platform build;
Android raw handle сохраняется до return/callback/дальнейшей allocation, wrappers после
build не создаются. `hasHandle` — ledger read без platform I/O. Controlled instance
driver исполняет эти20 сценариев. G-CAP-01 устранён в exact S338db659 до кода.

| ID | Действия | Literal expected |
| --- | --- | --- |
| R01 | reserve, release до construct, release повторно | CONFIRMED оба раза; build/check/stop/platform release0; reservation закрыта |
| R02 | construct вернул handle; recording=false; release дважды | build1/check1/stop0/release1; оба outcome CONFIRMED |
| R03 | construct вернул handle; recording=true; release дважды | build1/check1/stop1/release1; оба CONFIRMED |
| R04 | build RuntimeException r1 без известного handle | тот же r1; release UNKNOWN; повтор UNKNOWN без effects |
| R05 | build Fatal f1 без известного handle | тот же f1; UNKNOWN до rethrow; cleanup не даёт ACKtrue |
| R06 | construct второй раз после CREATED | IllegalStateException, build остаётся1, прежний handle cleanup обязателен |
| R07 | construct после закрытой NOT_STARTED/CREATED reservation | IllegalStateException, нового build0 |
| R08 | construct replay после failed CONSTRUCTING | IllegalStateException, build остаётся1; outcome UNKNOWN |
| R09 | recording check IllegalStateException, release normal | release всё равно1; CONFIRMED, старый disconnect oracle |
| R10 | recording check SecurityException, release normal | release всё равно1; CONFIRMED |
| R11 | stop IllegalStateException, release normal | release всё равно1; CONFIRMED |
| R12 | stop SecurityException, release normal | release всё равно1; CONFIRMED |
| R13 | recording check другой RuntimeException r1 | release1; UNKNOWN sticky; нет runtime rethrow по source980 cleanup policy |
| R14 | stop другой RuntimeException r1 | release1; UNKNOWN sticky; нет runtime rethrow |
| R15 | platform release RuntimeException r1 | UNKNOWN sticky; повтор release без повторного platform call |
| R16 | recording check Fatal f1 | platform release всё равно1; UNKNOWN перед тем же f1; остальные service cleanup attempts обязательны |
| R17 | stop Fatal f1 | release всё равно1; UNKNOWN перед тем же f1; attempt-all |
| R18 | platform release Fatal f1 | UNKNOWN перед тем же f1; повтор без platform effects, attempt-all |
| R19 | driver сохраняет handle, затем construct бросает RuntimeException r1 | тот же r1; hasHandle=true, recording/stop/release своего handle attempted; outcome всё равно UNKNOWN после успешного release |
| R20 | driver сохраняет handle, затем construct бросает Fatal f1 | тот же f1; own handle cleanup attempted; UNKNOWN не повышается, ACKfalse |

В R04/R05 controlled driver сообщает hasHandle=false; UNKNOWN не трактуется как
zero-resource proof. В R19/R20 hasHandle=true; запись partial handle происходит до
throw, release его же адресованного handle1, чужие handles0. Эти случаи отличают
production facade от fake-emulation. Ни UNKNOWN после throw, ни release error не
повышаются до CONFIRMED. Повтор release после Fatal возвращает sticky outcome без
второго platform call. Native platform construction остаётся отдельно NOT_RUN.

## CAP-05: held read, access и late delivery

P01: held read, revoke после entry, возврат1600 → finishUse revoked, append0/decode0,
level0 после revoke, wipe всех1600, addressed cleanup после settlement.
P02: то же с read0; нет ложного success/append ненулевых старых samples, wipe finally.
P03: read возвращает -1 → прежний microphone error/finish, wipe и attempt-all cleanup.
P04: read throws r1/f1 как два замкнутых подслучая → прежняя exception policy, original
Fatal identity; samples wiped, не подменять новым wrapper.
P05: Stop/cancel/access loss до read → denied/no read; после read до append → no stale
append. Два placement barriers; main revoke не ждёт worker. Всё в production delegate.
P06: device removed/communication changed/focus loss callbacks во время held read
после наблюдённого revoke не оживляют capture и не прерывают чужой новый owner.
P07: local S86 REQUESTED и COMMITTED states отдельно не обходятся новым backend;
нет выдачиPCM/новой authority/повторного acquire после revoke. Сравнить existing gates.
P08: late callback/acquisition после incarnation close и repeat cleanup → same token/
owner addressed ack максимум1, чужие clear/release/CC/ack0; pending handoff не оживает.

## CAP-06: attempt-all и exception composition

В C01–C08 все ресурсы ledger принадлежат o; каждый failure добавлен отдельно после
возможного частичного effect. C01 recorder.release UNKNOWN, C02 unregisterDevices r1,
C03 unregisterCommunication r1, C04 clearOutput r1, C05 restoreMode r1,
C06 abandonFocus false, C07 wake release r1, C08 ACK throws r1. Для C01–C07 все
остальные cleanup positions всё равно вызваны в порядке trace, released=false,
CC(o,false), quarantine sticky, ACK(token,o,false) один раз. Cleanup не вызывает
новый beginUse/acquire. Для C08 completeCleanup до ACK, captureAcknowledged отмечен
до callback; тот же r1 пробрасывается, повтор ACK0. Не переименовывать false в success.

C09: комбинация C01–C07, все effects attempted по одному, bool false/quarantine,
ACKfalse1. C10: cleanup Fatal f1 в recorder.release и Fatal f2 в unregisterDevices →
после всех attempts бросается тот же f1, suppressed содержит f2 в source order;
ACKfalse попытан. C11: исходный construct/read Fatal f1 и cleanup возвращает тот же
f1 → self-suppression не вызывается; original f1 сохраняется, remaining cleanup
не пропущены. C12: повтор finish/onDestroy/cleanup после confirmed либо unknown
первого результата как два замкнутых подслучая: completeCleanup/ack idempotent,
нет новых чужих effects и повышения UNKNOWN, новый owner не отпущен чужим cleanup.

C13: исходный construct/read Fatal f1 и cleanup RuntimeException r1 → original f1
сохранён, r1 НЕ rethrow и НЕ suppressed, released=false, ACKfalse; оставшиеся attempts
выполнены. C14: исходный construct/read Fatal f1 и cleanup Fatal f2 → original f1
сохранён, f2 suppressed один раз в source order после attempt-all, ACKfalse.

G-CAP-02 устранён exact S338db659: source980 Runtime cleanup только released=false;
только Fatal участвует в primary/suppressed. Не заменять прежний oracle более строгим
«все ошибки suppressed» и не добавлять exception wrappers после Fatal.

## CAP-07: границы и отдельные статусы

S01: diff/API inventory сохраняет DEVICE_ID/output-only Intent, VoiceInput.begin,
AudioSession boolean и старые positive/negative fixtures; никаких новых requires.
S02: UI/FGS/notification/lifecycle bridge source-equivalent; actual delegate worker
не выдаётся за Service lifecycle evidence. Новые root injection instance-only.
S03: permissions/provider/model/native/dependencies/CI budgets/deadlines не изменены.
S04: нет INPUT selector/preferInput/S85B route gate; старый wildcard defect не скрыт
новым reported success; no physical pairing/S83/B1/no-phone-PCM proof.
S05: отчёт раздельно перечисляет software fixtures, Android adapter source mapping,
platform/native/hardware NOT_RUN и все parent86 all5/F08 OPEN. Extraction сам их
не закрывает; нужны отдельные actual integration evidence/review exact candidate.

## Открытые вопросы, принятие и фактический отчёт

G-CAP-01 и G-CAP-02 переданы root до кода, подтверждены и исправлены в S338db659.
Их первоначальные контрпримеры сохранены в истории S/P. Нельзя ослаблять
CAP04 до fake/source-only, усиливать requires или менять прежние oracles для GREEN.
G-CAP-03 закрыт как testability/API gap точными bindings Sbb2076d0; это не принятие
реализации или устранение legacy race. До accepted exact S/P план остаётся DRAFT.

Literal constructor: `CaptureDelegate(context:Context,worker:Handler,
factory:CaptureBackendFactory,owner:Long?,ownership:AudioOwnership,session:AudioSession,
state:CaptureState,coordinator:CaptureCoordinator,host:CaptureHost)`.
Переданы ТЕ ЖЕ owner/session/ownership/worker instances, application context; нет
нового owner/session/lease в constructor. Один shared CaptureState на incarnation:
volatile destroyed/handedOff/voice/captureQueued/captureResourcesAcquired.
Единственный val captureAcknowledged:AtomicBoolean(false) создаётся до acquisitions
в том же CaptureState; narrow delta S1.1 ниже. S1.2 переносит один ACK алгоритм в
CaptureState; delegate и rejected-post Service используют тот же helper/coordinator. Дублирующие копии — FAIL.

| Binding Sbb2076d0 | Exact source980 mapping / independent assertion |
| --- | --- |
| Host permissionsGranted():Boolean, locked():Boolean | Прежние3permissions и Keyguard в момент вызова, без новых guards/кэширования |
| Host newWakeLock():CaptureWakeLock | Instance facade в delegate ledger до acquire, без OS effects в controlled fixture; actual PARTIAL_WAKE_LOCK/tag — отдельный Android source audit |
| CaptureWakeLock.acquire(timeoutMillis:Long), isHeld():Boolean, release() | Production forwarding к прежнему WakeLock; acquire610000 отдельная operation, все throwables/Boolean/порядок сохранены; CAP06 controlled failures без глобальных hooks |
| Host publish(snapshot:AudioDiagnosticService.Snapshot), snapshotRunning():Boolean | Непосредственная запись прежнего volatile companion snapshot/чтение running, без main post/новой очереди |
| Host stopForegroundAndSelf(), stopSelf() | Первый: STOP_FOREGROUND_REMOVE затем stopSelf; второй только stopSelf, без изменения policy |
| Coordinator find(token:Long):DictationSession?, reject(token:Long,error:DictationError), discard(session:DictationSession) | Прямое forwarding прежнему DictationCoordinator без новых callbacks/identity/result/Throwable преобразований |
| Coordinator captureCleanupComplete(token:Long,owner:Long,success:Boolean):Boolean | Те же адресованные параметры и return/throw; ACK oracle не подменяется Boolean stub |
| Coordinator decode(context:Context,session:DictationSession,pcm:CapturedPcm) | Только прежний handoff той же state.voice/PCM; no fake new session |
| Delegate start(Int), finish(String), finishVoiceCapture(), cleanupAndAcknowledge():Boolean | Worker-only, прежние operation/poll/cleanup/finish ветки и primary composition |
| Delegate acknowledgeCaptureCleanup(Boolean) | Прямой вызов state.acknowledgeCaptureCleanup(owner, success, coordinator); прежний main/worker caller, predicates и CAS; без новой очереди |
| Delegate stopSessionAndPublishStoppedIfRunning() | session.stop, затем «Остановлено» только при snapshotRunning, как прежний onDestroy |
| Delegate clearSamples() | Только wipe своего массива; main допустим лишь прежней owner==null ветке без capture |

Service сохраняет captureOwner/dispatcher/notificationId/activeInstance/Intent/
FGS enqueue/STOP dispatch. Delegate владеет recorder/headset/previousMode/focus/
callback flags/wake/samples/poll. Backend хранит platform handle/request/callback
objects, не authority. onDestroy синхронно state.destroyed=true/activeInstance clear,
прежний cancel при !handedOff, post cleanup+sessionstop; rejected post ACKfalse через
state helper без обращения к lateinit delegate,
super order прежний. Static cancel/finish сохраняют post, instance/token checks,
finishCapture перед finishVoiceCapture. I01/I02/I05, A01–A07, P08, C01–C14 и L08
проверяют эти exact bindings, не произвольный fake delegate.

В C07 controlled CaptureWakeLock проверяет отдельно isHeld RuntimeException,
release RuntimeException и Fatal как фиксированные подслучаи; C09/C10/C13/C14
сохраняют attempt-all/primary oracle при этих ошибках. Partial acquire throw — фиксированный setup-подслучай C07:
facade опубликован до acquire; throw не обнуляет ledger,
cleanup всё равно проверяет/освобождает свой wake, без OS wake-effect claim.

## G04: narrow CAS delta, отдельная обязательная проверка

**G-CAP-04 — OPEN до независимого принятия exact S1.2/P1.2.** Старый review
`97-f588` needs_revision и контрактный M/W counterexample сохраняются. Новая версия
не объявляет наблюдённый legacy/ASR defect и не переоценивает старое решение PASS.
Исключение из source-equivalence относится ТОЛЬКО к claim одной попытки ACK в новом
concurrent main/worker API; serialized outcomes, captured owner/token, прочие flags,
ошибки/guards/deadlines не меняются. Нельзя требовать serialized callers от пользователя.

Нормативный алгоритм S1.1 проверяется до кода и source review после кода буквально:

```kotlin
val own = owner ?: return
val dictation = voice ?: return
if (!captureQueued) return
if (!captureAcknowledged.compareAndSet(false, true)) return
coordinator.captureCleanupComplete(dictation.token, own, success)
```

В S1.2 этот алгоритм исполняет CaptureState.acknowledgeCaptureCleanup(owner,
success, coordinator), где voice/captureQueued/captureAcknowledged — поля того же
state. Delegate сохраняет сигнатуру и напрямую forwards в helper; алгоритм не
дублируется. Проверки K01–K12 относятся к тому же production helper через delegate
и отдельно к helper, без дополнительного набора scenario identities.

CAS claim — попытка forwarding, НЕ cleanup success/resource release/permission.
Coordinator вызывается winner ровно один раз вне CAS и ownership monitor на потоке
winner; captured own/dictation references не resolve заново. False winner не
повышается проигравшим true. RuntimeException/Fatal сохраняют reference identity;
AtomicBoolean после throw остаётся true, reset/retry запрещены. Новый session требует
свежий CaptureState/AtomicBoolean, а не переиспользование claim.

K01–K08: четыре буквальные пары `(successM,successW)` — `(true,true)`, `(true,false)`,
`(false,true)`, `(false,false)` — каждая с двумя порядками winner M и winner W.
Порядок identities: K01/K02 первая пара M/W, K03/K04 вторая, K05/K06 третья,
K07/K08 четвёртая. До invocation оба callers удерживаются latches, то есть до CAS.
Контроллер выпускает назначенного winner; actual coordinator callback фиксирует
вход и удерживается latch. Затем выпускается другой caller. Нет pause внутри CAS,
reflection или test hook. Это даёт перекрытие двух вызовов и подтверждённый winner,
не требует probabilistic scheduling или sleeps. Callback winner finally освобождается.
Exact trace каждого: `[(O,T,successWinner)]`, thread=winner, loser callback0,
AtomicBoolean=true, повторные main/worker вызовы callback0. Existing worker operations
и local gates не блокируются monitor coordinator; отдельный controller gate call
подтверждает callback вне authority monitor. Эти конечные traces + source CAS proof
не выдаются за перебор всех OS interleavings.

K09: winner coordinator бросает заранее созданный RuntimeException r1. Тот же r1
выходит caller, claim остаётся true; loser и повтор winner не вызывают callback.
K10: то же для Fatal f1, без wrapper/self-suppression/reset/retry; finally теста
освобождает все barriers, не маскируя original failure.
K11: owner=null, voice=null, queued=false — три замкнутых independent подслучая
на свежих state. Каждый даёт callback0/claim=false; при последующем восстановлении
только прежних допустимых predicates первый валидный вызов claim=true/forward1.
Owner constructor null не подменяется synthetic owner: для этого подслучая новый
валидный вызов выполняется на новом delegate/state с реальным local owner.
K12: winner success=false при существующем UNKNOWN/quarantine; loser success=true
не вызывает второй ACK, не меняет cleanup outcome и не отпускает новый owner.
Coordinator controlled callback меняет state.voice после приёма arguments; trace
всё равно содержит captured T/O, не новый token. Никакого decode/reacquire/CCtrue
только из факта CAS не происходит.

Source proof K01–K12: единственный final AtomicBoolean до acquisitions, все writes
только false→true compareAndSet, нет set(false)/getAndSet/reset, нет нового gate monitor,
coordinator после успешного CAS и вне monitor, predicate/captured refs точные. Actual
controlled tests используют SAME production acknowledgeCaptureCleanup, не fake CAS.
G04 закрывается только независимым review точных обновлённых S/P; реализация и её
finite schedule/source evidence принимаются отдельно на exact candidate. Контрпример
после реализации блокирует зависимую приёмку, не меняет oracle и не оправдывает
дальнейшую побочную правку lifecycle. До review code authorization запрещена.

Runtime-команд здесь не выполнялось; ни один
fixture не засчитан пройденным. После кода root назначает exact candidate и bounded
grants; тестировщик записывает104 scenario outcomes, команды/exit/log/artifact hashes,
source map, XML unique ids/failures/errors/skips, coverage counters и actual CI SHA.
Full mandatory checks выполняются по действующему проектному контракту без изменения
CI; skipped/unknown обязательный fixture остаётся OPEN. Изменение candidate или
существенного S/P требует обновления evidence и независимого принятия.
Откат: revert отдельного документа; production extraction имеет собственный revert.


## S1.2: точный whitelist lifecycle binding в тех же104 сценариях

Версия для независимого review до зависимого кода. Исходный commit этого обновления
плана: `a6c82a4978442a4114aba7b7f3c0db1c43c6edc1`.
Tester `capture97_coverage` прочитал текущие tester INSTRUCTIONS/TOOLS и буквальный
S1.2. Его SHA-256 указан в начале плана. Это обновление не принимает само себя.
Таблица104 scenario identities, их количество, все отрицательные oracle и статусы
аппаратных/parent критериев сохраняются. Следующие проверки — подслучаи существующих
L08/I01/I02/I06/CAP-06/C08/C12/K01–K12/S01–S05, а не новые identities.

### L08: замкнутый whitelist ServiceCleanupFailureTest

Разрешён только mechanical binding в existing методе
`ServiceCleanupFailureTest.rejectedDestroyCleanupCannotAcknowledgeAnUnobservedAudioAcquisition`.
При отдельном grant после принятия exact S1.2/P1.2 сравнить Git blobs и разрешить
исключительно следующие текстовые замены:

1. Три lookup voice/captureQueued/captureResourcesAcquired заменить одним:
   `val stateField = AudioDiagnosticService::class.java.getDeclaredField("state").apply { isAccessible = true }`
   и чтением `val state = stateField.get(service) as CaptureState`.
2. `voiceField.set(service, session)` заменить `state.voice = session`.
3. `queuedField.setBoolean(service, true)` заменить `state.captureQueued = true`.
4. В прежнем assertion заменить только выражение чтения:
   `assertFalse(acquiredField.getBoolean(service))` →
   `assertFalse(state.captureResourcesAcquired)`.

Не менять captureOwner/owner reflection, service construction, production
AudioRuntime/DictationCoordinator/InferenceRuntime root, reserve/captureEnqueued,
ownership acquire, quit/post rejection и вызов service.onDestroy. Все assertions,
их сообщения, порядок и значения остаются прежними; для пункта4 исключение касается
только прямого выражения доступа. Все comments, ресурсы, try/finally cleanup,
completeCleanup/cancelActive/captureCleanupComplete/resetForTests и бюджеты сохранить
побайтово. Не вызывать onCreate, не создавать fake delegate/root, не добавлять hooks,
не убирать/игнорировать тест. Прочие legacy fixture bytes неизменны, кроме отдельно
принятой точечной P01 коррекции ниже. Такой whitelist не разрешает reflection в новых
composition roots; он сохраняет прежний legacy case с перемещёнными полями.

### Обязательные evidence внутри прежних критериев

- L08/CAP-06/C12: existing construction-only Service case после quit отвергает post.
  При owner!=null Service.onDestroy вызывает state helper с false и immutable
  coordinator, без onCreate/инициализированного delegate. Не допускаются
  NoSuchFieldException/UninitializedPropertyAccessException, catch-and-success,
  новый watchdog или вывод success из captureResourcesAcquired=false.
  Прежние assertions требуют inference quarantine+busy, сохранённый audio owner и
  отказ нового reserve. Ни AudioRecord/native, ни actual audio resources не нужны.
  Очерёдность destroyed/activeInstance/cancel/posted cleanup+session stop/super и
  owner==null branch проверяется source-equivalence отдельно и не расширяется.
- I01/I02/S02: source inventory подтверждает ровно один immutable per-Service
  coordinator, созданный до onCreate. В onCreate в delegate передан именно этот
  reference; rejected-post fallback использует его же. Constructor только сохраняет
  forwarder: platform calls/acquire/leases/session creation/post/callback/publish0.
  Default production AndroidCaptureBackendFactory и application instance property
  не меняются. Никакого Intent/provider/global/test-only factory injection.
- I06/C08/K01–K12: source proof единственного CAS в CaptureState и прямого delegate
  forwarding. Отдельные controlled-instance helper traces сохраняют missing
  owner/voice/queued guards, captured token/owner, literal success и caller thread,
  единичный ACK, sticky claim после RuntimeException/Fatal, reference identity,
  отсутствие reset/retry/monitor/очереди. Coordinator Boolean игнорируется ровно
  как прежде; true/false return не превращается в ресурсный success. Все finite
  main/worker winner schedules K01–K08 и независимый gate probe остаются обязательны.
  Fake coordinator — только instance dependency для helper, не подмена проверяемого
  алгоритма; actual Service legacy case сохраняет настоящий production coordinator.
- S01–S05: diff/API/source map показывает отсутствие новых requires, изменений
  authority/permissions/format/deadlines/CI. Software fixture evidence, source audit
  и platform/native/hardware NOT_RUN отражаются раздельно. Непроверенные подслучаи
  остаются OPEN; helper unit/source proof не выдаётся за Service lifecycle PASS.

### Отдельно принятая точечная коррекция P01

Единственное разрешение на старый oracle относится к плану
`docs/process/097/capture-oracle-correction-plan.md`, commit
`69b11ce5cfb4e092339124c1b4f57114a5bc634d`, SHA-256
`0740da330b141f1bc4a12d86335ad73af9d8f3f4ad98a0b86b6a6c58ff67c39e`.
Он принят отдельно и не является blanket-разрешением редактировать старые tests.
После settlement confirmed cleanup P01 проверяет ACKtrue ровно один раз для token73/
owner71 на worker, сохранение глобального REQUESTED/quarantine и отказ нового owner.
Сам запрос quarantine не доказывает cleanup success: до settlement ACKtrue запрещён.
UNKNOWN/локально failed cleanup сохраняет ACKfalse и sticky quarantine. P01 wipe,
sampleCount0, append/decode/level запреты неизменны. P02 и другие oracle не меняются.

Для реализации этого обновления требуются независимое принятие exact S1.2/P1.2 и
отдельное разрешение root. Этот docs-only этап не меняет production/test code/S,
не запускает build/runtime/ADB/native/model/network/CI. Проверки: pins, diff whitelist
документа и git diff --check. Фактические legacy/helper результаты пока NOT_RUN;
принятие candidate, все104 runtime outcomes и parent/hardware остаются OPEN.
