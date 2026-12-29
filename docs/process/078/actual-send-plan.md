# P78: проверка cached actual-send source guard

Версия ASP78v1.0, READY_FOR_PRECODE_REVIEW, не implementation/test_report grant.
Тестировщик unified89_tester не писал реализацию. Прочитаны tester INSTRUCTIONS/TOOLS.
Точный writer supplement commit `4a1f53bbe8b8bf8a6f58889ecdeb98b058a7d7d5`,
[actual-send-supplement.md](actual-send-supplement.md) SHA256
`24dbeb4dbdc822599d0e0fb5c676775e6e60f90312a8689da6188a5b6dd40fce`.
Этот отдельный план не меняет четыре принятых документа и старые oracles.

## Основание и наблюдаемая граница

Лично прочитан exact source integration `463625b0b5f6eb16fcf554e48f64eb24f96b606d`:
FullSpeechControls.authorized, FullSpeechCoordinator.maySend/maySendCached/poll,
AndroidSpeechDriver.speakText и FullSpeechVoiceBoundary.send.
Writer sourcebase `2e4441c4d02036410877eed3aaf0d33c3570249f` имеет те же bytes всех четырёх файлов.
Counterexample SOURCE_ONLY_NOT_EXECUTED: poll maySend151 (nativeAccess→freshAccess→additionalAccess)
→ routeMatches153 блокируется → leases false, binding callback ещё не очистил cache
→ maySendCached154→work.authorized→Controls.authorized213 без lease
→ stale accessGranted=true допускает speakText. Production native-boundary send также
заканчивает routeMatches→cachedAuthorized→speak. Новый live pure predicate должен
закрыть оба cached paths. Это не выполненный runtime RED или причинный native диагноз.

Нельзя переносить additionalAccess в cached path: прежние closures могут читать platform.
Новый cachedSourceAccess имеет defaulttrue, стоит ДО additionalAccess для сохранения
trailing lambda. Binding передаёт один worker-safe cache&&selectedlease.isValid явно в оба
именованных аргумента; main panel/Views/IO проверки остаются вне worker predicate.
Гарантия только leasefalse до последнего cachedguard → zero send; атомарность predicate
и физического enginecall при произвольной последующей preemption не заявляется.

## UVT14 / AC-05, UV-03 и UV-04

UVT14 — один групповой case с обязательными подслучаями, не новый product AC.
После независимого принятия supplement+этого плана разработчик добавляет tests,
тестировщик затем независимо проверяет exact implementation/source/raw evidence.
До принятия кода и тестов исполнения нет.

| Подслучай | Дано/событие | Строгий ожидаемый результат |
| --- | --- | --- |
| UVT14a Controls→coordinator lastcached | Real Controls/consent с synthetic source и existing controlled SpeechDriver. Первое routeMatches возвращаетtrue, удерживается именно второе/finalroute после последнего fresh maySend, не первый route перед очередным refresh. Отдельный current authority отзывается до выполнения binding revoke callback, старые host/offer/device/cache ещё прежние; release finalroute | На последнем cachedguard pure leasefalse блокирует speakText: sends0, прежний ACCESS_LOST/cleanup, никакого нового nativeAccess/platform refresh между route и guard. Не ждать polling/main clear, не отменять session другим guard ради PASS. |
| UVT14b production finalboundary | Existing FullSpeechVoiceBoundary.send с chosen synthetic voice/currentvoice/catalogpositive; route lambda held после fresh authorizedtrue; та же отозванная authority в cached predicate | После release route остаётсяtrue, cachedfalse, actual speak closure0. Это controlled function boundary, не live Android TTS/native output proof. Source audit показывает AndroidSpeechDriver.fullSpeechCachedAuthorized→Coordinator.maySendCached→Controls.authorized→newcachedguard. |
| UVT14c positive/consent controls | Fresh current source+lease, synthetic matching headset/voice, real49Controls modal, fresh positive | До consent factory/lease/send0, selection/offer не consent; positive ровноодин exact literal synthetic send. Не always-deny fixture. Old positive после clear/newsource stale0, новое чтение требует fresh consent. |
| UVT14d cancel/refusal | Cancel/Back modal и separately cachedpredicate RuntimeException, while prior guards positive | Cancel factory/send0. Новый predicate RuntimeException→false/no private log/no truefallback, sends0; source audit catch только RuntimeException, Fatal Error не подавляется. Cleanup прежний. |
| UVT14e constructor compatibility | Полный inventory FullSpeechControls callers после integration: MemoryActivity/LocalAnswerActivity default, VoiceQuestionActions trailinglambda, namedadditionalAccess callers и новый binding | Defaulttrue только новыйguard; старые closures всё ещё additionalAccess, не вызываются автоматически новым cachedpredicate. Permission/route/voice/source/consent/quarantine guards и старые assertions unchanged. Existing49/source tests остаются mandatory; callsite audit + reachable representative default behavior, без усиления пользовательских requires. |

## Исполнимость event order без новых hooks

Existing FullSpeechLossTest/controlled SpeechDriver routeMatches latch и
FullSpeechVoiceBoundary.send lambdas достаточны. Controlled barrier не более5s,
UI observation existing bounded15s, no sleep/timeoutincrease/retry/reflection/reset.
Для Controls schedule нужен явный trace порядка positivefresh→finalrouteentered→
leasefalse→release→cachedguard→send0; capture current cache=true до отзыва через
прежний consent trace и positive контроль, не reflection/private field access.

Все leases false ДО первого callback доказывается exact source chain authority sweep.
Чтобы runtime удержать binding callback без вставки production hook, допустим
ранний synthetic callback в existing registration API: он исполняется после leasefalse
и удерживает доставку последующего binding callback; worker освобождается только после
наблюдения всех issued leases false. Если только первый callback уже начал исполняться,
это честно называется «до binding callback», не «runtime пауза до любого callback».
Sourceproof закрывает порядок allfalse-before-firstcallback. Не создавать coordinator
calls из callback: только lease.isValid/сигналы controlled fixture; иначе тестировал бы reentryfault.
Не держать main лоченым в ожидании main observe/drivercleanup; latch orchestration
instrumentation/worker с finally release и bounded signals. При недостижимом расписании
зафиксировать gap/sourceonly, не объявлять runtimePASS.

Для earliest genuine RED сначала сохранить результат того же approved regression на
pre-fix source после принятия документов, без намеренно испорченного adapter/oracle.
Если исполнимый test не воспроизводит исходную source gap, не выдумывать RED; передать
точный trace и source findings интегратору до утверждения исправления.
После исправления сохранить новыйSHA/GREEN отдельно; sourcecounterexample не стирать.
В finally restore FullSpeechEnvironment/callbacks, release held worker/route/resources,
не освобождать ownership до actual cleanup, primary/suppressed failure сохранить.

## Evidence и пределы

До кода независимый reviewer принимает exact writer+plan pins; root отдельно разрешает D.
После кода AC05/UV03/04 map включает все UVT14a–e, реальные methods/XML/trace/log/
sourcecallchain одногоSHA, вместе со всеми старшими V/PR/UVT и whole78 mandatory
serial local gates/ownCI/release review. Ни этот план, ни isolatedtests не wholecandidatePASS.
Hardware/liveBrave/free-only billing/реальный TTS/ASUS/fullMVP остаются OPEN.
Нет новых native hooks/экспериментов/deps/CI/guards/reset/доступа к private user data.
На этой стадии только source/docs audit; runtime RED/GREEN NOT_EXECUTED.
