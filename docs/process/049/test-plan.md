# Независимый план проверок #49: полное озвучивание

Версия1.2, ДО НОВЫХ ИСПРАВЛЕНИЙ. Все исполнения ниже: **НЕ ПРОВЕРЕНО**. Роль: process-tester; агент full_speech_v11_test_planner. AGENTS.md, agents/tester/INSTRUCTIONS.md и TOOLS.md, templates/test-plan.md и handoff.md прочитаны. Не являюсь автором проверяемой реализации. Исходный неуспешный K7 `e093f357f2671b1ebb41ba462e3225ab280fb0bc`; frozen writer S12 `23017b4a8bc020bdadf5406119063b765c8c6e0e`, parent DocFix `09e0e3e3c732c91fcfea1eefbf1bc5e54501efc7`; отдельный worktree samantha-full-speech-spec-v12-test-worktree, ветка docs/49-consent-v1-2-checks. На этом этапе изменяется только план; внешние normalized metadata создаёт root; тестовый и продуктовый код, build, CI, GitHub/API, устройство и формальный журнал не изменяются.

Контракт: [049-full-speech.md](../../specs/049-full-speech.md), frozen1.2 SHA256 `16858c4d3112321088e1b22ffbe5325bd897e6e7ed4dd3495984c02421042021` на S12. [Решения](spec-notes.md) SHA256 `e87a24224366e53904b013725887f8c528b41cf29a93525be8ec6e2b684bdcc6` на S12. Normalizedspec canonicalhash `7b305b6bf679836ab0f91397a5ae6ffd50203bd1f29b80faf77928c58836d447`. Actual final documentcommit/plan bindings создаёт интегратор после локального коммита плана; собственный будущий GitSHA не встраивается. Изменение spec требует нового согласования плана, не подгонки ожиданий под код.

Исторические1.0 документы D49 `709aefbf6ce23e8a5661be401021629e3549a3a8`, их принятие и все отрицательные K5/K6 результаты сохраняются. Это не PASS реализации1.1. Независимо подтверждённые три K6 трассы доказывают конкретный ранний `focus=false` отказ single-frame-after-dismiss, не невозможность всех Dialog и не причины всех остальных отказов. UI architecture revised отдельно до нового кода; восемь AC и37 бизнес-ожиданий сохранены.

## Исторический RED K7 и область1.2

D11 `efe30ec4207fe4a20f1c287d5ea13f5ec992e1d7` — принятие документов1.1 до кода, не PASS K7. Actual CI51951984285 attempt1: check/android SUCCESS, UI FAILURE; exact189 исходных ID,185PASS/4FAIL/0error/skip, old125PASS. Независимый актуальный failureaudit-v2 SHA256 `006752623abdb120fa3f84e4d9703ee8bebf82c1ff62694f1f61194bd9b97363` и raw сохраняются внешне. API33 warning application opt-in disabled → host destruction → downstream onActivity NPE в ordinaryBack, newAsk и voiceOwner methods. Selector failure — первая Memory fixture после настоящего output setSelection; callback/value trace не доказывает конкретную callback delivery или вторую Voice fixture. Source advisory не является новым precode acceptance.

Все прежние37 business oracles остаются. Поздние проверки в четырёх упавших методах имеют NOT_REACHED: normal secondBack/Local+Voice ветки ordinaryBack, Memory stale-positive после успешного selector revoke/Voice selector ветка, cachedAsk/trusted submitQuestion→BUSY/ERROR→freshgeneration3 и Voice positive LIMIT/bindSessionreplacement/stale-positive. Их заново исполняют на исправленном exactcandidate, не объявляют пройденными по source review. Три обычных consent и largefont PNG читаемы; пять state PNG K7 не показывают нижний status. CASE031 evidenceFAIL и CASE032 docsFAIL K7 сохраняются; DocFix отдельно не переписывает результат K7. Изменения1.2: точное manifest-policy исключение, synchronous OUTPUT selector domain update, M08–M09 и усиление visual evidence. До принятия точного плана/review код запрещён.

## Фазы и независимые оракулы

Все AC-01..08 — обязательные candidate/software. Последующий ordinary merge/postmerge — внешняя процедура ниже; hardware H-01..05 вне formalcandidateAC. CASE в метаданных являются точной картой последующей таблицы; методы automated означают запланированные проверки productionAPI/реальногоUI с синтетическим driver, не уже написанные/выполненные тесты. Manualcase может читать automatedresults, но не притворяется отдельным исполняемым тестом.

