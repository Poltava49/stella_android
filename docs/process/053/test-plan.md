# Независимый план проверок переноса #53

> Независимый план1.2 для нового exact D3, ещё не принятое разрешение операций. Actual source55/B/M0 установлены ниже. Свежий source baseline прочитан; он не candidate/pre-H clearance. До exact D3 precode зависимое исполнение запрещено.

## Версия и независимость

- Issue: [#53](https://github.com/Poltava49/stella_android/issues/53). План P53 1.2, независимый полный план до реализации. Ни одна проверка этим документом не выполнена.
- Тестировщик: `full_speech_v11_test_planner`, process-tester. Не автор спецификации, readiness или операций переноса. Автор редакции спецификации1.2: `main_transfer_v12_writer`; редакции1.1 — `main_transfer_v2_writer`; исходной1.0 — `main_transfer_writer`. Отдельного reviewer назначает root.
- Прочитаны actualroot docs версии1.2: `docs/specs/053-main-transfer.md` SHA256 `64e8d912b234fec5304147e7a66954c3b9cce3c24c30bf57fe5b863db1faabf5`; `docs/process/053/spec-notes.md` SHA256 `b99c854a2a6f6e821f5e0bda41a588ff8c7731ff8f949a75a6c57bb603aa9202`. Exact D3 возникает после независимого принятия spec/notes/plan; hash самого D3 внутри плана не предсказывается.
- Исторические входы1.1: S0=`f6e6d8a86ed583f6059e8b631df6e13f670d4adc`. принятый integration S55=`a495339a805058ec903c8f073adaadcd348625b9`; B=`b111f7a42b141f832b80dbee7903b87de3d11d12` фактически перечитан в02:30:41 UTC; M0=`3e41fad9bf1e2cfb6ae8712fa63c01ea0c0133db`. Это ordinary local composition с parents=[oldC53 `6e0320262d94653a69a936365755062d51966352`,S], clean/no push; вне четырёх разрешённых документов blobs=M0/S equal. Root/architect выбрал историческую композицию M0 до D2 версии1.1; это не текущая композиция D3/S57. План не выполняет merge и не разрешает dependent operations.
- Прочитаны неизменные роли в source55 worktree: AGENTS.md `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403`; tester INSTRUCTIONS `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353`; TOOLS `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f`; test-plan template `ca2cd4fd1fa53d43a5d8bc8f95cb07b2af4f96fa71f988eb929d807e6549a0c7`.
- Source55: C3 `4e9a409d87abad7e3b1484338665468616c3d735` принят formal14 по собственному CI52039854535attempt1, all3 SUCCESS/215UI; независимый postdelivery report и actual issue55 CLOSED readback являются входами. Historical v2 postreader negative и исправленный readonly v3/exactbaseS0 сохранены; не было повторного merge/CI. Это не новый C/H runtime PASS.
- Исторический датированный source baseline1.1 2026-12-27T02:34:30.411253Z..02:35:35.498005Z: A53/v11-source-baseline.safe.json SHA256 `e070ed1f91aff39a0473b474a86f420c8bfc633db60c736f7ced2c1487f60059`; raw fulltext `/tmp/v11-source-fulltext.json` SHA256 `ebe175a3bd56a0a7484f5169e6a6c0d70cd7088dfa0a877880b841aeb1cf4f37`; root semantic A53/v11-source-semantic-review.json SHA256 `bb470a9369a131bdabf33ca4fd4717f4a05276d66b9438c9bee56705686b4fcd`. Actual repository scan26 PR,19 affected=[6,8,10,12,14,16,18,20,22,24,26,28,41,43,46,48,50,54,56],57 direct complete connections/0currentrefs,191fullmessages/noissueclosings. Пять body directives только7/11/15/19/21; protected12OPEN/eventscomplete0,49/55CLOSED. Tester дополнительно сверил все57completeconnections/нулевые refs, raw19body/title hashes и191полныхmessages с actual Git objects; rootsemantic classification прочитан отдельно. Это датированный source snapshot, не фиксированный futureaffectedcount, не exactcandidate/pre-H clearance.
- Исторический local A53/v11-baseline-local.json SHA256 `cd3e03b4e1dda15dae338ce75ff7f205526b41ac777ac8ec4308f0c2eb05ac34`:02:36:38.101970Z,51refs/52worktrees, primary HEAD/branch/status/index прежние,178history/12kit сохранены, новая task53delta только M0composition. Public/admin/push/allowmergecommit=true, deletebranch=false, autoCloseUNKNOWN: conservativeON требует полного safe closing audit; protection не объявлена server-enforced. Старые17/18/48refs/49worktrees — исторические факты, не текущие counters.
- Сохранена сила исходного P53 1.0 (plan SHA256 `369142ab22d16371d702e9088d311ae37aa8d5e9e40e38d814a70ad155b3138b`),17 candidate CASE и7 POST-CASE. Старые baseline/receipts/CI — исторические входы, не свежий clearance.

## Обновление1.2: обязательный source57

Принятый integration S57=`fac6e9590eb1b6eabc8e9c6d914142980db69c98`: candidate57=`39d5aa95c59ef974f6fafd389c0c1f0932e52ff1`, D57=`9a40b27cad70e15cf1c3cb0cd012510c9b593723`, accepted revision7; собственный CI52073448486attempt1 all3SUCCESS/227UI/167core/34PNG. Source55 остаётся обязательным предком. Source57 принятие не является приёмкой нового C либо H53. Свежие B/source baseline/closingchannels закреплены ниже как наблюдение, не candidate/pre-H clearance; старые counters/hashes выше только history.

После принятого D3 первый I3soleparentD3 меняет только readiness. Затем ordinary merge S57 into I3 создаёт новый C; оба actual parents, ancestry старого C53 и S55/S57 проверяются. Вне DOC_MANIFEST из четырёх документов53 все blobs C==S57; перенос не меняет product/testcode. Конфликт вне4docs либо непредвиденныйdiff→STOP/newreview, не ручная продуктовая правка. Это правило заменяет старую композицию M0/S55 для текущего candidate, не переписывает её историю.

Source57 docs1.3 повторно используются ссылками: docs/specs/057-memory-attribution.md SHA256 `0cc2d44e4102d04b4da15c96355ca963a255e91298ef4a66aa47890256ea6499`, docs/process/057/test-plan.md `3a3dc82ee7e10bd0f056dc18b07550398b7967ce89f1b78aec1347d823677e4d`, notes `e654923c7ed28cb4c93244e46921c2a9f7fcac2516efe8653d460d7703aae5c0`. Схема не копируется и не ослабляется. Независимый source/API/reader pin: `/tmp/samantha57-memory-stream-reader-v2.py` SHA256 `b97ff7279c3fa488f6ac1c4a0b510ac9a18f031a5522b59fcaa679b4ec58bd60`; применимость actualnamespace/source проверяется для C и H отдельно, без новых инфраструктурных функций.

Свежие входы1.2 прочитаны в common `process-53-artifacts`: `v11-v12-source-baseline.safe.json` SHA256 `529a5e64a0255ce7627c8b84c34958f71c0307de92633382a0bdf857d2a3701e` —27repoPR/20actualaffected/60completeconnections0nodes/201fullmessages/protected12OPEN; `v12-remote-baseline-supplement.json` `76214878227ca75d2e47849e861bfc8d470065792624c104278a819a219e4ac0` —public/admin/push/mainB unchanged/effective rules[]/57CLOSED; `v12-baseline-local.json` `80703822c6358b2bd04f7f40179f184d027f9b3670794cc2d6dc6067201db50b` —57refs/58worktrees/178history/12kit сохранены. Independent baseline semantic review `/tmp/samantha53-v12-baseline-semantic-review.json` SHA256 `c895fe930ca82e51a8b94fde19aae1eed39639006a3fbc8ddd1b97555dbd551f` PASS текущегонаблюдения прочитан; это не exactD3precode и не новый C/pre-H clearance. Reader variable targetM0=S57 не новая фактическая M0 композиция. PR58Closes57 acceptedCLOSEDsource отдельно от OPENautomaticwhitelist7/11/15/19/21.

## Матрица проверок до исполнения

Все CASE/POST-CASE исходно НЕ ПРОВЕРЕНЫ. Ровно пять candidate AC входят в нормализованный candidate plan; POST-01..03 обязательны после H, но не candidate metadata. Будущие D3/I3/C/H, PR/runs заполняются только actual evidence, не прогнозом.

| Критерий | Нормальный сценарий и ожидаемый результат | Граница, ошибка или отмена | Команда либо ручные действия | Доказательство и среда |
| --- | --- | --- | --- | --- |
| AC-01 | CASE-001–002: отдельный development-main scope/readiness | Hardware completion, false futurePASS, kit prerequisite | manual exactdocs/PR review | Accepted S53/P53, guide, explicit limitations |
| AC-02 | CASE-003–008: acceptedS, fresh B/S/M0/full affected set/channels | Drift, forbidden target, partial connection | manual read-only providers/policy fixtures | Timestamped whitelist Git/API/body/messages/links |
| AC-03 | CASE-009–010: D3→I3→C, fourpathmanifest/Sblobs/ancestry | Extra blob/productconflict/losthead | manual Git/tree/manifest diff | Exact parents/allowedpaths/fullB..C |
| AC-04 | CASE-011–015: new exactC local/core/APK/UI/ownCI | WrongSHA, skips, missingraw, mixedattempt | make_check/android_check/ui_check плюс manual | Rawcommands/XML/34PNG/9views/runtime41 AND trace21 AND memory57 |
| AC-05 | CASE-016–017: baseline primary/history/kit/model preserved | Phone/foreigncheckout/ref/data mutation | manual comparable snapshots/hashaudit | Protected before/after whitelist |
| POST-01 | POST-CASE-001–003: ordinaryH, immediateeffects, ownHgate | CCI substituted/Hunknown/protectedclose | manual + ownH raw check/android/ui | Hparents[B,C]/tree/main/readbacks/postreports |
| POST-02 | POST-CASE-004–005: fresh perPR contained cleanup/noop | Newhead/manualcleanup early/noncontained | manual actual observations/decision review | EachlegacyPR snapshots/ancestry/readback |
| POST-03 | POST-CASE-006–007: finaldecision→closure→readback | Circularclosuregate/pending hidden | manual independentfinal + actualreadback | Exact finalreport/journal/provider/issue53state |

## Общая среда, evidence и права

Это docs-only перенос. Не добавляются product/testcode, helper, workflow/SDK/dep/model/privacy/format changes. Domain scripts/process schemas не меняются. Негативные branches проверяются parser/decision fixtures на синтетических безопасных observation либо source/policy review; не провоцировать намеренный hardwareclose, head drift, лишний run, forbiddenlink или опасный GitHub write. Если branch реально не возникла, назвать её policy review, не исполненным серверным сценарием.

`command_id` только из существующего tools/process/schema.py: `manual`, `make_check`, `process_check`, `android_check`, `ui_check`. `make_check`→make check; `android_check`→make android-check; `ui_check`→make ui-check; process_check не заменяет весь make check. Отдельный fresh `./gradlew --no-daemon :core:test --rerun-tasks` сохраняется raw argv/exit/log/time/XML как manual supplemental evidence, не новый выдуманный registry ID. Все тяжёлые local наборы выполняет root последовательно; tester сейчас ничего такого не запускает. Будущий exactcandidateCI сначала readonly discovery auto PR run; fallback dispatch только при доказанном отсутствии подходящего автоматического запуска и ясном исходе. Для H аналогично сначала discovery main push run; duplicates/mixedattempts не скрывать и не выбирать удобный GREEN. Не увеличивать budget/timeouts, не skip/shard/filter, не менять assertions/coverage. Неизвестный write→readonly reconcile, не blind repeat.

Сохраняется полный stronger acceptedS набор: exact167core/227UI source IDs как обязательный floor, исходные125 legacyUI и все acceptedS assertions;35 исходных testfiles сохраняются с только уже принятыми source55 trace/тремя v1.2 вставками и принятыми пассивными source57 hooks/markers, перенос сам их не меняет,34exactPNG names (25legacy+9fullspeech),root/tester/reviewer каждый9 personal views и два literal41 runtime record AND закрытый21-key trace. Если actualacceptedS сильнее, весь более сильный набор обязателен. Sourceinventory не равно runtime XML. Для C свежий core rerun/16XML/167exactIDs0failerrskip/executionwindow/coverage>=70% и действующие усиленные пороги; localXML не CIuploadedXML. Exact C/H run jobs должны совпадать repository/workflow/event/fullSHA/attempt и SUCCESS. Исторический timeout49 и разрешённый один recovery49 не разрешают retry53/55. Исторические C53/C2 отрицательные результаты не удаляются и не становятся новым baselinePASS.

Новые local APK C связываются с исходниками/командой/bytes/SHA/cert, APK ZIP/DEX/actual manifest: appId com.samantha.assistant, code7/name0.6.0/min33/target36/compile36, ARM64+x86_64/noGGUF, releaseunsigned честно помечен, production specific test-only diagnostic exclusions и privacy. Проверка debug cert против старых предоставленных APK не доказывает installedphone. Старый C10artifact не называют новым C/H build. H ownCI build проверяется по его actual job/log/source, не по переименованию старого APK; спецификация не требует выдумывать дополнительный localH build или новый installkit. Никакого phoneadb. Hardware и compatibility appendix49 остаются NOT_CHECKED. Новый kit и progress-report не prerequisites main; existingkit preservation обязательно. Фактически принятый integration source57 с предком source55 — обязательный вход, его pending candidate не подходит.

### CASE-001 / AC-01 / SCOPE

Сценарий: Сопоставить новый exactcontract/plan/ownerintent с future040/045 и actualclosed49.

Ожидается: Заменены только future hardware-main и legacy12administrative gates #53. Исторические AC/evidence не переписаны; main developmentsoftware, hardwareDEFERRED. #39OPEN/BLOCKEDrev8/UNKNOWN, #44OPEN/UNKNOWN остаются.

Доказательство: Exact policy diff/readiness/PR prose; запрет расширенной ретроприёмки.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-002 / AC-01 / GUIDE

Сценарий: После acceptedD3 root создаёт readiness первым I3soleparentD3; проверить S/version/build/limitations.

Ожидается: Действующий guide, без будущих PASS/selfSHA/непроверенного H/обещания physicalrouting/installretention. Новые kit/progress-report и ASUS hardware не prerequisites. Actual accepted integration source55 обязателен. I3 меняет только readiness, старый readiness1.0 до I3 остаётся историческим guide S0; никаких будущих PASS.

Доказательство: Actual I3parents/onefilediff и independent readable guide/PR review.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-003 / AC-02 / SINPUT

Сценарий: Проверить принятие/closure49 и actual accepted source55: exact candidate, его полный собственный CI, отдельные tester/reviewer acceptance и ordinary integration merge/readbacks; свежие B/S/M0 и полный affected set/head/base/draft/state/rights baseline.

Ожидается: S — реально принятый integration57 с actual orderedparents/tree==acceptedCandidate57 и acceptedS55 ancestor, не только candidate57 или чужой run. Source57 actual acceptance/readbacks проверяются отдельно от нового C/H. Fresh B/S57 закрепляются новым baseline до D3; старый M0 исторический. Текущая цепь D3→I3→ordinary mergeS57→C сохраняет старый C53 и12 legacyheads. Полный paginated repository PR scan + ancestry определяет affected set, включая historical17, consolidated54, source55PR56/source57PR58 и каждый реально затронутый PR. Не фиксировать размер17/18. Drift/missingUNKNOWN блокирует зависимый шаг.

Доказательство: Timestamped refs/whitelistAPI/closure/rootresearcher proof/read-onlylocalGit; whole49history не переписан. Прочитаны actual compositionproof SHA256 c28f9d6d5f5bbfa3d599c18d06d57f1935fffc0d2dbe0bf81800e8b3a05d83ab и issue55 closure readback SHA256 9274aa2af4775da46ac834d575a1903b04ba08ed1d0be54f278f06a7952a98b0; собственное readonly Git чтение подтвердило orderedparents M0/S55, treeS55=treeC3 и ровно4documentdiff. Это source input, не candidate53PASS.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-004 / AC-02 / CLASSIFY

Сценарий: Каждый trigger из полного фактически обнаруженного affected set и нового consolidated B..C классифицировать полным owner/repo#issue; неизвестный/externaltarget.

Ожидается: ProtectedOPEN5/9/13/17/23/25/27/39/44/51/52/53; allowedautomaticsoftwareONLY7/11/15/19/21. Existingbody8→7,12→11,16→15,20→19,22→21 допустимы только software;21realTalkBack NOT_CHECKED. #53Refs only/manualfinal; #49/#55/#57 alreadyCLOSED acceptedsoftware sources остаются отдельной классификацией; PR58 bodyCloses#57 не расширяет whitelistautomaticclosureOPEN7/11/15/19/21. Forbidden/unknownblocked.

Доказательство: Complete affected PR rows/issue states/bodies+classification; source55 issue state фактически проверяется и классифицируется отдельно; broadfixword без issue не trigger; dependencyPR6 не issueclosure.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-005 / AC-02 / CONNECTIONS

Сценарий: Все affectedPR all/manual(userLinkedOnly:true)/automatic(excludeUserLinked:true); synthetic paginationpages/errors/null/duplicates/partial/schemafail/cursorloop/countdrift.

Ожидается: Три прямых независимых connections, не subtraction; noincludeClosed. Каждая имеет filteridentity/timestamp/ownerrepo#state/totalCount/свойcursor, uniquekeys/countmatch/hasNextfalse. Overlap acrossviews допустим. Любой неполный обязательный каналblocked, no silentlydedup/[]fallback.

Доказательство: Actual fullpaginatedproviderproof + isolateddecision/parser cases; исходные51connections0 не exactCclearance.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-006 / AC-02 / MESSAGES

Сценарий: Свежие полные bodies всех фактически affected PR+consolidated, fullB..C commitmessages/exactmergeMSG/manualrefs/events; settingUNKNOWN/OFF.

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

Ожидается: Сначала readonlyreconcile, не повторять writeвслепую; missingmandatoryproofblocked; affectedsetрасширяется actualaudit, не фиксируется историческим числом12/17/18 навсегда.

Доказательство: Isolated observation→decision table, отсутствие опасных GitHub experiments; report statesUNKNOWN openly.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-009 / AC-03 / GRAPH

Сценарий: Сверить новую D3/I3/C chain, фактическую M0 composition, ancestors B/S/M0/oldC53/12heads и full B..C reviewed diff.

Ожидается: Историческая композиция M0 была выбрана до D2. Текущие D3/I3 и ordinary mergeS57 создаются только после принятого D3; их exact parents/tree/конфликты не угадываются. C содержит свежий B,S57,S55,oldC53 и12 heads; старые D53/firstI/C53 и отрицательные receipts сохранены в ancestry/журнале. I3 soleparentD3 и меняет только readiness; C — ordinary merge S57 into I3, с проверенными orderedparents/tree, вне4docs blobs==S57. Drift/conflict/losthead→STOP/new accepted composition. No force/rebase/reset/cherrypick/stacked12merges. Ordinary merge лишь возможный reviewed способ, не разрешение операции этим draft.

Доказательство: Git parents/ancestry exact40hex/payloadmanifest; currentbaseline ancestry не futureCproof.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-010 / AC-03 / BLOBS

Сценарий: Сравнить каждый Cblob с S57 и внешний DOC_MANIFEST.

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

Сценарий: Сопоставить actual227 XML unique IDs с exact acceptedS57 source inventory (215 original source55 +12 additive57); later fullspeech Stop/storage/cleanup/replay и новые recorder assertions; fontScale2 actualrender/finallyrestore.

Ожидается: Все167core/227UI acceptedS57 methods/assertions сохранены; исходные215 (199 original включая125 legacy +16 additive55) и12 additive57 не переименованы/не ослаблены; 0failure/error/skip, noearlyreturn/no sourcecount masquerade. Font2 actualbounds/scroll/actions restored finally; not fakecontextonly.

Доказательство: NewCXML/rawlogs/sourcebodycomparison; allrequiredlateroracles reached through completed exactmethods.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-014 / AC-04 / VISUALRUNTIME

Сценарий: 34 exact PNG и root/tester/reviewer каждый лично9 critical raw views на C; два literal JSON record41keys AND закрытый trace21 до FIRST_PAUSED/cleanup.

Ожидается: Consentwarning/buttons читаемы; all5state status/Stop/headset/fullbounds+nav; largefontactualscrollbothactions. Closedkeys rejectdup/extras/missing; samePIDinstance, callback1/1+PCMwipe/busyfalse, reallicensedVosk→explicitreview→Qwen0→1. Поздний RESUMED не substitute. Независимо от old41 обязателен source55 trace: ровно21 literal ключ `v gen seq ms pid host event origin stage reason trim phase status result current submitted cancelled permissions unlocked dropped first_cancel_seq` (complete НЕ record key), duplicate/missing/extra rejection, строгие types/enums/ranges/seq, targetPID/gen/boundhost. REVIEW_READY после old review_wait; один TERMINAL после old test_exit и до FIRST_PAUSED, resultSUCCESS/dropped0, derived complete=true, disarm finally. Complete — вычисленное доказательство parser/snapshot, не22й serialized key. <=64 records, <=512 UTF-8 bytes с LF каждый, total<=32768,62ordinary+reservedfirst+terminal. Обязательные SEND/ADMISSION/worker/verify/factory/create и все3 исходных create assertions/native/load/generate/product-success реально достигнуты в надлежащем порядке. First marker только samegen AFTER_REVIEW_READY BEFORE_TERMINAL (CANCEL OR effective UI_CLEAR) current=true host=boundtarget; sticky. Global/null/foreign не targeted cause. Format-valid UNKNOWN/dropped>0/нет milestones не PASS текущего gate.

Независимо от old41/21 для каждого нового C и H обязателен source57 memory JSONL по принятому57v1.3: literal16/8/5 закрытые keys, duplicate/type/status/time/ref/caps; sameactualtargetPID/gen, все mandatory lifecycle markers и samples ASR_BEGIN/ASR_CLOSED/REVIEW_READY/QWEN_LOAD_BEGIN/END/GENERATE_BEGIN/END/WORKER_CLOSED. Nullable/PARTIAL допустимы только как schema/negative fixtures57; текущий обязательный memory UNKNOWN/INCOMPLETE не PASS. Все обязательныеsamples доступны/statusOK, footercomplete/dropped0/truncatedfalse, request/time association корректна; отсутствующее/LIMIT/PARTIAL/drop/неполнота→UNKNOWN/INCOMPLETE и NOT_READY, не wholePASS. Отсутствие APP_TRIM не обязанность ошибки, но при callback егоmarker/provenance и разрешённый sample честно проверяются. Externalmanifest отдельно связывает actualownC илиownH head/run/attempt/testID/rawhash/PID/gen; device run/head/attempt не добавляются. Принимать FORMAT_VALID как достаточный productPASS нельзя. Memory finalexport может быть послеPAUSED; actual event/sample clocks проверяются отдельно, старые41/21terminal остаются доFIRST_PAUSED. CallbackcallerUNKNOWN, temporalcorrelation не OS/leak/physicalreleaseproof. Никаких RAM/timeout/retry/guard изменений для GREEN.

Доказательство: Exact34basename/hashinventory (25legacy+9fullspeech: memory-consent,local-answer-consent,voice-answer-consent,memory-playing,local-answer-playing,voice-answer-playing,stopped,cleanup-error,large-font-consent с prefix full-speech- и suffix .png),9personalobservations+stateoracles; runtime lines/PID/instance/chronology/old41 AND literal21+derived complete proof; отдельные подписанные visual observations каждой из трёх ролей, manual views supplemental.

Метод: automated; command_id: `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-015 / AC-04 / APKDECISION

Сценарий: ActualCdebug/test/release outputs/manifest/DEX/certificate/privacy+ownCI/tester/reviewer.

Ожидается: APKproof соответствует общей среде и accepted source57: old VoiceRuntimeDiagnostics/SamanthaVoiceRuntimeDiag absent productionDEX; release absent unique SamanthaVoiceAdmission tag и VoiceAdmissionTraceBuffer/Record/Snapshot/Assertions/Test, shared facade/enums allowed. AndroidTest serializer только testAPK, debug defaultOFF/no arm no trace. Generic pid/event/status/result substring absence не oracle. Source57MemoryResourceProbe: release только no-op facade, без collector/buffer/schema/tag/export/arming/new memory hooks; test-only сериализация/Log.i SamanthaMemoryProbe отсутствуют в productionAPK. Debug collector defaultOFF. Exact unique symbols/source pins из принятого57, genericstringsabsence не oracle. Старые C10/source55/C3/source57 artifacts не newC/H build. MissingAPK/sourcebinding/noGUIview/raw boundary gap→NOT_READY. Всеcandidatecasesready передявным testergrantroot receipt/mark_tested толькоsameC/D3; неH/closure/mainacceptance.

Доказательство: Actual APK hashes/bytes/ZIP/DEX/manifest/signature/rawbuildproof, independent finalCtester+separatereviewer; noauthor selfacceptance.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-016 / AC-05 / PRESERVE

Сценарий: Compare baseline primary/index/status, alloldrefs/worktrees, history39/178files+journal, kit12manifest, pins/formats before/afterC.

Ожидается: Исходныестарыеобъектыunchanged; разрешены только согласованные новые task refs/metadata/docs; source55 фактическое состояние отдельно учтено, не перезаписывает старые baseline. Kitmanifestfc515dab1b929dea03ba3d3244d0b56c9fbc90b2a3ea6dff8d0ffe4b286a1103 unchanged. Отдельные51/52branchesнеpayload, не трогать их.

Доказательство: Comparablewhitelistbaselinehashes/refs/status/indextree; explicitlyallowlistedtaskmetadata, no diff dump containingsecrets.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-017 / AC-05 / LIMITS

Сценарий: Audit actualcommandlog/providerpermissions и historicalnegativefacts.

Ожидается: No installedphone/userdata access/wipe/downgrade; no claims bytelevelphonepreservation. Все исторические negatives сохранены: #39causeUNKNOWN/#44UNKNOWN/49firsttimeout; C53 CI52025477877 closed.await120 false/causeUNKNOWN и C2 CI52034799102 line333/causeUNKNOWN. В C2 поздние stalePositive/BUSY/ERROR/noSpeech/gen3 oracles NOT_REACHED, realVoice trace SUCCESS не acceptance всего C2. Stale accessibility только гипотеза; новый GREEN не доказывает устранение исторической причины. C3 принят как candidate55, ordinary integration S55 и его отдельные delivery readbacks подтверждены; issue55 CLOSED02:30:41 UTC. Это source input, не acceptance нового C53/H. Дополнительно historicalC53v1.1 `6147361646f0f840d797d0b967cc36ff10adfe39` ownCI52046695058attempt1:214/215, assertionfailureline186/traceCANCELLED послеAPP_TRIM10; cancellation native2 source-derived, не rawinteger/nativeerror4; underlyingcaller/causeUNKNOWN. Поздние runtimeanswer/storage/session oracles того отказа NOT_REACHED. Source57GREEN не устраняет заднимчислом этот отказ; no newkit/progressscope/settingsmutation.

Доказательство: Command audit/protectedhistoryhashes/taskscope declarations; softwareASUS/hardwaredeferred clearly marked.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

## Отдельные обязательные post-main проверки

Следующие POST-CASE не включаются в candidate case metadata/пять AC. Они исполняются только после действительного H. Candidate acceptance не требует будущий H, но не означает ни одного POST PASS.

### POST-CASE-001 / POST-01

Сценарий: Послеmergeответа immediate readonly H/main/parents/tree/allaffectedPR/protectedissues/events/closingrefs.

Ожидается: parents(H)=[B,C] exactly/treeH=treeC/remotemainH. Снимки немедленно, доHCI/POST01. ActualindirectMERGED permissible/servereffect; PR28OPENне invariant; no hardwareacceptance. Unknownmergeответ→readonlyreconcile/no duplicatewrite.

Доказательство: ActualHGit/API+timestampbefore/after полного fresh affected set, включая consolidated/source55 и любые обнаруженные PR; no delayedreadback.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-002 / POST-01

Сценарий: Защищённый issueunexpectedlyCLOSED; isolatedpolicybranch/no intentionalserverfault.

Ожидается: FAIL сохранён before/after/H/cause, STOPcleanup/postacceptance. Узкийreopen толькодоступнаяоднозначная причина/полномочия root с body/labels/history/journalpreserved и freshOPENreadback. Unknown/noaccess blocker. Allowedsoftwareclosures7/11/15/19/21 отделены отprotectedclose, #53stillOPEN.

Доказательство: Actualevents/cause/remediationreadback либо honestpolicyreview; firstfailureimmutable.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-003 / POST-01

Сценарий: Discover exactHnew mainpushrun, actualbuild/core/UI/PNG/runtime/reportbindings.

Ожидается: Новый ownHrun check/android/uiSUCCESS, raw exact227 source XML0failerrskip/34exactPNG и root/tester/reviewer каждый лично9 новых raw views. Old41 AND closed21 trace SUCCESS/dropped0/derived complete/все mandatory milestones до FIRST_PAUSED с отдельной host/gen/seq привязкой, как CASE-014, включая обязательный отдельный memory16/8/5 потокsource57 с ownH внешнимmanifestbinding и полным наборомsamples/footer. Complete не22й literal key. H ownCI fresh core выполнен и честно привязан к H. Все immutableS businessoracles/finallypaths сохраняются; no CCI/treeeqsubstitute. PostH build/sourcebindings honest; localfreshCcore clearly Cexecution, не переименоватьH; еслиrootполучитfreshHlocalcore—проверитьотдельно. Separateposttester+reviewer/newformalmain_cievidence обязательны.

Доказательство: ActualHrun/logs/XML/artifacts/runtime/personallyviews и exactpostreports/independentdecision; no duplicateblinddispatch.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-004 / POST-02

Сценарий: Только acceptedPOST01 затемдлякаждого legacy12 freshhead/base/state/draft и containmentH.

Ожидается: Alreadyindirectmerged→record/noop; OPEN unchangedcontained→adminclose с consolidateddeliverylink/hardwarepending. Новыйhead/noncontained/UNKNOWN→STOPданногоPR/reconcile. EarlierafterHsnapshotнеfreshprecleanup.

Доказательство: PerPRbaseline/immediateafterH/preoperation/action/postoperation evidence+ancestry; noextraoldPRmerge/retarget/deletebranch.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-005 / POST-02

Сценарий: Послеcleanup rereadprotectedissues/полного actualaffectedset и сохранность.

Ожидается: ProtectedOPENsameclassification, #39OPEN/BLOCKEDrev8UNKNOWN/#44OPENUNKNOWN, 51/52не закрыты; special53OPENдоPOST03. Missingcleanup orreadback неPASS, administrativecloseнеindividualacceptance.

Доказательство: Actual perPRserverstates/hardwarestates/events/baselinehashes; all12 outcomesaccounted, oldrefs/worktreesretained.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-006 / POST-03

Сценарий: Независимо проверитьfinalC/H/runs/AC+POST01/02/cleanupstates/preservation и preparedfinalsummary.

Ожидается: Preparedfinalreportявноsoftwaremain/hardwaredeferred/livecompatlimits/negativehistory. Tester/reviewerможетразрешитьrootclosure53послеmandatoryfacts; closed53не prerequisite этомуразрешению, неткруговойзависимости.

Доказательство: Exactfinalreport/provider/journal/sourcebindingreview, explicitboundedclosuregrant; nofutureclaim.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

### POST-CASE-007 / POST-03

Сценарий: Послеgrantrootзакрывает53 и выполняетactualreadback, дополняетfinalevidence.

Ожидается: ActualCLOSED53/readbackпоследоступныхобязательныхpostfacts, finalmainH и PR/issue states truthful. Pending/unknownmandatoryitem остаётсяopen/blocker; nofabricatedreceipt.

Доказательство: Closurewrite/readbacksafeproof+finalevidencecompletion; testerсамнепишетGitHub/journal.

Метод: manual; command_id: `manual`. Статус: НЕ ПРОВЕРЕНО.

## Принятие и передача

До readiness/исполнения независимыйreviewer принимает exactspec1.2/notes1.2/P53 1.2 как D3, внешнийbundle/DOC_MANIFEST/пятьAC без POST в candidate metadata; actual accepted source57/S55 ancestry и свежие B/source baseline подтверждаются по новым доказательствам; exact документы/precode review ещё обязательны до I3; старый C53 сохранён. Изменение контракта/значимогоплана требует повторного принятия. План не PASS, не formalreceipt и не разрешение на transferops. Tester сейчас пишет только этотдокумент.

После фактической проверки tester создаёт новыйexactC report с каждымCASE и AC, первымnegative/limits и **явным ограниченным разрешением root записать test_reportreceipt/mark_tested только sameC/D3**, есливсеmandatorycandidategates пройдены. DefaultroleJSON не авторизуетprivilegedtransition. Independentreviewer затем принимаетsameC; root исполняет ordinaryPRmerge поactualpreHchecks. ПослеH отдельныеpostreportsreview безпереносаCexecution; окончательноеclosuregrantтолькопоPOSTfacts. Rootиспользует существующие integrate/main_ci/provider API схемы безизменений.

РеальныйRED сохраняется неизменно, causalreview→отдельныйfixSHA→актуальныеwholechecks/ownCI/GREEN; нельзя вылечитьпроверкуослаблениемtests/gates илислепымrerun. Непредвиденныйdiff/конфликт/потерянныйproof останавливаетзависимуюмутацию. Доступны независимыебезопасныечтения/разбор. Откат — только отдельныйreviewedrevertactualH/mainline1 с новымиchecks/CI/readback; этотпланнеисполняетrevert и не обещаетвосстановитьPRstates/данныетелефона.
