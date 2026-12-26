# Независимый план проверок #49: полное озвучивание

Версия1.0, ДО КОДА. Все исполнения ниже: **НЕ ПРОВЕРЕНО**. Роль: process-tester; AGENTS.md и agents/tester/{INSTRUCTIONS,TOOLS}.md прочитаны. Не являюсь автором проверяемой реализации. База a2af1f074fb754f64855b11f53c3e00f32666580, отдельный worktree samantha-full-speech-worktree. Запись только этого плана/метаданных, без реализации, зависимых testcode, команд сборки, API, CI, телефона или коммитов.

Контракт: [049-full-speech.md](../../specs/049-full-speech.md), final1.0 SHA256 1d42756f3005f4df8b189041b0b6b5ec35c0d65f984aa5967459eda9cb560455. [Решения](spec-notes.md) SHA2564210808237f08e438d8eb67a0b58369fab28ea1530357d4d7b99ca14fa402b6e. Normalizedspec canonicalhash fef2a55161a8f0b2ea33df3f8ff6420d19881f69745be0fbdeda781118574725. Actual doccommit/document/spec/plan bindings создаёт интегратор после freeze; собственный будущий GitSHA не встраивается. Изменение spec требует нового согласования плана, не подгонки ожиданий под код.

## Фазы и независимые оракулы

Все AC-01..08 — обязательные candidate/software. Последующий ordinary merge/postmerge — внешняя процедура ниже; hardware H-01..05 вне formalcandidateAC. CASE в метаданных являются точной картой последующей таблицы; методы automated означают запланированные проверки productionAPI/реальногоUI с синтетическим driver, не уже написанные/выполненные тесты. Manualcase может читать automatedresults, но не притворяется отдельным исполняемым тестом.

Базовый инвентарь сохранён интегратором в A49:133core/125UI имён+filehashes (источник /tmp/samantha49-legacy-source-inventory.json SHAa782b4d16c82bddb729934c3bcd0d5e891ec164fdea898ce206574c458117157). Это sourceinventory, не новый execution. Тестировщик сравнивает старые тела/assertions и реальные XML, не только totals. Если требуется механическая адаптация старых fixture/API, её обосновать отдельно без изменения oracle.

Core tests вызывают actual FullSpeechPolicy/Session. Ожидания — фиксированные строки/числа/точное равенство исходнику и явная таблица событий, не вычисление expected продалгоритмом. Clock подменяется монотонным управляемым источником; boundarytests не спят20минут. Для concurrency используются latch/barrier, независимые mainwatchdog и worker; outertestwatchdog ограничен и не заменяет проверяемыйdeadline. Один outstandingnativechunk; fakecaptures сохраняют syntheticstrings только в памяти теста. Native AndroidSpeechDriver — static review этого этапа, ни AndroidTTS, ни генерация речи не запускаются тестами.

Команды последующей проверки: `make check`, `make android-check` (включает :core:test/:core:jacocoTestCoverageVerification/lint/debug/test/release), `make ui-check` только в выделенном CI эмуляторе интегратора. Форматирование — применимый `make format` с последующимdiff/check. Тяжёлые локальные прогоны только последовательно. Negative/firstfailure сохраняется до causalfix; никакого поднятияtimeouts/измененияselectors/скрытыхskips/слепогоCIretry. Непроверяемый обязательный пункт остаётся open. Точные актуальные команды и exit/SHA фиксировать в evidence.

## Кейсы и матрица AC

- AC-01: CASE-001, CASE-002, CASE-003, CASE-004. Статус: НЕ ПРОВЕРЕНО.
- AC-02: CASE-005, CASE-006, CASE-007, CASE-008, CASE-009, CASE-010. Статус: НЕ ПРОВЕРЕНО.
- AC-03: CASE-011, CASE-012, CASE-013. Статус: НЕ ПРОВЕРЕНО.
- AC-04: CASE-014, CASE-015, CASE-016, CASE-017, CASE-018, CASE-019, CASE-020. Статус: НЕ ПРОВЕРЕНО.
- AC-05: CASE-021, CASE-022, CASE-023, CASE-024, CASE-025, CASE-026. Статус: НЕ ПРОВЕРЕНО.
- AC-06: CASE-027, CASE-028, CASE-029. Статус: НЕ ПРОВЕРЕНО.
- AC-07: CASE-030, CASE-031, CASE-032. Статус: НЕ ПРОВЕРЕНО.
- AC-08: CASE-033, CASE-034, CASE-035, CASE-036, CASE-037. Статус: НЕ ПРОВЕРЕНО.

