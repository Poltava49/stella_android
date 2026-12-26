# Независимый план проверок переноса #53

## Версия и независимость

- Issue: [#53](https://github.com/Poltava49/stella_android/issues/53). План P53 1.0; полный commit/hash выдаётся внешней передачей после фиксации, без self-reference.
- Тестировщик: `full_speech_v11_test_planner`, process-tester. Не автор проверяемого readiness/исполнения переноса. Независимый reviewer назначается root до зависимых операций.
- Точная спецификация: [053-main-transfer.md](../../specs/053-main-transfer.md), S53 1.0, commit `eae5835bc44b7a7493f8820769d15d83ae3b35d2`, SHA256 `b9e9aef82f2dbe69f5dbbc306b572102af1c10909fe4ba829af114ac38e47b9a`.
- [Notes](spec-notes.md): тот же S53, SHA256 `486d2b2d1fc8b2d11bdb87a9b93a6ba18497a51b37b0ef6ee1e781ea7f85b0a5`.
- Worktree `samantha-main-transfer-test-worktree`, branch `test/53-main-transfer`; исходный S=`f6e6d8a86ed583f6059e8b631df6e13f670d4adc`, B=`b111f7a42b141f832b80dbee7903b87de3d11d12`. HEAD перед планом exact S53, sole parent S, clean.
- Прочитаны AGENTS.md `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403`; tester INSTRUCTIONS `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353`; TOOLS `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f`; канонические test-plan/handoff templates и общие правила ролей.
- Прочитан внешний A53 closing baseline JSON SHA `ccdac433c0270e896df38f72881ae03ffd96b6f8c0c9f9c6987be0e0f25c1ace`, human `af0ae4060b3297882080c75399a38d5d68a18a8ba561af4b0e62503bfd6ee435`, permissions snapshot23:21:37.637997. Это root/researcher API evidence, не новый API вызов tester и не exact-C/pre-H clearance.

## Матрица проверок до исполнения

Все CASE/POST-CASE исходно НЕ ПРОВЕРЕНЫ. Ровно пять candidate AC входят в нормализованный candidate plan; POST-01..03 обязательны после H, но не candidate metadata. Будущие D/I/C/H, PR/runs заполняются только actual evidence, не прогнозом.

| Критерий | Нормальный сценарий и ожидаемый результат | Граница, ошибка или отмена | Команда либо ручные действия | Доказательство и среда |
| --- | --- | --- | --- | --- |
| AC-01 | CASE-001–002: отдельный development-main scope/readiness | Hardware completion, false futurePASS, kit prerequisite | manual exactdocs/PR review | Accepted S53/P53, guide, explicit limitations |
| AC-02 | CASE-003–008: acceptedS, fresh refs/17affected/channels | Drift, forbidden target, partial connection | manual read-only providers/policy fixtures | Timestamped whitelist Git/API/body/messages/links |
| AC-03 | CASE-009–010: D→I→C, fourpathmanifest/Sblobs/ancestry | Extra blob/productconflict/losthead | manual Git/tree/manifest diff | Exact parents/allowedpaths/fullB..C |
| AC-04 | CASE-011–015: new exactC local/core/APK/UI/ownCI | WrongSHA, skips, missingraw, mixedattempt | make_check/android_check/ui_check плюс manual | Rawcommands/XML/34PNG/9views/runtime41 |
| AC-05 | CASE-016–017: baseline primary/history/kit/model preserved | Phone/foreigncheckout/ref/data mutation | manual comparable snapshots/hashaudit | Protected before/after whitelist |
| POST-01 | POST-CASE-001–003: ordinaryH, immediateeffects, ownHgate | CCI substituted/Hunknown/protectedclose | manual + ownH raw check/android/ui | Hparents[B,C]/tree/main/readbacks/postreports |
| POST-02 | POST-CASE-004–005: fresh perPR contained cleanup/noop | Newhead/manualcleanup early/noncontained | manual actual observations/decision review | EachlegacyPR snapshots/ancestry/readback |
| POST-03 | POST-CASE-006–007: finaldecision→closure→readback | Circularclosuregate/pending hidden | manual independentfinal + actualreadback | Exact finalreport/journal/provider/issue53state |

## Общая среда, evidence и права

Это docs-only перенос. Не добавляются product/testcode, helper, workflow/SDK/dep/model/privacy/format changes. Domain scripts/process schemas не меняются. Негативные branches проверяются parser/decision fixtures на синтетических безопасных observation либо source/policy review; не провоцировать намеренный hardwareclose, head drift, лишний run, forbiddenlink или опасный GitHub write. Если branch реально не возникла, назвать её policy review, не исполненным серверным сценарием.

`command_id` только из существующего tools/process/schema.py: `manual`, `make_check`, `process_check`, `android_check`, `ui_check`. `make_check`→make check; `android_check`→make android-check; `ui_check`→make ui-check; process_check не заменяет весь make check. Отдельный fresh `./gradlew --no-daemon :core:test --rerun-tasks` сохраняется raw argv/exit/log/time/XML как manual supplemental evidence, не новый выдуманный registry ID. Все тяжёлые local наборы выполняет root последовательно; tester сейчас ничего такого не запускает. Будущий exactcandidateCI сначала readonly discovery auto PR run; fallback dispatch только при доказанном отсутствии подходящего автоматического запуска и ясном исходе. Для H аналогично сначала discovery main push run; duplicates/mixedattempts не скрывать и не выбирать удобный GREEN. Не увеличивать budget/timeouts, не skip/shard/filter, не менять assertions/coverage. Неизвестный write→readonly reconcile, не blind repeat.

Сохраняется полный stronger acceptedS набор:167core/199UI, исходные35testfiles/125legacyUI и все49assertions,34exactPNG names (25legacy+9fullspeech),9personalviews и два literal41 runtime record. Если actualacceptedS сильнее, весь более сильный набор обязателен. Sourceinventory не равно runtime XML. Для C свежий core rerun/16XML/167exactIDs0failerrskip/executionwindow/coverage>=70% и действующие усиленные пороги; localXML не CIuploadedXML. Exact C/H run jobs должны совпадать repository/workflow/event/fullSHA/attempt и SUCCESS. S49timeout и разрешённый один recovery49 не разрешают retry53.

Новые local APK C связываются с исходниками/командой/bytes/SHA/cert, APK ZIP/DEX/actual manifest: appId com.samantha.assistant, code7/name0.6.0/min33/target36/compile36, ARM64+x86_64/noGGUF, releaseunsigned честно помечен, production specific test-only diagnostic exclusions и privacy. Проверка debug cert против старых предоставленных APK не доказывает installedphone. Старый C10artifact не называют новым C/H build. H ownCI build проверяется по его actual job/log/source, не по переименованию старого APK; спецификация не требует выдумывать дополнительный localH build или новый installkit. Никакого phoneadb. Hardware и compatibility appendix49 остаются NOT_CHECKED. Kit/#55/progress-report не prerequisites main; existingkit preservation обязательно.

### CASE-001 / AC-01 / SCOPE

Сценарий: Сопоставить новый exactcontract/plan/ownerintent с future040/045 и actualclosed49.

Ожидается: Заменены только future hardware-main и legacy12administrative gates #53. Исторические AC/evidence не переписаны; main developmentsoftware, hardwareDEFERRED. #39OPEN/BLOCKEDrev8/UNKNOWN, #44OPEN/UNKNOWN остаются.

Доказательство: Exact policy diff/readiness/PR prose; запрет расширенной ретроприёмки.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-002 / AC-01 / GUIDE

Сценарий: После acceptedD root создаёт readiness первым IsoleparentD; проверить S/version/build/limitations.

Ожидается: Действующий guide, без будущих PASS/selfSHA/непроверенного H/обещания physicalrouting/installretention. Новый kit/отчёт55/ASUS не prerequisites.

Доказательство: Actual Iparents/onefilediff и independent readable guide/PR review.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-003 / AC-02 / SINPUT

Сценарий: Проверить U49parents/tree/C10acceptance и отдельный postmerge run/reports/actualclosed49; свежие B/S/head/base/draft/state/rights baseline.

Ожидается: SactualU49, не C10run;49closuresoftware confirmed. BancestorS; all12legacyheads pinned;17affectedexisting+futureconsolidated, discoveredadditional тоже audit. Drift/missingUNKNOWN блокирует зависимый шаг.

Доказательство: Timestamped refs/whitelistAPI/closure/rootresearcher proof/read-onlylocalGit; whole49history не переписан.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-004 / AC-02 / CLASSIFY

Сценарий: Каждый trigger из17PR и новогоconsolidatedB..C классифицировать полным owner/repo#issue; неизвестный/externaltarget.

Ожидается: ProtectedOPEN5/9/13/17/23/25/27/39/44/51/52/53; allowedautomaticsoftwareONLY7/11/15/19/21. Existingbody8→7,12→11,16→15,20→19,22→21 допустимы только software;21realTalkBack NOT_CHECKED. #53Refs only/manualfinal; #49closedunchanged. Forbidden/unknownblocked.

Доказательство: Complete17PR rows/issue states/bodies+classification; broadfixword без issue не trigger; dependencyPR6 не issueclosure.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-005 / AC-02 / CONNECTIONS

Сценарий: Все affectedPR all/manual(userLinkedOnly:true)/automatic(excludeUserLinked:true); synthetic paginationpages/errors/null/duplicates/partial/schemafail/cursorloop/countdrift.

Ожидается: Три прямых независимых connections, не subtraction; noincludeClosed. Каждая имеет filteridentity/timestamp/ownerrepo#state/totalCount/свойcursor, uniquekeys/countmatch/hasNextfalse. Overlap acrossviews допустим. Любой неполный обязательный каналblocked, no silentlydedup/[]fallback.

Доказательство: Actual fullpaginatedproviderproof + isolateddecision/parser cases; исходные51connections0 не exactCclearance.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-006 / AC-02 / MESSAGES

Сценарий: Свежие полные17affectedPR bodies+consolidated, fullB..C commitmessages/exactmergeMSG/manualrefs/events; settingUNKNOWN/OFF.

Ожидается: Current0connections не closedhistory, не commit/directivesproof. Консервативная assumedON разрешена без forcedbrowser/OFF только allchannelscomplete/safe; knownOFF не отменяетscan. ExactmergeMSG и title/Refs53 без forbiddenclose.

Доказательство: Fullread bytehashes/scanner semantic review/complete issueclassification; unknownexternal/missingbody/missingmsgblocked, не усечённый historysnippet.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-007 / AC-02 / PREH

Сценарий: Непосредственно до H reread B/C/head/base, mutablebodies/links/issueevents/permissions/protection/exactmergeMSG.

Ожидается: Snapshot не транзакционный, drift→STOP/newreconcile до write. Publicrepo protections404unconfigured, oldprivate403history; no server-enforcedPASS/settingmutation. No H yet candidatePASS может быть, однако финальная freshness обязателен отдельный gate.

Доказательство: Timestamped preHsnapshot/diff againstacceptedC/closingreport + actual writepreconditions; review only сейчас, no Hoperation.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-008 / AC-02 / UNKNOWN

Сценарий: Синтетические responses writeunknown/timeout/failedread/changedbody/addedPR.

Ожидается: Сначала readonlyreconcile, не повторять writeвслепую; missingmandatoryproofblocked; affectedsetрасширяется actualaudit, не фиксируется лишь12 или17 навсегда.

Доказательство: Isolated observation→decision table, отсутствие опасных GitHub experiments; report statesUNKNOWN openly.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-009 / AC-03 / GRAPH

Сценарий: Сверить D/I/C chain, ancestorsB/S/12heads и fullB..C reviewed diff.

Ожидается: BancestorS как pinnedcontract; newBnonancestor/conflict/losthead→STOP/newacceptedspeccomposition, не произвольный ordinarymerge. IsoleparentD и толькоreadiness. C=I/docs-onlyalloweddescendant, noforce/rebase/reset/cherrypick/stacked12merges.

Доказательство: Git parents/ancestry exact40hex/payloadmanifest; currentbaseline ancestry не futureCproof.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-010 / AC-03 / BLOBS

Сценарий: Сравнить каждый Cblob с S и внешний DOC_MANIFEST.

Ожидается: Различаются ровно разрешённые четыреpath specs053/specnotes053/testplan053/readiness053; app/core/tools/assets/pins/formats/workflow/testbodies unchanged. Extra/docoutside/productdiff→FAIL.

Доказательство: Full tree/blobhash comparison+allowedpath exacthashes, fullB..C diff review, product51/52 отсутствует вpayload.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-011 / AC-04 / LOCAL

Сценарий: ExactC sequentialmakecheck/androidcheck/freshcore--rerun-tasks.

Ожидается: Actualexit0/rawlogs, fresh core167uniquesourceIDs XML0failerrskip/timewindow/16XML+coverage; noUPTODATEfreshclaim. Branch>=70%/strongerexistingrules, no selectivefilters.

Доказательство: Raw Cbindings/logs/archivedfreshXML/counterXML; make_check evidence обязателен отдельно.

Метод: automated; command_id: `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-012 / AC-04 / RUN

Сценарий: Discover ownexactCautoPRrun/attempt+all3jobs/raw; ifabsent clearoutcome acceptedfallback only.

Ожидается: Один принимаемый ownCrun check/android/uiSUCCESS samefullSHA/event/attempt. Missing/pending/fail/mixedattempt/wrongSHA/duplicateunknown NOT_READY, no inheritedS49.

Доказательство: Actual run/jobs/logs/artifactbindings, discoveryintent/readback; raw make_check output и audit/coverage evidence привязаны к C.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-013 / AC-04 / RAWUI

Сценарий: Сопоставить actual199XMLuniqueIDs с preservedsource199; laterfullspeechStop/storage/cleanup/replay; fontScale2 actualrender/finallyrestore.

Ожидается: Все167/199originalmethods/assertions сохранены; 0failure/error/skip, noearlyreturn/no sourcecount masquerade. Font2 actualbounds/scroll/actions restored finally; not fakecontextonly.

Доказательство: NewCXML/rawlogs/sourcebodycomparison; allrequiredlateroracles reached through completed exactmethods.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-014 / AC-04 / VISUALRUNTIME

Сценарий: 34exactPNG и лично9criticalrawviews;2literalJSONrecord41keys до FIRSTPAUSED/cleanup.

Ожидается: Consentwarning/buttons читаемы; all5state status/Stop/headset/fullbounds+nav; largefontactualscrollbothactions. Closedkeys rejectdup/extras/missing; samePIDinstance, callback1/1+PCMwipe/busyfalse, reallicensedVosk→explicitreview→Qwen0→1. ПозднийRESUMED не substitute.

Доказательство: Exact34basename/hashinventory,9personalobservations+stateoracles; runtime lines/PID/instance/chronology/literalkeys; manualviews supplemental.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-015 / AC-04 / APKDECISION

Сценарий: ActualCdebug/test/release outputs/manifest/DEX/certificate/privacy+ownCI/tester/reviewer.

Ожидается: APKproof соответствуетобщейсреде; старыйC10не newC. MissingAPK/sourcebinding/noGUIview/raw boundary gap→NOT_READY. Всеcandidatecasesready передявным testergrantroot receipt/mark_tested толькоsameC/D; неH/closure/mainacceptance.

Доказательство: Actual APK hashes/bytes/ZIP/DEX/manifest/signature/rawbuildproof, independent finalCtester+separatereviewer; noauthor selfacceptance.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-016 / AC-05 / PRESERVE

Сценарий: Compare baseline primary/index/status, alloldrefs/worktrees, history39/178files+journal, kit12manifest, pins/formats before/afterC.

Ожидается: Исходныестарыеобъектыunchanged; разрешены толькоtask53newrefs/metadata/docs. Kitmanifestfc515dab1b929dea03ba3d3244d0b56c9fbc90b2a3ea6dff8d0ffe4b286a1103 unchanged. Отдельные51/52branchesнеpayload, не трогать их.

Доказательство: Comparablewhitelistbaselinehashes/refs/status/indextree; explicitlyallowlistedtaskmetadata, no diff dump containingsecrets.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-017 / AC-05 / LIMITS

Сценарий: Audit actualcommandlog/providerpermissions и historicalnegativefacts.

Ожидается: No installedphone/userdata access/wipe/downgrade; no claims bytelevelphonepreservation. #39causeUNKNOWN/#44UNKNOWN/49firsttimeoutnegative сохранены; no newkit/progressscope/settingsmutation.

Доказательство: Command audit/protectedhistoryhashes/taskscope declarations; softwareASUS/hardwaredeferred clearly marked.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

## Отдельные обязательные post-main проверки

Следующие POST-CASE не включаются в candidate case metadata/пять AC. Они исполняются только после действительного H. Candidate acceptance не требует будущий H, но не означает ни одного POST PASS.

### POST-CASE-001 / POST-01

Сценарий: Послеmergeответа immediate readonly H/main/parents/tree/allaffectedPR/protectedissues/events/closingrefs.

Ожидается: parents(H)=[B,C] exactly/treeH=treeC/remotemainH. Снимки немедленно, доHCI/POST01. ActualindirectMERGED permissible/servereffect; PR28OPENне invariant; no hardwareacceptance. Unknownmergeответ→readonlyreconcile/no duplicatewrite.

Доказательство: ActualHGit/API+timestampbefore/after17plusconsolidated/anynewaffected; no delayedreadback.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-002 / POST-01

Сценарий: Защищённый issueunexpectedlyCLOSED; isolatedpolicybranch/no intentionalserverfault.

Ожидается: FAIL сохранён before/after/H/cause, STOPcleanup/postacceptance. Узкийreopen толькодоступнаяоднозначная причина/полномочия root с body/labels/history/journalpreserved и freshOPENreadback. Unknown/noaccess blocker. Allowedsoftwareclosures7/11/15/19/21 отделены отprotectedclose, #53stillOPEN.

Доказательство: Actualevents/cause/remediationreadback либо honestpolicyreview; firstfailureimmutable.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-003 / POST-01

Сценарий: Discover exactHnew mainpushrun, actualbuild/core/UI/PNG/runtime/reportbindings.

Ожидается: Новый ownHrun check/android/uiSUCCESS, rawexact199XML0failerrskip/34PNG/9personalviews/41keys beforePAUSED. Все immutableS businessoracles/finallypaths сохраняются; no CCI/treeeqsubstitute. PostH build/sourcebindings honest; localfreshCcore clearly Cexecution, не переименоватьH; еслиrootполучитfreshHlocalcore—проверитьотдельно. Separateposttester+reviewer/newformalmain_cievidence обязательны.

Доказательство: ActualHrun/logs/XML/artifacts/runtime/personallyviews и exactpostreports/independentdecision; no duplicateblinddispatch.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-004 / POST-02

Сценарий: Только acceptedPOST01 затемдлякаждого legacy12 freshhead/base/state/draft и containmentH.

Ожидается: Alreadyindirectmerged→record/noop; OPEN unchangedcontained→adminclose с consolidateddeliverylink/hardwarepending. Новыйhead/noncontained/UNKNOWN→STOPданногоPR/reconcile. EarlierafterHsnapshotнеfreshprecleanup.

Доказательство: PerPRbaseline/immediateafterH/preoperation/action/postoperation evidence+ancestry; noextraoldPRmerge/retarget/deletebranch.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-005 / POST-02

Сценарий: Послеcleanup rereadprotectedissues/17affectedset и сохранность.

Ожидается: ProtectedOPENsameclassification, #39OPEN/BLOCKEDrev8UNKNOWN/#44OPENUNKNOWN, 51/52не закрыты; special53OPENдоPOST03. Missingcleanup orreadback неPASS, administrativecloseнеindividualacceptance.

Доказательство: Actual perPRserverstates/hardwarestates/events/baselinehashes; all12 outcomesaccounted, oldrefs/worktreesretained.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-006 / POST-03

Сценарий: Независимо проверитьfinalC/H/runs/AC+POST01/02/cleanupstates/preservation и preparedfinalsummary.

Ожидается: Preparedfinalreportявноsoftwaremain/hardwaredeferred/livecompatlimits/negativehistory. Tester/reviewerможетразрешитьrootclosure53послеmandatoryfacts; closed53не prerequisite этомуразрешению, неткруговойзависимости.

Доказательство: Exactfinalreport/provider/journal/sourcebindingreview, explicitboundedclosuregrant; nofutureclaim.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-007 / POST-03

Сценарий: Послеgrantrootзакрывает53 и выполняетactualreadback, дополняетfinalevidence.

Ожидается: ActualCLOSED53/readbackпоследоступныхобязательныхpostfacts, finalmainH и PR/issue states truthful. Pending/unknownmandatoryitem остаётсяopen/blocker; nofabricatedreceipt.

Доказательство: Closurewrite/readbacksafeproof+finalevidencecompletion; testerсамнепишетGitHub/journal.

Метод: manual; command_id: `manual`; отдельные raw ui_check/android_check/make_check доказательства привязываются к соответствующему SHA. Статус: НЕ ПРОВЕРЕНО.

## Принятие и передача

До readiness/исполнения независимыйreviewer принимаетexactS53/P53, внешнийbundle/DOC_MANIFEST/пятьAC безPOSTвcandidate metadata. Изменение контракта/значимогоплана требует повторного принятия. План не PASS, не formalreceipt и не разрешение на transferops. Tester сейчас пишет только этотдокумент.

После фактической проверки tester создаёт новыйexactC report с каждымCASE и AC, первымnegative/limits и **явным ограниченным разрешением root записать test_reportreceipt/mark_tested только sameC/D**, есливсеmandatorycandidategates пройдены. DefaultroleJSON не авторизуетprivilegedtransition. Independentreviewer затем принимаетsameC; root исполняет ordinaryPRmerge поactualpreHchecks. ПослеH отдельныеpostreportsreview безпереносаCexecution; окончательноеclosuregrantтолькопоPOSTfacts. Rootиспользует существующие integrate/main_ci/provider API схемы безизменений.

РеальныйRED сохраняется неизменно, causalreview→отдельныйfixSHA→актуальныеwholechecks/ownCI/GREEN; нельзя вылечитьпроверкуослаблениемtests/gates илислепымrerun. Непредвиденныйdiff/конфликт/потерянныйproof останавливаетзависимуюмутацию. Доступны независимыебезопасныечтения/разбор. Откат — только отдельныйreviewedrevertactualH/mainline1 с новымиchecks/CI/readback; этотпланнеисполняетrevert и не обещаетвосстановитьPRstates/данныетелефона.
