# План независимых проверок #64 — 1.0

Tester /root/asr_repeatability_reviewer; не автор реализации и не reviewer своего плана.
База4f1ee4203ee8a01d5c14413df542fd9fa356847a; tester INSTRUCTIONS/TOOLS прочитаны в назначенном worktree.
Вход: [S64 1.0](../../specs/064-shell-back-observation.md), commit `5ed128dc15140f89255f0a9c58a34ed894a598b3`;
SHA256 `403c700147b03c0ef5dc81251eb5b831a2cbfbb4d0a38540a2c9b5f4d687cc4c`. NOT EXECUTED / NOT ACCEPTED.
Это bounded passive testobservability, не исправление доставкиBack/productionnavigation.
Только назначенный plan; нет productcode/build/CI/эмулятора/сети/делегации. Автор себя не принимает.

## Матрица до кода

| AC | Нормальное наблюдение | Ошибка/граница | Evidence |
| --- | --- | --- | --- |
| AC01 route | тот же shelljourney, два прежнихBack, прежние asserts/timeouts | no extra bodyclicks/input/waits/retry/sleep | Exact source diff/count/order |
| AC02 passive callbacks | original Window.Callback вызывается once, return preserved | false/true/exceptionidentity; wrapperнеconsume | Synthetic forwarding table |
| AC03 schema/facts | focus/lifecycle независимы, closed enums/nulls/time/PID | commands не delivery, snapshot не sendfocus | Schema/control tables/rawJSON |
| AC04 cap/privacy | earliest64records, max3windows/4pendingcommands | 65event→overflow+dropped+INCOMPLETE, no rawpayload | Bounds/flood/privacy fixtures |
| AC05 cleanup | original callback restored, listener removed in finally | assertion/forwardexception/setup partialfailure сохраняются | Synthetic cleanup + sourceaudit |
| AC06 evidence | exactSHA raw XML/log records, oldRED retained | missingcallback != undelivered; normalPASS != causefixed | Independent artifact audit |

## Обязательные cases

1. Перед/после каждого из двух существующихBack commandmarker только asyncenqueue с testthread, без новых mainwait/barrier.
   Command focus/lifecycle=null; snapshots/install wrapper только внутри существующих runOnMainSync в waitForScreen/onResumed при activeprobe.
2. Dispatch/request observations отделены от callback: requestedBack не доказывает delivery, callbackreceipt не доказывает navigation.
3. Window.Callback forwarding: delegate false возвращает false, true→true; та же exception instance выходит наружу.
4. Observer capture не вызывает повторный dispatch, не consume, не меняет arguments и не создаёт Backcallback/action.
5. Остальные Window.Callback methods проходят originaldelegate неизменённо, без дополнительного behavior.
6. Focus callbacks с true/false записывают только разрешённые flags; никаких requestFocus/IMEhide/scroll/preconditions.
7. Collector exact64records retained; event65 не расширяет коллекцию, explicitdropped increment, seq означает mainacceptorder, cap documented; sourceElapsed может идти немонотонно.
8. Послеdrop output остаётся bounded/valid closeddata; overflow/droppedtrue и INCOMPLETE; earliest64 не стираются; no rawexceptions/messages/text/KeyEvent dump/characters/windowhierarchy.
9. Classify owner через замкнутые roles/локальныеaliases; no rawidentitypointer/hashcode, input keycodes и text не логировать.
   Snapshotfocus относится только к своему sourceElapsed, не actualfocus в момент send; не сортировать timestamps как causalproof.
   Недоставленный к export marker означает INCOMPLETE; не ожидать/barrier ради полного лога.
10. Наличие callback допустимо при неизменном экранe: не делать outcome causalassert.
11. Отсутствие callback при существующем успешномBack допустимо: инойdispatchpath; не утверждать undelivered.
12. Finally после normal/assertion/callbackexception возвращает исходный Window.Callback, removes lifecycleobserver.
13. Частично завершённый setup и recreation требуют restore onlyownedwrapper; чужой replacement не перетирать.
14. Capture не добавляет waits/shellcalls, не блокируетUI/main; callback noIO/logging/reflection/network.
   Один экспорт в finally с prefix SHELL_BACK_OBSERVATION_V1, no inputdata. Максимум3windowrefs/wrappers,4pendingcommands.
15. Существующие route/assertions сохраняются дословно; прежние15s timeouts и дваBack без новых fallback/retries.

## RED, исполнение и пределы

Новаяobservability не обязана иметь фиктивный RED из missinghelper. СтарыйactualShellRED сохраняется неизменным.
Если syntheticforwarding тест обнаружит функциональныйdefect уже существующегоobserver — сначала конкретныйRED и причина,
но отсутствие нового API/коллектора не доказывает существующийproductiondefect.
До кода независимыйreviewer принимает exactspec+этотplan; root разрешает только test-side scope.
После кода root запускает обязательныеchecks/fullUIOrchestrator exactcandidate с неизменённымworkflow;
проверяющий сам читает raw XML и schema/logrecords/dropped, а не только author summary/screenshots.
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
