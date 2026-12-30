# Жизненный цикл native dictation — DRAFT 0.2

## Назначение и версии

Child integration contract к #106; ID назначит ROOT. База `f817be36c8e5cefcf789b76c8c3cb6426eb129de`. Писатель `/root/policy12_writer`, архитектор ROOT, независимый tester `resource86_gap_tests`, reviewer `build_reuse_review`. Код не разрешён до принятия точных S/P.

Родительские S0.4 `docs/specs/tinyasr-migration-draft.md` SHA-256 `b7d6690ba3d85625754aafa05ccf236685691eca7a82d1a221fd9bb663ee20ee` и P0.3 `docs/process/tinyasr-migration-test-plan-draft.md` SHA-256 `cdfd81fd403410a2e1014bf1c73c088788f91513f5949d51f888f0319576c18c` не переписываются; их журнал не инвалидируется. Это отдельное принятие зависимой интеграции.

## Цель и контрпримеры

В actual `DictationCoordinator.kt` `cleanupSucceeded` обновляет только `captureCleanupComplete`. Decoder может бросить после unknown native close, но coordinator завершит lease с capture-only true. В candidate `TinyAsrDictationDecoder` original4slots удерживает private `retainedInvocation`; coordinator не получает их actual cleanup observation. `DictationSession.tick` вызывают UI/cancellation callback, которые не исполняются внутри held JNI. Комментарий об independent watchdog не создаёт scheduler.

Исходный callgraph: capture release → `DictationSession.captureReleased` → coordinator decode → worker `beginUse` → `Decoder.recognize` → native calls/own finally → outer `finishUse` → `session.complete` → main delivery → shared complete. Новый scope добавляет actual observations и независимый control watchdog, без новой пользовательской функции или native cancellation API.

## Сохраняемые условия и literal seams

Сохраняются `Decoder.recognize(context: Context, pcm: CapturedPcm, cancelled: () -> Boolean): String`, CapturedPcm, route5000/capture20000/decode30000, transcript4096, review/Send и104/105. Один native worker владеет всеми handles. Actual outer attempt — прежние `beginUse`/`finishUse`, не synthetic authority.

Предлагаемые additive declarations:

```kotlin
internal enum class DictationNativeCall { LOAD, NEW_SESSION, PUSH, FINISH, CLOSE_SESSION, CLOSE_MODELS }
internal enum class DictationNativeRelease { NOT_ACQUIRED, OWNED, RELEASED, UNKNOWN }
internal data class DictationNativeSnapshot(
    val inFlight: DictationNativeCall?,
    val models: DictationNativeRelease,
    val recognizer: DictationNativeRelease,
    val operationFailure: Throwable?,
    val finishFailure: Throwable?,
    val recognizerCloseFailure: Throwable?,
    val modelCloseFailure: Throwable?,
)
internal interface DictationNativeOperationPort {
    fun <T : Any> run(call: DictationNativeCall, action: () -> T): T
    fun snapshot(): DictationNativeSnapshot
}
internal fun interface DictationObservedDecoderFactory {
    fun create(observations: DictationNativeOperationPort): DictationCoordinator.Decoder
}
internal class DictationNativeSupervisor(
    control: java.util.concurrent.ScheduledExecutorService,
    nowMillis: () -> Long,
    decodeWorker: java.util.concurrent.Executor = DictationCoordinator.SHARED_WORKER,
)
// Add overload; existing constructors/signature remain callable.
internal class TinyAsrDictationDecoder(
    calls: TinyAsrCalls,
    modelSource: (Context, () -> Boolean) -> TinyAsrModelFiles,
    observations: DictationNativeOperationPort,
) : DictationCoordinator.Decoder
```

Production supervisor — readonly once, отдельный single-thread control executor, `SystemClock.elapsedRealtime`. Он не зависит от Activity/main/native worker/UI tick. Control/clock constructor — официальная controlled-test граница; fake scheduling не доказывает аппаратную своевременность. Additive `decodeWorker: Executor` constructor parameter — единственная официальная граница posting decode Runnable. Production default `DictationCoordinator.SHARED_WORKER` — readonly alias **того же существующего** private worker executor, без нового production pool; старый posting и `workerBarrierForTests` используют этот же executor. Supervisor регистрирует operation/watchdog, затем отправляет один decode Runnable через этот parameter; actual `beginUse` остаётся внутри Runnable. Controlled test executor может удержать этот Runnable до его запуска, пока independent control продолжает poll; это доказывает queued-before-beginUse deadline без reflection/private hooks/дополнительного inference worker. Parameter не даёт reset/shutdown/shared-authority mutation; тест завершает только собственный controlled executor, production SHARED_WORKER не останавливает.

