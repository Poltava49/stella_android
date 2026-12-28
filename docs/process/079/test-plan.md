# План независимой проверки границы процесса ASR — #79, v5.0

## Версия и независимость

P79 5.1, DRAFT. Child [#79](https://github.com/Poltava49/stella_android/issues/79), parent #59.
Tester `asr_process_v5_test_planner` не пишет проверяемую реализацию.
Writer `asr_process_v5_writer`; архитектор/интегратор `root`;
developers `root`, `asr_process_v5_developer`; reviewer `asr_process_v5_precode_reviewer`.
База worktree `34d4f6ee94234b6cdea6e8954c72d86a210dd694`.
S79: `docs/specs/079-asr-process-boundary-v5.md`, версия5.1; writer commit
`09c4f204dbdb7725d2bfa035e428ac70873aaabe`, spec SHA256
`f77055fc8535ba8f1de37bc05e9ae72719b83f836388604732c4ce063776d0b5`;
`docs/process/079/spec-notes.md` SHA256
`cc24a1f5579339d6cee9373182d364ad3165da09d12ae3e1f1f70a71f4b4414c`.
AGENTS, tester INSTRUCTIONS/TOOLS и шаблон прочитаны.
Все AC **OPEN / NOT_EXECUTED**. Это план наблюдения, не исправление Vosk.
Настоящий RED — сохранённый VoskOfflineDecoderTest line41 на fixed PCM;
отсутствие нового probe не является фиктивным RED. Старые результаты не переписываются.

## Входы и пределы

Feasibility report `samantha-59-process-boundary-feasibility.json` в Git common-dir
`process-product-mvp-artifacts`, SHA256
`2c5237c26646b730ad9ab726713deff9b2796d711ce935e064e9019c8f85a642`.
Production decoder SHA `953e3c53da88bfd8f105fbca57a455708e159e93ccecb64292d6f614f773748b`;
исходный native test SHA `ef6916a4f61e2310c08d4517a8367cc94657c42a90ad2b779081f9691051d2f6`.
WAV226604bytes SHA `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8`;
PCM16LE mono16000Hz/113280frames/226560bytes SHA
`05aeefa874a275ec6a3fe1130752c499201802050c66a3aad52496521ed5e418`.
Stock runtime0.3.75, model/config/14-file manifest/native/AAR/ABI pins строго по S79;
не derived dither0. Metadata проверяется файлами, не extra native version/init getter.

Ровно4 новых decode: P1→P2 в одном P; original Binder death P; Q1 в свежем Q;
death Q; R1 в свежем R; death R. На INVALID только фактически начатые, replacement0.
Один принятый новый run/attempt; no retry/adaptive budget. Прежние обязательные native
regression gates отдельно и без изменений; их failure нельзя скрывать успешным probe.
Все numeric IPC/deadline/trace caps строго по S79. Exact command/ref/run/attempt
фиксируются на независимом preflight до единственного запуска.

## Матрица AC

| AC | Положительный oracle | Ошибка/граница | Проверка и evidence |
| --- | --- | --- | --- |
| AC-79-01 | Stock inputs и неизменный production recognize для всех4 вызовов. | Pin/mirror/extra native API → INVALID до decode. | G01; dataflow source и actual fixture/header. |
| AC-79-02 | Closed sameUID IPC, один PAIR/SINGLE на жизнь, STATUS native0. | Schema/UID/duplicate/busy/retiring отказы не декодируют. | G02–G03; controlled helpers и реальный fixed script. |
| AC-79-03 | P2/Q1/R1, original Binder identity/death, distinct P/Q/R PID. | ACK/unbind/disconnect/reconnect вместо death → INVALID. | G04; actual lifecycle receipts, next bind только после death. |
| AC-79-04 | Normal return после source close/finally, actual owned PCMzero, bounded cleanup. | Timeout/native/unknown cleanup → INVALID и stop. | G05–G06; source proof, actual input array/elapsedMs/counters; stage caps source+pures. |
| AC-79-05 | Exact closed bounded trace без truncation. | Limits/extra/missing/reordered record → INVALID. | G07; literal boundaries и independent raw parse. |
| AC-79-06 | Exact text classification с явным priority. | Invalid controls доминируют; Любая разница P1/Q1/R1 refutes reset sufficiency. | G08–G09; literal vectors и независимый пересчёт. |
| AC-79-07 | Exact precode/preflight/one run, debug-only isolation, old oracles неизменны. | Старый SHA/повтор/release probe/production drift блокируют. | G10–G12; actual APK/DEX/manifest, SHA/run/XML/ZIP и два отчёта. |

## Нормативные группы

### G01 / AC-79-01 — pins и production path

Actual WAV hash/RIFF format/size и PCM hash до Model. Package context только fixed testAPK,
flags0 и fixed asset; caller PCM/path/model/options не принимаются. Missing package/visibility/
asset/metadata → INVALID без fallback/decode. Все stock pins S79, лицензии и 14files неизменны.
Не вызывать native getters ради header. Source: direct unchanged recognize, fresh Model/Recognizer,
16000f/chunk3200, existing parsing/assembler/cancel/memory placements. Не mirror loop.
Actual SamanthaApplication не имеет startup decode/onCreate override; проверить memory callbacks
и отсутствие скрытой подготовки ASR, не утверждать «Application по умолчанию».

### G02 / AC-79-02 — закрытый IPC

Exact S79 opcodes/keysets/types/nullability/caps; admission по Message.sendingUid==myUid,
unknown UID(-1) reject. Sender PID в Handler не доступен как доказанный caller PID;
Binder.getCallingPid здесь не oracle. Service identity из actual myPid/myUid/processName
в pinned source, controller identity из его собственных runtime values. replyTo обязателен; arg1/arg2=0,obj=null,data absent/empty. Не доверять caller UID/PID в Bundle.
На всех self-kill/watchdog/cleanup путях source exact process-name guard и только kill myPid,
никогда caller PID. Нет arbitrary Parcelable/PCM/path/command/permission/FGS additions.

### G03 / AC-79-02 — admission без лишних native calls

Controlled vectors: unknown opcode, лишнее data, неверный тип/UID, missing reply, busy/retiring,
second PAIR/SINGLE после admitted mode. Каждый отказ stable error/delta native0; прежний aggregate не обнуляется. STATUS native0.
Один outstanding operation, late callbacks не заменяют primary error или owner.
Все negative protocol/lifecycle vectors используют fake boundary без Vosk. Не посылать
malformed real messages и не добавлять процессы к actual P2/Q1/R1 опыту ради negative cases.

### G04 / AC-79-03 — process identity и смерть

До первой операции STATUS показывает actual dedicated name/PID/UID и started/returned/completed0.
P1/P2 в одном original Binder/PID; Q/R distinct между собой и controller. Counters связаны
с actual invocation/return после finally/normal completion, не supplied summary.
returned включает exception return; completed только normal. Для PAIR оба raw decode records
имеют terminal snapshot2/2/2, index/text сохраняют порядок; это не наблюдение per-return1. linkToDeath на original strong Binder
до EXIT, сохранён после unbind до death. Норма: EXIT retiring ACK→один явный unbind→onUnbind
self-kill→original DeathRecipient. ACK/onDestroy/unbind/onServiceDisconnected не являются death.
Q только после P death, R после Q death. Unexpected connection/disconnect/auto-reconnect,
PID reuse или неоднозначная generation → INVALID и next bind/replacement0.

### G05 / AC-79-04 — close/wipe без ложных hooks

После normal unchanged recognize service реально проверяет весь owned PCM array allzero,
не только byteCount. Следующий вызов получает новый exact input; четыре actual invocation.
Pinned source показывает Recognizer.use→Model.use, успешный asrClosed и finally private chunk+
wholePCM wipe перед normal return. Runtime отдельно подтверждает return и inputzero;
private chunk/native close ordering — source proof. Нет fake nativeClosed/chunkWiped flags,
unsafe getter/private-array readback либо forensic/native heap zeroing claim.
Forced process death доказывает termination, не graceful close/wipe; unknown close → INVALID.

### G06 / AC-79-04 — deadline и остановка

Controller budget120000ms, новые controller admissions только elapsed<110000;
последние10000ms — cleanup reserve. Bind/STATUS/EXIT/death cap5000ms, mode reply30000ms,
watchdog60000ms от service.onCreate. Wait=min(stage cap,remaining phase deadline);
deadline не растёт. Controlled elapsed109999/110000 и119999/120000 проверяют точные границы.
Cutoff относится к admission, не доказывает момент скрытого Model constructor. После
retirement flag P2 запрещён; emergency EXIT из RUNNING/FAILED всегда INVALID. summary.elapsedMs — actual nonnegative elapsedRealtime delta от beforePbind до summary,
не capped; >=120000 → INVALID. Per-await limits проверяются source и pure bounded clock
vectors; caps сами по себе не считаются actual stage timings. Watchdog — аварийная safety
path, не нормальный успешный выход.
Controlled timeout/busy/late/error scenarios без native. При INVALID partial observations+
first sanitized error сохранить, следующий decode/process0. Аварийный self-kill только
validated dedicated process; death/close различать. Cleanup failure не затирает primary.

### G07 / AC-79-05 — trace и bounds

Exact S79 reply15keys и raw6kinds (header/life/decode/death/error/summary),
closed order/keysets/types/nullability, UTF8 bytecounts, raw text/hashes,
P/Q/R identity/counters/summary.elapsedMs/cleanup. Missing/duplicate/reordered/extra/partial evidence
не становится supporting result. Hash integrity не заменяет exact String equality.
Лимиты: text4096UTF16/16384well-formedUTF8, Parcel65536bytes, вся prefix+JSON
строка3500UTF8, total32records/65536UTF8; reserve3terminalrecords/8192bytes.
Controlled exactlimit/limit+1 для text/IPC/encoded whole prefix+JSON line/records/totalbytes,
multibyte/escaping/quotes/newlines; overlimit INVALID без truncation/split «полной trace».
Terminal reserve не расходуется обычными records. Sanity всех4 text: исходный nonblank/
Cyrillic/bounded fixture oracle; malformed text/encoding → INVALID до classification.
Raw Throwable/message/cause/address/user audio/PCM/notes/keys не публикуются;
допустимы только exact licensed fixture transcripts и bounded controls.

### G08 / AC-79-06 — literal classification

A=«а», B=«б», C=«в» — разные exact valid Strings, не hashes.

| P1 | P2 | Q1 | R1 | Expected outcome |
| --- | --- | --- | --- | --- |
| A | B | A | A | PROCESS_BOUNDARY_EFFECT_OBSERVED |
| A | B | B | B | RESET_SUFFICIENCY_REJECTED |
| A | B | C | C | RESET_SUFFICIENCY_REJECTED |
| A | A | A | A | INCONCLUSIVE |
| A | A | B | B | RESET_SUFFICIENCY_REJECTED |
| A | B | A | B | RESET_SUFFICIENCY_REJECTED |
| A | B | B | A | RESET_SUFFICIENCY_REJECTED |
| A | B | B | C | RESET_SUFFICIENCY_REJECTED |
| A | A | A | B | RESET_SUFFICIENCY_REJECTED |
| A | B | A | A | INVALID при любом invalid control |
| A | A | A | A | INVALID при любом invalid control |
| A | A | A | B | INVALID при любом invalid control |

Priority: invalid controls→INVALID; любая разница P1/Q1/R1→RESET_SUFFICIENCY_REJECTED;
P1==Q1==R1 и P2!=P1→PROCESS_BOUNDARY_EFFECT_OBSERVED; все четыре равны→INCONCLUSIVE.
Четыре valid text обязательны; partial/ambiguous controls не считаются равенством.
Exact String comparisons без trim/normalization/substitution/cache. Дополнительные literal
Cyrillic combining/whitespace vectors проверяют отсутствие нормализации; invalid sanity
(empty/blank/nonCyrillic/overlimit) доминирует. Synthetic vectors не вызывают native.

### G09 / AC-79-06 — предел вывода

Tester пересчитывает outcome по raw четырём text, не по boolean service/helper.
Даже EFFECT_OBSERVED — только finite contrast, не причина/детерминированное исправление.
Fixed order/startup/time/CPU scheduling/zygote/app init — confounders; fresh PID не seed proof.
Равенство всех результатов — INCONCLUSIVE. REJECTED refutes только reset sufficiency.
Нет grant на production process isolation/ASR fix/merge/закрытие59/MVP/ASUS.

### G10 / AC-79-07 — actual release isolation

Diff только разрешённые S79 debug manifest/service/helpers и androidTest probe.
Production decoder/model/PCM/options/deps/CI/guards/old tests/equality tail assertions
байт-неизменны по pins. Новый helper не заменяет recognize. Actual debug APK/DEX/manifest
содержит dedicated nonexported probe; actual release APK/DEX/manifest без component/markers/
protocol constants/extra assets. Microphone service types, permissions/exported/Back flags
сохранены. Source-only отсутствие debug файла недостаточно вместо actual APK inspection.

### G11 / AC-79-07 — exact preflight и один run

До dependent code независимый reviewer принимает exact S79/P79 commits и byte hashes.
После кода root необходимые local gates последовательно, tester/reviewer exact candidate
source/compile/preflight. Затем root фиксирует один новый ref/run/attempt/command,
API33/x86_64 и прежние ресурсы/timeouts. S79 не задаёт shell command; exact command
и способ сохранения неизменных отдельных mandatory gates принимаются до запуска. Не повторять v1–v4 бюджеты, не менять
command/ref после просмотра outcome. Diagnostic acceptance не требует желаемой гипотезы.
Original native equality test остаётся отдельным обязательным oracle; полный regression
failure сохраняется независимо от валидности probe, automatic rerun0.

### G12 / AC-79-07 — независимый evidence

Tester лично сверяет ZIP/download hashes и bytes, exact candidate/doc/run/attempt,
raw XML/mandatory gates, полную control timeline/original PID/death subject, counters≤4
и no-extra-native source flow. Пересчитывает text equality, caps/hashes/stop/outcome.
Partial/invalid trace сохраняется с достигнутыми checkpoints; source/fakes не runtime.
Reviewer принимает тот же exact code SHA и фактический diagnostic outcome. Отчёт по каждому
AC и grant только архивировать действительный результат; никакого whole-product PASS/merge.
Hardware/другиеABI/другаяречь/стабильность production ASR OPEN.

## Выполнение и откат

Сейчас только fast checks.py и git diff --check; native/build/CI не запускались.
После реализации — mandatory local gates и actual APK audit, затем только один согласованный
run. Изменение caps/schema/protocol/outcome требует нового exact precode принятия до кода.
После единственного опыта бюджет исчерпан; старые RED и результаты59v1–v4 неизменны.
