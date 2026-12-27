# Независимый план проверок #57

## Версия и независимость

Версия плана 1.3. Тестировщик: full_speech_v11_test_planner. Писатель: memory_attribution_writer. Независимый ревьюер: main_transfer_reviewer. Тестировщик не пишет проверяемый collector и не принимает свою работу. Это план до кода, не результат тестирования или разрешение эксперимента.

Спецификация: `/tmp/samantha-memory-attribution-spec-draft.md`, версия1.3, SHA256 `0cc2d44e4102d04b4da15c96355ca963a255e91298ef4a66aa47890256ea6499`. Будущие канонические пути: `docs/specs/057-memory-attribution.md`, `docs/process/057/test-plan.md`; issue57, ветка `chore/57-memory-attribution`. Документы ещё не зафиксированы в Git; exact документальный commit закрепляет интегратор перед pre-code review.

База C53 `6147361646f0f840d797d0b967cc36ff10adfe39`; принятый sourceS55 `a495339a805058ec903c8f073adaadcd348625b9`. Сохраняются исходные167core/215UI, все assertions/timeouts/closed41+21keys,34PNG и9 личных просмотров каждым назначенным проверяющим.

Прочитаны AGENTS/agents README/tester INSTRUCTIONS+TOOLS/templates test-plan в main-transfer worktree. SHA256: AGENTS `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403`; README `3cdeb44d26e0858dd5a40e4a029c7c874a9f80499b9cd89be602269f34fac04c`; INSTRUCTIONS `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353`; TOOLS `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f`; template `ca2cd4fd1fa53d43a5d8bc8f95cb07b2af4f96fa71f988eb929d807e6549a0c7`.

## Матрица до реализации

Все строки НЕ ПРОВЕРЕНО. MEM001/002/015/016/018/020 требуют также manual source/raw review; остальные fixture/runtime проверки имеют command_id `ui_check`. Обязательные общие команды по реестру: `make_check` (`make check`), `process_check` (`make process-check`), `android_check` (`make android-check`), `ui_check` (`make ui-check` / фактический unchanged UI job), `manual` (чтение source/raw/APK). Fresh local `:core:test --rerun-tasks` сохраняется как отдельный фактический core execution proof в Android evidence; не выдумывать command_id. В этом блоке команды не выполняются.

