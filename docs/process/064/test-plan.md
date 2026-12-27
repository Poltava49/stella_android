# План независимых проверок #64 — 1.1

Tester /root/asr_repeatability_reviewer; не автор реализации и не reviewer своего плана.
База4f1ee4203ee8a01d5c14413df542fd9fa356847a; tester INSTRUCTIONS/TOOLS прочитаны в назначенном worktree.
Вход: [S64 1.1](../../specs/064-shell-back-observation.md), frozen docs `cab2500abf31fedc73e8b931fe1293feed4bf17e`;
SHA256 `7b727f5862283aa756332ecd74ac9ff70eb0fe55747e87ccb67a6e8b103c263e`.
[Notes](spec-notes.md) SHA256 `c41778645c5483635db87a188ad8bfdb97d4387f832ae61d00f6c115568c3aa0`.
База sink delta `d3e512042cd3c8595b4fca61eccbfbf66aec56e4`. NOT EXECUTED / NOT ACCEPTED.
Это bounded passive testobservability, не исправление доставкиBack/productionnavigation.
Только назначенный plan; нет productcode/build/CI/эмулятора/сети/делегации. Автор себя не принимает.

## Матрица до кода

| AC | Нормальное наблюдение | Ошибка/граница | Evidence |
| --- | --- | --- | --- |
| AC01 route | тот же shelljourney, два прежнихBack, прежние asserts/timeouts | no extra bodyclicks/input/waits/retry/sleep | Exact source diff/count/order |
| AC02 passive callbacks | original Window.Callback вызывается once, return preserved | false/true/exceptionidentity; wrapperнеconsume | Synthetic forwarding table |
| AC03 schema/facts | focus/lifecycle независимы, closed enums/nulls/time/PID | commands не delivery, snapshot не sendfocus | Schema/control tables/file JSON |
| AC04 cap/privacy | earliest64records, max3windows/4pendingcommands | 65event→overflow+dropped+INCOMPLETE, no rawpayload | Bounds/flood/privacy fixtures |
| AC05 cleanup | original callback restored, listener removed in finally | assertion/forwardexception/setup partialfailure сохраняются | Synthetic cleanup + sourceaudit |
| AC06 evidence | exactSHA raw XML + полный fixed-file trace, oldRED retained | missingcallback != undelivered; normalPASS != causefixed | Independent artifact audit |

## Обязательные cases

1. Перед/после каждого из двух существующихBack commandmarker только asyncenqueue с testthread, без новых mainwait/barrier.
   Command focus/lifecycle=null; snapshots/install wrapper только внутри существующих runOnMainSync в waitForScreen/onResumed при activeprobe.
2. Dispatch/request observations отделены от callback: requestedBack не доказывает delivery, callbackreceipt не доказывает navigation.
3. Window.Callback forwarding: delegate false возвращает false, true→true; та же exception instance выходит наружу.
4. Observer capture не вызывает повторный dispatch, не consume, не меняет arguments и не создаёт Backcallback/action.
5. Остальные Window.Callback methods проходят originaldelegate неизменённо, без дополнительного behavior.
6. Focus callbacks с true/false записывают только разрешённые flags; никаких requestFocus/IMEhide/scroll/preconditions.
7. Collector exact64records retained; event65 не расширяет коллекцию, dropped=true, seq означает mainacceptorder, cap documented; sourceElapsed может идти немонотонно.
8. Послеdrop output остаётся bounded/valid closeddata; overflow/droppedtrue и INCOMPLETE; earliest64 не стираются; no rawexceptions/messages/text/KeyEvent dump/characters/windowhierarchy.
9. Classify owner через замкнутые roles/локальныеaliases; no rawidentitypointer/hashcode, input keycodes и text не логировать.
   Snapshotfocus относится только к своему sourceElapsed, не actualfocus в момент send; не сортировать timestamps как causalproof.
   Недоставленный к export marker означает INCOMPLETE; не ожидать/barrier ради полного лога.
10. Наличие callback допустимо при неизменном экранe: не делать outcome causalassert.
11. Отсутствие callback при существующем успешномBack допустимо: инойdispatchpath; не утверждать undelivered.
12. Finally после normal/assertion/callbackexception возвращает исходный Window.Callback, removes lifecycleobserver.
13. Частично завершённый setup и recreation требуют restore onlyownedwrapper; чужой replacement не перетирать.
14. Capture не добавляет waits/shellcalls, не блокируетUI/main; callback noIO/logging/reflection/network.
   Один файловый экспорт после body/cleanup с prefix SHELL_BACK_OBSERVATION_V1; правила v1.1 ниже заменяют прежний stdout sink, no inputdata. Максимум3windowrefs/wrappers,4pendingcommands.
15. Существующие route/assertions сохраняются дословно; прежние15s timeouts и дваBack без новых fallback/retries.

## RED, исполнение и пределы

