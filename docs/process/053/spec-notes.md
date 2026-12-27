# Основания спецификации #53

Версия notes1.1, DRAFT PREPARATION. Автор редакции: отдельный `main_transfer_v2_writer`; исходных notes1.0 — `main_transfer_writer`. Эти заметки описывают входы спецификации; они не являются независимым принятием или отчётом PASS. Автор меняет только `docs/specs/053-main-transfer.md` и этот файл. Отдельный tester пишет план, root после принятия документов пишет readiness и исполняет разрешённый перенос.

## Исторические прочитанные инструкции и источники1.0

Точные байты инструкций прочитаны в worktree от S `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`:

| Путь | SHA-256 |
| --- | --- |
| `AGENTS.md` | `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403` |
| `agents/README.md` | `3cdeb44d26e0858dd5a40e4a029c7c874a9f80499b9cd89be602269f34fac04c` |
| `agents/technical-writer/INSTRUCTIONS.md` | `c2810dbc639803a5d8803c9908e6eec8a99bb46f69ddbdda8022d9701988a0b7` |
| `agents/technical-writer/TOOLS.md` | `33d02e439a76917336a46f92afe56767105cac9386deb00e6aabcd16c96556af` |
| `docs/spec-template.md` | `5b256cac023eb9b86cff4cc5905a36cd428936320df012796182730ea5dd308a` |

Прочитаны соответствующие будущему main ограничения `docs/specs/040-install-kit.md` и `docs/specs/045-corrective-integration.md`. Новый контракт заменяет только явно перечисленные future gates после полного программного завершения49. Исторические AC/результаты/причины и сами файлы не переписываются.

Planning v3 использован как источник проверяемых границ, а не как прежнее разрешение реального переноса:

| Сохранённый внешний источник в common Git metadata | SHA-256 |
| --- | --- |
| `process-49-artifacts/main-transfer-spec-draft-v3.md` | `3e60a11614f45b50e3c626186674d3261e52946ed6549b809aa96e777ca67bb5` |
| `process-49-artifacts/main-transfer-spec-draft-v3-notes.json` | `a4fc3ce5668596c29c588bc20c3dce2c47302be2508786418a54ca859c6292e1` |
| `process-49-artifacts/main-transfer-v3-planning-review.md` | `524f09da02fc97d1140110537ab534bd50688836f5f28e82bbcc4b65c875bbce` |

## Исторический фактический вход1.0 после завершения49

Root сохранил закрытие issue49 программно с actual API closed_at `2026-12-26T23:12:08Z`. Прочитаны closure/preservation и отдельный final review U49. Это подтверждает допустимость входа S, не новый C/H execution.

| Внешнее доказательство | SHA-256 |
| --- | --- |
| `process-49-artifacts/samantha49-U49-final-independent-postmerge-review.md` | `549824f3fa9b3a6f0796e5d7d18f35120904c0851fb00df4cf0e2e6ec5af0cc4` |
| `process-49-artifacts/U49-source-inventory.json` | `babe91a154c5fe58811ea8393df85ca190bcf313ae0d2ed45adb090c98b0c1d4` |
| `process-49-artifacts/transfer53-baseline-preservation.safe.json` | `ce8b833e48c08308bcc300089452df96c510c4c3aa0cd48f13198db909bf542f` |
| `process-53-artifacts/baseline-local.json` | `a373c7abd49964f25fb170aefb9a24b4ac93eebda796e03f543c8ad9117e8747` |
| `process-53-artifacts/baseline-permissions.safe.json` | `4b069c21e9fe1d9c3a5676799950d14b04e5d15b91fca5eb327f08084fe77c06` |
| `process-53-artifacts/samantha53-main-closing-baseline-final.safe.json` | `ccdac433c0270e896df38f72881ae03ffd96b6f8c0c9f9c6987be0e0f25c1ace` |
| `process-53-artifacts/samantha53-main-closing-baseline-final.md` | `af0ae4060b3297882080c75399a38d5d68a18a8ba561af4b0e62503bfd6ee435` |