| CASE | Нормальный сценарий и ожидается | Граница/ошибка/отмена | Метод и доказательство |
| --- | --- | --- | --- |
| MEM-001 Scope/history | Полный diff содержит только accepted diagnostic scope; старые отказы immutable | Проверить source/actioncounts/locks/thread/query/nativecalls/GC/cancel behavior; productfix или forged historicalcause блокирует | Exact Git diff/old hashes/role separation |
| MEM-002 DefaultOFF/release | Вне opt-in нет sampling/log/buffer/worker/clock/IO; release no-op | Actual debugOFF test плюс release source/binary proof; нельзя выдавать debugOFF за release proof | Variant classes/DEX unique tag sentinel, bounded call counters |
| MEM-003 Schema | Literal fields/types/enums/units/null semantics закрыты; duplicate/missing/extra reject | Independent parser wrongtype/int-as-bool/negative/range/unknownenum/NaN/Infinity/trailingJSON | Closed contract table и parser fixtures; generic strings absence не APK oracle |
| MEM-004 Budgets | Exact accepted record/count/byte/total/time limits включительны; overflow truthful | At limit/overlimit, dropped counters/saturation, terminal reserved if specified; no unbounded stress | UTF-8 bytes incl LF, record counts, incomplete flag derived if applicable |
| MEM-005 Association | Каждый sample связан с actual run/attempt/ownPID/process epoch/gen/stage; PID reuse различим | WrongPID, stalegeneration, rearm, orphan late worker, duplicated stage, mixedattempt reject/UNKNOWN | Raw identities/monotonic sequence/clock proof; ephemeral IDs no private identity |
| MEM-006 Time | Указаны источник clock, start/end/duration и точка измерения; delayed sample не приписан прошлому boundary | Nonmonotonic/wallclockchange/providerdelay/sampleaftercleanup; не сравнивать разные elapsed origins как одинаковые | Explicit conversion/source ordering/uncertainty bounds |
| MEM-007 Process metrics | Actual approved API/ownproc counters имеют правильные units/current-vs-peak/nullable quality | Known values/conversion/overflow/unsupported/accessdenied/partial numeric records; no fake0 fallback | Controlled source fixtures плюс actual emitted samples |
| MEM-008 Guest/suite metrics | Guest available/total/threshold/config и suite observation честно отделены от host/process | Emulator total vs hostRAM confusion, wrongunit, partial externalreader, stderr/unbounded stdout | Whitelisted closed numeric projection/config proof; no raw dumps |
| MEM-009 ASR lifecycle | Sample points до/после Vosk/model/recognizer/PCM cleanup показывают actual phase и ownership | Success/cancel/setupfailure cleanup paths; не использовать отсутствиеsample как resourcefreed proof | Unchanged accepted actual call ordering и measured timestamps; no forcedGC |
| MEM-010 Review | Measurement после existing review assertions не запускает Qwen/authorization/сохранение; PCM wipe/ownership original unchanged | Missing retainedhost/callback/review input связывать UNKNOWN, не сериализовать input | Old41/closed21 + newmetrics association; original assertions |
| MEM-011 Qwen stages | Verify/create/load/generate/cleanup metrics привязаны к actual existing calls до/после | Cancel before/during worker, factory/load/generate error, earlyassertfail; missingafter не доказательствонаступившегоerror | Source event map и closed numeric samples, real native currentrun |
| MEM-012 Trim attribution | Own callback numeric level/currenthost relation фиксируются честно, event chronology first не definitive root | Global/foreignPID/hostnull/unknown relation не targeted cause; duplicate callbacks не двойная inferred cause | Existing strict21 firstmarker + memory sample provenance; no new query in guard |
| MEM-013 Suite lifetime | Baseline/ordered checkpoints/end фиксируют контекст между тестами при Orchestrator process reset | Per-test PID/cleanData не складывать в imaginary sameprocess leak; failed/aborted suite incomplete | Exact test/runs/raw ordering and per-process scopes; no aggregate stdout-only PASS |
| MEM-014 Failure isolation | Collector timeout/unavailable/exception/export failure не меняет original result/error/cleanup | Fault injection only diagnostic fixture; original throwable identity/rethrow/suppressed policy; original finally still executes | Controlled failures + actual shared test-only helper source review |
| MEM-015 Passivity/overhead | Sampling не меняет semantic call counts/guards/deadlines; expensive work не reentrant on callback/UI/nativecriticalpath | Provider blocks/reenters/throws, schedule backlog/disarm, no locks around nativecall/no sleeps/forcedGC/trim | Explicit bounded operation budget/worker lifecycle/source proof; measured overhead limited not universal nonperturbation claim |
| MEM-016 Privacy | No prompt/notes/ASRtext/PCM/modelpath/hash/UUID/device IDs/tokens/stacktrace/heapdump; no fullprocesslisting/dumpsys | Closed type API/source and private sentinel injection at actual serializer boundary; serializer/log failures no raw fallback | Full artifact grep/static parser; synthetic unusedsentinel alone insufficient |
| MEM-017 Serial cleanup | Collector starts/stops once per accepted scope; no stale export/observer after terminal/disarm | Concurrent late samples, full buffer, old callback queued into newscope, cancellation during collection | Bounded joins/token association/no arbitrary mainobserver API |
| MEM-018 Actual ownrun | Новый exactcandidate local/CI и все original215 oracles реально завершены; диагностика не заменяет success gate | Failed native decode/partial answer/trim cancellation keeps originalFAIL even if metrics useful | Exactsource/XML equality,167freshcore/215oldUI+acceptedadditive,all3jobs; actual C-specific metrics/raw |
| MEM-019 Trace/runtime compatibility | Old41 и21 literal schemas untouched; metric stream отдельный; complete onlyderived if specified | Extra memorykeys в41/21 reject, combinedlogs duplicate/mixedPID/stale samples UNKNOWN | Independent literal parsers/target lifecycle/mandatory milestones; no borrowing C3PASS |
| MEM-020 Interpretation decision | Attribution supported, inconclusive или UNKNOWN явно названы; resourcefix выбор только по measured evidence | LargerPSS/trim coincidence не proof nativeleak/ASR retention/runner contamination; no auto remediation | Independent final causal matrix/reached-notreached, alternative explanations/measurement gaps |

AC-01→MEM001; AC-02→MEM003/005/006/007/008; AC-03→MEM004/006/012/014/015/017; AC-04→MEM009/010/011/012/015; AC-05→MEM002/014/016; AC-06→MEM013/018/019; AC-07→MEM020; AC-08→MEM001/018/019/020. Все8AC обязательны; partial research не закрывает candidate gate.

## Точные schema и error oracles