Базовый инвентарь сохранён интегратором в A49:133core/125UI имён+filehashes (источник /tmp/samantha49-legacy-source-inventory.json SHAa782b4d16c82bddb729934c3bcd0d5e891ec164fdea898ce206574c458117157). Это sourceinventory, не новый execution. Тестировщик сравнивает старые тела/assertions и реальные XML, не только totals. Если требуется механическая адаптация старых fixture/API, её обосновать отдельно без изменения oracle.

Core tests вызывают actual FullSpeechPolicy/Session. Ожидания — фиксированные строки/числа/точное равенство исходнику и явная таблица событий, не вычисление expected продалгоритмом. Clock подменяется монотонным управляемым источником; boundarytests не спят20минут. Для concurrency используются latch/barrier, независимые mainwatchdog и worker; outertestwatchdog ограничен и не заменяет проверяемыйdeadline. Один outstandingnativechunk; fakecaptures сохраняют syntheticstrings только в памяти теста. Native AndroidSpeechDriver — static review этого этапа, ни AndroidTTS, ни генерация речи не запускаются тестами.

Команды последующей проверки: `make check`, `make android-check` (включает :core:test/:core:jacocoTestCoverageVerification/lint/debug/test/release), `make ui-check` только в выделенном CI эмуляторе интегратора. Форматирование — применимый `make format` с последующимdiff/check. Тяжёлые локальные прогоны только последовательно. Для нового exactcandidate интегратор отдельно один раз выполняет `./gradlew --no-daemon :core:test --rerun-tasks`, сохраняет actual command/exit/sourceSHA и fresh local XML:167 исходных+фактически добавленные новые ID,0failure/error/skip, exact source/XML equality. Старые133core неизменны. Это fresh localcore proof, не XML из CI; CI android исполняет свою suite отдельно и не загружает core XML. Retained UP-TO-DATE output не выдаётся за freshexecution, workflow/upload не меняются. Negative/firstfailure сохраняется до causalfix; никакого поднятияtimeouts, произвольной замены selectors радиGREEN, скрытыхskips или слепогоCIretry. Только новые49 consent fixtures после принятия плана могут заменить android.R.id.button1/2 пятью стабильными panel R.id; старые35 testfiles/133core/125UI тела и ожидания остаются byte-for-byte неизменными. Непроверяемый обязательный пункт остаётся open. Точные актуальные команды и exit/SHA фиксировать в evidence.

## Модальность1.2: подслучаи CASE013 до кода

Все подслучаи mandatory software на API33, если явно не вынесены в приложение совместимости. Данные synthetic; production UI/coordinator, fake TTS и bounded event/latch ожидания. Никаких sleep/focus-wait/retry для успешного positive. Подслучаи добавляют наблюдения, не заменяют37 CASE или их прежние бизнес-ожидания.

