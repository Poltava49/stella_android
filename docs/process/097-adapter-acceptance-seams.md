# #97: instance boundaries for A04/I04 · DRAFT v0.1

**NOT ACCEPTED / NO CODE OR RUNTIME GRANT.** Архитектор:
`search92_semantic_contract`. База `73bfae54594dd28df3a2fe59a0e0f3fc4972ed4a`.
Прочитаны agents/architect/INSTRUCTIONS.md + TOOLS.md, AGENTS.md, CaptureDelegate,
CaptureState, AndroidCaptureRouteBackend, AudioOwnership и accepted S/P1.2.
Это одна узкая дельта к S/P1.2 для двух отсутствующих наблюдаемых границ.
Отдельный тестировщик составляет P; автор не принимает эту дельту.

## Неизменные требования и конкретные пробелы

S: docs/specs/capture-backend-draft.md,
SHA256 `781fc53111c734e53c165d8b914b8479c3ecf563853ed9aff6eaff3994a8fb93`.
P: docs/process/capture-backend-test-plan.md,
SHA256 `2ddbb8e811ff0edca1c175392ba24d092b49c70d584a6411dab1dda3f1a25c44`.
CAP-03/A04 требует revoke **после actual finishUse(reserve)=CURRENT**, но до
beginUse(construct). Revoke внутри reserve — A03, не A04. Worker.post sentinel не
попадает между двумя синхронными operation в start. Sleep/race не заменяет barrier.
CAP-02/I04 требует callback на worker в порядке enqueue и вне ownership monitor.
Controlled CaptureRouteBackend проверяет delegate, но не actual Android adapter.
Остальные104 сценария и принятые доказательства сохраняются; новые шесть fixtures
не переименовываются в прохождение этих двух границ.

## Единственная архитектурная дельта: два immutable instance ports

### Ownership forwarding surface

В CaptureBackend.kt добавить internal CaptureOwnership с ровно четырьмя методами:
canExecute(owner:Long):Boolean; beginUse(owner:Long):UseAttempt?;
finishUse(attempt:UseAttempt):UseCompletion;
completeCleanup(owner:Long,success:Boolean):Boolean.
Типы UseAttempt/UseCompletion — существующие core, без собственного issuance.
Production AudioCaptureOwnership хранит final reference на **тот же**
AudioRuntime.ownership и напрямую вызывает соответствующий метод ровно один раз.
Не ловит exceptions, не преобразует Boolean/nullable/enum/ticket identity, не создаёт
новый authority/ownership/session, не выполняет callbacks и не берёт новый monitor.

CaptureDelegate получает этот immutable interface вместо concrete AudioOwnership;
его operation/start/poll/cleanup алгоритмы и порядок эффектов буквально прежние.
AudioDiagnosticService передаёт instance forwarder над прежним ownership reference.
Все production проверки и cleanup реально проходят этот port. Нет mutable override,
setForTests, default fake, Intent provider, global observer или нового service runner.
Старым fixture constructor arguments разрешена только механическая обёртка прежнего
local ownership forwarder-ом; assertions/oracles/fixture inputs неизменны.

A04 контроллер использует настоящий local AudioOwnership и test-only instance wrapper
**над production forwarder**, а не fake реализацию gate. Controlled reserve отмечает
identity собственной reservation. Следующий finishUse wrapper вызывает real delegate
finishUse, сохраняет его CURRENT, сигнализирует barrier, ждёт release и возвращает
**тот же** CURRENT. Следующий construct operation ещё не начат; reserve operation не повторяется.
Controller после barrier вызывает actual authority.requestQuarantineUnknown(); при
необходимости отдельный committed-вариант — существующий commitQuarantine receipt.
Вызов делается после real finishUse, пока worker остановлен до следующего beginUse.
Никакой код в production не знает о barrier; все задержки живут в controlled wrapper.

Oracle A04: trace real finishUse(reserve,CURRENT) < requestQuarantineUnknown <
real beginUse(construct,null); construct0/platform build0; собственная reservation
в ledger и освобождена как NOT_STARTED=CONFIRMED; повторная release без platform
stop/release/construct; foreign owner/session не затронуты. REQUESTED/COMMITTED не
обходятся; новое acquisition не разрешено, пока actual authority запрещает его.
Не подменять release reservation доказательством physical cleanup или settlement.
Finally теста освобождает barrier и join-ит worker по прежним конечным deadlines.

### Callback-only Android platform surface

В отдельном AndroidCaptureCallbackPlatform.kt выделить internal interface и production
final implementation над application-context AudioManager. Только семь операций:
createFocusRequest(listener:AudioManager.OnAudioFocusChangeListener,worker:Handler)
:AudioFocusRequest; requestFocus(request:AudioFocusRequest):Int;
abandonFocus(request:AudioFocusRequest):Int;
registerDevices(callback:AudioDeviceCallback,worker:Handler);
unregisterDevices(callback:AudioDeviceCallback);
registerCommunication(executor:Executor,listener:OnCommunicationDeviceChangedListener);
unregisterCommunication(listener:OnCommunicationDeviceChangedListener).
Закрытый список: create/request/abandon + две пары; никаких recorder/route/mode новых портов.