Device record содержит ровно16ключей: `v pid gen seq mono_ms wall_ms event stage provenance trim request_seq sample_start_ms sample_end_ms metrics status dropped`. Запрещены device run_id/attempt/sha, лишние/duplicate/missing ключи, неверные типы и диапазоны. Внешний manifest интегратора закрепляет actualGitHub head/run_id/attempt1, source/plan/workflow/model/runtime hashes, XML testID, rawartifact hashes→ownPID/gen. Без фактического external binding вывод UNKNOWN; нет нового CIenv/Gradleargs канала и fake constants.

metrics ровно8: `rss_kib pss_kib native_alloc_bytes java_used_bytes os_avail_bytes os_total_bytes os_threshold_bytes os_low_memory`. Семь чисел integer0..INT64_MAX/null; последнее bool/null, не integer. RSS/PSS KiB, остальные bytes. Недоступное не0. MARKER metrics/request_seq/start/end=null, status MARKED/LIMIT. SAMPLE OK:all8available, PARTIAL:частьnull, UNAVAILABLE:allnull; ERROR:all8null и обаinteger timestamps. Field error сохраняет другие valid fields/PARTIAL. Никаких exception payload.

Обычный SAMPLE.request_seq ссылается на существующий MARKER того жеPID/gen/stage; marker.mono<=start<=end<=sample.mono. LIMIT исключение:all8null, existingmarkerref; notstarted start/endобаnull, started start>=marker.mono/endnull. LIMIT не участвует в causal comparison; поздний результат не дописывает экспорт. Orphan/crossPID/gen/stage/nonmonotonic→invalidcorrelation/UNKNOWN, no nearest-time repair. Wall clock не causal ordering.

trim только APP_TRIM/ACTIVITY_TRIM/CONTROLLED_PRESSURE_BEGIN/END,0..100/null; в остальных stage строгоnull. Invalid trim→null: MARKER остаётся MARKED, что не подтверждает валидность trim; у SAMPLE trimnull сам по себе не меняет metric status. Исходный product callback/guards не меняются.

## Bounds и адаптеры API33

≤16requests/process/experiment; одинsample/stage/targetgen, APP_TRIMrequest≤1; activeworker+≤1pending, busy request неблокирующий LIMIT/drop. ACTIVITY_TRIM/CONTROLLED_* marker-only. Repeatedcallback всегда выполняет oldcancel независимо от samplequota. Нет polling. Callback не вызывает proc/PSS/Binder/IO/serialization/wait/locks, sample только после обычной отмены. Expensive queries вне main/ASR/native/cancel worker. Нет forcedGC/pressure simulation диагностикой/cache-drop/scheduler/RAM/model policy changes.

RSS только `/proc/self/status`, однапопытка open/read≤16384+1sentinel. OnlyASCII VmRSS unsigneddecimal kB, line≤128bytes; duplicate/missing/invalid/overflow/denied/oversize→null/no furtherread/retry/rawexport. Test16384/16385,128/129line,decimal signs/overflow. API35getRss/API37freeMem запрещены. PSS Debug.getMemoryInfo preallocated/getTotalPss; native Debug.getNativeHeapAllocatedSize; checkedRuntime total-free; guest одинActivityManager.getMemoryInfo preallocated projectedavail/total/threshold/lowMemory. Oneattempt/source/sample, APIs не atomic. Unsafeownership→не вызывать/null/supportOPEN, не обещать portable latencySLA.

≤64records×2048UTF8bytes с LF, buffer≤131072bytes incl slots, export+footer≤131072bytes. Reserve128Bfooter передrecord. Seqтолькоуспешносохранённые1..N≤64; drop saturates2147483647/no wrap. Footer одинраз ровно `v pid records dropped truncated`:v1/ownpositivePID/records0..64/drop0..2147483647/bool, безseq. Exact64 без65йпопытки и при completedstages может truncatedfalse;65яattempt/drop/request-byte-limit/outstanding/saturation→true. Missingfooter→integrityUNKNOWN. Fixtures0/1/15/16/17requests,63/64/65records,2047/2048/2049recordbytes,131071/131072/131073total. Нельзя обрезать JSON.

Finalexportwait≤1000ms только диагностический, не productdeadline. Блокирующий API этим не становится interruptible. Controlled latch tests latecompletion/export immutable, cleanup/disarm/no retainedActivity/PCM/text/nativehandle. Нет new sleeps/timeouts/retry. Provider throw/serialization/exportfailure сохраняет identity исходного Throwable и finally cleanup; безraw fallback.

## Arming, source и provenance

