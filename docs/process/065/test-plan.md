# Независимый план проверки #65 — 1.0

Tester /root/asr_repeatability_reviewer; не автор реализации и не reviewer своего плана.
База4f1ee4203ee8a01d5c14413df542fd9fa356847a; tester INSTRUCTIONS/TOOLS прочитаны в назначенном worktree.
Вход: [S65 1.1](../../specs/065-llm-terminal-observer.md), commit `db2fcae80c2c54b1dbc451c0055f190824f949c7`;
SHA256 `14b75d411de25f8330751040fba9a9e00d9c75fe4d0344e95dffe135ff1c17e8`.
Дополнительный source audit: /tmp/samantha-trim-test-audit.md, без самостоятельной приёмки продукта.
NOT EXECUTED / NOT ACCEPTED. План принимает отдельный независимый reviewer до зависимого кода.
Область записи tester: только этот план. Код/build/CI/эмулятор/сеть не изменять/не запускать.

## Матрица до кода

| AC | Положительный случай | Отрицательный/граница | Evidence |
| --- | --- | --- | --- |
| AC-01 terminal | armed currentfresh request DONE/LIMIT и !busy допускает дальнейшие строгие asserts | IDLE/доarming/прошлыйresult не завершение; BUSY необязателен | Synthetic observer table + realtestsource |
| AC-02 failfast | terminal cancellation немедленно распознана | CANCELLED/ERROR/OVERFLOW/INVALID отвергнуты, не skip/assume/returnPASS | Controlled queuedprecancel/typed failure |
| AC-03 budget | одна monotonic deadline120000ms перед confirm | now=deadline exhausted; никакого второго120s для close/UI/barrier | Fakeclock boundary + sourceaudit |
| AC-04 oracle | create/generate/close1, native0/1, DONE/LIMIT, editedprompt и непустой UI | cancelled/error/empty/invalidUTF8/partialerror не nativePASS | Existing strictnative asserts unchanged |
| AC-05 lifecycle | passive extra subscriber без нового owner-request, finallyunsubscribeown | callback не блокирует/не throws, assertions на testthread; failures cleanup preserved | Source/API + synthetic callbackcases |
| AC-06 scope | только принятые testfiles, exactcandidate checks | oldRED/trimhistory неизменны, no productionguards/ASRoracle/CI changes | diff/log/XML/SHA/reviewer |

## Обязательные cases

1. Доarming IDLE и старые DONE/CANCELLED игнорировать; fresh instance initial IDLE/!busy/nootherjobs проверяется отдельно.
2. Послеarming IDLE и все busytrue updates игнорировать; settled BUSY/STOPPING считать unexpectedFAIL.
   DONE/LIMIT при busytrue не принимать; INSTALLED/DELETED!busy тоже unexpectedFAIL.
3. Быстрый DONE!busy без BUSY callback допустим: publish вычисляет state при delivery; seenBUSY не предусловие.
4. CANCELLED!busy и busytrue STOPPING различимы: STOPPING ждёт settled terminal, terminal CANCELLED failfast.
5. ERROR/OVERFLOW/INVALID дают безопасную закрытую диагностику; no rawprompt/modelpath/message/stack/nativeaddresses.
6. Нет terminal до deadline → явный timeoutFAIL; безопасная граница deadline-1 ещё допустима, deadline/+1 исчерпаны.
7. Terminal на119999ms оставляет1ms прежнего budget; дополнительный closewait не получает новые120s.
8. Clock monotonic через existing elapsed source, не wallclock; fake clock boundary для pure testhelper только после accepted API.
9. Passivecallback записывает atomic result+latch, не assert и не ждёт main; terminalfirst outcome не затирается поздним callback.
10. Observer token отделён от Voice requestowner; finally удаляет только его, не вызывает cancellation от имени activity.
11. Synthetic cancellation queueedge0 на existing test-onlyreflectionworker: admission→cancel→release→CANCELLED/busyfalse;
    factory/create/generate/close0. Assert observer отвергает исход как success, а не ждёт отсутствующий close.
12. Existing create/load/generate cancellation cases и native-success UI assertions остаются, no timeout increase/retry.

## Доказательства и исполнение после принятия

