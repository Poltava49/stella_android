# #79: ограниченный ASR process-boundary contrast v5

## Назначение и версии

S79 v5.1 DRAFT. [Issue79](https://github.com/Poltava49/stella_android/issues/79), родитель59.
База `34d4f6ee94234b6cdea6e8954c72d86a210dd694`. Автор: asr_process_v5_writer;
архитектор/интегратор: root; тестировщик: asr_process_v5_test_planner;
независимый ревьюер: asr_process_v5_precode_reviewer. Разработчики назначаются после принятия документов.
Использованы [шаблон спецификации](../spec-template.md), [передача](../../agents/templates/handoff.md)
и [план тестировщика](../../agents/templates/test-plan.md). Точные SHA S79/P79 фиксируются отдельно.
До независимого принятия точных S79/P79 зависимые код и запуск запрещены. Все AC OPEN.

## Цель и границы

Новая ограниченная гипотеза: свежие OS-процессы дают одинаковый первый результат на фиксированном
лицензированном PCM, а два sequential production recognize в одном процессе могут различаться.
Это диагностика, не production fix/merge grant/MVP/ASUS acceptance и не доказательство стабильности/причины.
Один принятый run, максимум4 новых recognize/3 новых process lives: P1,P2 в P; actual death P;
Q1 в Q; actual death Q; R1 в R; actual death R. Новый Model на каждый recognize создаёт production decoder.
Нет rerun/seed/dither/normalization/internal ABI/reflection/native getters/cache policy изменений.
Production decoder/model/options/deps/assets и старые tests/oracles/gates неизменны.
Старые v1–v4 budgets не переисполняются; обязательные native regression gates остаются отдельно.
Текущий RED candidate `f235cedbe1cddc474ad0e5e2b27ca6321dcd6ff7`, CI52249531728:
58 новых web tests PASS; sole Vosk equality line41 FAIL. V5 не превращает его в PASS.
Источники и исчерпанные эксперименты закреплены в [записке](../process/079/spec-notes.md).

## Неизменные входы

| Вход | Значение / SHA-256 |
| --- | --- |
| Production decoder | `953e3c53da88bfd8f105fbca57a455708e159e93ccecb64292d6f614f773748b` |
| Старый VoskOfflineDecoderTest | `ef6916a4f61e2310c08d4517a8367cc94657c42a90ad2b779081f9691051d2f6` |
| Runtime | `com.alphacephei:vosk-android:0.3.75@aar` |
| AAR | `ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad` |
| x86_64 libvosk.so,10335120 bytes | `139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f` |
| Model ru0.22 archive | `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4` |
| Stock model-manifest.json | `900ea773fafac4aba25fdd3d06ac197180525701d67a10799988b7a938dd3541` |
| Stock conf/mfcc.conf,131 bytes | `1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4` |
| WAV,226604 bytes | `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8` |
| PCM,226560 bytes | `05aeefa874a275ec6a3fe1130752c499201802050c66a3aad52496521ed5e418` |

PCM mono signed16LE/16000Hz/113280frames; production chunk3200 bytes:70 chunks+2560.
Перед decode проверяются actual WAV/PCM и stock model pins. Fixture только из
`createPackageContext("com.samantha.assistant.test",0).assets.open("asr-fixture.wav")`.
Допустим debug queries для этого точного package; недоступность → INVALID. Нет caller PCM/query/path,
code/security flags, изменения sourceSets либо production assets. WAV buffer очищается после извлечения PCM;
для каждого recognize новая owned копия того же проверенного PCM. Capture-файлы не создаются.
Production recognize/Model/Recognizer.use/TranscriptAssembler/accept/result/finalResult/chunk сохраняются.
Допустим file-only ModelAssets.prepare; до recognize никаких LibVosk/init/version/getters/Model/Recognizer.
Startup source audit охватывает manifest, настоящий SamanthaApplication, service и initializers.
SamanthaApplication не default Application: нет onCreate override; memory callbacks отменяют coordinators.
Счётчик0 без source audit не доказывает отсутствие скрытого native init.

## Закрытый debug-only IPC

Service `com.samantha.assistant.AsrProcessBoundaryProbeService` только debug, nonexported,
process `:asrProcessV5`, без intent-filter/startService/FGS/new permissions. Exact process name
`com.samantha.assistant:asrProcessV5` проверяется до работы и каждого self-kill; kill только myPid().
Release APK не содержит service/classes/protocol markers/debug queries. Один worker для IO/recognize;
main thread не ждёт. Explicit component, один client connection, Messenger.

Request.what только STATUS1/PAIR2/SINGLE3/EXIT4; replyTo обязателен, arg1/arg2=0,obj=null,data пустая/нет.
До работы `Message.sendingUid==Process.myUid()`; -1 reject. Caller PID через Handler не выдумывается.
STATUS и invalid/denied/duplicate не добавляют native calls. Одно PAIR либо SINGLE admission на жизнь,
флаг расходуется до dispatch. PAIR ровно2 sequential recognize; SINGLE1; после первого failure второго нет.
Состояния FRESH/RUNNING/COMPLETE/FAILED/CLOSING. Duplicate→BUSY/STATE и delta native0.
EXIT atomically retires до ACK, закрывает admission и отменяет worker существующим callback.
Emergency EXIT допустим RUNNING/FAILED, но итог INVALID; после retirement P2 начинать нельзя,
late reply не становится successful result. Никаких retries или нового decoder seam.

Reply.what=request.what. Reply.data ровно15 keys:
`v,status,pid,uid,process,state,started,returned,completed,texts,pcmWiped,fixtureSha,pcmSha,manifestSha,configSha`.
v=Int1,status=Int,pid positive Int,uid Int,process exact String,state enum String;
started/returned/completed Int0..2; texts StringArrayList; pcmWiped BooleanArray;
4 Sha nullable String: null до actual pin verification, иначе64 lowerhex. Extra/missing/type mismatch INVALID.
Status:0OK,1INVALID_REQUEST,2DENIED,3BUSY,4STATE,5ASSET,6DECODE,7TIMEOUT,8CLEANUP,9PROCESS.
Нет сырых exceptions/stack/addresses/paths/error prose.
started инкрементируется перед actual recognize; returned после normal/exception return и finally;
completed после normal return. `0<=completed<=returned<=started<=2`;
texts.size=completed,pcmWiped.size=returned. Wipe — actual whole owned array all-zero после return.
Нормальный COMPLETE: status0,2/2/2 для PAIR либо1/1/1 для SINGLE,все wipe true,pins match.
Каждый text nonblank,≤4096 UTF16 units,≤16384 well-formed UTF8 bytes,есть а..я/А..Я/ё/Ё.
Exact String сравнивается без trim/normalization. Reply serialized Parcel≤65536 bytes,overflow INVALID без truncation.
Нет runtime nativeClosed/chunkWiped flags: normal return+unchanged source доказывают .use/finally ordering,
owned array zero проверяется runtime, private/native memory не читается. Kill не доказывает graceful close/wipe.

## Controller, смерти, лимиты

Один instrumentation class AsrProcessBoundaryProbeTest,API33/x86_64. До mode: original Binder+DeathRecipient,
component metadata, actual service myPid/myUid/processName из pinned source response; own controller values;
STATUS FRESH,counts0,PID!=controller. P/Q/R PID distinct; P1/P2 в одной жизни P.
New Binder/reconnect/early death/PID reuse/неясная generation INVALID без replacement.
После normal COMPLETE: EXIT→retiring ACK→explicit unbind одного connection→service.onUnbind guarded myPid kill.
Controller сохраняет original proxy/DeathRecipient до actual original binderDied, не unlink заранее.
ACK/unbind/onDestroy/onServiceDisconnected/isBinderAlive отдельно не заменяют смерть.
Следующий bind только после original death; BIND_AUTO_CREATE reconnect до неё запрещён.

Controller elapsedRealtime deadline120000ms с момента до P bind. Новые controller bind/control/decode
admissions только elapsed<110000; последние10000 cleanup reserve. Это cutoff admission, не скрытого Model constructor.
Bind/STATUS/EXIT/death cap5000ms каждый; mode terminal reply30000ms; wait=min(cap,remaining phase deadline).
At110000 новая работа запрещена,at120000 expiry/INVALID. Service watchdog60000ms от onCreate:
emergency self-kill и INVALID. Нет sleeps/polling/retries/новых CI timeouts. PAIR ранее admitted,
но после actual retirement flag P2 запрещён. Caller deadline fields не добавляются.
Любая ошибка/cancel/timeout INVALID,no next bind. Finally retirement/unbind/bounded original death.
Аварийный busy-worker kill подтверждает termination,graceful cleanup UNKNOWN; favorable outcome запрещён.
Неизвестный cleanup/death сохраняет actual partial evidence и INVALID, без выдуманных полей успеха.

## Закрытые raw evidence

Только licensed transcripts/control metadata. JSONL prefix `SAMANTHA_ASR_PROCESS_V5 `.
Вся prefix+JSON строка≤3500 UTF8 bytes ДО emission,без truncation/splitting.
Всего≤32records/65536UTF8 bytes,заранее reserve3terminalrecords/8192bytes для error/death/summary.
Overflow INVALID; IPC cap отдельно. Шесть closed record kinds,только перечисленные keys:

```text
header{kind,v,runtime,aarSha,nativeSha,archiveSha,manifestSha,configSha,wavSha,pcmSha,sampleRate,pcmBytes,chunkBytes,sdk,abi,maxDecodes,maxLives,timeoutMs}
life{kind,label,pid,uid,process,startedBefore}
decode{kind,label,index,started,returned,completed,text,sha,pcmWiped}
death{kind,label,pid,exitAck,unbound,originalBinderDied}
error{kind,label,stage,category}
summary{kind,outcome,decodesStarted,decodesCompleted,livesCompleted,cleanupKnown,elapsedMs,limits}
```

kind соответствующий literal;label P/Q/R,error.label может null до P. Integers/booleans strict;
SHA64lowerhex фактических байтов;decode.sha exactUTF8 text integrity,не comparator.
header.v1,pins таблицы,sampleRate16000,pcmBytes226560,chunkBytes3200,sdk33,abi x86_64,
maxDecodes4,maxLives3,timeoutMs120000. life.startedBefore0,index1/2 для P,1 для Q/R,pcmWiped boolean.
decode counters — общий terminal aggregate snapshot reply,не per-return counters:
оба P records2/2/2 при успехе,Q/R1/1/1,index/text из sequential dispatcher texts.
Stage: gates/assets/bind/status/decode/exit/unbind/death/emit/cleanup.
Category: schema/integrity/access/protocol/timeout/decode/cleanup/other. Первичная error сохраняется.
summary.limits literal `Finite public process contrast; cause UNKNOWN; no product fix`.
summary.elapsedMs — фактический nonnegative integer elapsedRealtime delta от before-P-bind до summary,
не capped; elapsedMs>=120000 означает INVALID. Per-await limits проверяются source и non-native tests.
Summary counters фактические aggregates;livesCompleted observed original deaths;
cleanupKnown true только normal returns/wipes и все требуемые смерти.
Success order header,lifeP,decodeP1,decodeP2,deathP,lifeQ,decodeQ1,deathQ,lifeR,decodeR1,deathR,summary.
Emission после actual event. INVALID: actual prefix,error,observed cleanup death если есть,summary;
не восстанавливать отсутствующие данные и не логировать raw exceptions/user PCM/secrets.

## Независимый outcome

Тестировщик выводит из raw заново,без доверия summary. Приоритет:

1. Любой нарушенный контроль/pin/schema/sanity/deadline/budget/return/wipe/death → INVALID.
2. Если не `(P1==Q1 && Q1==R1)` → RESET_SUFFICIENCY_REJECTED.
3. Иначе если `P2!=P1` → PROCESS_BOUNDARY_EFFECT_OBSERVED.
4. Иначе INCONCLUSIVE.

Bounded reset sufficiency — только equality трёх fresh-first P1/Q1/R1.
REJECTED — наблюдённый контрпример run,без вероятностных/causal claims. EFFECT не production fix.
Неясная интерпретация при целых контролях INCONCLUSIVE; нарушенный контроль INVALID.
Hash/semantic similarity/новая baseline не заменяют exact String. Ни один outcome не product PASS/rerun grant.

## Критерии приёмки

| AC | Дано / когда / тогда | Проверка и доказательство |
| --- | --- | --- |
| AC-79-01 | Stock inputs→production recognize без подмены | Source/diff и все pins; unchanged old oracle |
| AC-79-02 | Closed IPC→invalid/duplicate delta native0 | Non-native schema/UID/state negatives,source dispatcher,fresh STATUS0 |
| AC-79-03 | P2→death→Q1→death→R1→death,4calls/3lives | Original binderDied,distinct PID,raw counters/order;ambiguity INVALID |
| AC-79-04 | Return/wipe и caps/failures | Actual whole PCMzero,source.use/finally;non-native fault/deadline tests;UNKNOWN fail-closed |
| AC-79-05 | Bounded licensed raw | Closed parser,caps/pins/order,malformed/oversize negatives;no userdata/exceptions |
| AC-79-06 | Exact fresh-first classifier | Pure A,B,A,A→EFFECT;A,B,B,B→REJECTED;A,A,A,A→INCONCLUSIVE;A,A,B,B/A,B,A,B/A,A,A,B→REJECTED;invalid override |
| AC-79-07 | Accepted exact S/P до кода,one run,isolation | Independent precode review;compile/static preflight;actual debug/release APK;unchanged old gates отдельно;exact CI SHA/review;no product/merge grant |

## Независимая проверка и откат

Отдельный P79 и точные S/P принимаются reviewer до зависимого кода. Затем source/compile/static preflight,
actual APK/pins checks,только затем один accepted run. Failed preflight не начинает budget;
после старта нет rehearsal/retry. Non-native checks не вызывают LibVosk;heavy gates не параллелятся.
Недоказанные AC OPEN. Старый CI failure и полноту raw проверяют отдельно.
Откат обычным PR: удалить только новую debug service/manifest/probe/docs;
production decoder/assets/старый тест/ожидания байт-в-байт прежние.