| Подслучай | Действия | Ожидается и доказательство |
| --- | --- | --- |
| M01: одно окно и detach | До панели сохранить Activity/Window/os1_root и directchildren scroll/navigation, их index/LayoutParams и modelstate. Показать панель. | Те же Activity/Window/root; нет второго Window согласия, фон detached, видима только modal subtree. Сохранённые USER Button.performClick/ACTION_CLICK без эффекта; source/inference/storage/navigation/native counters неизменны. Закрытие возвращает те же актуальные objects/index/LayoutParams. Actual UI/tree/identity и counters, не только source review. |
| M02: системный ввод/a11y | До detach взять системный AccessibilityNodeInfo кнопки/поля. При панели вызвать cached node ACTION_CLICK/ACTION_SET_TEXT; отправить реальные key/Tab/DPAD/IME delivery и touch по прежним координатам. | OS-delivered действия stale/false/no-effect, фон не редактируется и не выполняет команд; focus не уходит на фон, доступно только содержимое панели. Direct same-process EditText.setText/View.performAccessibilityAction bypassOS не выдавать за USERdelivery. Pane title/heading/обычные Button проверены деревом. Реальный TalkBack отдельно NOTCHECKED. |
| M03: touch/кнопки | Нажатие вне элементов; завершение одной touch sequence при закрытии; doublepositive и stale positive после cancel/revoke. | Outside tap не закрывает/не подтверждает. Нет click-through на фон и второй команды/start. До positive native/factory/lease0, negative не очищает чужого owner. Счётчики и actual delivered UI events. |
| M04: Back/lifecycle | Ordinary systemBack при панели; positive/negative/revoke/pause/stop/destroy, затем ordinaryBack со скрытой панелью. | Видимая панель отменена/native0 без ухода со страницы; callback снят на каждом close path; скрытая панель не перехватывает обычную навигацию. RuntimeAPI33+source audit native OnBackInvokedCallback/PRIORITY_OVERLAY и точной manifest policy1.2 из M08; одних трёх host flags недостаточно. Реальную гонку ещё видимой IME этим не объявлять проверенной. |
| M05: обновления и восстановление | Во время панели разрешённый modelcallback меняет model-owned enabled/text/visibility; настоящий trusted source/generation update через общий production API отдельно отзывает panel. | Current modelstate после close не откатывается, stale source/offer/consent/focus не восстанавливаются. Снимаются только modal-owned overrides. Source update действительно выполнен, не заменён вызовом clear. Фоновые controls не найдутся findViewById при detach: ссылки для USER negative берутся заранее. |
| M06: размер и прокрутка | Фактический render малого viewport с fontScale=2.0, предупреждением и обеими кнопками, scroll к каждому действию; keyboard/DPAD ограничены панелью. До изменения сохранить исходные fontscale/config, вернуть их в finally даже при отказе; только одноразовый CI emulator. | Warning и обе кнопки доступны, bounds/click подтверждают отсутствие fixed-height clipping/двойного insets. OS1 style и readablelabels проверены лично в9 новых обязательныхPNG (8critical+1largefont); imageinventory отдельно от personallyviewed. Сохранить дополнительный full-speech-large-font-consent.png; итоговый состав34PNG. Точная конфигурация/восстановление тестовой среды записаны; нельзя ограничиться созданием context без фактического render и нельзя повлиять на legacy125/2runtime-records. |
| M07: focus/очистка | Фактическое внешнее окно забирает windowfocus при панели; вернутьfocus. Pause/stop/destroy/recreate и отозванные cached callbacks отдельно. | Любой реальный focus=false немедленно отзывает panel/consent; после возврата никакого автоstart. Старый callback/positive не получает native/lease. Source audit подтверждает снятие consent/source/backgroundroot/View/LayoutParams refs и Back callback; recreatedhost не наследует их. Actualfocus trace/counters, не вызов callback, выданный за OSfocus. |
| M08: Back policy/nonhosts | Static source/merged APK application=true; Memory/LocalAnswer/VoiceInput=true; Home/Main/Settings/AssistEntry=false. На API33 выполнить ordinaryBack панели всех3 hosts и функциональные nonhost/NoDisplay subcases ниже. | API33 native dispatcher реально отменяет только панель, host RESUMED, native0; после close обычная навигация сохранена. Nonhost false не объявлять legacy opt-out на33. Actual UI/lifecycle/backstack и source/merged flags33–36 раздельно. |
| M09: trusted OUTPUT selector | На каждом3host удержать full_speech_headsets до detach. Для обоих setSelection overloads отдельно выполнить different valid/idempotent/placeholder/out-of-range/init/reentrant cases ниже; cached USER block отдельно. | Same-main-turn domain/revoke, no layout/reattach/poll wait. Different output отзывает panel; stale positive0/native/lease. Idempotent sameposition/listener duplicates не потребляют новое согласие. Init/reentrancy/invalid failclosed; freshpositive exacttext реально работает. |

### M08: реальные normal Back и NoDisplay outcomes

