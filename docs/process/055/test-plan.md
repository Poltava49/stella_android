# Независимый план диагностики #55

## Версия и независимость

- Issue: [#55](https://github.com/Poltava49/stella_android/issues/55). План 1.2, точный commit/hash — внешняя передача после фиксации.
- Tester `full_speech_v11_test_planner`, не автор recorder/hooks/runtime wiring; разработчики root и android_process_developer, исходный writer voice_admission_spec_writer; редакция 1.2 main_transfer_v2_writer; reviewer main_transfer_reviewer.
- [S55](../../specs/055-voice-admission-diagnostics.md) 1.2, writer draft bytes SHA256 `ef2afe444f4db02dbe275f3f9febd6ff39d01815879c6020956e2097d3b074ad`. Новый exact D12 ещё не принят; первый D12 `351a2b2` не принят, I12 не начат; независимый exact precode нужен до I12. Исторический accepted D55 1.1 `ed69cf82c4da4a6d2a780be0f9e899dd5569b1c2` сохраняется.
- [Notes](spec-notes.md) 1.2 SHA256 `7027c242d0dafa719ce6c7660c8e207b8759b3cd0b22cb5a4d6b2f5bac4fe5db`.
- Прочитаны AGENTS.md `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403`; tester INSTRUCTIONS `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353`; TOOLS `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f`; template `ca2cd4fd1fa53d43a5d8bc8f95cb07b2af4f96fa71f988eb929d807e6549a0c7`.
- Исходные read-only evidence: causal map `/tmp/samantha55-cancellation-causal-map.md` SHA `cef779e9efacbbc1adbd409e38a5be72944eff8dd48d8967d5a202f3370e7ede`; C53 negative JSON `f6075ddc2c63b812d267167b0eecb25be55a83a9e663ad86f0309735c7010af4`; raw XML `413c1bc01c6595c16321fea7a4cc443bab240ab8a9af4684b0e3c32e66fc05cf`, raw runtime `67b45487bab80983f9e9d6ccbad81b3cb26f908d05a8aa4710bb031d49da4b73`. В clean clone внешние пути не обещаются.

## Матрица до реализации

Все CASE/AC этого нового кандидата НЕ ПРОВЕРЕНЫ; 22 CASE/7 AC. Исходные CASE-001–021 и 16 additive methods сохранены. C2 результаты не наследуются новым SHA. Source observation deficit не объявляется исполненным runtime RED; новый диагностический GREEN не означает исправление исходного UNKNOWN.

| AC | Нормальный результат | Граница, ошибка, отмена | Команда/действия | Доказательство |
| --- | --- | --- | --- | --- |
| AC-01 | CASE-001–002: сохранён исходный отказ и узкий scope | Fakefix/расширенный diff | manual source/raw review | Исторические hashes, allowlist, precode |
| AC-02 | CASE-003–008: closed21/64×512/generation/reservations | Invalid/schema/overflow/stale | ui_check contract fixtures | Independent strict parse/counters/ordering |
| AC-03 | CASE-009–012: реальные decision boundaries | Startupclear/foreignpressure/earlycreateassert | ui_check + manual source map | Typed chronological fixtures, actual hooks |
| AC-04 | CASE-013–015: debugOFF/releaseNOOP/passive/private | Reentry/error/reset/finally | ui_check + manual variant/APK audit | No callbacks/newqueries/logger/mainIO |
| AC-05 | CASE-016–017,022: old167/199/41 +16 additive tests; immediate View oracle + bounded a11y sync | Originalfailure/skip/timeout raise | make_check/android_check/ui_check | New local/ownCI/sourceXML equality |
| AC-06 | CASE-018–019: actual newrun bounded causal classification | Missingassociation/overflow/UNKNOWN | ui_check + manual raw audit | 21+41/PID/gen/host/seq/beforePAUSED |
| AC-07 | CASE-020–021: onlyapprovedscope/preservation | Main/PR54/phone/kit mutation | manual source/provider/bytes | Before/after exactcandidate/reviewer |

## Методы и среды

Existing command IDs только `manual`, `make_check`, `process_check`, `android_check`, `ui_check`; автоматические Android contract/runtime проверки — `ui_check` (make ui-check через собственный CI disposable API33 emulator). `android_check` — make android-check, `make_check` — make check; root исполняет sequential local heavy commands и fresh `./gradlew --no-daemon :core:test --rerun-tasks` с raw argv/exit/log/time/16XML как supplementary manual proof, не новый registry ID. Tester сейчас не исполняет их. Никаких skip/filter/shard/budgetraise/blindretry.

План закрепляет **16 additive @Test methods** в единственном новом `VoiceAdmissionTraceTest.kt`, без новых core tests: ожидается167core и215UI (199 исходных+16), все IDs/assertions сохраняются. Helper `VoiceAdmissionTraceAssertions.kt` без @Test; дополнительный метод/файл/count требует сверки плана до реализации, не скрытого изменения inventory. До кода author и independent reviewer получают следующие внешние expected, не копию реализации:

| Метод | Наблюдаемый внешний oracle |
| --- | --- |
| debugOffDoesNotRetainOrEmit | capture null/mark inactive/no buffer/log, исходный result не изменён |
| schemaRoundTripRejectsNonClosedRecords | Exactly21keys/types/enums/ranges/nulls; duplicate/missing/extra reject |
| recordAndGenerationBudgetsRemainBounded | Serialized line incl1LF<=512,total<=32768, worst-case fields/limits checked |
| firstPostReviewCancelSurvivesOrdinaryOverflow | 62ordinary+reservedfirst+terminal<=64, immutablefirst/dropped/UNKNOWN |
| startupAndEmptyOwnerClearAreNotFirstCancel | No false postreview marker/no poll flooding |
| snapshotIsImmutableAndFinishIsIdempotent | Detachedcopy/nonreset/oneTERMINAL/stablefirst outcome |
| rearmAndStaleGenerationCannotContaminate | Active rearm reject/noreset; disarm/rearm/lateold rejects/dropUNKNOWN |
| hostBindingAndUnknownFieldsStayHonest | Signedhost/globalnull, mismatch/unknown→UNKNOWN; nullnotfalse |
| concurrentMarksKeepBoundedOrdering | Unique monotonic seq/boundedslots/no deadlock under bounded joins |
| ownMemoryOriginsKeepExistingGuards | Controlled real App/Activity callback codepath source/level; original guards unchanged |
| admissionOutcomesDoNotCreateAuthority | Rejection/acceptance labels agree existing branches/no extra start/cancel |
| workerMilestonesSeparateVerifyAndCreate | beforeverify/duringverify/factory/create-entry/native-entry distinctions |
| firstCauseSequencesDoNotInventRootCause | Explicit pressure/auth/deadline/owner-clear contrast, incomplete→UNKNOWN |
| passiveFacadeDoesNotCallProductOrObservers | No arbitrary callbacks; existing decision/query counts unchanged, no exception to product |
| diagnosticFailureKeepsOriginalFailureAndDisarms | Serializer/report failure/finishfailure preserve exact originalerror/cleanup/disarm |
| closedSerializationKeepsPrivateSentinelsOut | Synthetic payloadsentinels absent output/toString/log, no String/Throwable facade inputs |

Author tests не заменяют independent tester source/raw/negative parser checks. Contract tests дают controlled synthetic sequence либо actual method delivery, не OS pressure/liveQwen. Fake sequence не заменяет original real runtime. Для CREATE_ASSERTION sameerror boundary source review обязателен: test harness не дублирует altered original asserts и не исполняет намеренный assertionfailure как отдельный greenoriginalmethod.

### CASE-001 / AC-01 / BASELINE

Сценарий: Сверить C53raw199/1fail и literal41 records172/632 доPAUSED636; sourcecounterposition.

Ожидается: История immutable: Qwen0/0 не доказывает невход в Engine.create;3asserts beforecounter. CauseUNKNOWN, foreigntrim неown; исходныйclosedawait120fail не nativehang proof.

Доказательство: Raw/source hashes+negative history.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-002 / AC-01 / DIFF

Сценарий: Весь S→candidate diff и source insertion map.

Ожидается: Только исходный scope1.1 и разрешённые три вставки/необходимый View import в FullSpeechIndependentUiTest.newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer. Относительно C2 все production/main/debug/release/types/recorder/helper/runtime41 файлы byte-exact; test-body diff ровно по контракту1.2. Guards/order/locks/120s/nativebudget/fixtures/core/workflow/pins/manifest unchanged; нет unrelatedfix.

Доказательство: Exact allowedpath/blobdiff и independent precodedecision.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-003 / AC-02 / SCHEMA

Сценарий: Independent serialized21schema validator и typednegative fixtures всех enum/null/range boundaries.

Ожидается: Exactly v/gen/seq/ms/pid/host/event/origin/stage/reason/trim/phase/status/result/current/submitted/cancelled/permissions/unlocked/dropped/first_cancel_seq; duplicate/missing/extra/wrongtypes/enumreject. Intbool различать; nullnotfalse. trim0..1000 толькоactualowntrim, PIDactual/hostsigned32.

Доказательство: Strict independent parser table не копирует serializer branches.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-004 / AC-02 / BYTES

Сценарий: Worst-case all21fields/enums/minmaxnumeric; serialize compact JSON+exact1LF.

Ожидается: Each<=512UTF8bytes/total<=32768. Prefix/tagoutsidebudget, no duplicateLF. Worst-case вручную независимо посчитать; invalid/overflow→UNKNOWN, никаких privateStringescape payload.

Доказательство: Exact bytecounts/linecounts включаяterminal; immutable typed snapshots+testonlyexport.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-005 / AC-02 / RESERVED

Сценарий: 0/1/61/62ordinaryevents, additionalordinaryoverflow, firstpostreviewcancel послеfullordinary, terminal.

Ожидается: Макс62ordinary+firstreserved+TERMINAL=64, firstrecord не дублирован; seqsort неphysicalslotorder. Firstcancelsticky и записан дажеприordinaryfull; droppedtruthful/terminalUNKNOWN. Еслиcancelнет reservedнеиспользуютдругие.

Доказательство: Explicit ordered records/counts/reason/firstseq assertions, no unbounded stress.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-006 / AC-02 / SNAPSHOT

Сценарий: Snapshot repeated; finish twice сразнымиresults; disarm matching/mismatching gen.

Ожидается: Detached immutable records/nonreset, snapshotcomplete prefixнеPASSбезterminal. Finishровно1terminal/stableoutcome; matchingdisarmwipe безproductcancel/resourcesrelease, stale/disarmне wipesnewgen.

Доказательство: Snapshot oldcopy неизменна послеnewmarks; terminalcount1.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-007 / AC-02 / GENERATION

Сценарий: Armactive/rearmafterdisarm/staleoldcontext/newhostbind/concurrentboundedmarks.

Ожидается: Activearmrejectnoreset; genpositive<=INTMAX безwrap, staleoldreject/noappend/currentdropUNKNOWN. Snapshotgeneration не смешивается; unique seq/timeorder, mismatchedhostUNKNOWN. Invalid/saturatedseq/gen/ms/dropinputfailclosedUNKNOWN.

Доказательство: Realpublictestcontrol paths+sourceoverflowarithmetic review; unreachable INTMAXinternalstate не fake testseam/pollbillions.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-008 / AC-02 / FIRST

Сценарий: Startupbind/constructorclear/presentclear доREVIEW_READY; repeatedemptyownerclear/postterminalcleanup.

Ожидается: Неfirstcause/no100mspoll events. REVIEW_READYпослеexistingreviewassert. First eligibility — ровно same_gen AND AFTER_REVIEW_READY AND BEFORE_TERMINAL AND (event == CANCEL OR effective_UI_CLEAR) AND current == true AND host == bound_target_host. Bound host известен до REVIEW_READY; AFTER/BEFORE — строгий seq. Effective UI_CLEAR действительно очищает текущего owner. Global APP_TRIM/host null, foreign host, current false/null и idle clear никогда не занимают reserved first slot; это ordinary chronology/UNKNOWN. Reason null/UNKNOWN не исключает иначе eligible marker, но не доказывает причину. First immutable; после terminal не переоткрывать marker, chronology alone не causal root.

Доказательство: Независимая negative table: global/idle/foreign/null vs bound effective current=true; current false/null; before review/after terminal; reason null/UNKNOWN; bound-before-review/неизвестный host. Assert exact first_cancel_seq/null, reserved marker без дублирования, sticky first при поздних cleanup/ordinary overflow; terminal UNKNOWN при потере связи/overflow. Hook не делает дополнительных queries ради current=true.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-009 / AC-03 / ORIGINS

Сценарий: App/Activity trim ниже/ровно/вышеRUNNING_LOW, lowmem; questionModefalse/true, retainedownerpresence.

Ожидается: Eventorigin/levelactual ownsource передисходнымcancelcall; unchanged threshold/actioncallcounts. Controlled callbackinvocation не выдаватьзаOSdelivery, чужойPIDнеown.

Доказательство: Realcallbackcodepath+baseline guard/sourcecount comparison and sequence records.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-010 / AC-03 / SEND

Сценарий: Матрица oldsend/start branch contexts: modal/noowner/subscriber/active/auth/submitted/quarantine/model/busygates/prompt/epoch/executor/accepted.

Ожидается: Recordedclosedreason/result совпадает existing decision; cachingbooleansбезповторныхqueries. PerformClickнеauthority; falseanswerнеaccepted. Records не вызывают новых cancels/start. Неизвестное полеnull.

Доказательство: Pointmap source+controlled branchfixtures; actual send trace на originalruntime отдельно.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-011 / AC-03 / WORKER

Сценарий: Controlled cancellation доworker/duringverify/afterverify/factory/create/load/generate/cleanup; globalowner/deadline/testshutdown sources.

Ожидается: Worker/VERIFYbegin/end/checkcancel/factoryenterexit/CREATE/handle/load/generate/terminal distinctions; nohost/tokenlabel invention. Capturedcontext перед workerqueue и сохранён вlatecalls; canceloriginfirstvssecondary различим.

Доказательство: Deterministic bounded latches/explicit eventorder + source map; no sleeps/rootcauses guessed.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-012 / AC-03 / ASSERTION

Сценарий: Original engine wrapper ENTRY до3asserts, AFTERsuccess каждого, nativebegin послеasserts; narrowcatchAssertionError.

Ожидается: Те же три assert/order/exactthrowable; onlyCREATEFAILED/reasonCREATE_ASSERTION затем throwsameerror. No swallowed/changedassert/earlyreturn. MissingAFTERнедоказательствоassertfailure; counter0не createentryfalse.

Доказательство: Exactoriginalbodydiff/readassertASTtext; contrast synthetic classifiedtrace vs actual recordederror, no productfixclaim.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-013 / AC-04 / NOOP

Сценарий: Debugbeforearm/afterdisarm/release facade calls, off path exceptions/accesscounts.

Ожидается: DefaultOFF и releasecapture null/marknoop безclock/buffer/logger/activation; facade typedAPI не String/Throwable/Object observer. No IO/workqueue/productcalls/locksfromrecorder; no callback/reentry.

Доказательство: Debugoffruntimecounts+source releasebinaryreview; не подменять release proof debugoff.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-014 / AC-04 / FAILURE

Сценарий: Serializer/report/finish failure вruntimeinnerfinally, originalbodyfailure/earlysetupfailure; recorderrors/invalidinputs.

Ожидается: Originalproductresult/exception остаётсяпервым; hooksnonthrow, outerfinallydisarm always; originalcleanup/finally intact. Failureexport/host/order даётdiagnosticUNKNOWN, не syntheticPASS. ArbitraryOOM immunity не обещать.

Доказательство: Faultfixture testonlyhelper+sourcefinallyaudit; no new arbitraryobserver API.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-015 / AC-04 / PRIVACYAPK

Сценарий: Actualdebug/test/releaseZIP/DEX/variant/source; syntheticsentinels acrossoutputs.

Ожидается: Releaseнет uniqueSamanthaVoiceAdmission tag/VoiceAdmissionTraceBuffer/Record/Snapshot/Assertions/Test; capture/markfacade/sharedenums допустимы. Не требоватьgeneric21keystringsabsence. Main/debugproductionнетserializer/logger; testAPKownlogger; old2VoiceRuntime diagnosticmarkers absentproduction.

Доказательство: Actualapksigner/aapt/DEX/ZIP/sourceproof and closedpayloadaudit; noheapwipetrustclaim.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-016 / AC-05 / ORIGINALS

Сценарий: Сравнить S167core/199UI methods/bodies/assertions/timeouts/old41keys соsourcecandidate.

Ожидается: Exactly167core/215UI incl16namednewtests. Исходные199 IDs/assertions сохраняются; к исключениям1.1 tracecalls/narrowcatchsameerror/finallytrace добавляются только immediate assertNull в той же mainturn, existing-until15s перед исходным assertFalse и assertTrue(llm.snapshot().busy) непосредственно до original stalePositive.performClick в том же исходном onActivity по CASE-022. Все прочие original test bodies/35legacy files unchanged, остальные методы FullSpeechIndependentUiTest byte-exactC2.45sreview/120sawait/300sJUnit/32tokens неизменны; old41records unchanged.

Доказательство: Fullsourceinventory/methoddiff/allowedtraceexceptions; newcountpinnedbeforecode.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-017 / AC-05 / EXECUTION

Сценарий: Freshlocalmakecheck/androidcheck/core--reruntasks, owncandidatefullCI.

Ожидается: Новый exact SHA после acceptedD12/I12 проходит заново все mandatory local commands/fresh core и собственный полный CI check/android/ui. Exact167coreXML16files/0failerrskip/coverage>=70%+existingstrongerrules; UI215exactsourceIDs0failerrskip.34PNGallnames/лично9actualrawviews+statebounds/font2restore, runtime41 fulloriginaloracles incllateranswer/storage. CASE-022 main assertion/a11ywait/immediatebusyguard/laterstalePositive/BUSY/ERROR/noSpeech/generation3 реально достигнуты. Старые C2local/PASSruntime и images не заменяют новые доказательства. Originalfailure blocksacceptance even if trace informative.

Доказательство: RawsameSHAcommands/jobs/XML/PNG/runtime; make_check/android_check supplementarymandatory, localXMLnotCIXML.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-018 / AC-06 / ACTUALTRACE

Сценарий: Originalrealruntime arm/bindhost/review/click/workerfinish trace innerfinally aftertest_exit beforeFIRSTPAUSED; outerdisarm.

Ожидается: ActualPID/gen/hostmatch,targetseqordered,exact21schema+budget/oneTERMINAL/completeanddroppedtruthful. Prefixcomplete notfinalPASS. Original2literal41keysrecords preserved separately, licensedVosk→explicitreview→Qwen mustmeetoriginalasserts.

Доказательство: Newownrun/logprimary/strictparser/recordslinechronology, no resumedlaterrecordsubstitution.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-019 / AC-06 / CLASSIFY

Сценарий: Pressure/auth/answerfalse/verifycancel/deadline/createassert fixtures и новыйactualtrace; incomplete/overflow/stale/nohost.

Ожидается: Наблюдаемыйпуть typedclassified либо explicitUNKNOWN сreached/notreached. Firstobservedmarker не definitivecausalroot underconcurrency. НевоспроизведениеC53 не historicalfix; repeatedoldFAIL остаетсяNOT_READY.

Доказательство: Independent fulltrace+sourcecausalmap/strictdecisionreport, completeFAILtrace не productPASS.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-020 / AC-07 / PRESERVE

Сценарий: BeforeaftermainB/integrationS/PR54/legacy/hardware/51/52/history178/kit12/primary/worktrees.

Ожидается: Onlytask55allowedpaths/refs/metadata; nohiddenmain/53acceptance/phone/settings. Kit unchanged, #39rev8UNKNOWN/#44UNKNOWN deferred; rootfreshpermissionsactual404 public notold403.

Доказательство: Timestampedrootprovider+readonlylocal/hashes/command audit; oldnegativespreserved.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-021 / AC-07 / FINAL

Сценарий: Все7candidateAC реальны; separateindependenttester/reviewer samecandidateSHA/specplan.

Ожидается: Нетformalreceipt/marktested покаmandatorygatesfailed/pending. Integrationfuturereadbacks вне7AC; finalPASS может разрешитьroot толькоcandidate testreceipt/marktested exactSHA, неmain/closure безdeliveryreadback.

Доказательство: Finaldecisionmatrix/evidencehashes/provider/explicitboundedgrant; no selfauthoracceptance.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-022 / AC-05 / PANELSYNC12

Сценарий: В том же существующем методе выполнить исходный trusted submitQuestion("Different second question"); немедленно в той же a.onActivity main-turn проверить assertNull(findViewById<android.view.View>(R.id.full_speech_consent_panel)). Затем исходный secondEntered.await(5s), existing until15000ms на !device.hasObject(тот же selector), исходный assertFalse; затем assertTrue(llm.snapshot().busy) в том же исходном a.onActivity непосредственно ДО неизменного stalePositive.performClick; все последующие исходные oracles.

Ожидается: Три разных наблюдения: View отсутствует сразу после production Ask body без yield/wait; OS accessibility отражает отсутствие в пределах уже существующего bounded until; busy snapshot непосредственно перед stale click равен true. Оставшаяся main View → немедленный FAIL, даже если позже исчезнет. A11y panel не исчезла за existing15s → FAIL. Новый assertNull не заменять visibility/последующим polling. Если a11y sync15s пережил исходный secondengine await10s и busy уже false/ERROR — честный FAIL. Не ждать нового BUSY/не восстанавливать worker/не удерживать дополнительными locks и не менять сроки. Busy snapshot и click не атомарны, race между ними не считается исключённой. Guard — моментальное наблюдение непосредственно перед командой, не atomicity proof. Исходный assertFalse, stalePositive.performClick, BUSY/unreadable/factories0/chunksEmpty, ERROR/unreadable/noSpeech и generation3 exact singleton chunk/factory1 реально исполняются без изменения. На отказе все later oracles NOT_REACHED, acceptance blocked. Нет sleep/retry/catchassert/earlyreturn/filter/skip/timeout raise/helper changes. Нельзя утверждать, что stale-cache доказан или cause C2 исправлена.

Доказательство: Read diff C2→I12 (только три вставки, блок onActivity expanded и optional View import); точный source order/noearlyreturn/alloriginalasserts. Новый full215 source/XML PASS + primary method log; old failure XML/log immutable. Case negative boundaries проверяются независимым source/decision review, не небезопасной подменой продукта или дополнительным @Test. При новом failed assertNull/until/busyguard/laterassert сохранить фактический stack/первыйerror/NOT_REACHED; дальнейший fix требует causal review/нового scope. На C2 новые assertNull/busyguard не исполнялись; их RED/GREEN задним числом не заявляется.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

## Source map обязательных входов без новых запросов

SamanthaApplication callbacks: фактический level/callsite, globalhostnull; labelдо oldcancelcalls. VoiceInputActivity: ужевычисленные lock/permissiondecisions, cancelAndClear caller enum, retained/currentrelation; maincallbackhost ephemeralInt, не Activityref. VoiceQuestionActions: cachedowner/subscriber/active/submitted/authorization/model/gate decisions, sendreturnresult и эффективныйclear; не логировать каждыйemptyclear/poll. LocalLlmCoordinator: ужеexistingepoch/job/cancelled/current/terminal status, verify begin/end/checkcancel, factory/create/handle/load/generate, callerorigin cancel; не запрашивать заново store/native илиpermission. DictationCoordinator: observed cancelentry/ownerrelation; не делать context authority. Testwrapper: CREATEENTER перед3asserts, AFTERmarkers после каждого, narrowFAILEDrerethrowsame, NATIVE_CREATEBEGIN передnativecall. Asynccontext captured на постановке, не recapture новогоarm вlateworker. Каждая source вставка проверяется на сохранение прежнего числа/порядка продуктовых действий, без изменения locks/deadline/guards.

## После принятия кандидата: отдельные delivery readbacks

Не включаются в candidate metadata7AC и не создаютfuturedependency: root перед ordinarymerge сверяетactualtargetS/head/rights/closingeffects; actualintegration parents[S,C55]/treeC55/remoteintegration и protectedstates/history/kit/primary/worktrees подтверждаются отдельным independentreadbackreview. Unknownwrite→readonlyreconcile/no duplicate. ДополнительныйfullpostCI не выдумывается, наличие auto integrationworkflow проверяетсяфактически; не называтьdelivery main_ci/formalmainintegrate. Issueclosure только послеactualdeliveryreadbackreview. FailedC53/mainPR54 не становитсяпринимаемым, #53 требуетновойотдельнойспецификациипослеactualC55/integration.

## Исторический C2 и новые доказательства 1.2

C2 `9b849e047976eb40617273704eaf752ebe1982a1`, CI52034799102 attempt1: exact215 IDs,214PASS/1FAIL/0error/skip. Отказ FullSpeechIndependentUiTest.newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer line333: внешний UiDevice.hasObject ещё обнаружил panel после genuine submit/secondEntered. Причина UNKNOWN; actualmainViewprobe не было. Поздние stalePositive/BUSY/ERROR/noSpeech/generation3 не достигнуты. XML SHA `f4f1ffb515b8f1fbf275f8da225cda95084d102c09c0a72a93cb9199213330cd`; failed-method log `cf489f653e3a6278df4363846a4fc8a6034e98b66b49a2824579edf2e85a2a9d`. Independent failure report `/tmp/samantha55-C2-independent-failure-report-v1.json` SHA `e68d4007bc2c120e727a70594d4873b72f0b7ad6b0e7d509f6eb30fe80f5dbd6`.

Отдельный realruntime C2 PASS/old41 lines219,287/new21 37records/SUCCESS/drop0 доPAUSED329 не принимает C2 и не объясняет ни C53, ни C2 failure. Исторические причины UNKNOWN. Новый candidate не наследует этот PASS. D12 сначала содержит только три документа1.2; exact independent precode до I12. Старый21CASE plan не разрешает реализацию1.2. Новый I12 без прежних mandatory gates не принимается. Scripts/inventory schema pins должны обновиться на acceptedD12 до аудита, не ослабляя oracle; старые scripts/raw сохраняются.

## Принятие, RED и ограничения

До кода reviewer принимаетexactS55/этотплан. Отсутствие oldobserver — документированныйsourcecounterexample, не inventedactualRED; newcontracttests GREEN не доказывают исправление productUNKNOWN. Реальный C53failure immutable. Еслиновыйrunсноваfailed, сохранитьпервыйerror/всеlaterNOT_REACHED; новогоcausefixне делать вдиагностическомscope безacceptedAC/plan. Не ослаблятьguard/pressure/privacy/120s/oracle, не retryдогREEN.

План не исполняетprocessreceipts/journal/API/build/CI/phone, testerнеавторunder-testcode. НепроверенныйmandatorysoftwareAC блокируетPASS; диагностическийUNKNOWN допустим как честная классификация только при сохранённых исходных успешных productoracles и достаточномactualevidence. HardwareASUS/physicalrouting/systemTTSnetwork/installretention/realTalkBack/API36/cancelledgesture/IMEbackrace остаютсяNOT_CHECKED, не новыйскрытыйgate55. Отчётfinal содержит все7AC/22CASE,methods/sourcecounts; baseline167core/199originalUI сохранён, exactprotectedsetrootprovider закрепляетсяпоактуальнымданным.
