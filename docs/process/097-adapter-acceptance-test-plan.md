# #97: A04/I04 instance boundaries · независимый P-PORT v0.1

**DRAFT / NOT ACCEPTED / NO CODE OR RUNTIME GRANT.**
Тестировщик: `capture97_remaining_tests`; не автор S и будущей реализации ports.
Прочитаны agents/tester/INSTRUCTIONS.md, TOOLS.md, шаблон плана и S-PORT v0.1.
Issue: [#97](https://github.com/Poltava49/stella_android/issues/97).
Адресат: root и отдельный независимый reviewer до зависимого кода.

## Версии и границы

S-PORT: [097-adapter-acceptance-seams.md](097-adapter-acceptance-seams.md),
commit `1bc3461ca6e88054804333974d1effcd566dcb81`, SHA256
`cbddaf54aef441e66531b926de371b88000ba00423423b4d273dd5054b22115e`.
Этот P находится в отдельном worktree `samantha-97-adapter-acceptance-plan-worktree`,
ветка `test/97-adapter-acceptance-plan`, база равна этому commit S.
Ревью принимает точный commit и SHA256 P после его фиксации.

Прежние S-CAP/P-CAP v1.2 остаются нормативными:
[спецификация](../specs/capture-backend-draft.md), SHA256
`781fc53111c734e53c165d8b914b8479c3ecf563853ed9aff6eaff3994a8fb93`;
[план](capture-backend-test-plan.md), SHA256
`2ddbb8e811ff0edca1c175392ba24d092b49c70d584a6411dab1dda3f1a25c44`.
Их 104 scenario identities сохраняются. Этот план дополняет доказательства A04/I04,
не заменяет другие identities и не объявляет hardware или весь parent принятым.

Исходный production HEAD: `73bfae54594dd28df3a2fe59a0e0f3fc4972ed4a`.
42 прежних independent methods, legacy Service fixture и шесть новых methods
`eb3cb225c988756182df060720c0ff412fd3a52f` сохраняются. Последние шесть пока SOURCE_ONLY,
не приписывать им runtime PASS. Исходные P05 RED/GREEN и остальные доказательства
сохраняются; изменение production ports требует актуальной проверки точного candidate,
а не переоценки старого CI как нового.

## Матрица до реализации

| Область S-PORT | Нормальный oracle | Отказ, граница, отмена | Проверка и доказательство |
| --- | --- | --- | --- |
| Ownership forwarding | Ровно четыре метода; production forwarder держит тот же AudioOwnership; реальные ticket/result references неизменны | null beginUse, REVOKED/IGNORED, false cleanup не превращаются в success; нет issuance, catch или другого monitor | O01 source diff и локальные real-gate assertions; production wiring audit |
| A04 | Actual finishUse(reserve)=CURRENT до revoke; следующий beginUse(construct)=null; construct0; NOT_STARTED cleanup CONFIRMED | Отдельно REQUESTED и COMMITTED; authority запрещает новое acquire; foreign gate нет effects | A04-R/A04-C: production delegate + production OwnedCaptureRecorder + real ownership + controlled driver; latch trace |
| I04 FIFO | Actual Android backend создаёт callback bodies; captured handler/executor доставляют каждый callback один раз в enqueue order | Все шесть перестановок F/D/C; sentinel последний; callbacks worker-only | I04-1..6: actual backend, HandlerThread, controlled callback platform; event/thread trace |
| I04 monitor | Для каждого класса callback controller завершает actual local gate operations до освобождения callback barrier | Пока callback held, gate не зависает; не использовать holdsLock как единственное доказательство | I04-MF/MD/MC: independent controller FutureTask с bound2s |
| Callback ledger и identity | Две backend instances получают разные callback objects; unregister/abandon получают точные исходные objects | REQUEST_GRANTED/DENIED и partial registration throws не стирают ledger; errors не превращаются в пустой success | B01/B02: finite instance fixture; source map; original Throwable identity |
| Сохранение scope | Factory/reserve без audio acquisitions, прежний service wiring и все guards/order/constants | Новые requires, owners, polling/timeouts, mutable hooks, Intent injection запрещены | E01 source/blob inventory и прежние неизменённые oracle; full exact CI после grant |

## Общая среда и конечные bounds

Android instrumentation API33 ARM64 либо обычная CI-среда проекта. У каждого scenario
свежие local ownership/state/driver/platform instances. Нет AudioRuntime singleton
replacement, test runner replacement, reflection, private field access или глобальных
reset/seed. Все данные синтетические: owner71, foreign99, token73, callback class ids.
Не нужны PCM, transcript, настоящий AudioDeviceInfo, микрофон, сеть, модель или ASR.

Каждый новый JUnit scenario имеет прежний bound10s; ожидание latch/FutureTask максимум2s,
worker teardown join максимум2s. Перестановки оформляются шестью отдельными scenarios,
а не одним методом с потенциально шестью полными ожиданиями. Нет sleeps, polling,
рандомизации, retry-to-pass, увеличения timeouts или нового production watchdog.
Controller и worker — разные потоки. Main приложения не блокируется.
В finally открыть все held barriers, убрать собственные queued callbacks, выполнить
адресованный cleanup, quitSafely/join собственный HandlerThread. Не чистить package
и не останавливать чужой процесс. Runtime запускает root последовательно после grant.

## O01: настоящее ownership forwarding

Source inventory: CaptureOwnership содержит только canExecute/beginUse/finishUse/
completeCleanup с исходными core types. AudioCaptureOwnership хранит final исходный
reference; четыре bodies делегируют ровно один раз без обработки результата/errors.
Service создаёт forwarder над прежним ownership, delegate больше не обходит port.
Никакой новый AudioOwnership/authority/session не возникает в production wiring.

Controlled assertions используют real local AudioOwnership и production forwarder:
при owner71 acquire успешен, canExecute согласован с исходным объектом; real beginUse
возвращает ticket, повторный beginUse даёт null; исходный gate.finishUse(ticket)
возвращает CURRENT, после чего forwarder.finishUse того же ticket даёт IGNORED.
Следующая real attempt получена через forwarder ДО requestQuarantineUnknown;
её finishUse ПОСЛЕ requestQuarantineUnknown возвращает REVOKED;
canExecute false, denied beginUse null, failed cleanup остаётся false/quarantined.
Другой свежий local gate проверяет successful completeCleanup: исходный owner очищен.
Нельзя создавать UseAttempt напрямую или fake CURRENT/REVOKED для прохождения tests.
Отсутствие exception wrapping подтверждается буквальным source forwarding; реальные
непорождаемые gate исключения не изображаются подменой core.

## A04-R/A04-C: точная граница после finish reserve

Controlled route backend возвращает настоящий OwnedCaptureRecorder с controlled
RecorderDriver, созданный до platform effects. Его reserve отмечает текущую real
UseAttempt identity, полученную wrapper при beginUse. Wrapper хранит production
AudioCaptureOwnership и вызывает его finishUse ровно один раз. Только для этой
зарезервированной attempt после actual результата CURRENT выставляет entered latch
и ждёт release, затем возвращает неизменный CURRENT. Это instrumentation instance
wrapper теста, не observer или delay в production.

До release controller проверяет: finish reserve уже CURRENT; driver.construct0,
stop0/release0, cleanup/ACK отсутствуют, worker ещё внутри wrapper. Затем вызывает
actual authority.requestQuarantineUnknown. A04-C дополнительно вызывает
commitQuarantine с тем же receipt и проверяет true; A04-R оставляет REQUESTED.
Controller завершает revoke до освобождения barrier. После release следующий реальный
beginUse возвращает null. Trace фиксирует ticket identity и строгий порядок:

`reserve -> finish reserve CURRENT -> request [-> commit] -> construct begin denied -> reservation cleanup`.

Assert construct/start/read driver effects0; reservation release возвращает CONFIRMED
при NOT_STARTED; повторный её release возвращает CONFIRMED с нулём driver effects.
Production delegate выполняет свой cleanup и addressed ACK(token73,owner71,true)
ровно один раз, если captureQueued/resourcesAcquired arm-нуты как в accepted fixture.
Это confirmed отсутствие созданного recorder, не физическое освобождение микрофона.
Actual authority по-прежнему запрещает acquire99 и canExecute71, без повышения
REQUESTED/COMMITTED в CLEAR; чужой gate с отдельным active owner99 не меняется.
Повтор delegate cleanup не добавляет platform effects/ACK; до него проверить первый
исход отдельно. ACKtrue здесь не является снятием карантина.

Не переносить revoke внутрь reserve: это проверяет A03. Не делать revoke до actual
finishUse: это меняет expected completion на REVOKED. Не ставить worker sentinel
между синхронными operations и не надеяться на гонку по времени.

## I04-1..6: настоящий backend и captured delivery

Actual AndroidCaptureRouteBackend создаётся с application context, actual worker и
controlled callback-only platform. Port только запоминает переданные реальные
listener/callback/handler/executor references. Не копирует callback bodies. Возврат
реального AudioFocusRequest допустим через production createFocusRequest без
requestAudioFocus и без получения audio service ради создания request.
Все остальные callback platform действия — контролируемые counters/records.

На worker вызвать actual requestFocus, registerDevices и registerCommunication.
Проверить captured handlers === worker handler, объект focus request из create тот же,
что requestFocus получил; executor захвачен из actual backend, не сконструирован тестом.
Worker удерживается отдельным entered/release barrier до всех enqueue.
Controller доставляет F как `capturedWorker.post { capturedFocusListener.onAudioFocusChange(-1) }`;
D как `capturedWorker.post { capturedDeviceCallback.onAudioDevicesRemoved(emptyArray()) }`;
C через `capturedBackendExecutor.execute { capturedCommunicationListener.onCommunicationDeviceChanged(null) }`.
После последнего enqueue добавляет sentinel через тот же worker handler.

Закрытый список порядков: FDC, FCD, DFC, DCF, CFD, CDF. После release каждая проверка
требует exact trace с тремя исходными ids и sentinel последним; callback counters
ровно1, callback Looper === worker.looper. Values сохраняются буквально: focus=-1,
removed empty list, communication=null. До release callback counters0.
Не использовать отдельный тестовый executor вместо captured backend executor.
Любая потеря, duplication, inline delivery или перестановка — FAIL.

## I04-MF/MD/MC: callbacks вне ownership monitor

Отдельно для F/D/C actual callback вызывает user callback, который сигнализирует
entered и удерживается latch. Controller запускает другой поток и на настоящем local
AudioOwnership с owner71 выполняет canExecute(true), beginUse(non-null) и
finishUse(CURRENT), пока release callback ещё закрыт. Все три результата доступны
не позднее2s; worker по-прежнему находится в callback; затем finally открывает release.
Этот gate не fake. Source audit дополнительно подтверждает, что backend/platform
не захватывают ownership monitor и не добавляют собственного shared gate.
Проверка не доказывает OS delivery и не использует Thread.holdsLock как замену
независимой операции. Если controller не успел — сохранить FAIL/unknown, не увеличить bound.

## B01/B02 и E01: ledger, ошибки и legacy

B01: две actual backend instances на одном worker и две controlled platform instances.
После registrations callbacks, listeners и requests не общие. Unregister/abandon на
первой передают точные сохранённые references ровно один раз и не затрагивают вторую.
Повтор cleanup первой не вызывает новые platform effects. Callback второй по captured
executor продолжает доставляться. Прежние off-worker backend method guards остаются;
вызов каждого captured callback вне worker отдельно бросает IllegalStateException до
user callback, все три user counters0.

B02: конечные позиции requestFocus/registerDevices/registerCommunication; для каждой
отдельно RuntimeException r1 и Fatal f1 после сохранения переданных references в port.
Actual backend пробрасывает тот же Throwable; последующий соответствующий worker
abandon/unregister получает исходную identity, подтверждая ledger-before-effect.
Отдельно requestFocus GRANTED/DENIED возвращает прежний Boolean, abandon result
GRANTED/DENIED — прежний Boolean. Никаких catches/retries в production port.

E01 source audit сравнивает candidate с73bfae54 и отдельно с six-fixture commit eb3cb22.
Разрешены только два instance ports/wiring из S-PORT и механические constructor
обёртки старых local ownership arguments. Для каждого изменённого fixture argument
сохраняются inputs/assertions/oracles и реальная исходная ownership instance.
Список whitelist строится из exact diff до приёмки; глобальная замена assertions запрещена.
Остальные protected core/authority/CaptureState ACK CAS/OwnedCaptureRecorder/driver/
manifest/build/CI/native/model files остаются byte-identical. Poll100ms, route5000ms,
session600000ms, wake610000ms и sample limit1600 не меняются. Constructor production
platform не добавляет service lookups/acquisitions до worker action, иначе прежний
I03 NoServices oracle будет нарушен. Literal focus builder и registration handler/
executor сверяются со старым source отдельно от controlled callback tests.

## Переход и фактическая приёмка

Все строки этого плана сейчас NOT_RUN; это не test report и не разрешение запуска.
Reviewer принимает точные S-PORT/P-PORT до production; root оформляет code grant.
Независимый tester затем пишет новые A04/I04 fixtures и проверяет exact candidate;
разработчик не принимает свои результаты. Root сериализует нужную Android сборку,
finite instrumentation и обязательный CI нового SHA. Прежние достаточные проверки
не воспроизводятся для отчётности; затронутые forwarding/constructor paths являются
конкретной причиной регрессии на новом candidate. Commands и grants фиксируются
до runtime, результаты и original failures сохраняются один раз.

Hardware события Bluetooth/focus/device от AudioManager, физическое соответствие
маршрута и освобождение на ASUS остаются OPEN. I04 здесь означает actual backend
callback construction/check/forwarding и Handler/Executor FIFO с controlled platform.
Он не заменяет OS-integration: если обязательный AC требует настоящую доставку ОС,
это отдельная незакрытая аппаратная проверка, а не переименование controlled PASS.
Откат — адресный revert новой дельты; старые доказательства остаются, A04/I04 вновь OPEN.