Baseline-local observed_at `2026-12-26T23:15:51.549196+00:00`: B ancestor S, source tree `baef620351508a7677772eba5388b5698b768f33`, primary HEAD `8150b644ffc7e47911ea6de493620ff12ac66a56` на `feat/5-audio-prototype`, clean status и index tree `895b1caa49404068169bb8e36bcd54a85a3af0b5`,48 local refs и49 worktrees. Это snapshot входа. Допустимые новые task refs/metadata явно отделяются от сохранения прежних; мутации main, accepted C и H требуют новых фактических привязок.

Fresh closing baseline завершён `2026-12-26T23:20:13.430796+00:00`: actual17 PR,51 прямо прочитанная connection (all/manual/automatic), complete/count0;165 полных B..S commit messages без issue closing directives;12 protected OPEN с дочитанными events endpoints, count0. Это current observation, не обещание будущих событий или exact-C clearance. Root и исследователь выполнили fresh GitHub чтение и классификацию closing channels. Писатель прочитал переданную безопасную проекцию и закрепил архитектурное решение root. Писатель не выполнял собственный GitHub API/browser/CI запуск. Знакомые URL используются как ссылки на issue/репозиторий; исторический planning probe не выдан за свежий API audit. Final exact-C/consolidated body/merge message и pre-H mutable recheck возникают позднее и не принимаются данным baseline заранее.

Protected OPEN: аппаратные/исторические5,9,13,17,23,25,27,39,44; текущие отдельные работы51,52 и transfer53. Допустимые автоматические software closures ограничены7,11,15,19,21. У21 реальный TalkBack остаётся отдельной ручной NOT_CHECKED проверкой; closure21 не объявляет hardware PASS или принятие аппаратных AC предков. #53 не закрывается через PR keyword, а завершается root после обязательных postconditions и actual readback.

Affected closing/readback set — legacy12 PR6/8/10/12/14/16/18/20/22/24/26/28 плюс уже merged41/43/46/48/50 и будущий consolidated PR. Ручная administrative cleanup область — только legacy12. Изменение set по фактическому составу требует полного fresh audit, не игнорирования неизвестного PR.

## Историческая закреплённая проверяемость S0

U49 принят по своему run51986642650 attempt2:199 exact UI IDs,34 PNG и два literal41-key runtime record до первого PAUSED того же Activity/PID. Свежий local core167/16 XML с556covered/22missed отделён от uploaded CI XML. Первый attempt35m timeout остаётся отрицательным историческим результатом; причина замедления UNKNOWN. Разовый разрешённый повтор49 не становится retry-разрешением53.

Inventory source annotation закрепляет167 core и199 UI, D12 `8c6d493ef7b23ecca7b73c76ce0c7ece499a77ba`, contract1.2, восемь Back-атрибутов и protected build/tools/workflow/native pins. Он не является исполнением. Все test bodies/IDs и остальные runtime blobs C должны совпасть с S вне четырёх разрешённых документов. Exact source/XML equality, actual assertions и новые run C/H требуются вновь.

Девять critical raw PNG для каждого нового принимаемого UI run:

- `full-speech-memory-consent.png`
- `full-speech-local-answer-consent.png`
- `full-speech-voice-answer-consent.png`
- `full-speech-memory-playing.png`
- `full-speech-local-answer-playing.png`
- `full-speech-voice-answer-playing.png`
- `full-speech-stopped.png`
- `full-speech-cleanup-error.png`
- `full-speech-large-font-consent.png`

Root, tester и reviewer просматривают их лично; не подменяют новым названием старого изображения, коллажем или одной геометрией. Остальные25 PNG также сохраняются как полный inventory34. Native/fake TTS UI не доказывает physical routing. У large-font warning прокручивается, обе кнопки доступны, верх warning не обязан одновременно помещаться на экране.

## Историческое разделение этапов1.0 и пределы

D фиксирует отдельно принятые spec+notes+plan. Только после этого root пишет readiness как настоящий guide и первый I с parentD. C=I или разрешённый docs-only потомок. Никаких предсказанных selfSHA, future CI или обещаний H внутри принимаемого коммита. Exact hashes/receipts/first-I/C/H/PR/run сохраняются во внешнем bundle/evidence. Пять candidate AC не зависят от ещё не созданного H; три POST проверяются после него.