Arming per-test/per-process послеsetup, export/disarm finally; defaultOFF безbuffer/thread/requests/memoryreads. Controlled markers толькоwhenalreadyarmed, без автоматического arm всех215. Orchestrator process/PID boundaries не образуют continuous suite process; gen0 только processboundary. Armed32case matrix приcap→truncatedUNKNOWN, cap не расширять. Отдельные additive tests проверяют marker/correlation/OFF, не дублируют pressureguard tests как исправление.

Actual ASR_CLOSED после обоих nestedRecognizer/Modelclose, WORKER_CLOSED послеnativeclose/finally; readiness/lease/publication не переносить. Passivehooks только main VoskOfflineDecoder/LocalLlmCoordinator/SamanthaApplication/VoiceInputActivity. Новые файлы только debug/release MemoryResourceProbe.kt иandroidTest MemoryResourceProbeTest.kt/Assertions.kt. Runtime test допускает arm/disarm/export/boundaries безизменения исходных assertions/controlflow. Controlledmarkers только actualcalls в LocalLlmCoordinatorTest/InferenceAdmissionTest/VoiceQuestionUiTest/VoiceAdmissionTraceTest. No JNI/core/models/manifest/deps/permissions/workflow/Makefile/userUI/productpolicy edits. Existing41/21 code byteoracles unchanged.

Full caller audit приложен отдельно ниже: concrete calls/linehash/filepins източнойбазы. Передcode сверить sourcebyte equality; новыйcaller внеаудита требует остановки интерпретации/новогоreview. Productcallback CALLBACK_UNKNOWN, explicit audited injection CONTROLLED_TEST begin/end samePIDbinding, прочие BOUNDARY. Отсутствие markers, async близость, .use/close или ростRSS не доказывают OS caller/leak/physical release. Нет stackdump/runtimecaller strings. GuestOSmemory не hostRAM.

## Privacy и exactAPK

Typed numeric/enums/bool API; no prompt/transcript/answer/PCM/modelpath/hashcontents/URI/filelist/UUID/foreignPID/UID/rawproc/dumpsys/exceptionstack. Malicious-provider test проходит actualcollector+serializer path, не unusedsentinel. Artifact scan и source review дополняют fixture; без rawexception fallback. DebugOFF zeroqueries/clock/IO/thread проверяется actualfacade. Release толькоsafeNOOP, без collector/buffer/schema/tag/export/arming/newmemoryhooks. Проверить actualAPKclassdefs/DEX/resources/signatures/2ABI/лицензии/assets и sourcebuildbinding; unique NEWsymbols/tag закрепить exactsource inventory доbinaryreview, genericstringsabsence неoracle.

## Закреплённые additive tests

Ровно12 новых @Test, class `com.samantha.assistant.MemoryResourceProbeTest`; expected167core/227UI=215old+12new. Реализацияещёнет; это names/count доcode. Каждый suffix ниже exact; изменения требуют acceptedplanrevision. Fixture использует actualunder-testcollector/sharedadapter илиactual sharedtesthelper, boundedlatches, неhandcraftedexpectedrecord-only и не arbitrarymainobserver/producttestseam.

| Exact method suffix | CASE/oracle |
| --- | --- |
| offFacadeDoesNotReadOrStartWorker | MEM002/015:OFF zeroqueries/clock/IO/thread, release separatelyAPKaudit |
| closedSchemaRejectsInvalidMetricStates | MEM003/007:16/8/5keys/types/null/ERROR-PARTIAL-LIMIT |
| procRssReaderHonorsExactBoundsAndUnits | MEM007/008:API33/RSS16KiBsentinel/128line/decimaloverflow/denied |
| correlationRejectsCrossProcessGenerationAndStage | MEM005/006/019:refsamePIDgenstage/clock/orphan/nulltime |
| requestQueueAndRepeatedTrimRemainBounded | MEM004/012/017:16requests/queue1/samplequota-notcancelquota |
| recordsFooterAndByteBudgetsRemainTruthful | MEM004/017:64records/128footerreserve/2048/128KiB/seq/drop/truncated |
| lateBlockedSampleCannotMutateFinalSnapshot | MEM014/015/017:1000finalwait/LIMIT/lateexportimmutable/nonretention |
| diagnosticFailuresPreserveOriginalOutcomeAndDisarm | MEM014:actualsharedtesthelperfaults/originalerroridentity/no rawexception/disarm |
| privateProviderPayloadNeverEscapesClosedExport | MEM016:actualserializer malicioussource/no prompt/PCM/path/hash/stack |
| lifecycleMarkersFollowActualCloseBoundaries | MEM009/010/011:actualsharedcodepath+controlledclosingresources, no fabricatedboundary claim; originalE2E separately |
| controlledMarkersNeverImplyOsProvenance | MEM012/013:armed/offpressuremarkercodepath/oldcancelunchanged/no markerabsenceOSproof |
| processBoundariesDoNotInventSuiteRetention | MEM013/020:PIDchange/gen0/partialmissing/UNKNOWNclassification |