### CASE-001 / AC-01 / TEXT01

Сценарий: Prepare ASCII/Cyrillic/newlines/leading+trailing whitespace,4000BMP note and mixed supplementary scalar text.

Ожидается: Ready; concatenation of chunks equals original UTF16 and strictUTF8 bytes, no trim/normalization; each nonempty<=512units/no split surrogate; bounded<=128.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-002 / AC-01 / TEXT02

Сценарий: Boundary511/512/513units; pair crosses proposed512edge;65535/65536/65537ASCII units; Cyrillic65536bytes exact/over and mixed multibyte belowunitscap.

Ожидается: Both UTF16 and UTF8 caps inclusive65536; oversize Rejected(TEXT_LIMIT) wholly, not prefix;512 split backs off whole pair; no native/lease. ChunkCount invariant<=128 checked for every accepted vector.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-003 / AC-01 / TEXT03

Сценарий: Empty/space/tab/newline-only,unpaired high/low surrogate anywhere including chunkedge.

Ожидается: INVALID_TEXT before native; valid surrounding whitespace retained when nonblank. No encoder replacement of malformedUTF16; no storage/text mutation.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-004 / AC-01 / TEXT04

Сценарий: Mutate caller input/list alias or attempt construct plan bypass; print plan/request/snapshot and typed rejection.

Ожидается: Immutable defensive plan/chunks; policy cannot be bypassed by public constructor; toString/errors/snapshots/IDs never reveal sentinel text or private hash.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-005 / AC-02 / SEQ01

Сценарий: One/multiple chunks; confirm twice,begin twice,done beforebegin/onStart,validstart/done; first/middle/last.

Ожидается: Only currentissued+begun+observedstart done advances once; intermediate SPEAKING opens one next handoff without native; final STOPPING then successful cleanup COMPLETED.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-006 / AC-02 / SEQ02

Сценарий: Wrong token/previous/future/duplicate IDs on initialized/started/done/fail/cancel/cleanup; callbacks from oldsession into newowner.

Ожидается: No state/index/deadline mutation and no nextspeak/release foreignlease. Unexpected current onStopped→ENGINE_ERROR; aftercancel/STOPPING no resurrection.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA; platform onStopped mapping in coordinator test. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-007 / AC-02 / TIME01

Сценарий: Fake monotonic clock init4999/5000/5001,route4999/5000/5001,chunk59999/60000/60001.

Ожидается: Boundaryequal expired with INIT_TIMEOUT/ROUTE_TIMEOUT/CHUNK_TIMEOUT; first confirm starts firstchunkclock; onStart/begin/confirm/duplicates cannot reset.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-008 / AC-02 / TIME02

Сценарий: Intermediate done starts pendingnextdeadline; holdguards/route before nextconfirm. Whole1199999/1200000/1200001 includesinit/route; whole+phase expire together.

Ожидается: Pendingnext budget starts once at precedingaccepted done. TOTAL_TIMEOUT checked first outsideSTOPPING, wins tie; no fullsuccess/unspokenprefixcompleted; lateevents fail.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-009 / AC-02 / TIME03

Сценарий: Final valid done justbeforewholelimit thencleanup4999/equal5000/+1; tick beyondwhole whileSTOPPING.

Ожидается: Separate cleanup5s allows beforeboundary success; whole no longer rewritesSTOPPING; atcleanupdeadline FAILED/CLEANUP_ERROR sticky, late cleanuptrue cannot clear.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-010 / AC-02 / CANCEL01

