# Диагностика отмены голосового вопроса до создания Qwen

## Назначение и версии

Задача: [#55](https://github.com/Poltava49/stella_android/issues/55). Версия спецификации: **1.2**. Редакция 1.2: отдельный технический писатель `main_transfer_v2_writer`. База S: `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`. Исходный main B: `b111f7a42b141f832b80dbee7903b87de3d11d12`. Технический писатель: `voice_admission_spec_writer`. Архитектор и интегратор: `root`. Разработчики: `root`, `android_process_developer`. Отдельный тестировщик: `full_speech_v11_test_planner`. Независимый ревьюер: `main_transfer_reviewer`.

Спецификация следует [шаблону](../spec-template.md) и [передаче роли](../../agents/templates/handoff.md). Контекст и границы передачи закреплены в [spec-notes](../process/055/spec-notes.md). Отдельный план тестировщика версии 1.2 должен находиться в `docs/process/055/test-plan.md`. Прежний план 1.1 не принимает новое исключение синхронизации. Первый D12doccommit `351a2b2` не принят и не разрешает реализацию. Обновлённый D12 — будущий коммит точных spec1.2, notes1.2 и независимого plan1.2; его независимое precode-принятие обязательно до I12, первого зависимого изменения теста. Предварительное согласие ревьюера с границами изменения не является принятием D12. Точный коммит документов, SHA-256 их байтов и независимое precode-решение сохраняются вне принимаемого коммита. Документ не является выполненной проверкой, formal receipt или разрешением реализации. До независимого принятия точных спецификации и плана разрешены только документы.

## Цель и границы

Нужно различить наблюдаемые пути отказа голосового вопроса: отправка не допущена; worker не начал работу; отмена при проверке модели; вход в `Engine.create()` до его assertions; вызов native create; отмена по сроку, состоянию доступа или собственному memory callback. Это наблюдение причин, а не исправление неизвестного дефекта.

Первичный контрпример сохранён: C53 `6e0320262d94653a69a936365755062d51966352`, [CI 52025477877](https://github.com/Poltava49/stella_android/actions/runs/52025477877), attempt 1. `check` и `android` успешны; UI: 199 исходных методов, 198 успешных, один отказ, без error/skip. Отказ `VoiceQuestionRuntimeTest.licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen`, line 150: ожидание `closed.await(120, TimeUnit.SECONDS)` вернуло false. Поздние проверки native result, непустого ответа, single-session и отсутствия записи памяти не достигнуты.

В исходном log PID 20961, Activity `8c50aac`: `review_wait` line 172 имеет PASS/COMPLETED, видимое непустое поле и Qwen counters 0/0; `test_exit` line 632 имеет FAIL/CANCELLED, скрытые поле/Ask и counters 0/0. Оба record идут до первого PAUSED line 636. Counter `created` увеличивается после трёх assertions в `Engine.create()`: ноль не доказывает отсутствие входа в эту функцию. Проверка модели предшествует factory/create. Причина остаётся **UNKNOWN**. Memory trim другого PID не доказывает callback приложения. Совпадение production deadline и test wait по 120 секунд не доказывает причину.

Нельзя менять бизнес-поведение, устранить отмену отключением guard, повышать 120-секундные сроки, менять Qwen/fixture, фильтровать или пропускать тесты, выполнять blind same-SHA retry. Диагностический новый SHA/run имеет заранее принятый информационный результат. Его успех не объявляет историческую причину устранённой; повторный отказ сохраняется целиком и передаётся на отдельный принятый scope исправления.

### Второй сохранённый отказ и граница редакции 1.2

Диагностический кандидат C2 `9b849e047976eb40617273704eaf752ebe1982a1` (тот же C55) получил отдельный отрицательный результат: [CI52034799102](https://github.com/Poltava49/stella_android/actions/runs/52034799102), attempt1. Raw UI XML содержит215 методов:214 успешных,1failure,0error/skip. Единственный отказ — `FullSpeechIndependentUiTest.newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer`, line333, исходный `assertFalse(device.hasObject(...full_speech_consent_panel))` после `secondEntered.await(5, TimeUnit.SECONDS)`. Причина этого отказа **UNKNOWN**. Несвежая accessibility иерархия — только гипотеза. До новой проверки не установлено, оставалась ли панель в Activity tree. Поздние stalePositive/BUSY/ERROR/noSpeech/generation3 assertions в этом методе не достигнуты и не считаются успешными.

В этом же C2 run `VoiceQuestionRuntimeTest.licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen` успешен:29.053s; оба исходных41-key records имеют outcome pass, Qwen0/0→1/1; новый trace имеет37 records, TERMINAL SUCCESS, dropped0, PID22771/gen1/host35281578 и terminal до первого PAUSED. Это наблюдение отдельного запуска, не software acceptance всего C2, не доказательство исправления historicalC53 cause и не объяснение C2 failure. Оба первичных отрицательных результата, raw XML/logs и не достигнутые oracles сохраняются неизменно. #55 и #53 не приняты; main и integration не изменены.

Редакция1.2 добавляет только наблюдение состояния Activity, ограниченную синхронизацию внешнего accessibility наблюдения и busy guard перед stale click в одном существующем UI методе. Это не product fix и не доказанная причинная коррекция. Все диагностические типы, hooks, схема21, budgets, generation/host classifier, defaults, release privacy и исходные runtime41/oracles редакции1.1 сохраняются.

### Разрешённые файлы после precode-принятия

Изменения в `app/src/main/java/com/samantha/assistant/` ограничены:

- `SamanthaApplication.kt`, `VoiceInputActivity.kt`, `VoiceQuestionActions.kt`, `LocalLlmCoordinator.kt`, `DictationCoordinator.kt`: только typed trace calls, захват контекста наблюдения и метки происхождения. Исходные решения, guards, порядок действий, блокировки владения, сроки и cleanup сохраняются.
- Новый `VoiceAdmissionTraceTypes.kt`: закрытые типы контекста, enums и примитивов. Без logger, сериализованных ключей, буфера, хранения текста или включения наблюдения.

Варианты: новый `app/src/debug/java/com/samantha/assistant/VoiceAdmissionTrace.kt` содержит ограниченный выключенный по умолчанию recorder; новый одноимённый файл в `app/src/release/` реализует тот же вызываемый API как no-op. Запись logger/сериализатор/проверки находятся только в `app/src/androidTest/java/com/samantha/assistant/`: существующий `VoiceQuestionRuntimeTest.kt` и новые `VoiceAdmissionTraceTest.kt`, `VoiceAdmissionTraceAssertions.kt` при необходимости. План до кода закрепляет новые additive test methods и их число. Документы — этот файл, `docs/process/055/spec-notes.md`, `docs/process/055/test-plan.md`.

Редакция1.2 расширяет allowlist ровно одним путём: `app/src/androidTest/java/com/samantha/assistant/FullSpeechIndependentUiTest.kt`. В нём разрешена только правка метода `newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer` по контракту ниже и необходимый import `android.view.View`, если не использовано полное имя. Это15 разрешённых путей суммарно вместо14; других новых путей нет. Все существующие production files относительно C2 остаются byte-for-byte неизменны; диагностический scope1.1 не реализуется повторно и не расширяется.

Другие файлы, Gradle/workflow/зависимости/Native/JNI/core/models/assets/manifest/версии/формат памяти/продуктовые функции не меняются. Добавление пути требует новой версии контракта и precode-review. Main-перенос #53, закрытие старых PR, аппаратная приёмка, install kit и изменение GitHub settings вне #55.

## Контракт наблюдения панели и синхронизации теста 1.2

После принятия D12 разрешены ровно три вставки в указанный метод:

```kotlin
a.onActivity {
    it.submitQuestion("Different second question")
    assertNull(it.findViewById<android.view.View>(R.id.full_speech_consent_panel))
}
assertTrue(secondEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
until { !device.hasObject(By.res(context.packageName, "full_speech_consent_panel")) }
assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
a.onActivity {
    assertTrue(llm.snapshot().busy)
    stalePositive.performClick()
}
```

Новый `assertNull` исполняется на main thread в том же `onActivity` непосредственно после исходного `submitQuestion`, до возврата в instrumentation thread. Он проверяет отсутствие View в текущей Activity tree сразу после production Ask body. Это дополнительный oracle; его нельзя вынести после ожидания, заменить проверкой visibility или опустить.

После неизменного `secondEntered.await(5, TimeUnit.SECONDS)` существующий helper `until` ожидает ровно отрицательный predicate `!device.hasObject(...)` на том же resource selector. Используется уже заданный helper timeout15000ms; реализация helper, timeout и обработка его неуспеха не меняются. Ожидание с неизменным конечным `assertFalse` даёт accessibility иерархии ограниченное время отразить отсутствие панели; оно не доказывает stale-cache cause и не разрешает скрыть оставшуюся View. Фиксированный sleep, catch/suppression assertion, early return, retry метода, filter/shard/skip или timeout increase запрещены.

Третья вставка — `assertTrue(llm.snapshot().busy)` в том же исходном `a.onActivity`, непосредственно до неизменного `stalePositive.performClick()`. Существующее accessibility ожидание15s может пережить исходное ожидание второго engine10s; поэтому завершение ожидания само по себе не доказывает, что stalePositive проверяется в BUSY. Новый guard требует наблюдаемого busy=true непосредственно перед click. Если worker уже перешёл в ERROR, получается честный FAIL; нельзя ждать нового BUSY, повторять click, удерживать worker дополнительным lock или менять его сроки. Snapshot и click не атомарны: гонка после snapshot не объявляется исключённой. Guard не заменяет последующие исходные BUSY/ERROR/noSpeech/generation3 assertions.

Исходный `assertFalse` и все остальные существующие assertions сохраняются. Следом должны реально исполниться stalePositive.performClick, BUSY/unreadable/zero factories/empty chunks, ERROR/unreadable/no speech и третье поколение с ровно `Synthetic answer generation 3` и factory1; finally и release/reset/shutdown не меняются. Все существующие5s/10s/15s и остальные сроки остаются прежними. Число методов неизменно:167core и215UI (199 исходных+16 recorder). Не меняются guards, production behavior, SDK/models/workflow, источник Qwen, fixtures, token budget или runtime deadlines.

Если новый main-thread assertion, ожидание, busy guard либо любой последующий oracle не пройден, это новый сохранённый отрицательный результат и блокер приёмки. Не подгонять тест или продукт под гипотезу. Требуется отдельный causal review и новый принятый scope до иной правки. Новый candidate SHA проходит новые обязательные local checks, fresh core и собственный полный exact-SHA CI check/android/ui с независимыми tester/reviewer. Нельзя повторно запустить failed C2 как новый diagnostic retry или назвать его runtime PASS приёмкой всего кандидата. D12 сам не содержит эту реализацию; I12 начинается только после принятия документов.

## Контракт наблюдения

### Включение, поколения и независимость поведения

Обычный debug app не пишет и не хранит trace. Только androidTest прямым internal API может `arm` один статический case `VOICE_QUESTION_RUNTIME` либо `RECORDER_CONTRACT_TEST`. Нет активации через Intent, UI, URI, файл, сеть, env или настройки. Нет подписчика или произвольного callback, вызываемого обратно из production hook.

Каждый успешный arm получает положительный process-local `gen` в `1..2147483647`. Второй arm при активном поколении отклоняется без очистки первого. Переполнение generation counter запрещает новое включение и даёт диагностический UNKNOWN, без влияния на продукт. Новый arm разрешён только после явного disarm предыдущего поколения. Операции capture/mark/snapshot/finish/disarm связываются с конкретным поколением. Контекст асинхронного задания захватывается при исходном допуске/постановке и передаётся до его наблюдаемых стадий; событие старого поколения отклоняется без append/переноса в новое. Если при этом активно новое поколение, отказ учитывается в его sticky dropped, а terminal получает UNKNOWN: событие не приписывается новой причине. При отсутствии активного поколения событие просто не хранится. Совпадение PID само по себе не связывает задания.

`host` — только ephemeral `System.identityHashCode` целевой Activity, signed 32-bit либо null для глобального события. Не использовать className, token, UUID, model path, user/device identifier. Тест связывает target PID/host до `REVIEW_READY`; неизвестная или несовпадающая связь остаётся UNKNOWN. Глобальный callback имеет host null и не выдаётся за callback конкретной Activity.

Hook принимает только заранее типизированные primitive/enum значения и контекст. Он не принимает String/Throwable/PCM/prompt/answer/model или произвольный исполняемый observer. Не вызывает storage/native/сеть, не запрашивает заново permission/lock/UI/model ради лога, не ставит работу в очередь, не меняет cancellation/admission и не бросает исключение в продуктовый путь. Нельзя захватывать продуктовую блокировку из recorder или вызывать продукт из-под его lock. Для необходимой отметки внутри существующего lock допускается лишь ограниченная запись заранее выделенных primitive slots; сериализация, logger, копирование snapshots и дорогая работа там запрещены. В release capture возвращает неактивный контекст, mark ничего не делает: без clock, buffer, logger и включения.

Наблюдение даёт ограниченную нагрузку и может влиять на расписание потоков. Поэтому оно не является доказательством полного отсутствия гонок или исправления исходного сбоя. Потеря наблюдения не меняет исходный результат операции.

### Фиксированный API и разделение реализации

Общие определения находятся в `VoiceAdmissionTraceTypes.kt`: immutable opaque `VoiceAdmissionTraceContext` с process-local `gen`, enums `VoiceAdmissionCase`, `VoiceAdmissionEvent`, `VoiceAdmissionOrigin`, `VoiceAdmissionStage`, `VoiceAdmissionReason`, `VoiceAdmissionResult`. Case имеет только `VOICE_QUESTION_RUNTIME`, `RECORDER_CONTRACT_TEST`. Остальные enum значения ровно соответствуют таблице/спискам ниже. Контекст не является product token, permission или полномочием отмены.

Обе variant реализации `internal object VoiceAdmissionTrace` дают production API:

| Метод | Фиксированная сигнатура и смысл |
| --- | --- |
| `capture` | `capture(): VoiceAdmissionTraceContext?`; active debug context либо null, release всегда null; без изменения поколения. |
| `mark` | `mark(context: VoiceAdmissionTraceContext?, event: VoiceAdmissionEvent, origin: VoiceAdmissionOrigin, stage: VoiceAdmissionStage? = null, reason: VoiceAdmissionReason? = null, host: Int? = null, trim: Int? = null, phase: DictationPhase? = null, status: LocalLlmCoordinator.Status? = null, result: VoiceAdmissionResult? = null, current: Boolean? = null, submitted: Boolean? = null, cancelled: Boolean? = null, permissions: Boolean? = null, unlocked: Boolean? = null): Unit`. Только observer; неактивный/null context — no-op. |

Main hook сохраняет `capture()` для асинхронной операции до передачи worker. Поздний worker не получает новый context только потому, что новый тест вызвал arm. `host` caller получает как signed32 identityHashCode и передаёт только Int. Debug facade не принимает и не сохраняет Activity/Object/reference; bindHost из androidTest также получает только Int. Caller передаёт только уже известные ему значения; debug facade не дополняет их запросами к Activity или продукту.

Только debug variant дополнительно даёт test-control API:

| Метод | Фиксированная сигнатура и смысл |
| --- | --- |
| `arm` | `arm(case: VoiceAdmissionCase): VoiceAdmissionTraceContext?`; один active gen; отказ null, не очищает active trace. |
| `bindHost` | `bindHost(context: VoiceAdmissionTraceContext, host: Int): Unit`; сохраняет только target PID/числовой host и HOST_BOUND; повторная иная связь делает результат UNKNOWN. |
| `snapshot` | `snapshot(context: VoiceAdmissionTraceContext): VoiceAdmissionTraceSnapshot`; detached immutable copy, без reset/terminal. |
| `finish` | `finish(context: VoiceAdmissionTraceContext, result: VoiceAdmissionResult): VoiceAdmissionTraceSnapshot`; ровно один TERMINAL, повторный finish возвращает тот же terminal outcome. |
| `disarm` | `disarm(context: VoiceAdmissionTraceContext): Unit`; снимает только matching gen, чистит recorder references/slots, не product resources. |

`VoiceAdmissionTraceSnapshot` и `VoiceAdmissionTraceRecord` — только debug types в том же debug файле. Record содержит ровно 21 typed property таблицы ниже; не String payload. Snapshot содержит immutable `records: List<VoiceAdmissionTraceRecord>`, `complete: Boolean`, `dropped: Int`, `terminal: Boolean`; `complete=false` при любой потере/invalid/неверной связи/ошибке finish. `complete` означает целостность наблюдаемого префикса, а не приёмку сценария: `terminal=false` запрещает итоговый diagnostic PASS. Snapshot не ссылается на изменяемый backing buffer. Окончательный JSON создаётся отдельным androidTest helper. Release не содержит test-control API, Record/Snapshot/Buffer либо активации.

`android_process_developer` ведёт shared types, обе facades и additive recorder author tests/helper в отдельном worktree. Root ведёт пять main hook files и wiring исходного VoiceQuestionRuntimeTest в своём worktree. Никто не меняет чужой index/область. Интеграция проходит только по принятому API; несовпадение требует согласования до кода, не адаптации через ослабление схемы. Независимые tester/reviewer не авторы этих областей.

### Закрытая схема: ровно 21 literal key

Каждая JSON-строка использует UTF-8 compact encoding, один объект без duplicate/missing/extra keys. Сериализация и Log выполняются только androidTest под новым фиксированным tag `SamanthaVoiceAdmission`. Исходные два `SamanthaVoiceRuntimeDiag` records и их 41 literal key не меняются.

| Ключ | Тип и значение |
| --- | --- |
| `v` | integer, ровно 1 |
| `gen` | integer, положительный process-local ordinal arm |
| `seq` | integer `1..2147483647`, возрастающий номер наблюдаемого события внутри gen |
| `ms` | integer `0..9223372036854775807`, elapsedRealtime относительно arm, не wall clock |
| `pid` | integer `1..2147483647`, фактический собственный PID |
| `host` | signed 32-bit integer ephemeral Activity identity или null |
| `event` | enum из закрытого списка ниже |
| `origin` | enum `TEST`, `APPLICATION`, `ACTIVITY`, `VOICE_ACTIONS`, `DICTATION`, `LLM` |
| `stage` | enum из закрытого списка ниже или null |
| `reason` | enum из закрытого списка ниже или null |
| `trim` | integer `0..1000` только для фактического собственного trim callback; иначе null |
| `phase` | существующий `DictationPhase` name или null |
| `status` | существующий `LocalLlmCoordinator.Status` name или null |
| `result` | enum `ACCEPTED`, `REJECTED`, `SUCCESS`, `FAILED`, `CANCELLED`, `UNKNOWN` или null |
| `current` | boolean matching retained voice owner/current job, когда это уже известно в точке решения; иначе null |
| `submitted` | boolean из уже имеющегося состояния VoiceQuestionActions или null |
| `cancelled` | boolean из уже имеющегося состояния наблюдаемого job/session или null |
| `permissions` | boolean из уже принятого permission decision или null |
| `unlocked` | boolean из уже принятого lock decision или null |
| `dropped` | integer `0..2147483647`; 0 в обычном record, sticky итог в TERMINAL |
| `first_cancel_seq` | seq сохранённого первого наблюдаемого post-review cancellation marker в TERMINAL либо null; в остальных records null |

Boolean null означает «не наблюдалось здесь», а не false. Передача null не разрешает вывод об отсутствии события. Счётчики насыщаются на верхней границе; насыщение, invalid input, stale relevant context, невозможность записать terminal или serialize в пределах лимита дают диагностический UNKNOWN. Не сериализовать exception message/stack, текст, хеш частного текста, пути, модели, PCM, ключи или credentials.

`event`: `ARM`, `HOST_BOUND`, `REVIEW_READY`, `CLICK_BEFORE`, `CLICK_AFTER`, `SEND`, `ADMISSION`, `WORKER`, `VERIFY`, `FACTORY`, `CREATE`, `NATIVE_CREATE`, `LOAD`, `GENERATE`, `CANCEL`, `UI_CLEAR`, `CALLBACK`, `TERMINAL`.

`stage`: `ENTER`, `EXIT`, `BEGIN`, `END`, `REJECT`, `ACCEPT`, `CHECK_CANCEL`, `HANDLE_PUBLISHED`, `FINALLY`, `AFTER_DICTATION`, `AFTER_AUDIO`, `AFTER_PCM` либо null.

`reason`: `APP_TRIM`, `APP_LOW_MEMORY`, `ACTIVITY_TRIM`, `ACTIVITY_LOW_MEMORY`, `AUTHORIZATION`, `LOCKED_FOCUS`, `USER_CANCEL`, `BEGIN_CAPTURE`, `BIND_SESSION`, `STOP_COMMAND`, `ACTIVITY_STOP`, `OWNER_CLEAR`, `OWNER_UNSUBSCRIBE`, `DEADLINE`, `TEST_SHUTDOWN`, `EXTERNAL_CANCEL`, `NO_OWNER`, `NO_SUBSCRIBER`, `INACTIVE`, `SUBMITTED`, `MODAL_BLOCKED`, `QUARANTINE`, `MODEL_MISSING`, `BUSY`, `INVALID_PROMPT`, `EPOCH_STALE`, `AUDIO_BUSY`, `INFERENCE_BUSY`, `REJECTED_EXECUTOR`, `CANCELLED_CHECK`, `VERIFY_FAILURE`, `FACTORY_FAILURE`, `CREATE_ASSERTION`, `UNKNOWN` либо null. Enum — безопасная метка наблюдаемой ветки, не автоматически установленная историческая причина.

### Бюджет, сохранность и terminal

На одно поколение сохраняется не более 64 records, каждый не более 512 UTF-8 bytes с учётом compact JSON и ровно одного завершающего LF, суммарно не более 32768 bytes. Tag/logcat prefix не часть record bytes. До исполнения проверяется worst-case schema-size для ASCII enums/чисел/null; лишний LF не добавляется поверх бюджета. Debug recorder использует ограниченные primitive/enum slots, выделенные при arm. JSON и Log не создаются в hook.

Бюджет состоит из не более 62 обычных slots, одного резервного slot первого post-review cancellation marker и одного TERMINAL slot. Если first marker не возник, резерв не требуется; другие records не занимают его. Record первого marker не дублируется среди ordinary records. Сериализация snapshot упорядочивает records по seq, а не по физическому slot. Перезапись ранних records ради последних запрещена. Последующие причинные метки/cleanup не меняют first_cancel_seq.

`REVIEW_READY` ставится после существующего успешного `review_wait` snapshot/assertion, не заменяя их. Для first marker действует ровно следующий classifier: `same_gen AND AFTER_REVIEW_READY AND BEFORE_TERMINAL AND (event == CANCEL OR effective_UI_CLEAR) AND current == true AND host == bound_target_host`. Все условия обязательны одновременно. AFTER/BEFORE задают строгий порядок seq внутри того же gen; bound target должен быть известен до REVIEW_READY. `effective_UI_CLEAR` означает фактическую очистку текущего владельца, а не идемпотентный clear пустого owner.

`host == null`, чужой host, `current == false` и `current == null` никогда не выбираются first marker. Доступные такие records остаются обычной хронологией; неизвестная связь/причина остаётся UNKNOWN. Application/global callback с host null не переименовывается в callback или причину целевой Activity. `reason` null/UNKNOWN не меняет перечисленные условия eligibility, но не разрешает делать вывод об установленной причине. Первый подходящий marker сохраняется неизменно; более поздние cleanup/clear его не заменяют. Наблюдаемый first marker сам по себе не доказывает causal root при гонке.

Startup bind/clear до review и чистка после terminal не становятся first marker. После finish поколение не переоткрывается для выбора или замены marker. Повторный идемпотентный clear пустого owner не логируется как новая отмена; исходный clear всё равно выполняется. Нельзя добавлять события каждого 100ms poll.

Первый наблюдаемый marker сохраняется даже после заполнения ordinary slots. Overflow не замалчивается: новые ordinary observations увеличивают sticky dropped, TERMINAL result UNKNOWN. Бюджет не разрешает считать недостающие milestones доказанно отсутствующими. Snapshot не очищает данные, возвращает отделённую неизменяемую копию. Finish добавляет ровно один TERMINAL и даёт snapshot того же gen; повторный finish не добавляет record. Disarm снимает активность и очищает recorder references/slots только после передачи snapshot тесту; не отменяет и не освобождает продуктовые ресурсы. Старые context после disarm не получают новый gen.

Test runtime arm выполняется в setup до наблюдаемого сценария. В существующем внутреннем finally после исходного `test_exit` и до первого PAUSED целевого host выполняется finish/сохранение trace на успехе и на отказе. Внешний finally всегда disarm, включая ошибку serializer/report. Исходный exception/assertion и cleanup сохраняются; ошибка диагностики не превращает product FAIL в PASS и не заменяет первый отказ. Если terminal/host association/order не удалось доказать, diagnostic result UNKNOWN.

### Обязательные различимые границы

1. Собственные Application и Activity trim/low-memory entry с origin/фактическим level. До исходных cancel calls — соответствующая reason label. Чужой PID или только общий system log не считается этим событием.
2. VoiceInputActivity cancelAndClear call sites, DictationCoordinator cancellation entry и текущая связь владельца. VoiceQuestionActions — send entry, outcome каждой существующей отказной ветки/accepted answer, эффективный clear/revoke и submitted. Существующий performClick не считается допуском.
3. LocalLlmCoordinator — answer/start admission result, worker entry, verify BEGIN/END/отказ или CHECK_CANCEL, factory entry/exit, create/handle publication, load/generate boundaries и terminal result. Cancel различает global/owner/deadline/test-shutdown/external origin; нельзя по нулевому counter угадывать стадию.
4. В androidTest — CREATE ENTER до трёх исходных assertions, отметки AFTER_DICTATION/AFTER_AUDIO/AFTER_PCM после каждого успешного assertion и NATIVE_CREATE BEGIN перед исходным native.create. Исходные assertions и их порядок не меняются. Допустим узкий catch `AssertionError` вокруг ровно трёх исходных entry assertions: он пишет типизированные CREATE/result FAILED/reason CREATE_ASSERTION и снова бросает тот же error. Нельзя swallow/return/заменять error. Отсутствие следующей success marker само по себе не доказывает assertion failure. После отказа не исполнять поздний oracle искусственно.

Не все поля обязаны быть заполнены на всех границах. План до кода сопоставляет событие с точной существующей точкой решения и доступными cached values. Недоступные данные — null/UNKNOWN, без дополнительных permission/model/private queries. Если требуется новый результат/файл/branch, это изменение контракта до реализации.

## Неизменяемые проверки и права

Сохраняются все исходные 167 core IDs, 199 UI IDs и их assertions/таймауты/исходные finally paths. Единственное новое исключение к test-body equality редакции1.1 — три вставки наблюдения/синхронизации в FullSpeechIndependentUiTest по контракту1.2; ни один исходный assertion не удаляется и не заменяется. Новые проверки recorder только additive; старые 41-key records, licensed WAV→реальный Vosk→explicit edited review→JNI Qwen, model fixture и native output token budget неизменны. Нет искусственной подмены engine/guard в исходном runtime сценарии. Локальные collector contract tests с синтетическими primitive inputs не называются реальным Qwen запуском.

После accepted precode и реализации: `make check`, `make android-check`, свежий `./gradlew --no-daemon :core:test --rerun-tasks`, собственный exact candidate CI check/android/ui. Тяжёлые локальные команды последовательны. Run/attempt/event/SHA, actual source/XML IDs и реальные APK manifest/DEX/signature проверяются отдельно. Полный UI run не filter/shard/skip; число новых test methods определяется по принятому плану и фактическому source inventory. Старый failure не переписывается. Один обоснованный diagnostic run не разрешает повторять его до успеха.

Release source variant не содержит serializer/logger/buffer/активацию или приватный payload. Фактический release DEX проверяется на отсутствие уникального tag `SamanthaVoiceAdmission` и конкретных классов/sentinels `VoiceAdmissionTraceBuffer`, `VoiceAdmissionTraceRecord`, `VoiceAdmissionTraceSnapshot`, `VoiceAdmissionTraceAssertions`, `VoiceAdmissionTraceTest`. Facade `VoiceAdmissionTrace` и общие enums в release допустимы. Отсутствие каждого общего слова из 21 keys (например pid/event/status/result/v) как DEX substring не требуется и не доказывает privacy; отсутствие serializer/schema устанавливается структурно по source variant и указанным уникальным sentinels. Debug обычного запуска без arm не пишет tag, не буферизует events; это проверяется отдельно. Новые diagnostic test classes/serializer присутствуют только в test APK, не в production APK. Обе исходные production diagnostic-exclusion sentinels `VoiceRuntimeDiagnostics`/`SamanthaVoiceRuntimeDiag` остаются отсутствующими в production DEX.

Main B, integration refs, PR54 и старые PR не меняются этой задачей без отдельного actual acceptance/разрешённой интеграции root. Телефон, userdata, hardware, tariff/visibility/protection settings не затрагиваются. История178 файлов, старый kit12, primary и чужие worktrees сохраняются; разрешены только собственные task55 refs/metadata и принятый allowlist. Доступ и server protection сверяет интегратор фактически, а не по историческому private403.

## Доставка после принятия кандидата

PR задачи #55 направляется в `integration/android-process` с исходным target S. Это не main. После всех семи candidate AC и независимого exact C55 принятия root отдельно проверяет свежие права/target/head/closing effects и выполняет ordinary merge. Actual integration commit должен иметь ровно parents `[S,C55]`, дерево `tree(C55)`, actual remote target/readback и сохранённые protected states/history/kit/primary/worktrees. Неизвестный ответ сначала readonly reconcile, без повторного write. Эти будущие readbacks не являются круговым предусловием candidate acceptance.

На integration не выдумывается автоматический push workflow: его наличие проверяется фактически. Дополнительный полный postmerge CI не предписан этой диагностической задачей только ради повторения; successful exact candidate CI остаётся обязательным, а actual integration graph/state/preservation проходят независимый readback review до issue closure. Существующий process stage остаётся честным accepted candidate; integration не выдаётся за `main_ci`/формальный main `integrate`. Задача #53 требует отдельной новой спецификации источника/проверок после действительно принятого C55/integration результата. Не использовать подготовленные preH/merge/cleanup scripts53 на старом failed C53.

## Критерии приёмки

| Критерий | Дано / действие / результат | Проверка и доказательство |
| --- | --- | --- |
| AC-01 | Исходный C53 отказ и отдельный C2 отказ с UNKNOWN закреплены до зависимой правки; diagnostic scope не объявляет исправление причины и не меняет исходный контракт продукта. | Независимые raw XML/log/hash, source causal map, exact spec/plan/precode, allowlist и полный diff. |
| AC-02 | Recorder получает только закрытые типы, хранит не более 64×512 bytes/32KiB и выдаёт ровно21 literal key; invalid/overflow/stale/duplicate не превращаются в PASS. | Детерминированные contract tests bounds/schema/enums/nulls/generation/overflow и независимый parser, source review. |
| AC-03 | Собственные callback origins, admission/verify/create/cancel границы и first observed post-review marker различимы без изменения исходных решений, clock/deadline/guards/cleanup. | Синтетические branch/ordering checks, causal map точек, original assertions diff; raw trace с честными UNKNOWN и обязательными milestones. |
| AC-04 | Наблюдение default OFF/debug opt-in/release no-op не пишет private payload, не вызывает callback/reentry и не меняет продуктовый отказ; finish/disarm сохраняются на всех путях. | Source/negative tests на inactive/rearm/stale/failure/cleanup, budget/serializer tests и actual debug/test/release APK DEX/manifest proof. |
| AC-05 | Исходные167core/199UI IDs/assertions/timeouts/41-key records и весь runtime oracle сохранены; ровно16 additive recorder tests дают215UI. Узкое изменение FullSpeechIndependentUiTest содержит immediate main-thread assertNull, existing-until15s перед неизменным assertFalse и assertTrue(llm.snapshot().busy) непосредственно до исходного stalePositive.performClick в том же onActivity; все later oracles реально достигнуты, без skip/filter/timeout increase. | Exact source/XML inventory, ограниченный test-body diff, fresh local XML/coverage, all mandatory local logs, own full exactSHA CI и raw negative evidence C53/C2. Main-thread отсутствие View, accessibility отсутствие и busy snapshot перед stale click проверяются раздельно; гонка после snapshot не исключена. Failed mandatory test блокирует software acceptance. |
| AC-06 | Новый trace/run позволяет независимо классифицировать наблюдаемый путь либо явно UNKNOWN; historical C53 cause и C2 cause не объявлены доказанными/исправленными при невоспроизведении; accessibility stale остаётся гипотезой. | Полные actual run/attempt/build/raw records, PID/gen/host/seq/FIRST_PAUSED, independent tester/reviewer decision с reached/not-reached oracles. |
| AC-07 | Only approved scope и собственные task refs/metadata изменены; main/PR54/hardware/history178/kit12/primary/другие worktrees не получили скрытой приёмки. | Before/after Git/API/bytes preservation, actual permissions/protection, explicit hardware deferred/no-phone audit, exact candidate final review. |

Все AC исходно НЕ ПРОВЕРЕНЫ. Документ не выдаёт root receipt/authorize/mark_tested/accept/merge grant. Их основания — отдельные actual независимые решения с exact SHA/document binding и trusted provider.

## Независимая проверка и откат

Тестировщик сначала пишет отдельный точный план, затем независимый reviewer принимает обе версии до зависимого кода. Разработчик не принимает свой recorder или runtime. После реализации tester и reviewer отдельно читают actual raw trace/старые41 records/XML и APK. Нельзя принять собственный report по наличию роли в JSON.

Для диагностического observer сначала проверяются недостающая граница/политика на базовой версии (RED либо документированный source counterexample там, где прежнего observer нет), затем новая contract проверка GREEN. Это не RED→GREEN исправление неизвестного product failure. Если новая диагностика устанавливает отдельный дефект, его исправление требует принятых AC/плана до соответствующего кода; исходные guards не смягчаются.

Откат — отдельный рассмотренный commit, удаляющий только диагностические hooks/variant facades/test wiring и, при соответствующем принятом scope, три вставки наблюдения/синхронизации1.2; не reset/force, не удаление пользовательских данных и не phone downgrade. Поведение исходного продукта и все исходные тесты должны совпасть с S. Удаление диагностики не доказывает устранение исходной причины. Primary/history/kit и отрицательные raw logs остаются сохранены. Перед любым merge нужны actual successful mandatory CI и независимое exact candidate принятие; pending/failure/UNKNOWN mandatory evidence оставляет задачу открытой. Перенос в main требует отдельного обновлённого принятого контракта #53.