## Исполнение и решение

Stage1 exactspec+plan independentprecode принятие до implementation. Stage2 exactsource/manifest readiness послеfixtures/localproof разрешает ровноодин эксперимент, НЕmark_tested/accept/TESTING_PASS. Stage3 fullold215+12new exact227UI на unchangedAPI33/x86_64/google_apis/RAM4096/disk4096/UI35min/attempt1, без skip/filter/повторов. Root закрепляет workflow/model/runtime/emulator/source/test inventory доrun; runbindingactualAPIreadback послесоздания. Нет автоматического retry неясного запуска.

Stage4 finalcandidateTESTING_PASS толькоallmandatorylocal+CI/all8ACGREEN: ownexacthead/run/attempt/jobs; exact227UIXML0fail/error/skip иold215IDequality, свежие167core/16XMLexecutionproof/coverage;34exactPNG и9личныхпросмотров каждым назначеннымпроверяющим, font2 rendering/finallyrestore; old41two literalrecords/samePIDinstance доFIRST_PAUSED, strict21SUCCESS/drop0/mandatorymilestones/terminal иmemoryschema/footer/externalmanifest binding. Внешний independentparser проверяет duplicates/extras/closedtypes, chronology/samplelag/ownPIDgen/stages; не только author report. Новая memoryschema не добавляет keys вold41/21; complete является derivedproof, не recordkey.

FAILED/INCOMPLETE=BLOCKED+partialresearchonly: preserve firstfailure stack/native observation/reached-vs-NOT_REACHED, не заменять original product failure успешной диагностикой. UNKNOWNcause допустим при полноте остальныхGREENgates. Не доказаны absenceofleak/OSpressure/ASUSenergy/acoustics/TTS/гарнитура. HardwareDEFERRED. Этотплан не даёт53main/merge/delivery/closure grant.

C53CI52046695058attempt1 assertionfailureline186 и traceCANCELLED доказаны, callbackcallerUNKNOWN. Cancellation native2 source-derived, неrawinteger; nativeerror4 не доказан. СтарыеC53/C2unknownnegatives, cd621review ипервичныеraw неизменны. НовыйGREEN не исправляет историческуюнеизвестнуюпричину; выявленный resourcefix требует отдельногопринятогоконтракта RED→fix→GREEN. Одна лишь sampledRSSпослеclose не доказывает retainedVosk, OSOOM илиrunnercontamination.

## Read bindings и входы

Research `/tmp/samantha-memory-attribution-resource-research.json`, SHA256 `9f7befe9a3dcfb0be7bf691c997c8db6603a846c7227ecae4eac6d022e5ca17c` — source/API input, егоранниеproposals не переопределяют spec1.3. Ownnegative `/tmp/samantha53-v11-C-independent-failure-report-v1.json`, SHA256 `1ebd4ec60ea8c623afc8f596fa0349a8d193a964a94d90a54274ffc60f73d529`; reviewernegative `/tmp/samantha53-v11-C-independent-negative-causal-review-v1.json`, SHA256 `fe730913fa16b409a016fd37acccb5b9b13a95f10a00d18274abd94ee9f659bc` остаютсяотдельно.

Source caller audit `/tmp/samantha57-source-caller-audit-v1.json`, SHA256 `2a6638aa2f7ab1d46d9e0602791f868dc3c466143b2a713a88fadbafc80fb80b`:18 researchfilepins сверены (всеequal),16 declaration/super/directcall lines pinned, изних8controlledcall lines в4allowedtestfiles. Linehash SHA256 UTF8безLF; конкретныеcalls/filepins являются precodeinput. Никаких runtimeOSattribution утверждений.

Canonical caller input прочитан: `/tmp/samantha-memory-attribution-spec-notes.md`, SHA256 `e654923c7ed28cb4c93244e46921c2a9f7fcac2516efe8653d460d7703aae5c0`, будущий `docs/process/057/spec-notes.md`. Его8directcall line/file hashes совпадают с независимым audit выше; sourcecaller prerequisite закрыт для этой базы. Старый content review `cd62150ab50576439e962f58eff6d1a9d02a406c57a326a90702c7bbad8ef3ff` NEEDS_REVISION сохранён отдельно, не относится к исправленной версии. APK unique symbols появятся после implementation и должны быть pinned до binary review, а не до появления кода.