Readiness ограничен источником S, версией/сборкой приложения, действующей main policy и явными ограничениями. Он не заменяет свежие C/H проверки, аппаратную приёмку или kit-публикацию. Текущий старый kit12/его manifest неизменны. Пользовательский телефон, данные, installed certificate/version и реальные notes не исследуются. Новый kit0.6/процент завершения вне обязательного scope53.

После неизвестного write требуется readonly reconcile. Первый отказ сохраняется, dependent gate остаётся открытым, тесты/пороги/таймауты не ослабляются. Отдельные independent tester и reviewer принимают exact C, затем отдельный post-main результат H. Сам этот документ не вызывает authorize, accept, integrate, main_ci, merge, issue/PR closure или phone операцию.


## Новая попытка1.1: фактический источник и композиция

Источник S `a495339a805058ec903c8f073adaadcd348625b9` — фактически принятый ordinary PR56 integration merge с parents=[S0,C3], tree(S)=tree(C3)=`ea8ef4ccc1599435f5152a4fee5c0d3506636e5b`. C3 `4e9a409d87abad7e3b1484338665468616c3d735` принят по D12b/spec+plan1.2: formalacceptedrevision14, отдельныеtester/reviewer, собственный CI52039854535attempt1 все3jobsSUCCESS/215UI/0failure/error/skip. Actualdelivery/preservation independently reviewed. Issue55 вручную CLOSED completed 2026-12-27T02:30:41Z с readback. Дополнительный integrationCI/main_ci не заявлен. Первичный отрицательный postreader-v2 сохранён: ошибочное внешнее ожидание PR.base.shaH; correctedreadonly-v3 проверил baseS0 отдельно от remoteH. Merge/CI не повторялись.

Принятый source55v1.2 содержит diagnostic1.1 и три вставки FullSpeechIndependentUiTest: immediate same-onActivity assertNull после submitQuestion; existing-until15s после secondEnteredawait перед исходным assertFalse; immediate busy snapshot guard до исходного stalePositiveclick. Production semantics/timeouts/old oracles не меняются; гонка после busy snapshot не объявлена исключённой. #53 не реализует эти изменения, все такие blobs уже в принятом источнике S.

M0 `3e41fad9bf1e2cfb6ae8712fa63c01ea0c0133db` — фактический ordinary local merge с orderedparents[oldC53 `6e0320262d94653a69a936365755062d51966352`,S `a495339a805058ec903c8f073adaadcd348625b9`], clean/no push на момент proof 2026-12-27T02:31:15.029155Z. M0tree `359e6c560cbffa280326dfb9ecf7da5cacb97c6a`, sourceTree `ea8ef4ccc1599435f5152a4fee5c0d3506636e5b`; вне четырёх53docs все blobs=M0/S. OldC53 ancestry сохранён. Root выбрал эту композицию как основу D2; новая readiness/product реализация не выполнена. B `b111f7a42b141f832b80dbee7903b87de3d11d12` — freshrootread 2026-12-27T02:30:41Z; пред-H freshness проверяется заново. Drift B/S/heads или конфликт требует уточнения и принятия точного контракта до зависимого исполнения.

Новый фактический baseline1.1 получен и read-only изучен writer. Writer не выполнял собственного API scan. Root classification — вход; независимое baseline review/точноеD2precode этой записью не принимаются.

Автор read-only прочитал следующие внешние доказательства, а не только переданные статусы:

| Внешний источник | SHA-256 |
| --- | --- |
| `v11-composition-proof.json` | `c28f9d6d5f5bbfa3d599c18d06d57f1935fffc0d2dbe0bf81800e8b3a05d83ab` |
| `C3-issue55-close-readback.safe.json` | `9274aa2af4775da46ac834d575a1903b04ba08ed1d0be54f278f06a7952a98b0` |
| `C3-formal-accepted.json` | `01fc3c41b7ba5bbd779b95e3c5350521aec10c8411fff4c6e6b3b75ba5156be2` |
| `samantha55-C3-independent-actual-postdelivery-review-v1.json` | `81d35098838f73784ba5cad6ed4819a07e9912a4c2fcac5f2fa40b4a948488b3` |