ActualRED run52163994745/exactmain4f1ee42 уже подтверждён: VERIFY CANCELLED доfactory, oldclosewait120s.
Это дефект observation/диагностики, не доказанный дефект productioncancel и не trimcausefix.
Functionalfixture различает timeout и bounded explicitterminalfailure; missingnewhelper не RED.
Для чистого observer table доhelper нет фиктивного failing compile как доказательства дефекта.
Сначала exactspec+этотplan принимает независимыйreviewer, затем root разрешает test-only реализацию и functionalfixtures.
Команды после кода задаёт root для принятого testclass: existing fullUIOrchestrator suite неизменна;
optional filtered VoiceQuestionRuntimeTest только при отдельном разрешении окружения, без нового ASR эксперимента здесь.
Сохранить actualRED, syntheticcase XML, exactcandidate/nativecaseXML/fullCI separately; каждый CANCELLED nativecase остаётсяFAIL.
Полноценный GREEN strictnative test требует native success; улучшенная диагностика не делает среду устойчивой к trim.
Никаких подавлений callbacks/guards, skipped nativecase, reducedoracle, повторовдоPASS, аппаратных выводов/закрытия#53/#59.

## Уточнения для S65 1.1 после решения AC06

ActualbaseRED52163994745 и sourcecounterexample close-only predicate сохранить; неисправный новый adapter ради RED запрещён.
Existing edge0 уже покрывает productionprecancel; новыеfunctionalfixtures проверяют новыйobserver, не именуютсяproductionRED.
СвежийRED обязателен только для нового доказанного дефекта существующего behavioralSUT; иначе prioractualRED+counterexample+
functionalGREEN новогоhelper достаточны. Решение reviewer /tmp/samantha-065-ac06-precode-decision.json,
SHA256 d722371356382b1fecb5a1c4b99e46e3a6f2b7243a28947c2e2f179711a7c745.
Settled BUSY/STOPPING/INSTALLED/DELETED также unexpectedFAIL; busytrue updates любыхstatus игнорируются поS65.
Callback послеdeadline не даётsuccess даже до пробужденияawaiter; firstterminalimmutable.
DONE/LIMIT!busy требует closed.count0 до waitForIdleSync/UI; closeexception→ERROR, latchfinally не successproof.
Успешныйclose counter1 отдельно; observer ничего не закрывает/countdown. No new requestowner/tokenreuse.
Unsubscribe своегоobserver после test_exit и finishAndEmit в защищённомfinally до Scenario.close/FIRST_PAUSED,
включая exporterexception. Closedrecorder игнорирует observer-unsubscribe CANCELREJECT; first_cancel_seq не меняется.
Cleanupfailure сохраняется suppressed подprimary или самFAIL; никаких trace/memoryschema/assertions изменений.

## Runtime source oracle и контрольные команды

Проверить initial IDLE/!busy на main и arm непосредственно перед первым ask.performClick в том же mainturn;
два исходных ask.performClick сохранить. Никаких других запросов на freshcoordinator и переиспользования owner.
Сохранить native editedprompt equality, PCM wipe, освобождение DictationCoordinator/AudioRuntime до create,
created/generated0 до confirmation, create/generate/successfulclose1 после; nativeResult0/1 и DONE/LIMIT!busy.
UIanswer непустой, без U+FFFD/think, ask disabled, memoryfile отсутствует; прежние tracing/diagnostic assertions,
workerBarrierForTests и @Test300000 не меняются. Поздний closeerror не допускает success по уменьшившемуся latch.
Callbackfirstresult immutable, unsubscribe закрываетobservergate; callbacks послеcleanup не меняют принятый итог.
Fixtures normal/failure/exportexception/cleanupthrow проверяют cleanup точно после test_exit/finishAndEmit,
но до ActivityScenario.close/FIRST_PAUSED; own token не меняет готовый trace/first_cancel_seq.
Предлагаемый controlclass LlmTerminalObserverTest проверяет фактический helper, source/table scopes выше;
root фиксирует exactselector после реализации: :app:connectedDebugAndroidTest с class selector только controlfixtures.
Nativecase исполняется в existing fullUIOrchestrator suite неизменённого workflow exactcandidate; отдельныйfilterednative
запуск и новыйASR repro не разрешаются этим планом. Root выполняет compile/обязательныеchecks/ownCI без retryдоPASS.
Tester сохраняет command/exit/XML/rawtrace/SHA/run/job/artifact и firstfailure, проверяет фактические counters/typedoutcome.
Если freshnativecase CANCELLED, AC-04 остаётся BLOCKED/FAIL несмотря на helperGREEN; fullcandidate не принимается.
Откат только test-only scope поrootпроцессу; сохраняет actualRED и честно возвращает close-only limitation.