Сценарий: Cancel first/middle/last; afterfinaldone beforecleanup; nativefalse/throws and enginefail before/afterbegin.

Ожидается: No laterchunk aftercancel/failure; resultnotCOMPLETED. Preserve properterminal/error; successfulcompletion only exactallchunks+cleanup.

Доказательство: Core fake-clock/pure-policy independent tests; raw JUnit XML and exact candidate/source SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-011 / AC-03 / CONSENT01

Сценарий: On each of3hosts tapread then cancel/back/negative; examine untouched driverfactory/lease counter.

Ожидается: Everynewrequest dialog discloses systemengine receivesselectedtext/networkflagnotisolation/routeleakrisk; buttons Прочитать/Отмена. Beforepositive factory/init/speak/lease0, noautomatic read aftersave/search/generate.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-012 / AC-03 / CONSENT02

Сценарий: Confirm twice/doubletap/reenterdialog; source/headset/gen changes whiledialog open or beforedeferreddispatch.

Ожидается: Onefreshconsent consumed beforestart, bound exactoffer/sourcekind+generation/textsnapshot/headsetID; stale callback0native, repeatrequiresnewdialog.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-013 / AC-03 / CONSENT03

Сценарий: OwnAlertDialog takesfocus; dismisspositive with validRESUMED/focused/unlocked host, then invalidfocus/background/lock variant.

Ожидается: Own-dialogfocusloss alone doesnot revoke; postdismissfreshcheck permitsvalidstart, positive fake speakText count>0 after onStart/done controlledsequence; successfulpositive dismiss preservesexactofferidentity for this one start. Invalidhost immediatelyrejects; returningfocus never autoresumes.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-014 / AC-04 / DRIVER01

Сценарий: Oldfake onlygeneric methods; maxTextLength0/negative/smallerthanlaterchunk/exact512; drivercap changesbeforelaterhandoff.

Ожидается: Default speakTextfalse/max0/onStoppednoop retain oldbehavior. Full plan checked once afterinit beforefirsttext: anyoversize→ENGINE_LIMIT/0speak; no partialprefix. Adapterrechecks runtimecap and rejectschangedlimit without splitting/trimming.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA; native adapter static audit. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-015 / AC-04 / GUARD01

Сценарий: Existing AudioRuntimecapture/diagnostic/generic/fullspeech lease or quarantine; InferenceRuntime busy/unreleased/quarantine.

Ожидается: No fullspeechfactory/lease/queue; no foreigncleanup/release. Successful onlyownSPEECHtoken; concurrent contenders cannot bothsucceed.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-016 / AC-04 / PERM01

Сценарий: Memory/LocalAnswer wired/USB with RECORD_AUDIO/POST_NOTIFICATIONS/BT_CONNECT denied; SCO/BLE with BTgrant denied/granted; denied deviceenumeration/routeexception.

Ожидается: Textplayback needsno mic/notifications/FGS; wired/USB no artificialBTgate; selectedSCO/BLE needsBT_CONNECT with explicitrequest. No scan/pair. Unavailablefailclosed, CRUD remainsusable; legacyvoiceguards unchanged.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-017 / AC-04 / ROUTE01

Сценарий: Chooseallowedwired/USB/SCO/BLE versus speaker/earpiece/missingdevice; voicepolicybadlocale/network/notinstalled/missingfeatures/changedvoiceidentity; nativeconfigureerror.

Ожидается: Nofallback device/voice/download/networkservice; typedvoice/routeerror. Staticadapter rechecks stablevoice andcap/initialized/nonclosed/chunk/ID beforeQUEUE_FLUSH; no synthesizeToFile.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA; bounded source audit. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-018 / AC-04 / GUARD02

Сценарий: Block configureRoute/routeMatches/init/speak; revoke source/headset/focus/permissions/unlock/lease while blocked thenreleasebarrier.

Ожидается: Freshguards afterblockingreturn and beforeeachchunk; no nextspeech afterrevocation. Anyfocuslossincludingduck/device removal stops; restoredoesnotresume.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-019 / AC-04 / CLEAN01

