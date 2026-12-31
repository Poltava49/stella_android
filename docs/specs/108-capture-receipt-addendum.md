# #108: actual capture-release receipt и composition — DRAFT 0.1

База: `17bd8797c3b31c30d2b3d4d48940940a288d0ef1`. Это узкое дополнение к S `877f46707bf738b4d3374fcbd56f68324beb2888`, P `8b28b3b283986c17df382c0d0940f6423a1f475a` и frozen API `ef3eddc35042f1abb13b67ec140d317bcba2af536420b0a743d6ba3c86256f5e`. Их 7 AC/21 families, сроки и legacy oracles не заменяются. Автор дополнения `stream99_process` по поручению архитектора ROOT. Tester и независимый reviewer принимают exact bytes до source grant. Код, build и runtime этим документом не разрешены.

## Причина и граница

Production capture подтверждает cleanup адресованным ACK до `captureReleased`. Nullable-owner legacy fixture вызывает настоящий `captureReleased(token, true)`, но не создаёт Android capture owner/ACK. Для него нужен наблюдаемый факт того же успешного transfer. Фаза DECODING, совпадающий token, похожий PCM, String, marker type или отсутствие busy не являются proof. Receipt доказывает принятый session факт cleanup и transfer, а не физическую Android cleanup. Production owner по-прежнему требует свой actual ACK.

## Точные additive signatures

В существующем `com.samantha.core.DictationSession`:

```kotlin
/** Read-only identity query of this session's actual successful release receipt. */
@Synchronized
fun matchesCaptureRelease(pcm: CapturedPcm): Boolean

/** Drops only this exact retained receipt; grants no admission or cleanup authority. */
@Synchronized
fun dropCaptureReleaseReceipt(pcm: CapturedPcm): Boolean
```

Receipt — private nullable reference на **тот же объект CapturedPcm**, который возвращён успешным `captureReleased`. Read-only query возвращает только Boolean и сравнивает reference identity, не data-class equality/bytes equality. Никаких внешних receipt constructor/setter, raw-content copy, нового owner/token, clock read/renewal либо reset. `captureReleased` сохраняет reference только после всех существующих проверок и до возврата того же объекта. Неверный token, failure/empty/timeout/repeat никогда не создают и не заменяют receipt.

`dropCaptureReleaseReceipt` очищает reference только при exact identity; чужой объект возвращает false без изменений; повторный drop возвращает false. Drop не стирает PCM, не отменяет ownership transfer, не сообщает cleanupKnown и не меняет phase/deadline. Session terminal transition также отбрасывает свой reference. Coordinator наблюдает receipt до native dispatch и сохраняет actual proof вместе с exact session/PCM identity в собственной operation; later cancel/drop не превращает подтверждённое историческое capture событие в native cleanup proof и не возрождает publication. Coordinator finally всегда drop своего receipt при последнем использовании и wipes owned PCM прежним способом. Receipt не попадает в snapshot/log/публикацию. Сохранять raw PCM content либо копировать buffer в receipt запрещено. Coordinator фиксирует actual exact-session + exact-PCM proof до decode/terminal changes; его operation хранит подтверждённый Boolean и эти identity до worker finally, поэтому terminal/drop session receipt не превращает ранее доказанный own capture в UNKNOWN при late cleanup и не wipe transferred bytes; новых прав и clock reads это не даёт.

В существующем `DictationCoordinator`:

```kotlin
fun decode(
    context: Context,
    session: DictationSession,
    pcm: CapturedPcm,
    factory: DictationObservedDecoderFactory,
    supervisor: DictationNativeSupervisor,
)
```

Прежний `decode(context, session, pcm)` остаётся callable и использует тот же composition path. Сохраняются `Decoder.recognize` и прежние constructors; новый overload не требует новых аргументов у старых callers. Production default — actual observed TinyASR factory, не Noop. Overload не принимает caller-defined owner/lease/attempt/current/cleanup flag и не заменяет настоящий reserve/capture lifecycle. Сначала coordinator устанавливает exact immutable pending binding с выбранным supervisor. `register` допускает null retained registration только для этого pending binding и exact issuer; затем coordinator удерживает **возвращённую** registration до dispatch. Worker удерживает **реально возвращённый** `beginUse` attempt до `enter`. Read-only queries/callbacks работают с этой же operation. Внешние authority/supervisor/user callbacks не исполняются под coordinator monitor.

## Capture и fixture совместимость

Для nullable-owner legacy domain coordinator принимает actual session + exact retained PCM receipt, не требует искусственного Android owner/ACK. Для non-null actual associated owner дополнительно обязателен successful acknowledged tuple той же session reference + owner из настоящего capture ledger. Наличие receipt не заменяет этот ACK. Capture proof никогда не заменяет native resource snapshot, отсутствие in-flight и actual outer settlement; UNKNOWN остаётся sticky.

Resource-free fixture adapter оборачивает actual invocation через официальный factory/observeDecode path. Отсутствие external resources подтверждается независимым source audit **конкретной exact fixture lambda** и её эффектов: literal/latch/PCM-read/cancellation-only тело без native handles, resource acquisition и скрытого delegate. Marker type, произвольная Lambda или возвращённый String сами по себе не доказательство. Resourceful fixture наблюдает actual events через operation port. Production resource-free/Noop lane не добавляется. Tester меняет только необходимую fixture composition, сохраняя исходные latch ожидания, busy/cancel/PCM-wipe/text assertions и domain. Это не blanket разрешение считать любую legacy Decoder clean.

## Конечные критерии

| AC | Ожидаемый результат | Обязательная независимая проверка |
| --- | --- | --- |
| CR-01 | Receipt создаётся ровно actual successful captureReleased transfer и совпадает только с exact returned PCM в той же session. Query не читает clock и не меняет deadline/phase. | Успех; wrong token; failed cleanup; empty capture; timeout; repeat release; same-valued новый CapturedPcm; другая session. На всех отрицательных placement receipt не создаётся/не подменяется. Clock counter неизменён query. |
| CR-02 | Receipt bounded reference-only, exact drop/terminal cleanup убирают retention; drop не стирает PCM и не выдаёт cleanup/admission. | Exact drop; foreign drop; repeated drop; complete/cancel/fail; finally after throw. Проверить identity и retained state через официальный query, сохранность transferred PCM до прежнего decoder wipe, отсутствие raw copies/snapshot/log. |
| CR-03 | Новый и прежний decode идут через одну actual binding→register→retain→dispatch→beginUse→enter композицию. Nullable-owner exact receipt допустим; production owner требует own ACK. | Official overload positive и старый call; foreign same-valued PCM/session; missing/wrong-owner ACK при receipt; own ACK; Stop между register/retain и beginUse/enter. Exact returned reg/attempt, nativeCalls0 на отказах, один Runnable, никакого setter/fabricated current. |
| CR-04 | Legacy semantic domain/oracles сохранены; fixture clean absence доказано для exact source, native cleanup не выводится из текста/типа. | Actual resource-free fixture invocation с прежними latch/text/busy/cancel/wipe assertions; resourceful observed-port fixture; String-return при unknown native не становится known; capture-known/native-unknown quarantine. Независимый source audit exact adapted lambdas и production default. |

Эти четыре AC добавляют проверяемость узкой seam. Все исходные deadline/cleanup-anchor/error-slot/outer-settlement/publication/late-return ограничения #108 действуют. Hardware и отдельно ограниченный P06 runtime не принимаются данным дополнением.