Новаяobservability не обязана иметь фиктивный RED из missinghelper. СтарыйactualShellRED сохраняется неизменным.
Если syntheticforwarding тест обнаружит функциональныйdefect уже существующегоobserver — сначала конкретныйRED и причина,
но отсутствие нового API/коллектора не доказывает существующийproductiondefect.
До кода независимыйreviewer принимает exactspec+этотplan; root разрешает только test-side scope.
После кода root запускает обязательныеchecks/fullUIOrchestrator exactcandidate с неизменённымworkflow;
проверяющий сам читает raw XML и полный schema/file records/dropped, а не только author summary/screenshots.
Отдельный normalPASS свидетельствует только об этом запуске, не устранении причины старогоShellRED.
Новаяinstrumentation может влиять на timing даже пассивно; зафиксировать этот observational limit явно.
Нет вывода о физической кнопке/ASUS/IMEпричине/nativeLLM#53 или mainhealthy; unrelatedfailures отдельно блокируютfullPASS.

## Дополнительные точные схемы и cleanup cases S64

Record имеет ровно seq,elapsedRealtimeMs,testPid,kind,activity,stage,resumed,focused,backAction,command,commandStatus.
Проверить все enum/null combinations S64 и запрет лишних ключей. Home/Settings/Main→HOME/SETTINGS/DIAGNOSTICS,
unknownclass→OTHER, missing→UNKNOWN; числовой testPid допустим, другие PID/имена/идентификаторы не экспортируются.
BACKaction DOWN/UP/MULTIPLE/OTHER без numeric keycode; non-BACK не записывается.
Command1/2 BEGIN REQUESTED, END RETURNED/THREW; normalbody4markers, firstthrow→нетmarkerssecond.
Summary exactkeys schemaVersion1,status,overflow,dropped,observerError,cleanupError,records0..64.
Любой flagtrue→INCOMPLETE, всеfalse→COMPLETE только отсутствие известных потерь, не полнота системныхсобытий.
После исходного bodyoutcome atomicclosedgate закрывается ДО единственного cleanup Handler.post.
Его await≤5s только instrumentationthread до existing Scenario.close, не до/междуBack; это единственный новыйbarrier.
Не принятые к gateclose markers уже dropped/INCOMPLETE; cleanup не дописывает trace и не повышает до COMPLETE.
Faultfixtures: captureobserverexception делегируетonce; partialinstall, foreigncallback, exportfailure,
postfalse, restorethrow, cleanupacktimeout. Безprimary→FAIL; сprimary сохраняется его identity и suppressedcleanup.
Неизвестный физический restore/listenercleanup при timeout явно INCOMPLETE, не PASS; no retry/drain/flush.
Все Window.Callback API compileSDK методы проверяются once/args/return/null/sameexception fixture, не только BACK.
Исходный RED run52161239869 exactfc4a197e46f4af6be5195151f2b3a458b0cc4810 сохранить отдельно;
logSHA d42fb76a1e5adc0ced33bf3656b1b3c42c37147d7649a1be2d0010d00541587a.
Конкретные helperfixture class/targetselector root фиксирует после принятия их test-only scope;
после compile проверяются targetedcontroltests и один неизменённый fullUIOrchestrator/обязательныеchecks exactSHA.
Если исходный отказ не воспроизведён, причинный вывод INCONCLUSIVE. #64 автоматически не закрывается.

Целевой метод: ShellUiTest.diagnosticsRemainReachableAndBackReturnsThroughSettingsToHome.
Route Home→Settings→Diagnostics→Settings→Home, два исходных shellBack и прежний WAIT_MS15000 сохраняются1:1.
ObserverError не мешает delegate и даёт diagnosticFAIL только после исходного bodyoutcome.


## Обязательный transport delta v1.1 — AC-01, AC-05, AC-06

T01 / AC-01: source-order audit: прежний body outcome → closed gate → прежняя попытка cleanup/ack либо failure/timeout → один export → прежний Scenario.close.
До/между двумя Back нет нового shell call, I/O, wait или barrier. Прежние два input keyevent, WAIT_MS15000, assertions и route сохраняются 1:1.
После cleanup failure sink получает доступный INCOMPLETE snapshot; поздние markers не дописываются и не повышают статус. Cleanup await≤5s сохраняется, не используется как ожидание полноты.

T02 / AC-05: fixture вызывает реальный sink с подменённым shell port, а не копию алгоритма. Валидные 0/1/64 records дают ровно один executeShellCommand на instrumentation thread после cleanup, без повторного вызова.
Фиксированный путь `/sdcard/Download/samantha-ui/shell-back-observation-v1.txt`; проверить точную структуру mkdir -p && rm -f && printf '%s' 'PAYLOAD' > fixedpath && cat fixedpath.
Payload — ровно `SHELL_BACK_OBSERVATION_V1 ` + compact JSON schemaVersion1, без BOM/newline/pretty whitespace/суффикса/второй копии. Пути, операторы и формат постоянны; payload один single-quoted аргумент.
Удаление стоит до записи; все операции соединены &&, поэтому ошибка mkdir/rm/printf исключает следующие действия. Никаких внешних path/format аргументов, base64, escaping по догадке, fallback stdout/Logcat/sendStatus, retry или новых deps/permissions/threads.