createFocusRequest переносит прежний AudioFocusRequest.Builder без изменений:
GAIN_TRANSIENT, USAGE_VOICE_COMMUNICATION, CONTENT_TYPE_SPEECH,
setOnAudioFocusChangeListener(переданный listener, переданный worker).
Он создаёт только request object, не приобретает аудиоресурс. Остальные методы
один-к-одному вызывают прежние AudioManager API без dispatch, catch, retries или guards.

AndroidCaptureRouteBackend сохраняет собственные focus/devicesCallback/
communicationListener ledger и **сам создаёт прежние callback bodies**, checkWorker
и mapping. Constructor получает final platform instance; production factory всегда
передаёт production implementation. Backend вызывает createFocusRequest, сохраняет
request до requestFocus; callbacks сохраняются до registration, как раньше.
Бывший executor `{command -> worker.post(command)}` остаётся в actual backend,
без новой очереди, inline delivery или дополнительного post. Остальные backend методы
и worker guards не меняются. Port не заменяет весь CaptureRouteBackend.

В I04 тестируется actual AndroidCaptureRouteBackend с actual HandlerThread/Handler и
controlled callback-platform instance. Эта instance сохраняет **те callback objects,
listener, handler и executor, которые ей передал actual backend**. Не создаёт копии
callback bodies и не обращается к AudioManager/mic/Bluetooth. Production focus builder
можно вызвать делегированно для возврата реального request без requestAudioFocus.
Controlled port не меняет global backend factory или runtime singleton.

Oracle I04: на worker зарегистрировать focus/devices/communication, затем удержать
worker barrier. Controller последовательно enqueue-ит доставку focus через captured
worker.post, devices через captured worker.post, communication через **captured actual
backend executor**. Выполнить все шесть перестановок этих трёх классов и sentinel
после последнего enqueue. Вызвать exact captured listener/callback; допустимы focus=-1,
removed emptyArray и communication=null, не требующие реального AudioDeviceInfo.
После освобождения barrier trace callbackClass/Looper.myLooper == worker.looper,
ровно один callback каждого класса в enqueue order, sentinel строго последний.
Две backend instances не делят callbacks; unregister передаёт прежние identities.
Дополнительно callback блокируется latch: controller выполняет реальную local
ownership.canExecute/beginUse/finishUse до его release, подтверждая отсутствие
ownership monitor под user callback. Не проверять это одним Thread.holdsLock самого
worker и не подменять контроллерный независимый gate operation.

Это проверка actual backend callback construction/check/forwarding и actual
Handler/Executor FIFO. Она **не** доказывает, что AudioManager/OS реально поставит
Bluetooth/focus/device события. Соответствие production registrations тем же
handler/executor подтверждается source audit. Физические события/маршрутизация ASUS
остаются hardware OPEN. Запрещено называть controlled platform настоящей OS delivery.
Если I04 трактуется как обязательная OS-integration проверка, эта дельта её не закрывает:
нужен отдельный аппаратный протокол, а не переименование controlled теста.

## Область будущего кода, сохранение семантики и приёмка

Минимальные production файлы: CaptureBackend.kt (ownership interface+forwarder),
CaptureDelegate.kt (тип reference), AudioDiagnosticService.kt (instance wiring),
AndroidCaptureRouteBackend.kt (callback port wiring), новый
AndroidCaptureCallbackPlatform.kt. Независимые новые androidTest файлы A04/I04
пишет тестировщик; старые constructor arguments меняются механически отдельным whitelist.
CaptureState/ACK CAS, core AudioOwnership/authority, recorder driver/ledger, native,
resources, routes, polling/deadlines, permission и cleanup semantics не меняются.
Новых gates/requires/owners/leases, model/native budgets и watchdog нет.

До кода нужны отдельный P и независимое принятие exact S/P. Reviewer сверяет этот
closed method list, forwarding result/Throwable identity, production usages и
сохранение ledger-before-effect. Source comparison обязан показать семантическую
эквивалентность production forwarding и неизменные прежние barriers/order.
Затем только отдельное code grant и сериализованные root сборки/finite instrumentation.
Существующие успешные P05/полные проверки не повторяются без новой затронутой причины;
после изменения production нужен exact candidate CI и независимое review.
У всех новых runtime AC сейчас NOT_RUN. Эта запись не формальный grant и не приёмка.
Откат — адресный revert двух instance ports и wiring; старые evidence сохраняются,
A04/I04 вновь OPEN. Root решает переход, автор не принимает свою дельту.