- Home открыть явным ACTION_MAIN+CATEGORY_LAUNCHER, NEW_TASK/CLEAR_TASK на одноразовом CI emulator; подтвердить actual taskroot/RESUMED. Actual Back уводит launcher-root task в background/appUIgone без consent/audio. На API33 не требовать DESTROYED: Android12+ root launcher Back по умолчанию backgrounds task. Следующий явный launcher entry показывает безопасную Home, без нового speech/consent. Не подменять такой запуск ActivityScenario.launch(class) с другим intent/backstack. Не выводить жёсткую гарантию сохранения Java identity после OS memory pressure.
- Из реальной Home обычным UI открыть Settings, затем Main diagnostics. Back из Main возвращает прежнюю Settings, следующий Back — Home; отдельно Home→Settings→Back→Home. Подтвердить ожидаемый resumed component/stack и отсутствие full-speech callback/panel/driver/lease/audio. После DESTROYED не обращаться через scenario.onActivity: наблюдать lifecycle monitor/актуальный UI. Это нормальная навигация, не fallback в продукте.
- AssistEntry с Theme.NoDisplay не является видимым Back-target. Lifecycle monitor подтверждает реальное создание и synchronous completion до RESUMED, отсутствие живого gateway. Valid explicit ACTION_ASSIST при actual unlocked/noaudio создаёт свежий Home→stoppedVoice stack; Back нажимается на видимой Voice и возвращает Home. Unsupported/null action завершает gateway без Voice/панели/новой команды и без pollution прежнего backstack. Сохранить чистые internal intents/privatefiles/audioownership. Не нажимать Back на невидимом AssistEntry и не засчитывать просто manifest false как proof completion. Новые fixtures не меняют assistant role/keyguard; prerequisite actual unlocked должен быть доказан на одноразовом emulator, отсутствие обязательного proof не даёт skip/PASS. Старые Assist/Shell tests неизменны.