T03 / AC-05: до shell проверить всю closed schema, типы без coercion, enum/null combinations, cap64 и численные пределы elapsed0..Long.MAX_VALUE/testPid1..Int.MAX_VALUE.
Таблица invalid fixtures: unknown/missing/duplicate keys, неверный тип/enum/null, record65, отрицательные/выходящие за тип числа; каждый guard отказ даёт FAIL с shellcalls0. Не принимать успешную строку с неправильной схемой.
Отдельно apostrophe U+0027, control U+0000/U+001F/U+007F/U+009F, non-ASCII U+00A0/U+0410, BOM, newline, второй prefix/JSON, pretty JSON → FAIL до shell. Проверить raw и декодированные строковые значения, чтобы escaping не обходил closed-schema ограничения.
Максимальный корректный пример64 с длинными enum и числами MAX помещается в32768 UTF-8 bytes без усечения. Размер32768 допустим транспортным guard,32769 отвергается до shell; пограничный guard fixture не даёт разрешения обойти остальные schema guards и не требует создать несуществующий корректный schema payload ровно этого размера.
Неверные данные не выводятся в stderr/logs/exception messages; evidence содержит только имя fixture, outcome, counters и digest.

T04 / AC-05: shell port возвращает exact payload → success; сравнить длину/символы/UTF-8 bytes без trim/нормализации. Отдельно empty, старый иной payload, prefix-only, truncated JSON, extra suffix/newline/whitespace, второй JSON, stderr-текст → FAIL, calls1, no retry/fallback.
Отдельный shell throw → FAIL; с заранее созданным primary body failure сохраняется `caught === primary` и export failure suppressed; без primary export failure самостоятельно FAIL. Проверить также primary cleanup/delegate/assertion failure и сочетание cleanup+export failures, без замены первоначальной identity.
Guard failure с primary также сохраняет primary и не вызывает shell. Readback success не подтверждает сохранность файла до artifact pull.

T05 / AC-02..04: прежние fixture cases обязательны без ослабления: все25 Window.Callback API methods, включая Java default onPointerCaptureChanged/onProvideKeyboardShortcuts, once/args/return/null/same exception; non-BACK privacy, cap0/1/64/65/flood, три окна/четыре pending markers, gate/ownership/cleanup.
Fixture actual25 inventory сверить с compileSDK API; Kotlin by-delegate не считается доказательством default-method forwarding. Record seq contiguous1..N; source timestamps могут убывать, это не schema error и не доказательство причинности.

T06 / AC-06: после принятия документов root запускает обязательные локальные gates и один обычный full UI exact candidate с неизменённым CI; команды, SHA, exit и raw XML фиксируются. Actual-sink fixture PASS отдельно от retention PASS.
Из НОВОГО ZIP взять полный `shell-back-observation-v1.txt` с provenance candidateSHA/run/attempt/job/artifact/test method и хешем ZIP/точных file bytes. Проверить связь запуска target method и файла; shared storage не доказывает происхождение автоматически.
Независимый verifier читает bytes строго до EOF: UTF-8/ASCII, exact prefix1, ≤32768 bytes, compact JSON ровно один, no BOM/newline/trailingdata, duplicate/unknown fields отвергаются; closed keys/types/enums/null/numeric limits/cap/seq/status flags проверяются полностью. Никаких trim, ремонта JSON, догадки либо дополнения из logcat.
Missing/старый/усечённый/неоднозначный файл или неустановленный provenance → BLOCKED AC-06 даже при зелёном CI. INCOMPLETE остаётся INCOMPLETE; parser success не превращает потерянные факты в полный trace.
Сохранить отдельно исходный Shell RED run52161239869, первый CI failure52170346493 и второй retention blocker: run52174126333 exactd3e5120,244/0/7fixturesPASS, но372System.out строк и обрыв после record28 без ]}. Новый file sink не переписывает эти исходы.
ASR/fullCI отказы нельзя исключать или засчитывать как PASS; новых native/ASR опытов нет. Normal successful target run не доказывает устранение исходной причины: cause INCONCLUSIVE/UNKNOWN, #64 не закрывается автоматически.

## Ограничения v1.1 и передача

Payload/command/штатный readback ограничены размером; platform executeShellCommand не имеет отдельного hard timeout и лимита памяти при аномальном stdout. Не обещать bounded platform I/O или добавлять новые threads/waits ради такого обещания.
Shared external storage может измениться после локального exact readback; actual artifact retention и provenance обязательны. Неизвестный платформенный отказ/cleanup оставляет критерий открытым.
Этот plan v1.1 заменяет прежнюю stdout retention проверку; прочие AC/routes/callbacks/cleanup сохраняются. Независимый reviewer принимает exact S64/P64 v1.1 до нового sink code; tester не принимает собственный план.
