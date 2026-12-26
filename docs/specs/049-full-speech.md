# Полное озвучивание заметок и ответов

## Назначение и версии

Issue [#49](https://github.com/Poltava49/stella_android/issues/49). Версия1.2 —
содержание зафиксировано для независимого плана. Комплект ещё не принят;
код запрещён до принятия точного плана и независимого precode review. База —
`09e0e3e3c732c91fcfea1eefbf1bc5e54501efc7`, ветка `docs/49-consent-v1-2`.
Исходная база1.0 — `a2af1f074fb754f64855b11f53c3e00f32666580`.
Роли метаданных: technical writer — `full-speech-writer`,
архитектор и интегратор — `root`, разработчики — `full-speech-core-developer` и
`full-speech-app-developer`, тестировщик — `process-tester`, независимый ревьюер —
`full-speech-reviewer`. Конкретные идентификаторы запусков связывает интегратор во
внешнем журнале. Точные версии спецификации и плана принимаются до кода.

[Запись решений](../process/049/spec-notes.md) содержит открытые вопросы и передачу.
Путь плана — `docs/process/049/test-plan.md`. Подготовленный план не является
выполненным тестированием. Полный коммит документов, SHA-256
точных байтов и решение принятия хранятся во внешнем журнале интегратора; документ
не содержит собственного будущего SHA. До принятия спецификации и плана зависимый
продуктовый код не разрешён.

## История и область изменения 1.1

Версия1.0 была принята до кода коммитом документов
`709aefbf6ce23e8a5661be401021629e3549a3a8`. Это историческое принятие контракта,
не PASS последующей реализации. История неуспешных CI и контрпримера K6 сохраняется
во внешних доказательствах; v1.1 не переписывает их как успех. Запись issue49
`A49/K6-issue-counterexample.safe.json`, независимые K6 review/tester reports
содержат три конкретных ранних отказа по фактическому `focus=false` в реализации
с dispatch через один frame после dismiss. Они не доказывают невозможность всех
реализаций Dialog. Dismiss/frame не принимается за барьер восстановления фокуса.

Меняется только способ подтверждения: вместо отдельного окна — модальная панель
в том же Activity и Window. Все восемь software AC и 37 бизнес-ожиданий плана
сохраняются, включая CASE011–013/022 и остальные случаи. Меняются UI-механика
и соответствующие fixtures, а не
ожидаемые разрешения или передаваемый текст. Нет новых пользовательских условий,
второго подтверждения, ожидания фокуса или автоматического повтора. Точный новый
план и независимое precode-принятие обязательны до кода; старый план в этом срезе
не редактируется.

## Контрпример K7 и область изменения 1.2

D11 `efe30ec4207fe4a20f1c287d5ea13f5ec992e1d7` принял документы1.1 до
кода; это не PASS реализации. K7 `e093f357f2671b1ebb41ba462e3225ab280fb0bc`,
CI51951984285:189 UI cases,4failure,0error/skip. Три отказа сопровождаются
предупреждением об отключённом application OnBackInvokedCallback и уничтожением
host после Back; NPE последующего onActivity — следствие, не повод менять timeout.
Четвёртый отказ — bounded ожидание отзыва панели после настоящего setSelection
на удерживаемом отсоединённом selector. Raw evidence не трассирует точное значение
selector/callback и не доказывает выполнение второй voice fixture.

Контрпример записан в issue49 26 декабря2026,14:02UTC:
`A49/K7-runtime-counterexample-issue.safe.json`. Основания —
`A49/K7-first-ui-failure.json` и `A49/K7-app-causal-audit.md`. Независимый
reviewer подтвердил counterexample/source advisory: `A49/K7-counterexample-review.md`,
SHA256 `2eb4c62e76eafe3cd4e9adbea36ce869c0b63563cf027198f9e900cf3b385acf`.
Это не precode-принятие1.2 или runtime PASS. Inherited top-level summary первого
tester audit не используется как актуальный итог. Неудачные CI результаты
сохраняются FAILED; приёмки документов1.0/1.1 не переписываются.

AOSP android13-release dispatcher/PhoneWindow проверяют application opt-in;
ровно три activity flags из1.1 недостаточны. В android14-release dispatcher
проверяет explicit ActivityInfo, затем ApplicationInfo. AbsSpinner.setSelection
может лишь обновить position/requestLayout; AdapterView notification зависит от
layout и notifier, который удаляется при detach. Это source-объяснение конкретного
разрыва доставки domain update, не доказательство всех OEM/версий/callback traces.
Официальные источники перечислены ниже из app causal report.

Версия1.2 разрешает узкое изменение Back manifest policy, синхронный trusted
selector domain update и точное визуальное доказательство состояния. Все8 AC и37
business oracles, включая CASE011–013/022, сохраняются. Нет legacy fallback,
нового Window, pending/focus-wait или weakening negative/positive. Новая версия
плана и независимое precode-принятие обязательны до кода.

## Цель и границы

Пользователь выбирает конкретную заметку либо показанный завершённый ответ
локальной модели, нажимает кнопку чтения и подтверждает передачу выбранного текста
установленному системному движку речи. Приложение читает полный выбранный текст
последовательными частями. Отдельная кнопка останавливает чтение. Автоматического
чтения после записи, поиска, распознавания или генерации нет.

Обязательные источники этого этапа:

1. Отдельная заметка в результатах `MemoryActivity`.
2. Ответ `LocalAnswerActivity` со статусом `DONE` либо `LIMIT`.
3. Ответ `VoiceQuestionActions` со статусом `DONE` либо `LIMIT`.

`LIMIT` означает завершение генерации по лимиту модели. Интерфейс сохраняет явную
пометку этого результата; речь читает весь показанный результат, а не обещает
продолжение ответа модели. Частичный `BUSY`, а также `CANCELLED`, `ERROR`,
`OVERFLOW`, `INVALID` и пустой ответ не дают предложения чтения. Текст вопроса,
сырой ASR, имя/дата/UUID заметки и весь список хранилища не становятся речевым
входом. Результаты голосового поиска могут по-прежнему открывать экран памяти;
дублирование чтения каждой строки внутри `VoiceMemoryActions` не требуется.

[Прежний контракт #17](017-speech-output.md) сохраняет закрытые
`Saved`/`SearchCount` и сроки 5/5/60 секунд. Новый полный текст использует отдельный
протокол. Он не меняет формат памяти, ключи, лимиты хранения, системный вызов,
ASR/LLM-модели, подготовку GGUF и установочный комплект #40. Новые зависимости,
сетевые сервисы, модели речи, фоновые службы и звуковые файлы в этот этап не входят.

Аппаратную проверку владелец отложил. Все обязательные AC ниже — программные.
Свойства физического выхода, голоса и наушников остаются непроверенными в отдельном
приложении к контракту. Принятие #49 не закрывает аппаратные AC предков, #39 BLOCKED
или #44 UNKNOWN и не означает выпуск стека приложения в `main`.

## Границы доверия и явное согласие

Системный TTS — установленное приложение-движок за границей процесса Саманты.
Метаданные локального голоса не создают сетевой изоляции для этого приложения.
Выбранный communication device не доказывает физический выход TTS; при отключении
гарнитуры переключение может опередить callback. Отсутствие звука из динамика и
нулевая физическая утечка в этом программном этапе не обещаются.

Перед каждым новым запросом показывается отдельная модальная панель согласия
на видимом активном экране, в том же Activity и Window. Короткий текст сообщает:
системный движок получит выбранный текст; метка локального голоса не запрещает ему
сеть; при смене маршрута звук может попасть на динамик. Положительное действие —
«Прочитать», отрицательное — «Отмена». До положительного действия нет получения
lease, создания/инициализации драйвера и передачи текста TTS. Панель не загружает
модель, не устанавливает движок и не меняет поставщика.

Разрешение одноразовое. Оно относится к точному объекту предложения, виду и
поколению источника, неизменному снимку текста и выбранному ID гарнитуры. Положительное
действие потребляет разрешение до запуска. Повторный клик, отмена, новый источник,
новая генерация ответа, новый поиск/удаление, смена выбранной гарнитуры,
`onStop`/recreate, блокировка и отзыв доступа инвалидируют старое согласие и панель.
При Stop/отрицательном ответе актуальное предложение на всё ещё видимом экране
может остаться для нового ручного запуска, но прежнее согласие не сохраняется.
При уходе с экрана/отзыве источника удаляются и предложение, и ссылки на текст.
Нельзя хранить «Больше не спрашивать», восстанавливать согласие из Bundle или
повторять чтение без нового подтверждения. Отрицательный ответ и устаревший callback
не создают никакого native вызова.

## Контракт текста и частей

`FullSpeechPolicy` подготавливает отдельный неизменяемый план. Вход — только снимок
выбранного текста, не ссылка на репозиторий и не команда. План и запросы не должны
выводить личный текст через автоматически сгенерированный `toString`.

Все ограничения проверяются до получения audio lease и до создания драйвера:

- Строка непустая и не состоит только из пробельных символов.
- UTF-16 корректен: непарные surrogate запрещены.
- Не более 65 536 UTF-16 code units и 65 536 байт строгого UTF-8 одновременно.
- Части — последовательные непустые фрагменты не более 512 UTF-16 code units.
- Surrogate pair не делится между частями. Дополнительной нормализации, `trim`,
  перестановки, удаления символов и изменения регистра нет.
- Не более 128 частей. Конкатенация частей побайтно по UTF-16 равна входному снимку.
- Переполнение/некорректный вход отвергает весь запрос с видимой ошибкой. Префикс
  не передаётся движку, молчаливого усечения нет.

Лимит заметки в `MemoryRepository` остаётся 4000 UTF-16 code units, а не 4000 code
points. Этот контракт не меняет валидацию хранения. Лимиты speech применяются
отдельно к выбранному допустимому источнику. `LocalAnswerPolicy` сохраняет прежний
максимум 65 536 байт ответа. Паузы/интонация TTS могут зависеть от разделения на
части; обещания побайтного звука нет, равенство относится к входному тексту.

## Core и идентичность запроса

Поверхность нового core протокола фиксируется до параллельной разработки:

| Тип / метод | Контракт |
| --- | --- |
| `FullSpeechPolicy.prepare(text: String): FullSpeechPreparation` | Чистая проверка и подготовка, без часов/Android/lease/драйвера |
| `FullSpeechPreparation.Ready(plan: FullSpeechPlan)` | Неизменяемый валидированный план |
| `FullSpeechPreparation.Rejected(error: FullSpeechError)` | Только типизированная причина, без текста или native message |
| `FullSpeechPlan.chunks: List<String>` | Защитная копия последовательных частей в неизменяемом списке; публичный конструктор не обходит policy; наружу не выдаётся изменяемый alias |
| `FullSpeechRequest(text: String, utteranceId: String)` | Одна часть на native boundary; `toString` не раскрывает текст |
| `FullSpeechSnapshot(phase: SpeechPhase, error: FullSpeechError?, chunkIndex: Int, chunkCount: Int)` | Только безопасное состояние; индекс от нуля; UI показывает индекс + 1 |
| `FullSpeechSession(token: Long, plan: FullSpeechPlan, nowMillis: () -> Long)` | Одна новая сессия; собственные сроки полного текста |
| `session.snapshot` | Текущий неизменяемый безопасный снимок |
| `initialized(token, voiceReady): Boolean` | Только актуальная INITIALIZING сессия и подходящий голос |
| `confirmRoute(token): FullSpeechRequest?` | Выдаёт первую либо ожидающую следующую часть ровно один раз после внешних свежих guards/route |
| `begin(token, id): Boolean` | Единственная native попытка для выданной текущей части |
| `started(token, id): Boolean` | Единственное наблюдение onStart текущей отправленной части |
| `done(token, id): Boolean` | Принимает только current issued + begin + observed start |
| `fail(token, error): Boolean` | Control-plane отказ текущей сессии |
| `fail(token, id, error): Boolean` | Отказ текущей уже отправленной части, чужие ID игнорируются |
| `cancel(token): Boolean` | Логически запрещает отправку следующих частей без ожидания worker |
| `tick(): Unit` | Та же проверка сроков с fake clock и независимым watchdog |
| `cleanupComplete(token, stopSucceeded, resourcesReleased): Boolean` | Подтверждение очистки; непринятое/позднее подтверждение не освобождает чужую или quarantined lease |

`FullSpeechPlan` также имеет скрывающий текст `toString`. Публичный snapshot не
содержит текста, ID заметки и хеша личных данных. Legacy `SpeechError` и его режим
не расширяются; используется отдельный `FullSpeechError`:
`INVALID_TEXT`, `TEXT_LIMIT`, `INIT_ERROR`, `VOICE_UNAVAILABLE`, `INIT_TIMEOUT`,
`ROUTE_REJECTED`, `ROUTE_TIMEOUT`, `ROUTE_LOST`, `FOCUS_LOST`, `ACCESS_LOST`,
`ENGINE_LIMIT`, `ENGINE_ERROR`, `CHUNK_TIMEOUT`, `TOTAL_TIMEOUT`, `CLEANUP_ERROR`.
Ошибки платформенного init отображаются в эту закрытую модель без сообщения
исключения. Прежний `SpeechPhase` используется без изменения его значений.

Фазы: `INITIALIZING`, `CONNECTING`, `SPEAKING`, `STOPPING`, `COMPLETED`,
`CANCELLED`, `FAILED`. Протокол сохраняет различие логической отмены и завершённой
очистки. В каждый момент разрешена только одна отправленная часть.

- Каждая сессия получает новый audio owner token. Каждая часть получает уникальный
  utterance ID из token и индекса, без текста, UUID заметки, запроса или хеша данных.
- Инициализация успешного подходящего голоса переводит сессию в `CONNECTING`.
  Подтверждённый маршрут разрешает первую часть. Непосредственно перед отправкой
  повторяются свежие проверки источника, доступа, блокировки и маршрута.
- Успешный возврат `speakText` означает только принятие вызова адаптером. Он не
  означает воспроизведённую часть. `onStart` не продлевает срок и не завершает часть.
- Только `onDone` текущего token/current utterance ID после единственной попытки
  отправки и наблюдённого `onStart` текущей части может продвинуть индекс.
  `onDone` без подходящего `onStart` игнорируется; отсутствие обязательного события
  приводит к явному timeout, а не к ложному успеху. Для следующей части заново
  проверяются все guards и маршрут. Повторный/чужой/stale `onDone` ничего не отправляет.
  Промежуточный принятый `done` оставляет фазу `SPEAKING`, продвигает индекс и
  открывает ровно одну следующую выдачу `confirmRoute`; сам callback не вызывает
  native. Повторный `confirmRoute` до нового подходящего `done` возвращает null.
- Последняя подтверждённая часть ведёт в `STOPPING`. `COMPLETED` достигается только
  после подтверждённой успешной очистки. Успех не означает аппаратную приёмку звука.
- Cancel/error/timeout немедленно запрещает новые части и поздний успех. Callback
  предыдущей части или прежней сессии не меняет новую сессию.

Неожиданный `onStop` текущей отправленной части — `ENGINE_ERROR`, а не `done`.
Остановка, относящаяся к уже отменённой/STOPPING сессии, не восстанавливает успех.

Типизированные причины ошибки различают некорректный/слишком большой текст,
инициализацию, отсутствие подходящего голоса, init timeout, rejected/timeout/lost
route, focus/access loss, engine error, chunk/whole timeout и cleanup error.
Нельзя выдавать deadline или неполный текст за `COMPLETED`. После частичного
воспроизведения ошибка не откатывает уже произнесённые части; новый запрос начинается
с начала только после нового явного согласия.

## Сроки и ресурсы

- Инициализация — 5000 мс, затем подтверждение маршрута — 5000 мс.
- Одна часть — 60 000 мс. Первая получает свой срок при первом `confirmRoute`.
  Принятый промежуточный `done` сразу делает следующую часть текущей и ровно один
  раз запускает её срок. Последующие `confirmRoute`/`begin` не продлевают его:
  ожидание свежих guards/маршрута для pending части входит в эти 60 секунд.
- Весь запрос чтения — 1 200 000 мс (20 минут) от создания `FullSpeechSession`
  принятого start, не от показа панели, до последнего
  подходящего `onDone`/начала `STOPPING`; init/route входят в этот срок.
- Очистка после начала `STOPPING` имеет отдельный срок 5000 мс. Последний `done`
  до границы общего срока может успешно очиститься в следующие не более 5 секунд.
  Общий срок уже не переписывает результат в `STOPPING`.
- Сроки используют монотонные часы. Событие ровно на границе срока уже просрочено.
- До обработки любого события общий срок проверяется первым: при его истечении
  вне STOPPING — `TOTAL_TIMEOUT`; иначе проверяется срок init/route/chunk фазы.
  Если сроки совпали, `TOTAL_TIMEOUT` имеет приоритет.
- В STOPPING `tick` и подтверждение cleanup учитывают свой срок 5000 мс. На границе
  уже наступает `FAILED/CLEANUP_ERROR`; поздний успешный cleanup не меняет результат.
- Общий срок не сбрасывается частями; срок части не продлевается `onStart`,
  дубликатом callback или повторной проверкой маршрута.
- Независимый watchdog инвалидирует зависшую операцию, не ожидая Binder. Это не
  обещание физического прерывания зависшего внешнего процесса.

Наличие допустимого текста не гарантирует, что самый медленный голос успеет
прочитать его до общего срока. При превышении показывается ошибка срока; приложение
не продолжает остаток и не запускает автоматический повтор.

## Платформа, маршрут и очистка

В существующий `SpeechDriver` добавляются отдельные методы:

- `speakText(chunk: String, utteranceId: String): Boolean`, default `false`;
- `maxTextLength(): Int`, default `0`;
- `SpeechDriver.Listener.onStopped(utteranceId: String): Unit`, default no-op.

Прежние fake drivers не получают новый путь неявно. Native `AndroidSpeechDriver`
реализует полную речь отдельно от `speak(SpeechMessage, ...)`; `maxTextLength`
возвращает runtime `TextToSpeech.getMaxSpeechInputLength()`, а native
`UtteranceProgressListener.onStop` направляется в новый listener callback. Новый
координатор обрабатывает его как ошибку текущей части. Generic listener сохраняет
прежнее поведение благодаря default no-op.
Прежняя обработка generic сообщений и её guard 256 UTF-16 сохраняются.

После init и до первой передачи любого личного текста весь план проверяется на
`maxTextLength`: каждая часть должна укладываться в положительный runtime cap.
Иначе — `ENGINE_LIMIT` без первой отправки, даже если меньший первый chunk мог бы
поместиться. Предварительная передача префикса недопустима.

До отправки каждой части native adapter повторно проверяет инициализацию и
собственное закрытие, неизменную identity выбранного голоса, его прежние признаки
установленного локального русского голоса, непустой ID, целостность/длину части и
`TextToSpeech.getMaxSpeechInputLength() >= chunk.length`. При меньшем доступном
лимите — явный отказ без передачи части. Делить, усекать и повторять текст на этой
границе нельзя. Вызов использует только `QUEUE_FLUSH`: следующая часть ещё не
отправлена; общей очереди полного текста нет. `synthesizeToFile` и сохранения
звука нет.

Новый full-text coordinator использует существующие `AudioRuntime` lease, worker,
owner tokens и `AudioKind.SPEECH`. До положительного согласия и при BUSY/quarantine
он не создаёт native driver и не ставит запрос в очередь. Одновременно с full
speech не начинаются диктовка, диагностика и другая речь. Активная/неочищенная
LLM-инференция и её quarantine также запрещают новый полный запрос.

Подходящий голос выбирается прежней политикой: русский, заявленный локальным,
установленный, без автоматической загрузки и сетевого fallback. Настоящие
`setVoice`/`getVoice` и `setAudioAttributes` подтверждают конфигурацию. Ошибка
даёт видимое состояние вместо смены движка/голоса на сетевой вариант.

Выбранный headset повторно находится в доступных communication devices и имеет
разрешённый sink-тип SCO/BLE headset/wired/USB headset. Speaker/earpiece запрещены,
автоматической замены выбранной гарнитуры нет. Используются прежние focus,
communication route, mode и callbacks. Проверки этих API подтверждают управление
маршрутом, а не физический sink TTS.

Перед каждой частью и после потенциально блокирующей native операции повторяются
source/lifecycle/permissions/unlock/lease guards. Смена/исчезновение выбранного
маршрута, удаление устройства, любой focus loss, включая duck, блокировка и отзыв
доступа останавливают чтение без автоматического восстановления. Нельзя принять
поздний callback за новое подтверждение доступа.

Очистка выполняется ровно один раз для запроса: независимо попытаться `stop`,
`shutdown`, unregister listeners, release собственного route request, restore mode
и abandon focus. Ошибка шага не пропускает остальные. Lease освобождается только
при подтверждённой очистке; stale owner не освобождает чужую lease. Если остановка
после попытки отправки или освобождение ресурсов не подтверждены — sticky
quarantine/BUSY до конца процесса. UI сообщает об ошибке очистки. Ни запрос stop,
ни timeout не называются доказанной тишиной. Stop ошибка до любой попытки отправки
не считается неподтверждённым воспроизведением; ошибка освобождения ресурсов всё
равно означает неуспешную очистку.

Для нового full-text пути независимый main watchdog начинает собственный
`CLEANUP_TIMEOUT = 5000 ms` при входе в `STOPPING`. Если worker застрял в
init/Binder/speak/stop и не подтвердил очистку до срока, логически устанавливаются
`FAILED/CLEANUP_ERROR` и `AudioOwnership.completeCleanup(token, false)`:
sticky quarantine сохраняет занятую lease. Логическая отмена не ждёт worker.
Поздно вернувшийся worker всё равно независимо пытается stop/shutdown/releaseRoute,
но поздний успех не освобождает sticky quarantine и не разрешает новый запуск.
Флаг логического terminal/quarantine не подменяет факт выполненной native cleanup.
Оставшиеся ссылки на chunks снимаются при terminal/cancel; уже переданные внешнему
движку Strings/buffers не обещаются гарантированно стёртыми. Generic путь #17 этим
новым cleanup watchdog не меняется.

## Host hooks и интерфейс

Один компактный блок управления полным чтением содержит обновление/выбор гарнитуры,
состояние, «Прочитать» и «Остановить». В Memory и LocalAnswer используется реальный
список headset; voice flow может использовать существующий выбор. Разрешение на
запуск связано с текущим выбором независимо от способа отображения списка.
Интерфейс использует существующие OS1-стили, новые resource IDs и доступные подписи;
прежние ID и семантика контролов сохраняются. Новые controls не перекрывают
предыдущие поля и отдельную кнопку подтверждения голосового вопроса.

- `MemoryActivity`: render создаёт отдельное предложение для выбранной строки.
  Любой новый `execute`, поиск, mutation, удаление/перерисовка, очистка экрана,
  закрытие диалога удаления или `onStop` отзывает старую identity/generation и
  чтение. Отрицательный ответ/back в диалоге удаления не меняет хранилище и не
  разрешает речь; после закрытия прежнее чтение не возобновляется.
  Успешное закрытие панели по positive исключено из отзыва source: оно потребляет
  разовое согласие и повторно проверяет ту же source identity, generation, снимок
  и гарнитуру перед запуском. Само закрытие не меняет этот источник. Negative/Back
  панели отзывает согласие без запуска речи; актуальное видимое предложение может
  остаться для нового ручного подтверждения. Это не меняет правило delete-dialog.
  Говорится только текст выбранной подтверждённой заметки, без всей коллекции.
- `LocalAnswerActivity`: предложение появляется только после `DONE`/`LIMIT` и
  получения соответствующего полного видимого текста. Оно связано с поколением
  этого ответа. Новый ask/install/delete, замена вывода и `onStop` его инвалидируют.
  Последний текст сохраняется только в своём текущем UI-поколении: финальный
  callback статуса может иметь `text=null` отдельно от последнего text callback.
  Нужны cached text текущего поколения + final DONE/LIMIT + `!busy`, а не оба в
  одном callback. Periodic render не создаёт новое предложение/согласие каждые100мс
  и не возвращает текст предыдущего вопроса.
- `VoiceQuestionActions`: предложение относится к текущему owner `DictationSession`,
  submission/generation и показанному завершённому ответу. Исходные ASR review и
  отдельная кнопка отправки вопроса не меняются. Новый owner, cancel/revoke/clear,
  новая диктовка, `stop`/`onStop` снимают предложение и останавливают чтение.

Выход с экрана и recreate очищают private screen state и не возобновляют чтение.
Foreground/focused/unlocked checks выполняются перед consent и каждой частью.
Видимая панель согласия не подменяет источник; positive повторно проверяет
текущую identity и выбранную гарнитуру.
Новые text-only экраны Memory/LocalAnswer не требуют `RECORD_AUDIO`,
`POST_NOTIFICATIONS` и FGS для playback. Безопасное перечисление доступных аудио
устройств не имеет искусственного общего Bluetooth gate. Для выбранного SCO/BLE
headset обязательно runtime `BLUETOOTH_CONNECT`; для выбранного wired/USB отсутствие
этого grant само по себе не блокирует чтение. Явная кнопка запрашивает только
необходимое Bluetooth-разрешение. Отказ/исключение списка или маршрута ведёт к
понятному состоянию unavailable, не к обходу проверки. CRUD памяти не блокируется
отсутствием аудиоразрешений. Bluetooth scan/pair не добавляются. Legacy voice host
сохраняет все прежние ASR permission/authorization guards.

### Модальная панель согласия 1.2

Для full-speech consent запрещены `Dialog`, `AlertDialog`, `PopupWindow` и любое
дополнительное Window. Панель — View-иерархия текущего Activity/Window. Стабильные
`R.id`: `full_speech_consent_panel`, `full_speech_consent_title`,
`full_speech_consent_warning`, `full_speech_consent_confirm`,
`full_speech_consent_cancel`. Используются прежние R.string заголовка,
предупреждения, positive и negative без ослабления текста границы доверия.

Панель покрывает всю интерактивную площадь host, включая отдельную navigation row.
На время панели отсоединяются целые существующие direct child subtrees
`os1_root` (scroll и navigation), без рекурсивных изменений их enabled/focusable
или другого model-owned состояния. Сохраняются root identity, индексы и
LayoutParams; после закрытия возвращаются те же объекты в прежний root/порядок
с прежними LayoutParams, только если root/host ещё актуален. Model callbacks могут
обновлять удерживаемые host ссылки на эти View и во время отсоединения; такое
обновление не восстанавливает consent и при смене source отзывает панель.
Нельзя оставлять доступные фоновые touch targets, Tab/DPAD focus, accessibility
или USER command handlers. Detach сам по себе не останавливает сохранённые ссылки
на button handlers, `performClick` или системные accessibility/input actions.
Для них нужны production modality/authorization guards и отдельные проверки;
нельзя выдавать detach за автоматическую защиту. Отключение только parent и scrim также
недостаточны. Вся touch sequence остаётся у панели, click-through при её закрытии
запрещён. Нажатие вне элементов не подтверждает и не закрывает панель.

Панель имеет accessibility pane title и heading, обычные доступные Button;
background использует `NO_HIDE_DESCENDANTS`. Начальный focus переносится на
панель; keyboard/DPAD/a11y навигация не уходит на фон. При закрытии снимаются только
временные modal-owned overrides, например собственное изменение a11y importance.
Законные обновления model state/text/enabled/visibility за время панели не
откатываются. Focus возвращается только на допустимый control текущего источника
и экрана; иначе выбирается безопасный актуальный видимый control. Stale source
не восстанавливается. Восстановление не запускает речь или команды. Ручная отправка
`TYPE_WINDOW_STATE_CHANGED` не заменяет корректную иерархию.

Панель не имеет редактируемых полей. При показе запрашивается скрытие IME;
согласие не зависит от получения callback скрытия. Предупреждение и обе кнопки
достижимы при большом шрифте и малом viewport: ScrollView с одним child,
wrap-content/sp, без фиксированной высоты и без двойной обработки root insets.
Поведение клавиатуры не открывает фон и не создаёт второе Window приложения.

Платформа проекта — minSdk33, targetSdk36, compileSdk36. Пины не меняются;
поддержка API31/32 не добавляется. Native `OnBackInvokedCallback` регистрируется
с `PRIORITY_OVERLAY` только пока панель видима. Подтверждённый системный Back
делает negative/cancel панели, в том числе если IME ещё видима; отменённый
predictive gesture ничего не подтверждает. Callback снимается на каждом
positive/negative/revoke, pause/stop/destroy. При скрытой панели callback отсутствует
и функциональная обычная системная навигация host сохраняется.
Разрешён `android:enableOnBackInvokedCallback="true"` на application, сохранены
true на `MemoryActivity`, `LocalAnswerActivity`, `VoiceInputActivity`; существующие
`HomeActivity`, `AssistEntryActivity`, `MainActivity`, `SettingsActivity` получают
explicit false для API34+. На API33 activity false игнорируется этим native path:
application opt-in глобален. Старый legacy dispatch на nonhosts не обещается.
Обязательны неизменные функциональные normal Back на nonhosts и завершение
no-display AssistEntry; регрессии исполняются на pinned API33, compatibility34–36
проверяется статически. Callback остаётся native PRIORITY_OVERLAY visible-only,
снимается на всех прежних путях; legacy onBackPressed/KEYCODE fallback, hidden API
и новые Window не разрешены. Другие manifest permissions/exports/components,
SDK/dependencies/workflow и policy вне этого точного исключения не меняются.

Показ и positive требуют host `RESUMED`, фактического window focus, unlocked,
актуального access и точной привязки offer/source generation/text/headset.
Любой `onWindowFocusChanged(false)`, включая внешнее окно при видимой панели,
немедленно отзывает панель/согласие. Исключения для собственного диалога нет.
Pause/Stop, lock, source/generation/headset/access change также немедленно отзывают
попытку. Возвращение фокуса/доступа не показывает панель и не возобновляет запрос.

Positive сначала безвозвратно потребляет эту попытку согласия. Выполняются свежие
проверки фактического focus/RESUMED/unlock/access/source/headset, панель закрывается,
а точный offer повторно связывается с единственным start. Перед native boundary
guards повторяются. Отказ начальных positive guards завершает попытку без
driver/factory/lease/native запуска. Отказ после принятого start применяет прежние
правила немедленной отмены и очистки. Нет pending authorization, frame/focus-wait,
retry-on-focus или второго клика для завершения той же попытки. Новый ручной запуск требует новой панели.
Двойной positive не создаёт второй start. Negative/Back не получает audio lease
и не очищает чужого audio owner. До positive любые native/factory/lease counters —0.

Фоновые USER команды, включая программный вызов их UI handlers, при видимой
панели блокируются без побочного действия. Trusted source/model-state updates
продолжают обрабатываться и обязаны отзывать панель, если изменяют source,
generation, eligibility или access. Модальность не замораживает состояние модели
и не разрешает stale positive. Внутренний тестовый шов не может быть intent/extras,
exported API, persistent debug switch или обходом production guards.

Root выбрал внутренние production пути trusted updates, общие для обычной
работы и проверки смены источника:

- `MemoryActivity.refreshNotes()` делегирует прежнему `execute(memory_count)`
  без изменения его поведения. Обычный search и `onStart` используют этот же путь.
- `LocalAnswerActivity.submitQuestion(text)` выделяет прежнее тело ask, сохраняя
  все исходные canStart/subscription/source-clear/coordinator guards. Обычный Ask
  вызывает этот же метод; выделение не даёт нового способа обойти авторизацию.
- Voice сохраняет существующие `bindSession` и source callbacks без нового обхода.

Эти internal API работают на main thread и не являются внешними авторизованными
входами. Все прежние active/unlock/access/subscription/busy guards сохраняются.
Тест вызывает реальный production path через `ActivityScenario.onActivity`,
без Intent/export/debug bypass.

USER listeners проверяют модальность отдельно до этих путей, в том числе при
прямом cached button `performClick` и `ACTION_CLICK`. Проверка blocksUserActions
не помещается в trusted `refreshNotes`/`submitQuestion`/revoke. Программные
output selector/device updates остаются trusted state changes: при изменении
выбранной выходной гарнитуры они отзывают согласие и не теряются под USER block.

Пока панель видима, настоящее programmatic `setSelection(position)` и
`setSelection(position, animate)` на `full_speech_headsets` синхронно проходят
общий production full-speech domain select/revoke. Обычный listener идёт тем же
путём. Trusted path не блокируется USER guard и не ждёт layout/reattach, poll или
увеличенного timeout. Тест не заменяет смену selection прямым clear. Самоповтор
позиции и дубли listener idempotent; initialization/reentrancy, placeholder и
out-of-range fail-closed без native. Новый внешний API/ForTests/intent/export/debug
bypass не добавляется; точный способ реализации выбирает app developer после
принятия. Cached USER guards обоих selectors, включая `voice_devices`, сохраняются.
Прежняя generic trusted device/source revocation гарантия D11 не снимается.
Exact headset binding согласия относится к выбранному OUTPUT `full_speech_headsets`
на всех трёх hosts. `voice_devices` — отдельный legacy capture input. Его
programmatic input-only change сам по себе не подменяет output binding; он не
является доказательством смены output и не объявляется tested PASS. Новый ASR
listener или консервативная инвалидация только по input-only change в scope49 не
добавляются. Cached USER guard voice_devices сохраняется; все реальные ASR owner,
source, access и lifecycle updates обязаны отзывать согласие прежними путями.
Это уточняет exact binding, не удаляет business oracle: K7 RED менял именно output. Проверки сначала доказывают,
что фоновая USER команда не исполняется и не меняет источник. Затем настоящий
общий production trusted API/source callback меняет источник: панель немедленно
отзывается, native/factory/lease остаются0 до positive, cached stale positive
блокируется. Для фоновых editable controls отдельно запрещено редактирование
через системный `AccessibilityNodeInfo.performAction(ACTION_SET_TEXT)` с узлом,
полученным до показа панели, и через реальную USER key/DPAD/IME delivery.
Системный cached-node action может вернуть false/stale/no-effect, но фон остаётся
неизменённым. Это граница системной доставки ввода. Прямой same-process `EditText.setText` и прямой
`View.performAccessibilityAction`, обходящий системную доставку, в эту гарантию
не входят: это trusted internal mutation, которая обязана отозвать consent,
если меняет source. Контракт не защищает все View API от собственного внутреннего
кода и не вводит универсальный modal EditText. Это не снимает button cached `performClick`/`ACTION_CLICK` guards и не разрешает
передачу устаревшего текста. Нет методов `ForTests`, новых exported API,
intent/extras или debug переключателя.

Все 37 бизнес-ожиданий, включая CASE011–013/022, сохраняются; запрещено удалять
проверки source change или засчитывать заблокированную USER команду как trusted
update. Содержание этих API/strategy1.2 зафиксировано для независимого плана;
комплект ещё не принят. Зависимый код запрещён до принятия плана и точного precode review.

Закрытие/отзыв панели снимает её ссылки на consent/source. После возврата фоновых
subtrees либо destroy снимаются также временные ссылки панели на background root,
View и сохранённые LayoutParams/overrides. При recreate никакие старые View/consent
refs не переносятся в новый host. Это не удаляет актуальный offer, который host
может отдельно сохранять на видимом текущем экране по прежнему контракту; новый
запуск всё равно требует новой панели.

Личный текст и согласие не пишутся в `Bundle`, saved instance state, clipboard,
логи, исключения, process receipts и файлы. Снимки состояния/utterance IDs не
содержат его или хеш личного текста. После отмены/закрытия очищаются ссылки на
снимки и части. Приложение не обещает гарантированную очистку immutable String из
памяти процесса. Сохранение и удаление заметок, модель и результат инференции не
изменяются ошибкой речи. Отдельная остановка не повторяет mutation памяти.

## Программные критерии приёмки

Все AC ниже обязательны для программной приёмки #49. Они не содержат аппаратной
проверки. Состав тестов и независимый план фиксируются до зависимого кода.
Все восемь AC сохраняются; v1.2 не меняет их ожидаемые результаты. Независимый план привязывает
37 прежних бизнес-ожиданий и новую проверку модальности/Back к точным документам.
Только новые consent fixtures после принятия плана могут заменить
`android.R.id.button1/2` стабильными ID панели; исходные 35 legacy test files,
133 core и 125 Android IDs/тела/assertions остаются неизменными.

| AC | Дано / Когда / Тогда | Ожидаемая проверка и доказательство |
| --- | --- | --- |
| AC-01 | Валидный выбранный текст готовится в bounded части без усечения; некорректный/oversize отвергается целиком до драйвера | Core tests по UTF-16/UTF-8/512/128 границам, surrogate pair, blank, exact join; driver counter остаётся 0 при отказе |
| AC-02 | Один current chunk и точные deadlines; stale/duplicate callbacks, отмена и ошибки не продвигают чтение | Fake clock/state tests exact5/5/60/1200s, old/current tokens/IDs, first/middle/last, late done и отдельный общий срок |
| AC-03 | Любая полная речь требует отдельного актуального одноразового согласия | Реальный UI с fake/spy driver: до/после согласия, negative/back/double tap, смена source/headset/owner, recreate; нет native calls до positive |
| AC-04 | Только подходящий voice/выбранный headset/shared lease; stop/ошибки ведут к полной очистке либо quarantine | Production coordinator с fake driver/counters/barriers, native static review, runtime-cap refusal, busy/no-permission/focus/route loss, каждый cleanup failure и старый owner |
| AC-05 | Все три host paths читают только свой допустимый актуальный источник; DONE/LIMIT различимы | Три UI integration пути с синтетическими notes/answers и fake TTS; exact forwarded text/chunk join, invalid statuses, source invalidation, no question/rawASR/list transfer |
| AC-06 | Lifecycle/lock/route/focus/newsource останавливают без автоматического восстановления и без private persistence | Deterministic callbacks + UI stop/onStop/recreate, source change, metadata/log/static checks, no storage mutation/replay, old callbacks after cleanup |
| AC-07 | Старое поведение и проверки сохранены; документация честно описывает новое чтение и остаточные пределы | Исходные 133 core/125 Android IDs и тела не ослаблены; generic5/5/60 tests/controls сохранены; docs/README updated, новые PNG и readable UI без hidden bypass |
| AC-08 | Точный candidate проходит обязательные проверки и независимое принятие; проверенные APK версии0.6.0/code7 отделены от старого kit | make format/check/android-check, core coverage не ниже70%, debug/test/release, обе ABI/noGGUF/productionprivacy, raw CI check/android/ui SUCCESS, исходные125 UI plus новые без failure/error/skip, independent tester/review одного SHA |

Программные тесты используют синтетические данные и fake драйвер. Они не создают
Android TTS, не генерируют и не сохраняют речь. Подмена через intent/extras,
exported API или persistent debug option запрещена. Внутренние factory/instance
швы существуют только для тестирования production orchestration, не обходят
проверки source/permissions/lock/route. Native адаптер в этом этапе проверяется
статически; реальное звучание этим не подтверждается.

Визуальные доказательства сохраняют34PNG:25 прежних legacy,8critical и1largefont;
лично проверяются все9 новых. Пять state images — `full-speech-memory-playing.png`,
`full-speech-local-answer-playing.png`, `full-speech-voice-answer-playing.png`,
`full-speech-stopped.png`, `full-speech-cleanup-error.png` — обязаны показывать
`full_speech_status` с правильным progress/cancelled/cleanup состоянием и Stop.
До захвата раскрывается реальный status; actual visible bounds и независимый
state oracle подтверждают состояние. Не допускается выдавать crop artifact,
постобработку или одно имя файла за доказательство. Consent/largefont warning
и действия сохраняются. Имена всех34 файлов и old25 legacy не меняются; усиление
качества evidence не удаляет runtime oracles и не ослабляет контракт.

Pinned CI emulator — API33. Обязательные runtime software cases: ordinary Back
даёт negative/unregister/native0; реальная USER key/DPAD/IME delivery и системный
cached-node action не меняют фон; actual focus guards и positive сохраняются.
Эти доказательства относятся только к API33. Совместимость native API/manifest для
API33–36 и overlay priority policy проверяются статически; workflow, SDK и образ
эмулятора не меняются. `PRIORITY_OVERLAY` и ordinary Back не доказывают гонку
с фактически ещё видимой IME. Отчёт разделяет выполненные API33 cases, статический
анализ и непроверенное приложение совместимости ниже. Будущая аппаратная проверка
остаётся отложенной и не блокирует software AC; её отсутствие не заменяется PASS.

### Приложение совместимости — вне обязательного software gate

Все пункты имеют статус **NOT CHECKED**; продуктовое поведение выше остаётся
обязательным. Эти runtime-проверки не включаются в mandatory software gate #49:

- Timing race: IME фактически ещё видима в момент системного Back; Back должен
  отменить панель. Запрос скрытия IME/ordinary Back не является этим доказательством.
- Runtime Android16/API36.
- Отменённый predictive gesture.
- Реальный TalkBack.

API33 runtime и static API33–36 review не выдаются за PASS этих пунктов.
Приложение не изменяет восемь AC или37 бизнес-ожиданий и не означает аппаратную
приёмку; отложенные проверки сохраняются явно непроверенными.

Приложение получает `versionName = 0.6.0`, `versionCode = 7`: code6 уже занят
принятой сборкой отката R6. В app/build.gradle.kts меняются только эти два поля;
minSdk33/targetSdk36/compileSdk36, NDK и dependency pins остаются прежними.
Узкие manifest Back attributes выше — единственное дополнительное исключение.
Проверяются debug/test/release, ARM64 и x86_64, отсутствие GGUF в APK и сохранённые production privacy guards. Проверенный
debug APK точного принятого candidate копируется в отдельный каталог артефактов с
SHA-256 и source/build proof. Он не называется проверенным на ASUS. Старый комплект
r2 версии0.5 и его manifest не перепаковываются и не перепривязываются к0.6.

После принятия candidate интегратор сверяет разрешение и условия ordinary merge в
`integration/android-process`, фактический SHA/parents/tree и сохранность main,
пользовательской ветки и старых аппаратных задач. CI кандидата не выдаётся за
отдельный postmerge run. После обычного merge обязателен один отдельный exact-postmerge CI с полными
check/android/ui gates. Его новый run, исходные125 test IDs/assertions, новые
тесты, XML/PNG и диагностика проверяются отдельно. CI кандидата не подменяет новый
run. Интегратор сохраняет внешнюю postmerge-приёмку и readback closure; формальный
журнал кандидата остаётся accepted и не выдаёт integration ветку за main_ci.
Итоговый отчёт проекта обновляется по фактическим результатам. Аппаратные задачи
предков сохраняют открытые состояния.

## Независимое подтверждение, документация и откат

Тестировщик до кода составляет план каждого AC с отрицательными случаями и
ожидаемыми событиями; независимый ревьюер принимает точные версии до реализации.
После реализации тестировщик проверяет точный SHA, исходные данные CI и действия
production coordinator/UI с fake driver. Независимый ревьюер проверяет тот же SHA,
фактические доказательства, ограничения и соответствие контракту. Ни self-report,
ни формальный process API не подменяют содержательное принятие.

При реализации обновляются README, описание полной речи и ограничения в документах
памяти/локального ответа/голосового вопроса. Прежняя спецификация017 остаётся
историческим принятым контрактом generic режима. Новая документация не называет
локальный голос сетевой изоляцией и не выдаёт control-plane route за physical sink.

Откат кода — отдельный reviewed revert в интеграционной ветке. Формат зашифрованной
памяти и ключи не меняются; данные не удаляются. Этот программный откат не является
принятой процедурой downgrade APK на основном телефоне. Исторический guide G и
комплект #40 не переписываются под новый candidate. Новый install kit для новой
версии приложения при необходимости готовится отдельным проверяемым этапом.

## Отложенная аппаратная проверка — вне обязательных AC #49

Все пункты ниже имеют статус «НЕ ПРОВЕРЕНО». Их отсутствие не выдаётся за успех и
не блокирует программные AC #49 по прямому решению владельца отложить телефон.

- H-01. Реальный русский голос и фактическая обработка без сети выбранным движком.
- H-02. Реальный звук в конкретной wired/USB/Bluetooth-гарнитуре и физический sink.
- H-03. Отключение/переподключение гарнитуры, звонок, блокировка, остановка, остаточный
  звук и возможный переход на динамик.
- H-04. Длительное чтение, фактическое время, память, нагрев и батарея основного ASUS.
- H-05. Сохранность заметок/модели при установке/обновлении и пригодность ежедневной
  работы рядом с обычными приложениями.

Этот список не заменяет будущую принятую актуальную процедуру телефона. Команды на
ASUS в данном этапе не выполняются. Открытые аппаратные задачи предков сохраняются.

## Первичные источники Android

API-факты проверены исследователем `full_speech_research` 26 декабря 2026 года;
проектные сроки и limits выше — решения архитектора, не значения Android API.

- [TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech):
  асинхронный speak, runtime input cap, голос, stop и shutdown.
- [UtteranceProgressListener](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener):
  callbacks с разных потоков, onStart/onDone и onStop; range events не обязательны.
- [Voice](https://developer.android.com/reference/android/speech/tts/Voice):
  network metadata не является sandbox другого приложения.
- [AudioManager](https://developer.android.com/reference/android/media/AudioManager):
  available/selected communication device — управление маршрутом.
- [AudioPlaybackConfiguration](https://developer.android.com/reference/android/media/AudioPlaybackConfiguration#getAudioDeviceInfo()):
  deprecated API36 не подтверждает physical sink.
- [Runtime permissions](https://developer.android.com/guide/topics/permissions/overview)
  и [Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions):
  минимальный объём прав для конкретной операции.
- [AOSP AudioManager Android13](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-13.0.0_r1/media/java/android/media/AudioManager.java)
  и [AudioService Android13](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-13.0.0_r1/services/core/java/com/android/server/audio/AudioService.java):
  базовая реализация перечисления аудио не создаёт общего BT permission gate.
  Это не обещание поведения всех OEM; SecurityException обрабатывается fail-closed.
- [OnBackInvokedCallback](https://developer.android.com/reference/android/window/OnBackInvokedCallback)
  и [dispatcher](https://developer.android.com/reference/android/window/OnBackInvokedDispatcher):
  API33+ callback и overlay priority; callback живёт только пока панель видима.
- [Android16 Back changes](https://developer.android.com/about/versions/16/behavior-changes-16#predictive-back)
  и [manifest opt-in](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture):
  target36 не полагается на legacy onBackPressed/KEYCODE_BACK.
- [ViewGroup](https://developer.android.com/reference/android/view/ViewGroup),
  [pane title](https://developer.android.com/reference/android/view/View#setAccessibilityPaneTitle(java.lang.CharSequence)),
  [accessibility importance](https://developer.android.com/reference/android/view/View#setImportantForAccessibility(int))
  и [ScrollView](https://developer.android.com/reference/android/widget/ScrollView):
  механизмы same-window панели; статическое исследование не доказывает TalkBack
  на телефоне. Источник v1.1 — `/tmp/samantha49-same-window-ui-api-research.md`;
  его предложение API31/32 исключено по фактическому minSdk33 проекта.

- [AOSP13 dispatcher](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android13-release/core/java/android/window/WindowOnBackInvokedDispatcher.java)
  и [PhoneWindow](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android13-release/core/java/com/android/internal/policy/PhoneWindow.java):
  application-only native Back opt-in на API33.
- [AOSP14 dispatcher](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/core/java/android/window/WindowOnBackInvokedDispatcher.java):
  explicit ActivityInfo policy и application fallback; не переносить поведение на33.
- [AOSP13 AbsSpinner](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android13-release/core/java/android/widget/AbsSpinner.java)
  и [AdapterView](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android13-release/core/java/android/widget/AdapterView.java):
  selection/layout/notifier и detach; источник v1.2 — app causal report, не
  утверждение о выполнении аппаратной проверки или всех callback paths.