Исторические C53 `6e0320262d94653a69a936365755062d51966352`/run52025477877attempt1 и C2 `9b849e047976eb40617273704eaf752ebe1982a1`/run52034799102attempt1 остаютсяFAIL. C53:UI198/199, closed.await120 false; review41PASS→test_exitFAIL/CANCELLED/Qwen0 и lateroraclesNOT_REACHED. C2:UI214/215, FullSpeechIndependentUiTest line333 assertFalse; поздние stalePositive/BUSY/ERROR/noSpeech/generation3 не достигнуты. Его realvoicePASS/old41Qwen0→1/new21seq37SUCCESS/dropped0 не принимают весьC2. Обе rootcausesUNKNOWN, staleaccessibility лишь гипотеза. Старые сырые материалы/решения/journal сохранены. Старые hardcoded53 scripts не запускаются.

## Новый baseline и доказательства до D2

Root сохраняет whitelisted timestamps/hashes свежих B/S/M0/legacyheads/полного actualaffectedset (включая consolidated54/source55PR56 и любые новые обнаруженные), три direct fully-paginated closing connections perPR, полные bodies/commitmessages/exactmergemessage/links/events/issueclassification/permissions/protection. Исторические17PR/51connections/165messages/48refs/49worktrees остаются датированными фактами1.0, не новыми clearance. Legacy12 cleanup scope не расширяется. Source55 closure/state подтверждаются фактически; неизвестные/защищённые closing targets не разрешаются автоматически.

PrimaryHEAD/branch/status/index, oldrefs/worktrees, history178/journal39, kit12/manifest, modelpins/formats и источники49/55 сохраняются. Новые task55/53 refs и processmetadata учитываются явно, без пересмотра прежнего baseline задним числом. Аппаратные#5/9/13/17/23/25/27/39/44 отложены;39OPEN/BLOCKEDrev8/UNKNOWN,44OPEN/UNKNOWN,51/52OPEN. Телефон не исследуется. Protection/visibility только freshread, не mutation.

## Новая доказательная сила source и новых запусков

Каждый новый C и H:167freshcore,215exactUI=199old+16additive,0failure/error/skip;34exactPNG и каждойролью root/tester/reviewer личный просмотр9criticalrawviews; old41 AND newclosed21. Trace обязан иметь SUCCESS/dropped0/derived parser proof complete=true (не JSON recordkey), targetPID/gen/boundhost/strictseq, mandatorysend/admission/worker/verify/factory/create/native/load/generate/productsuccessmilestones, TERMINAL послеoldtest_exit доFIRST_PAUSED, disarmfinally, closedkeys/types/budget/firstmarkerclassifier source55. Missingmandatoryproof неUNKNOWNPASS. Историческая causeUNKNOWN отдельно от успешности новых обязательных oracles. Exactsourceinventory неexecution; C/source55CI неHCI; все новогоcandidate и postH решения свои. Source55 defaultOFF/releaseNOOP/privacy/APKexclusions сохраняются и проверяются по новым байтам.

## Новая последовательность и независимость

Root выбрал и локально выполнил M0 по compositionproof, без push/readiness/product implementation. До freeze D2 root повторно проверяет сохранность композиции и freshness B/S/heads. OldD53/firstI/C53 сохраняются ancestry; все blobs C вне четырёх53docs=S55. Только эти четыреpaths: docs/specs/053-main-transfer.md, docs/process/053/spec-notes.md, docs/process/053/test-plan.md, docs/process/053/readiness.md.

D2 содержит новые spec1.1/notes1.1 и отдельно написанный testerplan1.1; точные hashes/commit/externalmanifest/reviewerreceipt снаружиD2. При смене контракта root применяет существующий invalidate_documents без удаления journalhistory. Новый exactprecode нужен до I2; I2 меняет только readiness и soleparentD2. ПокаI2 нет, сохранённый readiness1.0 — историческийguideS0, не реализация новогоguide. Текущийdraft не пишет plan/readiness и не разрешает implementation.