Источники normalBack: [Android task/backstack](https://developer.android.com/guide/components/activities/tasks-and-back-stack), [native Back migration](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture), actual Home/Main/Settings/AssistEntry/UiStyle и прежние ShellUiTest/AssistUiTest. API33 outcomes не переносятся как runtime36 PASS.

### M09: synchronous domain и точное output binding

Для MemoryActivity, LocalAnswerActivity, VoiceQuestionActions/VoiceInputActivity отдельно: capture реального full_speech_headsets до detach; выбрать initial valid OUTPUT и открыть панель. Сначала cached performClick/ACTION_CLICK не открывает окно, не бросает exception/не уводит Activity, source/output/native0 неизменны. Далее каждый overload setSelection(position) и setSelection(position, animate) с другой valid позицией вызвать через onActivity: в том же main turn проверить actual widget position, актуальный OUTPUT binding и panelgone; затем cached positive →0 factory/native/lease. Не ждать notification/layout/reattach для успешного revoke, не отражать private clear/domain. Fresh valid selection→новый consent→exactjoin1 показывает, что trusted API не просто блокирован. Для каждого overload нужен отдельный воспроизводимый start/offer, не зависимость от первого уже отозванного panel.

Sameposition и duplicate listener проходят общий production path idempotently: новое согласие не потребляется и output/state не дрейфует; currentpositive ещё действительно читает exactsource один раз. Placeholder0 и отрицательный/за adaptercount out-of-range: guarded main-thread call не бросает, invalid output недоступен для consent/native, прежний positive stale0; не применять invalid position к android input selector. Initial adapter/super construction и repeated adapter restore не бросают, не выбирают случайный output и не создают panel/native. Reentrant select/close/reattach/listener доставка не откатывает новый output к старому, не восстанавливает consent и не дублирует domain change/start. Проверять public actual selection + последующий реальный output binding/counters; source review проверяет общий domain path и отсутствие раздельных недоставленных notification как единственного revoke. Нельзя вводить ForTests/export/Intent/debug seam или ослабить USER guard.

voice_devices — legacy capture INPUT. Cached USER guard при панели обязателен. Programmatic input-only update не заменяет output-change oracle, не объявляется доказательством output revoke или tested PASS и не требует нового ASR listener/консервативного invalidate в49. Реальные ASR owner/source/access/lifecycle updates отзывают прежними путями. M09 изменяет ровно OUTPUT full_speech_headsets на всех3hosts.

Общие production trusted paths: MemoryActivity.refreshNotes() → прежний execute(memory_count), обычный Search/onStart используют его же; LocalAnswerActivity.submitQuestion(text) → прежнее Ask body со всеми canStart/subscription/source-clear/coordinator guards; Voice existingbindSession/sourcecallbacks. Вызов только main thread через ActivityScenario.onActivity. USER guards стоят на listener boundary, а не внутри trusted paths/revoke. Программные selector/device updates, изменяющие selectedheadset, отзывают consent; их не игнорируют под UIblock. Нет нового ForTests/Intent/export/debug обхода. Сам sourcechange тест не ослабляется предположением, что USER button должен оставаться доступен при модальности.

Новые fixture selectors: full_speech_consent_panel/title/warning/confirm/cancel. Только новые49 author/independentfixtures после принятия документов меняют android button1/2. Cached background read/Ask/Search/selector refs для assertions берутся ДО панели; null при detached findViewById не заменяет старую meaningful проверку. Сохраняются exact textjoin, genuinepositive, native0 negatives и прежние timeout/assertion oracles. Новое количество testmethods фиксируется sourceinventory и actualXML, а не заранее объявляется выполненным.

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

Сценарий: Для каждого из3hosts открыть production same-Activity/same-Window consent panel, проверить warning/кнопки и cancel/negative/ordinary Back; проверить отсутствие автоматического чтения по save/search/generate.

Ожидается: Каждый новый запрос требует отдельной панели с прежним предупреждением: системный движок получает выбранный текст, network flag не изоляция, возможен route leak; Прочитать/Отмена и пять panel R.id. До positive factory/init/speak/lease0; negative/Back не очищает чужого owner. Повторный запуск требует нового согласия.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-012 / AC-03 / CONSENT02

Сценарий: Двойной positive/повторный read/старый positive; source/headset/generation changes при панели. Cached USER button performClick/ACTION_CLICK сначала проверяется отдельно от настоящего trusted production update.

Ожидается: Одно согласие потребляется доstart и связано с exactoffer/sourcekind+generation/textsnapshot/headsetID. Cached USER commands при панели не выполняются, источник/модель/navigation не меняются. Затем реальный trusted API/callback меняет source: панель немедленно отозвана, stale positive0native/factory/lease; повтор требует новой панели. Двойной positive не создаёт второй start; fresh positive control реально читает exactselectedtext. M09 дополнительно проверяет оба OUTPUT setSelection overloads на каждом3host: synchronous same-turn revoke, idempotent sameposition/listener duplicates, init/reentrancy/placeholder/out-of-range failclosed и сохранённый stale-positive0; input-only voice_devices не заменяет output oracle.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-013 / AC-03 / CONSENT03

Сценарий: Same-Window panel на3hosts при valid RESUMED/actualfocus/unlock/access/source/headset; реальное внешнее окно забирает focus доpositive; invalidhost variant; восстановление. Выполнить подслучаи модальности M01–M09 на API33.

Ожидается: Панель не создаёт дополнительного Window/Activity и не отбирает actualwindowfocus. Один positive после свежих guards достигает fake speakText>0/exactjoin, сохраняя exactoffer для этого start. Любой фактический focus=false немедленно отзывает согласие; возвращение focus не возобновляет. Нет frame/focus-wait/pending/retry. M01–M09 доказывают USERinput/cachednode/button block, ordinaryBack/nonhost/NoDisplay, synchronous OUTPUT selection, sameobjects/currentmodelstate restore, largefont и cleanuprefs; API33 runtime отдельно от static API33–36 policy и NOTCHECKED compatibility appendix.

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

Сценарий: Memory execute/search/save/delete/render/clear во время offer/panel/playing; при панели cached Search USERhandler заблокирован, затем refreshNotes() выполняет реальный общий execute(memory_count)/repository/render path.

Ожидается: Предыдущее generation/source отозвано, active fullspeech остановлено; новый render не связывается молча с oldconsent. Positive закрытие панели сохраняет exactsource для одного start и реально достигает speakText>0. Negative/Back отзывает consent, delete-dialog-close прежний source. USER Search block не считается sourceupdate: trusted refresh реально меняет состояние, отзывает panel/stale positive, доpositive factory/lease/speak0. CRUD независим от audiofailure.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-023 / AC-05 / LLM01

Сценарий: LocalAnswer finalDONE/LIMIT text callback затем terminalstatus text=null, periodic100msrender, busyfalse и previousquestioncache; разрешённое live model-owned state update при detached background.

Ожидается: Offer использует полный текущий generation cachedtext, DONE/LIMIT доступны и LIMIT видим. Periodicrender не создаёт новую identity/panel/consent. Нет previousquestion/previousgeneration text. После восстановления фона законное новое enabled/text/visibility model state не откатывается к preshow snapshot; изменение source отзывает panel.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-024 / AC-05 / LLM02

Сценарий: LocalAnswer BUSYpartial/STOPPING/CANCELLED/ERROR/OVERFLOW/INVALID/empty, затем newask/install/delete/replacedoutput. При панели cached USER Ask не исполняется; submitQuestion(nexttext) проходит реальный общий production Ask/coordinator path с исходными guards.

Ожидается: Для invalidstate нет readableoffer; stalecompletion не возвращает предыдущий ответ. Trusted newask действительно вызывает новую enginegeneration/BUSY→ERROR на latch и отзывает oldpanel/consent, native0 доpositive; после следующего DONE свежее согласие читает exactnewanswer. USER block не заменяет проверку настоящего sourcechange, нет tokenstream speech.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-025 / AC-05 / VOICE01

Сценарий: VoiceQuestionActions currentDictationSession/submissiongen withDONE/LIMIT and separate finalnulltextcallback.

Ожидается: Eligiblefullanswer only; originaleditedreview+explicitask preserved. Fakechunkjoin equalsanswer, notquestion/rawASR; LIMIT label preserved.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-026 / AC-05 / VOICE02

Сценарий: Voice replaceDictationSession с same-looking text; revoke/cancel/clear/newdictation/stop/onStop и delayed previoussubmission callbacks. При панели cached USER Ask/Stop/dictation/navigation отдельно заблокированы; existing bindSession/sourcecallback остаётся trusted path.

Ожидается: Actualowner token+submissiongeneration отозваны; старый answer/positive/callback не запускает речь и replay. Trusted replacement действительно меняет owner и отзывает panel/native0 доpositive; guards ASR не обходятся. USERlistener block не помещается в trusted bindSession/revoke/source updates.

Доказательство: Production UI/coordinator + synthetic data and fake SpeechDriver, recorded calls/latches; raw Android XML and candidate SHA. Метод `automated`, command_id `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-027 / AC-06 / LIFE01

Сценарий: Stopbutton/onPause/onStop/destroy/recreate/unlockloss/permissionloss/newheadset при panel/init/active/betweenchunks на3hosts; restoreenvironment.

Ожидается: Немедленный logicalstop/revoke без additionalchunk/autorestart/restoredconsent. Stop/negative на stillvalidscreen может сохранитьoffer, но требуется freshconsent; уход удаляет offers/textrefs/panelcallbacks/старыеView refs. При recreate ничего не переносится в новый host; Back callback снят.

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

Сценарий: Capture consent/playback/error/stop в3realUIhosts с fakeTTS; лично осмотреть все9 новыхPNG exactcandidate (8critical+1largefont), normal/largefont/scroll и establishedOS1styles; сопоставить с M01–M09 actualUI evidence; в пяти state images раскрыть настоящий full_speech_status.

Ожидается: Consent same-Window panel readable, warning и обе кнопки доступны при малом viewport/largefont. После закрытия прежние поля/voiceconfirmation/navigation восстановлены с актуальным modelstate и safe focus; read/stop/headset/status доступны. Preserve25oldPNGnames+8newnamedfullspeechimages+1extra full-speech-large-font-consent.png, всего34PNG. Нет intent/exported/debugpersistenthook. Пять state PNG реально показывают full_speech_status с правильным progress/cancelled/cleanup состоянием, Stop и выбранный headset: до захвата actual status reveal, независимый state oracle и actual full visible bounds (status/Stop/headset, без nav/другого overlay clipping). PNG не заменяет native0 counters или runtime input proof; crop/постобработка/одно имя файла не evidence.

Доказательство: NewPNG actual images+manualview report plus UIXML. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-032 / AC-07 / DOC01

Сценарий: ReadREADME +memory/localanswer/voicequestion docs and unchanged017history.

Ожидается: Documents describeconsent,fulltext/chunks/limits/stop/3sources/systemengineboundary/networkflag/route limitations. Nohardwarecompletionorhistorical39causeclaim; no private text/logs.

Доказательство: Exact documentationdiff and independent manualcheck. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-033 / AC-08 / SOURCE01

Сценарий: Review versionfields/protectedstorage/models/pins/Make/workflow/process/oldr2payload и точное manifest исключение для Back.

Ожидается: В appbuildversiondiff только code7/name0.6.0; minSdk33/target36/compile36/SDK/NDK/deps/workflow неизменны. Только точное manifest исключение1.2: enableOnBackInvokedCallback=true на application и MemoryActivity/LocalAnswerActivity/VoiceInputActivity; explicit false на HomeActivity/AssistEntryActivity/MainActivity/SettingsActivity для34+. НаAPI33 application opt-in глобален, false не даёт legacy opt-out; actual M08 functional regressions обязательны. Другие application policy/perms/exports/components неизменны. Нет newprovider/service/fileaudio. Oldkit12hashes/manifest, main/primary/PR28/#39BLOCKED/#44UNKNOWN сохранены.

Доказательство: Gitdiff/pinned baseline+oldkit inventory; privacy/staticmanifest review. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-034 / AC-08 / LOCAL01

Сценарий: Integrator runs applicableformat thencheck/androidcheck on frozenexactcandidate, serialheavycommands.

Ожидается: Formattingcheckedwithoutweakenedgates; fullPython tests/ruff/mypy/docs/diff/auditpass; corebranchcoverage>=70; debug+test+release bothARM64/x86_64 pass. Один явный core:test --rerun-tasks на exactcandidate даёт fresh local source/XML equality167+actualnew,0failure/error/skip; исходные133 unchanged. RetainedUPTODATE XML labelled honestly; CIexecuted core не выдаётся за uploadedCIXML, workflow/upload unchanged; no skips claimedPASS.

Доказательство: Actualcommandlogs/exits/coreXML/coverage +beforeafterHEADclean. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-035 / AC-08 / CI01

Сценарий: ActualfirstcandidateCIheadSHA/event/attempt/runjobs; collectrawUIXML/PNG/logs.

Ожидается: check/android/uiSUCCESS;125originalIDs plusactualNnew unique0failure/error/skip; newmeaningfulcore/UIchecks executed;34PNG=25legacy+8critical+1largefont;2closed41keylicensedruntime snapshots before FIRST PAUSED того же Activity/PID withactualviews/phase/callback/Qwen0→1; не заменять поздними records после нового RESUMED. Failedfirstresultpreserved; nosameSHAblindrerun.

Доказательство: Rawmetadata/jobs/logs/XML/hash inventory;2actualsafeJSON; screenshotmanualreport. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-036 / AC-08 / APK01

Сценарий: Inspect actual candidate APK/version/signature/source/buildproof, stablecopy newAPK outside repo; различить конкретные test-only runtime diagnostics и разрешённые defaultnull internal seams.

Ожидается: code7/name0.6.0/correctappId; debug+release2ABIs, GGUFabsent и productionprivacyguards intact. В productionDEX отсутствуют конкретные test-only VoiceRuntimeDiagnostics/SamanthaVoiceRuntimeDiag, а не произвольно обещаны отсутствующими любые internaltestseams. Hash/size/cert/source/buildbinding записаны; нет physicalinstall/ASUSclaim, oldkitnotrepacked.

Доказательство: Actualaapt2/apksigner/ZIP+DEXinspection and artifactSHA/buildsourceproof. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

### CASE-037 / AC-08 / FINAL01

Сценарий: Testerfinal on samefrozenSHA, thenseparateindependentreviewer/codeaccept+actualCIpins.

Ожидается: All8softwareAC candidatechecked, negativeevidenceandlimitations explicit; authornotselfreviewer, rolefieldnotauth. Testerdecisionbeforelaterformalacceptance; nofuturepostmergeselfdependency.

Доказательство: SeparateexactSHA testreport/review receipts/strictmetadata bound toactualdoccommit. Метод `manual`, command_id `manual`. Статус: НЕ ПРОВЕРЕНО.

## Обязательный визуальный артефакт

Базовые25legacyPNG и восемь critical full-speech PNG сохраняются. Дополнительно обязателен `full-speech-large-font-consent.png` с фактическим largefont render fontScale=2.0: итог34PNG=25legacy+8critical+1largefont. Сохранить исходные fontscale/config и восстановить их в finally на одноразовом CI emulator, без побочного влияния на legacy125/2runtime-records; только createcontext не является render proof. Восемь critical PNG с синтетическими данными: `full-speech-memory-consent.png`, `full-speech-memory-playing.png`, `full-speech-local-answer-consent.png`, `full-speech-local-answer-playing.png`, `full-speech-voice-answer-consent.png`, `full-speech-voice-answer-playing.png`, `full-speech-stopped.png`, `full-speech-cleanup-error.png`. Это имена артефактов тестов, не новые productionIDs/API. Для пяти state PNG memory/local/voice-playing, stopped и cleanup-error перед захватом раскрыть full_speech_status, независимо проверить правильный progress/cancelled/cleanup state и полные actual visible bounds status/Stop/selectedheadset. K7 helper reveal(stop) и невидимый нижний status являются evidencegap, а не доказанным productclipping: для GREEN нужен реальный render/scroll, не crop/постобработка или переименование. Лично просмотреть все8 новых criticalimages и дополнительное largefontизображение — всего9 новыхPNG; проверить строки предупреждения, выбранный headset, прогресс/Stop, отсутствие перекрытия прежних полей и review/ask. Consent screenshot не является доказательством nativecall отсутствия — требуется counteroracle. OldPNGnames сохранить; byteidentity не ожидается из-за часов/рендеринга. Отчёт явно отличает personallyviewed/inventoryonly. Реальный licensedruntimeXML/2diagnosticrecords отдельно от fakeTTSscreenshots.

## Внешняя postmerge-процедура — не candidatecase

После independentcandidateacceptance и разрешённого ordinarymerge интегратор сохраняет actualbase/head/parents/tree/targetreadback; при расхождении/unknown сначала read-only reconcile, не новыйmerge. Один новый exactpostmergeCI check/android/ui обязателен: candidateCI не переносится. Отдельно прочитать исходные133core/125UI+NnewactualXML,0failure/error/skip,34PNG(25legacy+8critical+1largefont) и2closed41key runtime-records beforecleanup, exactsource/buildSHA. Сохранить main/primary/PR28, #39BLOCKED/#44UNKNOWN/hardwarepending и старыйkit/r2hashes. Журналcandidate остаётся accepted; integrationветка не main_ci/coreintegrate. Отдельные posttesterreport/independentreview и только затем issueclosure/readback. Taskwholepostscope открыт до этих фактов; CASE candidateFINAL01 не требует будущего merge для testerdecision/codeaccept.

## Приложение совместимости — вне mandatory software gate

Product behavior v1.2 и прежние business oracles сохраняются. Следующие runtime пункты **NOT CHECKED**, не входят в mandatory software gate #49 и не получают PASS от обычного Back/staticreview:

- Timing race: IME фактически ещё видима в момент системного Back; Back должен отменить panel. Запрос скрытия IME/PRIORITY_OVERLAY/обычный Back не являются доказательством этой гонки.
- Runtime Android16/API36.
- Отменённый predictive gesture.
- Реальный TalkBack.

Pinned emulator — API33. Mandatory software runtime: ordinaryBack negative/unregister/native0; реальная USER key/DPAD/IME delivery и системные cached-node actions не меняют фон; actualfocus guards, positive/exacttext, modality/largefont/live-state restore. Native API/manifest compatibility33–36 и PRIORITY_OVERLAY проверяются отдельно статически. Compile/target36 не означает runtimeAndroid16. Workflow/SDK/образ/navigationmode/CIbudget не меняются. Недостающий mandatory software proof остаётся открытым, его нельзя скрыть в этом приложении; явно вынесенные четыре compatibility runtime пункта не блокируют software acceptance. H01–05 аппаратного приложения ниже тоже не принимаются автоматически.

## Аппаратное приложение

H-01..H-05 спецификации: **НЕ ПРОВЕРЕНО**, отдельно отAC. FakeTTS в реальном UI/эмуляторе доказывает softwarehandoff/state, а не физический русский голос/zero network/реальный sink/утечкудинамик/ASUS/Bluetooth/stoplatency/heat/battery/PSS/installretention. Native voice metadata не sandbox, mode/route callbacks не физическая гарантия. Ни hardwarepass, ни причиной #39/#44 новое программное прохождение не объявлять. Установка/откат телефона и модель не выполняются. Новыйcode7APK не является новымinstallkit или процедуройdowngrade.

## Отчёт и передача

Для каждогоCASE сохранить фактический testcase/fixture/manualproofpath, exit, expected/actual, sourceSHA и digest; случаи не прошедшие runtime оставлять NOTRUN, не принимать staticreview за softwareintegration. Не писать личные тексты/хеши в processreceipts; fixturedata только synthetic. Root связывает metadata с actualD49/candidate, trustedprovider/CI/reviewpins по существующимclosedAPI. Rolefield не удостоверяет личность. Независимый финальныйревьюер не является автором этого плана или реализации. При найденномdefect — minimalinput+immutablefirstRED+snapshot/точныйSHA, causalfixавтору и sameoracleGREEN; scope/contractchange возвращается на before-code review.
