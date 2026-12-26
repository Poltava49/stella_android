# Запись решений спецификации #49

Версия записи1.2: содержание зафиксировано для независимого плана; комплект ещё
не принят. Код запрещён до точного плана и независимого precode-принятия. Разделы1.0/1.1 ниже — история. Историческая база1.0:
`a2af1f074fb754f64855b11f53c3e00f32666580`.
Писатель прочитал AGENTS.md, agents/technical-writer/INSTRUCTIONS.md и TOOLS.md,
docs/spec-template.md, agents/templates/handoff.md на указанном HEAD; HEAD совпал.
Область записи — эта запись и docs/specs/049-full-speech.md. Продуктовый код, GitHub,
commits, Make, Android и телефон не изменялись/не запускались писателем.

## Входы и роли

- Владелец отложил аппаратную проверку и запросил продолжение продукта.
- Issue49: полное чтение выбранной заметки/завершённого ответа, отдельный start/stop,
  явная граница системного TTS, неизменные старые guards/tests, без новых моделей.
- Изучены docs/specs/017-speech-output.md, SpeechSession/Coordinator/Driver,
  VoiceQuestionActions, VoiceMemoryActions, MemoryActivity, LocalAnswerActivity,
  MemoryRepository и LocalAnswerPolicy текущей базы.
- Исследовательский отчёт /tmp/samantha49-speech-research.md SHA256
  `37d4143ce4971673e7b26e41afc50c5f2fb020d9d40f69391fefa8655b2e1df5`
  прочитан целиком; primary API links перенесены в спецификацию. Проверки веба
  выполнял исследователь, писатель не выдаёт чтение отчёта за собственный browse.
- Формальные роли: technical_writer=full-speech-writer; architect=root;
  developers=[full-speech-core-developer, full-speech-app-developer];
  tester=process-tester; reviewer=full-speech-reviewer; integrator=root.

## Исторические решения 1.0 до кода

Отдельный FullSpeechPolicy/Plan/Session/Request и закрытый FullSpeechError, legacy
SpeechMessage/SpeechSession5/5/60 и errorenum не меняются. Точные методы/fields
нового core и driver extensions зафиксированы в спецификации для параллельных
областей core/app. Один current chunk, done требует issued+begin+onStart;
intermediate done допускает ровно следующую выдачу, finaldone→STOPPING.

Driver.speakText defaultfalse/maxTextLength default0/Listener.onStopped defaultnoop;
native override имеет wholeplan runtime-cap preflight после init до первого текста,
и voiceidentity/localinstalled/cap recheck на каждой отправке. OnStop неуспех.
AudioRuntime lease/worker, stickycleanupquarantine сохранены; новый fullcleanup
watchdog5s независим от зависшего Binder, lateworker всёравно пытается nativecleanup,
но не очищает stickyquarantine. Native errors отображаются в safe enum без текста.

Три источника: noteMemory, textanswer и voiceanswer. DONE и LIMIT пригодны с явной
пометкой LIMIT; остальные статусы не дают speech offer. У LLM финальный status
может прийти с text=null отдельно от последнего text callback: UI хранит текст
только своего текущего поколения и связывает его с finalstatus. Poll не создаёт
новый offer/consent и не возвращает устаревшие ответы.

StrictUTF16/nonblank, max65536UTF8bytes и65536UTF16units, части512UTF16, max128,
joinoriginal/no trim. Init5s/route5s/chunk60s/whole1200000ms до finaldone/STOPPING;
cleanup отдельно5s. Firstchunkclock startsfirstconfirmRoute; intermediateaccepted done сразу запускаетclocknextchunk, subsequentconfirmRoute/begin не продлеваютего; pendingguards входятв60s. Eventprocessingпроверяетtotalсрокпервым; TOTAL_TIMEOUT имеетприоритетприравенстве. STOPPING tick/cleanupComplete учитываютсобственный5sdeadline, latecleanupнепревращаетquarantineвуспех. На deadline boundary событие уже просрочено. В STOPPING whole
не переписывает подтверждённый finaldone. Payload refs снимаются без zeroizationclaim.

До положительного consent нет driverinit/lease. Consent одноразовый на exact
sourceidentity/generation/snapshot/headset. Согласие не переживает stop; актуальный
видимый offer может остаться для нового ручного диалога. Screenleave/privateclear
убирает все ссылки. OwnAlertDialog focusloss не равен host revocation; после его
dismiss native запуск требует нового focus/RESUMED/unlock/identity/route check.