Coordinator регистрирует watchdog до posting decode worker, связывая ту же session reference/token, actual associated owner, gate/lease/publication, decoder lane, one-way revoke fence и исходный decode deadline. Пока worker queued, attempt отсутствует, native entry запрещён; watchdog уже действует. На worker после actual `beginUse` coordinator создаёт ledger, immutable-bound к **тому же returned UseAttempt** и остальному binding; factory создаёт Decoder с этим port. Никаких новых owner allocator/epoch counters. Production factory не использует Noop/`cleanupKnown=true`.

Один additive read-only accessor `DictationSession.decodeDeadlineMillis: Long?` возвращает checked `phaseStartedAt + DECODE_TIMEOUT_MILLIS` из actual DECODING transition, без нового чтения clock/renewal. Supervisor сохраняет значение при registration. Отсутствие нужного binding/deadline или overflow запрещает effects, а не создаёт новый clock anchor.

Существующий `decoder: Decoder` seam сохраняется. Legacy tests получают явный constructor/factory fixture adapter с теми же semantic oracles/IDs. Нельзя скрыто сузить legacy domain требованием нового интерфейса либо выдать не наблюдавшуюся native cleanup за known. Для fixture без external resources adapter оборачивает actual invocation и фиксирует проверяемое отсутствие созданных handles; для fixture с ресурсами он инструментирует их действительные события тем же port. Один лишь String return/throw legacy decoder не подтверждает cleanup внешнего native. Standalone вызовы прежних Decoder constructors остаются прежними; новый actual coordinator acceptance проверяет официальную factory composition.

`run` сам фиксирует entry/in-flight и действительный return/throw action. Перед LOAD/NEW/PUSH/FINISH проверяет actual worker и свежие current owner/session/generation/lease/publication/fence/deadline. Production action содержит ровно один соответствующий actual `TinyAsrCalls` вызов; source review проверяет это соответствие. CLOSE после revoke допустим только на том же worker для retained own handles после возврата предыдущего call. Port не даёт setters success/cleanup/fence-reset, public handles или foreign-close API.

Actual successful LOAD/NEW создаёт OWNED; acquisition throw с неизвестным outcome — sticky UNKNOWN. Actual successful CLOSE переводит свой resource в RELEASED; не приобретённый остаётся NOT_ACQUIRED. Ошибка CLOSE — UNKNOWN, не доказанное освобождение и не право повторить close. Snapshot thread-safe, без PCM/transcript/native pointers. O для parse/model-source/callback error записывает внутренний actual worker catch; public произвольного failure setter нет. Allocation/observation failure до effects запрещает entry; после acquisition отзывает publication и требует own cleanup/UNKNOWN, не synthetic success.

## Время, cleanup и публикация

Decode deadline — **30000ms**, `now >= deadline` запрещает результат. Queued worker, prepare/load/push/finish входят в прежний interval. Control poll≤250ms: один fresh clock read на poll, actual binding/snapshot, без renewal. Negative/rollback/overflow/throw clock или failure регистрации/poll scheduling — revoke/fail closed; неизвестный native outcome quarantines. Poll bound не обещает физическую остановку JNI или точное CPU scheduling.

Первый Stop/cancel/route/permission/admission loss либо timeout отзывает fence/publication/listener/proposal и фиксирует cleanup anchor. Для timeout anchor — исходный decode deadline, для explicit Stop — фактический момент принятия Stop. Новый callback/close начало его не меняет. Own cleanup deadline — anchor+**5000ms**. На `now >= cleanupDeadline` любой held call/unconfirmed acquisition/close/outer settlement даёт UNKNOWN. При normal completion cleanup anchor — момент завершения последнего actual decode action перед входом в own close; held close не может ждать бесконечно после полученного текста.

При UNKNOWN **до** lease complete/new use: тот же `held.gate.authority.requestQuarantineUnknown()`, revoke same publication. REQUESTED уже запрещает shared admission; COMMITTED проходит прежний actual publication/main lane. Main задержка не открывает REQUESTED. При held outer use `complete(ownLease,false)` после quarantine request не равен release: gate удерживает attempt. Никаких replacement authority/reset/чужих complete.