Сценарий: stopfalse/throw afterbegin; shutdownfalse/throw; releasefalse/throw, failedunregister/restoremode/abandonfocus staticadapterpaths; positivecontrol.

Ожидается: Once perrequest each independentcleanupstep attempted despite earlierfailure; ownlease only. Beforeanyspeak stopfalse alone neednotquarantine; resourcesfailure alwaysquarantine. Nativecleanupfact separatelogicalcancel.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA; static AndroidSpeechDriver cleanup audit. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-020 / AC-04 / CLEAN02

Сценарий: Holdworker ininit/Binder/speak/stop; cancel/tick usingmain watchdog withfakeclock cleanup4999/5000; releasebarrier afterexpiry.

Ожидается: Logicalcancel promptwithoutworker; by5000FAILED/CLEANUP_ERROR and ownershipcompleteCleanup(false) stickybusy. Lateworker stillstop/shutdown/release independently; success cannot unquarantine or permitrestart.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-021 / AC-05 / MEM01

Сценарий: RealMemoryActivity selectedsingle saved4000UTF16 note and supplementarywithinbound; anothernote exists; select+consent+completeallchunks.

Ожидается: Fakeexactjoin equalsselectedtextonly; noUUID/date/othernotes/query; visiblechunkprogress and stop; repositorybytefacts unchanged. Existing4000unitvalidation untouched.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-022 / AC-05 / MEM02

Сценарий: Newexecute/search/save/delete/render/clear whileoffer/dialog/playing.

Ожидается: Previousgeneration invalidated and activefullspeech stopped; newrender not silentlymapped to oldconsent. Ownsuccessfulpositiveconsent-dismiss is excluded from source invalidation; positivecontrol actually reaches speakText>0; negative/back/delete-close invalidatespendingconsent. CRUD success independentaudiofailure.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-023 / AC-05 / LLM01

Сценарий: LocalAnswer finalDONE/LIMIT text callback followedbyterminalstatus text=null; periodic100msrender, busyfalse; previousquestiontext cached.

Ожидается: Offer usescomplete currentgenerationcachedtext, bothDONE/LIMIT enabled, LIMIT visible. Periodicrender doesnot regenerateidentity/dialog/consent. No previousgeneration/question text.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-024 / AC-05 / LLM02

Сценарий: LocalAnswer BUSYpartial/STOPPING/CANCELLED/ERROR/OVERFLOW/INVALID/empty; thennewask/install/delete/replacedoutput.

Ожидается: No readableoffer forinvalidstate; stalecompletion cannot resurrectpreviousoffer; currenteligible answerexactjoin; no tokenstream speech.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-025 / AC-05 / VOICE01

Сценарий: VoiceQuestionActions currentDictationSession/submissiongen withDONE/LIMIT and separate finalnulltextcallback.

Ожидается: Eligiblefullanswer only; originaleditedreview+explicitask preserved. Fakechunkjoin equalsanswer, notquestion/rawASR; LIMIT label preserved.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-026 / AC-05 / VOICE02

Сценарий: ReplaceDictationSession withsame-lookingtext; revoke/cancel/clear/newdictation/stop/onStop; delayedprevioussubmissionanswer/callback.

Ожидается: Sourceidentity includingactualownertoken+submissiongeneration invalidated; no oldanswer speech or replay; no bypass ofASRauthorizations.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-027 / AC-06 / LIFE01

Сценарий: Stopbutton/onStop/recreate/unlockloss/permissionloss/newheadset atinit/active/betweenchunks on3hosts; restoreenvironment.

Ожидается: Immediatelogicalstop,noadditionalchunk; no automaticrestart or restoredconsent. Stop/negative onstillvalidscreen maykeepoffer butfreshconsent mandatory; departure drops alloffers/textrefs.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-028 / AC-06 / PRIVATE01

Сценарий: Sentinelsynthetic text acrosssuccess/reject/cancel/engineexception and recreation. Inspect snapshot/request/plan tostring,savedstate/Bundle,logs,clipboard,persistentfiles,receipts/source.