Новые Memory/LocalAnswer playback не требуют microphone/notification/FGS. Bluetooth
CONNECT только для выбранного SCO/BLE, wiredUSB не блокируется самим отсутствием
Bluetooth grant; список сначала запрашивается безопасно, SecurityException даёт
понятный отказ, CRUD не зависит от audiopermissions. Voicehost сохраняет прежние
ASR guards. Explicitpermissionbutton без scan/pair. Network/physicalroute пределы
обязательны в consent и пользовательской документации.

Версия0.6.0/code7, только два поля версии в app/build.gradle.kts, pins не менять.
Обе ABI/noGGUF/debug-test-release/productionprivacy проверяются. Root сохраняет
точный acceptedcandidate debugAPK отдельно с SHA/sourceproof. Kitr2/manifest0.5
не перепаковывается. README/docs/full-speech.md обновляются при реализации.

После acceptedcandidate ordinary merge вintegration с expectedparents/tree, один
точный postmergeCI/check+android+ui и отдельная сверка доказательств/closure/report.
Core journal остаётся acceptedcandidate, intermediateintegration не main_ci.
Hardware appendix вне обязательных softwareAC по прямому решению владельца;
родительские аппаратные вопросы и39BLOCKED/44UNKNOWN остаются открытыми.

## Отозванное замечание писателя

Первоначально писатель предположил коллизию max65536UTF16/max128chunks при
surrogate-safe split, но предложенный пример превышал совместный UTF8 byte bound.
Замечание снято до принятия; пределы архитектора не менялись. Это не продуктовый
дефект и не воспроизведённый отказ реализации.

## Историческая передача 1.0

Версия1.0 подготовлена, но не принята писателем. Открытых архитектурных выборов нет.
Отдельный тестировщик готовит docs/process/049/test-plan.md/cases с expected results;
затем независимый reviewer принимает точные версии обоих документов до code.
Документы могут потребовать уточнения по замечаниям tester/reviewer. Каждый такой
контрактный diff до зависимого кода получает новое независимое принятие.

Будущие checks/CI/merge не выполнены писателем. Хеши точных документов сообщает
интегратору внешний отчёт. Software AC не доказывают реальный голос, сеть движка,
физический выход или пригодность основного ASUS.

## Историческое уточнение precode review 1.0

Общее «закрытие диалога» в Memory host hook уточнено без нового продуктового
требования: закрытие delete-dialog отзывает прежний source/чтение, negative/back
не меняет память. Успешный dismiss подтверждённого consent не отзывает identity:
согласие потреблено, перед запуском повторяются прежние source/snapshot/headset
checks. Negative/back/dismiss consent без positive только снимает согласие и не
запускает речь; актуальное видимое предложение может потребовать новый диалог.
Это снимает противоречие host hook с уже заданным positive-consent запуском.

## Изменение 1.1: same-Activity/same-Window consent

Писатель перечитал текущие AGENTS.md, role INSTRUCTIONS.md/TOOLS.md и два выделенных
документа на `5a0627e54c7797e2341f55e45f09b622d2b48744`, ветка
`docs/49-consent-v1-1`. Область записи прежняя: только spec и эти notes. Ни test-plan,
ни код/manifest, ни frozen history не изменяются писателем; commits, builds,
GitHub/API, CI, устройство и делегация не выполнялись.

v1.0 была принята коммитом документов
`709aefbf6ce23e8a5661be401021629e3549a3a8`. Это не PASS реализации. K5/K6 failed CI,
фактические отрицательные результаты и exact-source evidence сохраняются во внешнем
журнале. Вход изменения — independently confirmed counterexample, опубликованный
в issue49 (`A49/K6-issue-counterexample.safe.json`), K6-counterexample-review и
независимый tester report. Три конкретных focus=false отказа относятся к
single-frame-after-dismiss реализации. Нельзя обобщать их на любые Dialog или
переписывать старые ожидания ради CI. Прежняя ownAlertDialog focus exception и
positive-dismiss механизм выше являются историей1.0, а не действующим правилом1.1.

Исследование `/tmp/samantha49-same-window-ui-api-research.md` прочитано полностью.
API-ссылки перенесены в spec; писатель не выдаёт чтение отчёта за своё веб-исследование.
Фактические minSdk33/target36/compile36 сохранены. API31/32 из условного отчёта не
включаются. Для native API33+ зафиксирован callback PRIORITY_OVERLAY только при
видимой панели; подтверждённый Back — negative даже при видимой IME, отменённый
gesture не подтверждает. Единственное допустимое расширение manifest scope —
activity-level enableOnBackInvokedCallback=true ровно для трёх названных hosts.
Новых SDK/deps/native/models/policies нет, version0.6.0/code7 сохраняется.