На worker attempt-all session close → models close, затем actual outer `finishUse`. Known completion требует conjunction capture cleanup + resources NOT_ACQUIRED/RELEASED + `inFlight == null` + settled own actual outer attempt. Не достаточно capture flag/decoder String/.isBusy false. Parse failure с доказанной clean cleanup может дать known failure; unknown resource/close/finishUse — shared quarantine. Final proposal проходит прежние actual generation/current/publication guards и `RuntimePublicationLane` после cleanup; поздний callback ничего не показывает.

O/F/Rclose/Mclose — original decoder slots: operation; actual TinyASR finish; session close; models close. Primary — первый `Error` в этом порядке, иначе первый Throwable; best-effort suppression не заменяет slots, disabled suppression допустим. Отдельный outer `finishUse` Throwable сохраняется coordinator как `useSettlementFailure`, не затирает F. При уже имеющемся decoder primary он остаётся primary, settlement failure best-effort suppressed; иначе primary — тот же settlement Throwable. `finishUse` uncertainty независимо quarantines. Все Error сохраняются для bookkeeping/attempt-all и далее передаются тем же объектом; UI redacted.

Late return после revoke продолжает только own cleanup/wipe/actual finishUse на прежнем worker. Нет late publication/retry/native close с другого thread/нового inference attempt/quarantine reset. Late known settlement не превращает уже UNKNOWN generation в usable. Process death не выдаётся за physical cleanup evidence.

## Конечные критерии приёмки

| AC | Ожидаемый результат | Независимая проверка |
| --- | --- | --- |
| DN-01 | Factory передаёт один actual-bound ledger; every native action observed; wrong thread/owner/session/issuer/lease/attempt/fence отказывает до effects; Decoder signature/legacy semantic domain прежние. | Source callgraph, constructor spies, official legacy fixture adapter; foreign same-valued binding → nativeCalls0. |
| DN-02 | Без Activity/UI tick, held LOAD/NEW/PUSH/FINISH и queued worker не публикуют после исходных30000. | Independent control lane/clock, paused worker/main; exact29999/30000/30001; registration не renew clock. |
| DN-03 | Cleanup anchor не меняется. На4999 known own settlement допустим; на5000/5001 held call/close/use требует shared REQUESTED прежде complete. | Ordered history, normal/Stop/timeout held close; все shared dictation/LLM/wake admission denied; capture=true не подменяет proof. |
| DN-04 | Original4slot identity/Error precedence/attempt-all session-before-model сохраняются, включая disabled suppression и outer finishUse failure. | Finite independent failure tuple matrix, assertSame snapshot/primary, custom disabled-suppression Throwable; no cross-thread close. |
| DN-05 | Только conjunction capture+native+actual outer-use settlement даёт known complete; clean parse failure отличается от native uncertainty; stale proposal/main callback не проходит. | Capture-known/native-unknown и converse; returned-text/close-failure; held publication then revoke; actual leaf/gate/lane. |
| DN-06 | Late return выполняет только own cleanup/finishUse/wipe, не делает retry/publication/reset; clock/scheduler failure fail closed. | Held→revoke→expire→late trace, call counters, error placements; no private state mutation/authority reset. |
| DN-07 | Existing104/105 review/Send/search/memory/TTS/manual notification и finite ASR bounds сохранены; no new native pool/model/provider/files. | Existing independent regressions и source/dependency audit. Fake ports не принимают actual hung-JNI/ASUS checks. |

## Области, неизвестное и откат

После отдельного S/P/review: read-only getter в `core/.../DictationSession.kt`; новый `DictationNativeSupervisor.kt` с operation/port/control; additive factory binding/actual call instrumentation в `TinyAsrDictationDecoder.kt`; root integration в `DictationCoordinator.kt`. Другие production файлы не входят автоматически. Tester/reviewer работают отдельно; parent S/P/journal неизменны.

Actual native fault/cancellation/allocator behavior, Android scheduler и ASUS8GB/main-phone остаются OPEN; child задаёт проверяемый logical fail-closed, не аппаратную приёмку. Подготовка без code/build/model/ADB. ROOT назначает child issue, затем tester/P и independent precode acceptance.

Rollback отзывает только candidate integration; capture-only cleanup не объявляется accepted fallback. Не сбрасывать shared quarantine, не удалять user data/models/evidence и не включать Vosk runtime fallback. Откат исходников не разрешает native retry.