Ожидается: No privatepayload/hash/UUID inmetadata/log/persistence; errorsclosedtypednoexternalmessage; terminal/cancel dropsretainedsnapshot/chunkrefs. No promiseofphysicalStringerasure; no speechfile/network hooks.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA; source/static metadata audit. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-029 / AC-06 / STATE01

Сценарий: Recordnote/model/output state beforefailedspeech,stop/cleanupquarantine and callbacklateaftercleanup.

Ожидается: No duplicate save/delete/inference or modelmutation; sameoutput/note. Staleowner cannotrelease lease or mutate newstate. Terminalfullspeech noautoresume.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-030 / AC-07 / LEGACY01

Сценарий: Compare base133core/125UI IDs and protected old testbodies/assertions vs candidate; run generictypedSaved/SearchCount old tests.

Ожидается: No weakening/deletion/skip or changedgeneric5/5/60/256guard. New tests append inventory; legacy ASRrealVosk→explicitedit→realQwen/45soracle preserved.

Доказательство: Saved baseline inventory+Gitdiff+rawsource/XML; old test bodies audit. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-031 / AC-07 / UI01

Сценарий: Capture consent/playback/errors/stop in3realUIhosts usingfakeTTS; inspectnormalandlargefont/scroll and establishedOS1styles.

Ожидается: Legacyfields/voiceconfirmation notcovered; read/stop/headset/status accessible andlabelsreadable. Preserve25oldPNGnames; add8namedfullspeechimages per artifact contract below; no intent/extras/exported/debugpersistenthook.

Доказательство: NewPNG actual images+manualview report plus UIXML. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-032 / AC-07 / DOC01

Сценарий: ReadREADME +memory/localanswer/voicequestion docs and unchanged017history.

Ожидается: Documents describeconsent,fulltext/chunks/limits/stop/3sources/systemengineboundary/networkflag/route limitations. Nohardwarecompletionorhistorical39causeclaim; no private text/logs.

Доказательство: Exact documentationdiff and independent manualcheck. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-033 / AC-08 / SOURCE01

Сценарий: Review versionfields andprotectedstorage/models/pins/Make/workflow/process/oldr2payload.

Ожидается: Only versionCode7/name0.6.0 inappbuildversiondiff; SDK/NDK/dependencies unchanged, no newprovider/service/fileaudio. Oldkit12hashes/manifest unchanged; main/primary/PR28/#39blocked/#44unknown preserved.

Доказательство: Gitdiff/pinned baseline+oldkit inventory; privacy/staticmanifest review. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-034 / AC-08 / LOCAL01

Сценарий: Integrator runs applicableformat thencheck/androidcheck on frozenexactcandidate, serialheavycommands.

Ожидается: Formattingcheckedwithoutweakenedgates; fullPython tests/ruff/mypy/docs/diff/auditpass; corebranchcoverage>=70; debug+test+release bothARM64/x86_64 pass. RetainedUPTODATE XML labelled honestly; no skips claimedPASS.

Доказательство: Actualcommandlogs/exits/coreXML/coverage +beforeafterHEADclean. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-035 / AC-08 / CI01

Сценарий: ActualfirstcandidateCIheadSHA/event/attempt/runjobs; collectrawUIXML/PNG/logs.

Ожидается: check/android/uiSUCCESS;125originalIDs plusactualNnew unique0failure/error/skip; newmeaningfulcore/UIchecks executed;2closed41keylicensedruntime snapshots beforecleanup withactualviews/phase/callback/Qwen0→1. Failedfirstresultpreserved; nosameSHAblindrerun.

Доказательство: Rawmetadata/jobs/logs/XML/hash inventory;2actualsafeJSON; screenshotmanualreport. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-036 / AC-08 / APK01

Сценарий: InspectactualcandidateAPK/version/signature/sourceandbuildproof; stablecopynewAPKoutsiderepo.

Ожидается: code7/name0.6.0/correctappId;releaseanddebug2ABIs,GGUFabsent/productiondiagnosticsabsent/privacyguards intact. Hash/size/cert recorded andsourcebound; no physicalinstall/ASUSclaim; oldkitnotrepacked.