В1.1 отдельное окно заменено модальной View-панелью в том же Activity/Window:
стабильные пять R.id, прежние R.string, одно positive/negative/Back, exact binding,
нулевые native/factory/lease до positive, немедленный отзыв при любом фактическом
focus=false/pause/source/headset/access change, без pending/focus-wait/resume.
Полностью изолированы фон и navigation, input/a11y, сохранено точное восстановление
состояния и safe focus; large-font scroll и IME/Back включены в проверяемый контракт.
Восемь software AC и все37 бизнес-ожиданий сохраняются, включая CASE011–013/022.
Меняются UI-архитектура и соответствующие новые consent fixtures после независимого
принятия плана; исходные35
legacy files/133core/125UI тела и ожидания не ослабляются. Hardware всё ещё deferred,
не является предварительным блокером software и не принят.

## Решение root по trusted API и передача 1.1

Root выбрал shared internal production API: MemoryActivity.refreshNotes() →
прежний execute(memory_count), с тем же normal search/onStart путём;
LocalAnswerActivity.submitQuestion(text) → выделенное прежнее тело ask с полным
сохранением canStart/subscription/source-clear/coordinator guards, normal Ask
делегирует ему; Voice сохраняет bindSession/source callbacks. USER listeners при
панели блокируются отдельно, включая direct performClick/cached a11y. Нет ForTests,
exported/intent/debug обходов. Тест сначала доказывает блокировку USER команды,
затем реальный shared trusted update отзывает панель, оставляет native0 и блокирует
stale positive. Сохраняются все37 ожиданий, включая CASE011–013/022.

После independent reviewer advisory root уточнил detach: целые существующие
os1_root direct child subtrees (scroll+nav), без рекурсивных enabled/focusable
изменений; сохраняются root identity/индексы/LayoutParams, возвращаются те же
объекты только в актуальный host/root. Восстанавливаются только modal-owned
временные overrides (например a11y). Законные live model updates к
text/enabled/visibility не откатываются, stale source не восстанавливается,
focus restore — только на актуальный допустимый control.

Модель может обновлять удерживаемые host Views; trusted source change обязан
отозвать панель. Detach НЕ обещает блокировку cached handlers/системного ввода
сам по себе: production guards и отдельные проверки обязательны. USER guards
остаются в USER listeners, а не в trusted refreshNotes/submitQuestion/revoke.
Programmatic selector/device updates — trusted state changes и при смене
гарнитуры отзывают consent; blocksUserActions не должен их терять.

API выполняются на main thread, не являются внешними авторизованными входами;
прежние active/unlock/access/subscription/busy guards сохраняются. Tests вызывают
реальный production path через ActivityScenario.onActivity без Intent/export/debug.
На close/revoke снимаются panel consent/source refs, после restore/destroy —
background root/View/LayoutParams/override refs; recreate не переносит старые Views.
Host может отдельно сохранить только актуальный видимый offer для новой панели.

Root уточнил editable boundary: системный cached AccessibilityNodeInfo,
полученный до панели, не может редактировать фон через ACTION_SET_TEXT; реальная
USER key/DPAD/IME delivery также блокируется. Cached-node action может вернуть
false/stale/no-effect, но не меняет фон. Same-process EditText.setText и
прямой View.performAccessibilityAction без OS delivery не считаются этой
системной USER доставкой; это trusted mutation, которая при смене source обязана
отозвать consent. Все View API от собственного кода не защищаются, универсальный
modal EditText не вводится. Отдельные cached button performClick/ACTION_CLICK guards остаются обязательны.

Pinned CI emulator API33 не меняется. Mandatory runtime software cases: ordinary
Back negative/unregister/native0; real USER input/key/DPAD/IME и cached-node action
не меняют фон; actual focus/positive guards. Эти доказательства только API33;
API33–36 compatibility/overlay policy — static evidence. Workflow/SDK не меняются.
Timing race с фактически видимой в момент Back IME остаётся required product
behavior, но её runtime evidence вынесено в compatibility appendix NOT CHECKED
вне mandatory software gate вместе с runtime API36, cancelled predictive gesture
и реальным TalkBack. PRIORITY_OVERLAY/ordinary Back не являются IME-race PASS.
Отчёт отделяет actual runs, static review и непроверенное; будущая аппаратная
проверка не блокирует software и не принята.

