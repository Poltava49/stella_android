# #78: cached actual-send source guard — дополнение 1.0

## Статус и исходное доказательство

DRAFT до отдельного независимого расширения плана и precode review. Это узкая
дельта к S78/UV-03/UV-04/AC-05, не новая функция и не grant к D. Четыре принятых
документа не меняются. Writer `/root/unified89_writer` повторно прочитал
technical-writer INSTRUCTIONS/TOOLS; архитектор root. Source baseline integration:
`2e4441c4d02036410877eed3aaf0d33c3570249f`.

Прочитаны FullSpeechControls, FullSpeechCoordinator, AndroidSpeechDriver и
FullSpeechVoiceBoundary. Установлен **source counterexample**, не runtime RED:
Controls.additionalAccess читается через nativeAccess/freshAccess в worker
maySend, затем driver.routeMatches может блокироваться. Последний
maySendCached вызывает work.authorized → Controls.authorized, который читает
accessGranted и offer/device/host flags, но не SourceAuthority.isValid.
Пока все source leases уже false, но main revocation callback ещё не доставлен,
accessGranted/source могут оставаться прежними. После routeMatches cached guard
может разрешить speakText; в AndroidSpeechDriver последний cachedAuthorized
после routeMatches также замыкается на тот же predicate без source lease.

Нельзя исправлять это вызовом старого additionalAccess из authorized: старые
closures могут читать Android/Views. На финальном cached boundary требуется
отдельное гарантированно неблокирующее чтение. Никаких native/runtime экспериментов
для этого заключения не запускалось; первичный source counterexample сохраняется.

## Точный API и семантика

В FullSpeechControls добавляется optional parameter cachedSourceAccess default true.
Точный порядок сохраняет **старую trailing-lambda семантику additionalAccess**:

```kotlin
internal class FullSpeechControls(
    private val activity: Activity,
    layout: LinearLayout,
    private val sourceKind: String,
    private val cachedSourceAccess: () -> Boolean = { true },
    private val additionalAccess: () -> Boolean = { true },
)
```

На baseline старые production callers: MemoryActivity/LocalAnswerActivity с
тремя аргументами и VoiceQuestionActions с trailing lambda. Все продолжают
использовать cachedSourceAccess={true}; прежняя lambda остаётся additionalAccess.
Нельзя просто дописать новый lambda-параметр последним и молча перенаправить
старый voice-question guard на cached worker path. Named additionalAccess также
сохраняет значение. Проверяется полный constructor-call inventory после интеграции.

Controls.authorized(offer,device) сохраняет все прежние условия и дополнительно
требует cachedSourceAccess()==true. Этот predicate вызывается каждый раз,
когда прежний authorized достигает новой проверки, без кеширования результата
на время операции. RuntimeException именно от cachedSourceAccess превращается
в false, без логирования private exception и без fallback на true. Fatal Error
не скрывается. False означает отсутствие разрешения на текущую отправку;
существующий coordinator ACCESS_LOST/cancel/cleanup остаётся прежним.
Не менять permissions, nativeAccess/freshAccess, route/voice/consent guards,
worker lifetime, lease release или callbacks других источников.

cachedSourceAccess обязан быть read-only/nonblocking/worker-safe: только чтение
volatile cached access/current immutable selected source и monotonic
SourceAuthority.isValid. Никаких Views, coordinator methods, IO, platform services,
locks с ожиданием, callbacks/dispatch, allocation входного текста или нового owner.
Старый additionalAccess не переиспользуется автоматически как cachedSourceAccess.
Default true эквивалентен отсутствию именно **нового web guard**, а не снятию
старых guards или согласия.

WebSearchSpeechBinding создаёт один pure predicate для своего текущего source:
volatile binding access && selected SourceAuthority.isValid. Он передаётся явно
именованно **и** как additionalAccess, **и** как cachedSourceAccess. Main-only
panel.isCurrent/sourceUri/Views проверки выполняются отдельно при selection/
lifecycle и обновляют cache до выдачи offer; worker их не вызывает. Смена source
сначала clear old controls offer/cache, потом новая identity/lease. Старый offer
не становится текущим только из-за true cache для нового source.

Это явное узкое исключение из слов S78 «неизменный FullSpeechControls»:
меняется только новый cached web-source predicate. FullSpeechCoordinator,
AndroidSpeechDriver и FullSpeechVoiceBoundary не требуют изменения алгоритма:
их существующие финальные cached guards получают новую проверку через closure
Controls.authorized. Нельзя выдавать их старый код за уже выполненную source
lease проверку до данного дополнения.

Гарантия точна: если lease уже false **до последнего cached guard**, отправка
отклоняется, включая удержание блокирующего routeMatches. Не заявляется
атомарность произвольного Java predicate-read и последующего физического engine
вызова при preemption между ними. Предыдущие guards/cleanup и условия планов
сохраняются; новый bypass или усиленное пользовательское requires не добавляются.

## Независимое расширение проверок и ownership

В D ownership добавляется FullSpeechControls.kt, только constructor/default и
новый cached predicate в authorized. WebSearchSpeechBinding — D; новые узкие
synthetic тесты writer/tester плана распределяет root. Production callers49
не переписываются ради обхода. Existing constructors/поведение49 и их assertions
проверяются неизменёнными regression tests.

Расширение независимого плана до кода должно задать:

- Held routeMatches gate после предыдущего maySend/freshAccess. Затем retire все
  source leases до доставки callbacks, сохранив old accessGranted=true;
  отпускание route gate ведёт к финальному cached check=false и send count0.
- Отдельную final-boundary проверку существующего FullSpeechVoiceBoundary.send
  с route blocking и cached predicate, который читает тот же отозванный lease:
  actual speak closure count0. Никаких живых engine/native вызовов.
- Свежий current source + явный consent сохраняет один exact synthetic send;
  до consent factory0, cancel/stale source дают0, RuntimeException нового cached
  predicate fail closed. Старые voice/route/permission/revocation guards не ослаблены.
- Default true для трёх baseline production callers сохраняет прежнюю семантику;
  trailing lambda voice-question не оказывается на worker-only новом параметре.
  Source audit closure/call chain показывает live lease read именно на последнем
  cached guard; одного main callback/observer или earlier freshAccess недостаточно.

Это уточнение доказательств существующих UV-03/04/AC-05, не новая product AC.
Отдельный tester фиксирует exact supplement+extension, reviewer принимает их
до D; никакого dependent code по одному этому документу. Пины, raw failures и
исходный counterexample сохраняются вне принимаемых файлов. Full local/ownCI,
exactSHA независимые проверки и все старые product/hardware/billing ограничения
сохраняются. Откат — обычный revert узкой дельты без данных/моделей/ключа/reset.