Доказательство: Actualaapt2/apksigner/ZIP+DEXinspection and artifactSHA/buildsourceproof. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-037 / AC-08 / FINAL01

Сценарий: Testerfinal on samefrozenSHA, thenseparateindependentreviewer/codeaccept+actualCIpins.

Ожидается: All8softwareAC candidatechecked, negativeevidenceandlimitations explicit; authornotselfreviewer, rolefieldnotauth. Testerdecisionbeforelaterformalacceptance; nofuturepostmergeselfdependency.

Доказательство: SeparateexactSHA testreport/review receipts/strictmetadata bound toactualdoccommit. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

## Обязательный визуальный артефакт

Помимо25legacyPNG сохранить новые8PNG с синтетическими данными: `full-speech-memory-consent.png`, `full-speech-memory-playing.png`, `full-speech-local-answer-consent.png`, `full-speech-local-answer-playing.png`, `full-speech-voice-answer-consent.png`, `full-speech-voice-answer-playing.png`, `full-speech-stopped.png`, `full-speech-cleanup-error.png`. Это имена артефактов тестов, не новые productionIDs/API. Лично просмотреть все8 новых criticalimages; проверить строки предупреждения, выбранный headset, прогресс/Stop, отсутствие перекрытия прежних полей и review/ask. Consent screenshot не является доказательством nativecall отсутствия — требуется counteroracle. OldPNGnames сохранить; byteidentity не ожидается из-за часов/рендеринга. Отчёт явно отличает personallyviewed/inventoryonly. Реальный licensedruntimeXML/2diagnosticrecords отдельно от fakeTTSscreenshots.

## Внешняя postmerge-процедура — не candidatecase

После independentcandidateacceptance и разрешённого ordinarymerge интегратор сохраняет actualbase/head/parents/tree/targetreadback; при расхождении/unknown сначала read-only reconcile, не новыйmerge. Один новый exactpostmergeCI check/android/ui обязателен: candidateCI не переносится. Отдельно прочитать исходные133core/125UI+NnewactualXML,0failure/error/skip,25legacy+8newPNG и2closed41key runtime-records beforecleanup, exactsource/buildSHA. Сохранить main/primary/PR28, #39BLOCKED/#44UNKNOWN/hardwarepending и старыйkit/r2hashes. Журналcandidate остаётся accepted; integrationветка не main_ci/coreintegrate. Отдельные posttesterreport/independentreview и только затем issueclosure/readback. Taskwholepostscope открыт до этих фактов; CASE candidateFINAL01 не требует будущего merge для testerdecision/codeaccept.

## Аппаратное приложение

H-01..H-05 спецификации: **НЕ ПРОВЕРЕНО**, отдельно отAC. FakeTTS в реальном UI/эмуляторе доказывает softwarehandoff/state, а не физический русский голос/zero network/реальный sink/утечкудинамик/ASUS/Bluetooth/stoplatency/heat/battery/PSS/installretention. Native voice metadata не sandbox, mode/route callbacks не физическая гарантия. Ни hardwarepass, ни причиной #39/#44 новое программное прохождение не объявлять. Установка/откат телефона и модель не выполняются. Новыйcode7APK не является новымinstallkit или процедуройdowngrade.

## Отчёт и передача

Для каждогоCASE сохранить фактический testcase/fixture/manualproofpath, exit, expected/actual, sourceSHA и digest; случаи не прошедшие runtime оставлять NOTRUN, не принимать staticreview за softwareintegration. Не писать личные тексты/хеши в processreceipts; fixturedata только synthetic. Root связывает metadata с actualD49/candidate, trustedprovider/CI/reviewpins по существующимclosedAPI. Rolefield не удостоверяет личность. Независимый финальныйревьюер не является автором этого плана или реализации. При найденномdefect — minimalinput+immutablefirstRED+snapshot/точныйSHA, causalfixавтору и sameoracleGREEN; scope/contractchange возвращается на before-code review.