ПятьcandidateAC и триPOST остаются. НовыйC собственныеlocal/ownCI/tester/reviewer; ordinaryHparents[B,C]/treeC/mainH; немедленные12+полныйaffectedreadbacks доHCI; свойHfullCI/tester/reviewer; лишь затем legacy12 freshcontainedunchanged adminclose/noop; finalindependent boundedclosuregrant иactual53closure/readback. Protectedissueviolation сохраняетсяFAIL и останавливаетcleanup/postacceptance; узкаяremediation только по прежнейстрогойполитике. Hardware/history/kitlimits не ослабляются.

Следующий получатель — отдельный tester плана, затем independent reviewer baseline и exactD2. Автор не присваивает им будущий PASS. ВсеобязательныенепроверенныеAC/POST открыты. Writer не выполнял project/worktree/Git/API/journal мутаций, tests/CI/processreceipts и acceptance. Созданы только внешние draftspec+notes.


Ровно21 literal JSON record key: `v gen seq ms pid host event origin stage reason trim phase status result current submitted cancelled permissions unlocked dropped first_cancel_seq`. `complete=true` — derived parser proof полного наблюдаемого префикса, НЕ дополнительный recordkey/22е поле. SUCCESS/dropped0 и mandatory source milestones проверяются отдельно от производной полноты.


## Фактический новый baseline1.1

Свежий наблюдаемый baseline1.1 завершён 2026-12-27T02:35:35.498005Z для B/S/M0. Полный repository scan:26PR; actual affected19 — PR6/8/10/12/14/16/18/20/22/24/26/28/41/43/46/48/50/54/56. Прочитаны57 независимых all/manual/automatic connections: всеcomplete/count0. Прочитаны191 полных B..M0 commit messages без closing directives; root semantic review сверил полные Git message bytes. Только пять body directives:8→7,12→11,16→15,20→19,22→21; Depends #6 вPR8 — зависимость, не закрытие. Protected12 OPEN и их events endpointscomplete/count0;49/55CLOSED, допустимые software7/11/15/19/21 сейчасOPEN. MainB/sourceS неизменны; repositorypublic/adminpush/ordinarymergepermissionstrue/deletebranchonmergefalse. AutoCloseUNKNOWN, применяется прежняя консервативная модель assumedON. Это baseline наблюдения, не candidate/pre-H clearance. Independent baseline review и exactD2precode не выдаются автором и не предполагаются успешными.

Localbaseline observed_at 2026-12-27T02:36:38.101970Z:51refs/52worktrees, primaryHEAD8150b644ffc7e47911ea6de493620ff12ac66a56/branchfeat/5-audio-prototype/clean/index895b1caa49404068169bb8e36bcd54a85a3af0b5 сохранены. Свежие178history/12kitunchanged; delta от acceptedpost55 только refs/heads/chore/53-main-transfer для локальной композицииM0. SourceinventoryC3 SHA256541557faee9553930d60b99004b02e4f2cf15024f1326b0924f30564d6f04200 соответствует treeS, но не является новым исполнением.

Автор read-only прочитал safe baseline, rootsemanticreview, localbaseline и fulltext projection с полными191messages/PR bodies. Это чтение сохранённых доказательств, не новый API audit writer.

| Внешнее доказательство | SHA-256 |
| --- | --- |
| `v11-source-baseline.safe.json` | `e070ed1f91aff39a0473b474a86f420c8bfc633db60c736f7ced2c1487f60059` |
| `v11-source-fulltext.json` | `ebe175a3bd56a0a7484f5169e6a6c0d70cd7088dfa0a877880b841aeb1cf4f37` |
| `v11-source-semantic-review.json` | `bb470a9369a131bdabf33ca4fd4717f4a05276d66b9438c9bee56705686b4fcd` |
| `v11-baseline-local.json` | `cd3e03b4e1dda15dae338ce75ff7f205526b41ac777ac8ec4308f0c2eb05ac34` |

ExactC B..C scan, новыеcandidate receipts, PR54 body/closing links/точноеmergemessage и непосредственный свежийpreHreadback обязательны позднее. Snapshot не транзакционный; count19/rootclassification не наследуют clearance при drift/новомPR/changedbody/head. Independentbaseline report и exactD2precode остаются отдельными этапами.