Root как архитектор согласовал решения и после independent reviewer advisory
разрешил content freeze1.1. Версия зафиксирована для независимого плана; комплект
ещё НЕ принят, зависимый код запрещён до плана и точного precode-принятия.
Root связывает точные SHA spec/notes; независимый тестировщик обновляет план/fixtures
binding без удаления37 ожиданий, reviewer принимает точные версии до кода.
Писатель не принимает свой документ. Старое принятиеD и failed history сохраняются;
новый PASS, CI, candidate acceptance, merge или hardware acceptance не заявлены.
Разрешён только атомарный локальный коммит двух документов без push/API/build.
Собственный будущий SHA в документы не встраивается.


## Версия1.2: K7 counterexample и архитектурный выбор root

Worktree samantha-full-speech-spec-v12-worktree, branch docs/49-consent-v1-2,
base09e0e3e3c732c91fcfea1eefbf1bc5e54501efc7 (DocFix source acceptance не есть
принятие K7). Повторно прочитаны AGENTS, writer INSTRUCTIONS/TOOLS, handoff,
D11 spec/notes/plan. Изменяются только spec и эти notes; тест-план не изменён.

Прочитаны A49/K7-first-ui-failure.json, K7-app-causal-audit.md и
K7-runtime-counterexample-issue.safe.json: issue49 открыт, updated14:02:22UTC,
accepted=false; K7 CI51951984285 FAILED,189UI/4failure/0error/skip. Три Back
отказа имеют platform warning→host destruction→downstream onActivity NPE;
четвёртый — bounded selector wait в первой Memory fixture. Callback/value trace
не полон; выполнение voice fixture не приписывается. Независимый reviewer подтвердил
counterexample/source advisory в A49/K7-counterexample-review.md, SHA256
`2eb4c62e76eafe3cd4e9adbea36ce869c0b63563cf027198f9e900cf3b385acf`.
Это не precode approval новой1.2 и не runtimefix PASS. Первый tester audit со stale
inherited top не канонизируется.
Пять state screenshots не показывают full_speech_status; inventory34 не является
достаточным visual proof. Неудачные CI результаты сохраняются FAILED; приёмки документов1.0/1.1 не переписываются.

Архитектурное решение root: application Back opt-in true нужен для pinned33 AOSP native path;
три hosts true сохраняются, четыре nonhosts explicit false для34+. На33 эти false
не дают legacy opt-out: требуется functional Back/nonhost/Assist completion,
не обещание неизменного legacy dispatch. Source official13/14 links из app report
перенесены в spec; писатель не выдаёт чтение отчёта за своё веб-исследование.
Native visible-only PRIORITY_OVERLAY/unregister, no fallback/extraWindow и все
freshfocus/native0/consent ограничения остаются.

Оба setSelection overloads full_speech_headsets должны синхронно вызвать общий
production full-speech domain select/revoke; обычный listener тот же, trusted
path не USERblocked. Idempotence/init/reentrancy/placeholder/out-of-range failclosed
обязательны, без layoutwait/poll/timeoutraise/directtestclear/APIbypass.
После independent reviewer root закрыл выбор: exact consent headset binding —
OUTPUT full_speech_headsets на трёх hosts; оба overloads immediate domain/revoke
касаются только его. voice_devices — отдельный legacy capture input: input-only
programmatic change не подменяет output binding и не считается tested PASS.
Новый ASR listener/консервативная инвалидация input-only не добавляются. Cached USER
guard input selector сохранён; все actual ASR owner/source/access/lifecycle updates
обязаны revoke прежними путями. Generic D11 trusted headset change относится к
output device. Это clarification exact binding, не удаление oracle; K7 RED
действительно меняет output selector. Open choice закрыт root.
Пять state PNG требуют actual visible status/Stop/bounds +state oracle; старые
имена34/legacy25 и личный просмотр9 сохраняются.

Восемь AC/37 business oracles, core/lease/cleanup/privacy/deps/models/SDK/workflow,
version0.6/code7 и аппаратные ограничения не меняются. Ровно четыре прежних
compatibility NOTCHECKED пункта остаются вне software gate. Ordinary Back
обязателен. Full localchecks/exact new CI/independent acceptance/ordinarymerge/
отдельныйpostmerge остаются обязательными; hardware deferred не принят и не блокер.

Root после чтения exact counterexample review разрешил content freeze1.2:
application Back policy и OUTPUT/input выбор согласованы, open choice закрыт.
Содержание зафиксировано для независимого плана; комплект ещё не принят.
Далее независимый тестировщик готовит точный план, reviewer принимает точные
документы до кода. Зависимый код по-прежнему запрещён до плана/precode.
Разрешён только атомарный локальный коммит двух документов без push.
Собственный будущий SHA не встраивается. Никаких acceptance/runtimePASS,
публикации, API, build/тестов, телефона или journal mutation писатель не выполнял.
