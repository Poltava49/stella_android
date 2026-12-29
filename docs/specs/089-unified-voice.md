# Единый голосовой экран — спецификация 1.2

## Назначение и версии

Issue [#89](https://github.com/Poltava49/stella_android/issues/89). База —
`c147dd263406bd2d55f8b191e0856eebf0076327`. Technical writer —
`/root/unified89_writer`, архитектор и интегратор — `root`. Инструкции роли,
инструменты и [передача](../../agents/templates/handoff.md) прочитаны на этой базе.
Отдельные tester и reviewer назначаются интегратором во внешнем журнале.
Спецификация 1.2 подготовлена до кода; это **не принятие и не runtime PASS**.
План отдельного тестировщика будет в `docs/process/089/test-plan.md`.
Точные коммиты и SHA-256 байтов документов, независимое решение и разрешение кода
хранятся вне принимаемого коммита. [Архитектурные решения](../process/089/spec-notes.md).

## Цель и границы

Первый срез объединения существующих модулей: launcher → Home → «Сказать» → один
голосовой экран → явный выбор «Команды памяти» либо «Вопрос Саманте» → запись →
проверка текста → отдельное подтверждение действия → результат → Stop.
Открытие и выбор назначения не включают микрофон, распознаватель, LLM или TTS.

Используются существующие DictationCoordinator, AudioDiagnosticService,
VoiceMemoryActions, VoiceQuestionActions, SpeechControls и FullSpeechControls.
Для памяти озвучивается существующее короткое сообщение о сохранении/числе
результатов по отдельному нажатию. Полное чтение заметки остаётся в MemoryActivity
с выбором заметки и одноразовым подтверждением. Локальный ответ читается через
существующие FullSpeechControls и одноразовую панель согласия. Авточтения нет.

Разрешены минимальные изменения VoiceInputActivity, новые строки/ID выбора,
целевые авторские и независимые instrumentation-тесты и пользовательская памятка
по этому сценарию. Home/LocalAnswer сохраняют существующие входы. Изменения ядра,
новые координаторы, сети, моделей, native, зависимостей, workflow, таймаутов,
старых guards и test oracles в этот срез не входят.

Задача не исправляет #88, не заменяет общий контракт #86 и не реализует #73/#78
поиск или #83 фоновую активацию. Для поиска из команд памяти сохраняется явное
«недоступно», без перехода к платному или другому провайдеру. ASUS, настоящие
ASR/LLM/TTS и полный MVP остаются OPEN. Предпочтение MoE не меняет этот срез.

## Контракт выбора назначения

1. Одно экземплярное состояние маршрута: `MEMORY` либо `LOCAL_QUESTION`.
   По умолчанию MEMORY. Существующий boolean EXTRA_LOCAL_QUESTION=true выбирает
   LOCAL_QUESTION при создании. В Intent передаётся только этот фиксированный
   режим, никогда transcript, вопрос, ответ или заметка.
2. До устройств и кнопок записи находятся две обычные явно подписанные кнопки
   с новыми стабильными ID `voice_route_memory` и `voice_route_question`.
   Каждая имеет область касания не меньше 48dp и доступное текстовое состояние
   выбранного режима; цвет не является единственным признаком выбора.
   Имя выбранного режима и пояснение видимы. Точные прежние ID записи/review/
   действий/озвучивания сохраняются. Заголовок и пояснение соответствуют режиму.
3. Повторный выбор текущего режима — no-op: не очищает review, не меняет владельца,
   не отменяет работу и не повторяет действие. Выбор другого режима допускается
   только в активной, разблокированной Activity без панели FullSpeechConfirmation.
   Проверка выполняется синхронно в обработчике, включая программный performClick
   на удерживаемой кнопке. Не полагаться только на isEnabled или следующий poll.
4. Выбор другого режима **отклоняется без побочных эффектов**, если занят любой из
   существующих источников: DictationCoordinator.isBusy(),
   AudioDiagnosticService.snapshot.running, VoiceMemoryActions.isWorkerBusy(),
   AudioRuntime.isBusy(), InferenceRuntime.isBusy(), либо audio/inference quarantine.
   Это включает capture/ASR, очередь записи памяти, LLM, TTS и ожидающий cleanup.
   Панель и владелец не заменяются; можно использовать Stop и выбрать режим после
   подтверждённого освобождения. Нет отложенного switch, retry, ожидания cleanup
   внутри обработчика, сброса quarantine или принудительного освобождения gate.
5. Выбор без аудиоразрешений разрешён как пассивная настройка при условиях 3/4.
   Он не запрашивает разрешения. Capture, подтверждение и речь сохраняют свои
   независимые проверки прав. Уход под lock отклоняет выбор и очищает личный
   контекст существующим lifecycle-путём; выбор не становится способом доступа.
6. Допустимый switch сначала отзывает текущую DictationSession и очищает review,
   результаты, предложения речи и согласия прежнего назначения. Для старого
   question controller сначала выполняется onPause, затем stop/unsubscribe. Это
   снимает его refresh callbacks до удаления панели. Затем удаляется старая
   панель действий и создаётся только controller нового назначения. В question
   режиме VoiceMemoryActions отсутствует: нет repository/исполнителя памяти.
   В memory режиме VoiceQuestionActions отсутствует: нет LLM subscription.
   Два активных controller или два комплекта дублирующихся ID запрещены.
7. Новый question controller подключается к lifecycle текущего host ровно один раз:
   start в активном host, onResume только когда host resumed, актуальный focus
   передаётся существующим способом. Старый controller больше не receives start/
   resume/refresh. Никаких искусственных Activity lifecycle, native вызовов или
   нового глобального admission. За cleanup продолжают отвечать прежние владельцы.
8. После switch никакие старые ASR/worker/LLM/TTS callbacks и удерживаемые кнопки
   не показывают прежний текст и не выполняют действие в новом режиме. Требуется
   новая DictationSession с прежней проверкой identity/authorization. Switch не
   переносит распознанный текст, правки, owner, подтверждение либо предложение
   речи из одного назначения в другое. Прежняя уже подтверждённая и завершённая
   запись заметки не откатывается: switch не является удалением заметки.

## Запись, действие, речь и Stop

- Пределы capture/ASR/transcript, проверка cleanup, выбранной гарнитуры, прав,
  разблокировки и process-wide admission полностью сохраняются из
  [голосового вопроса](027-voice-local-answer.md) и существующего диктанта.
  Нет fallback на микрофон телефона, новых автоматических запусков или автоимпорта.
- MEMORY использует CommandParser и VoiceMemoryActions. Только явные
  «Запомни…»/«Моя память…» и отдельное подтверждение могут писать/искать память.
  Unknown, Invalid и SearchWeb не направляются к LLM или сети автоматически.
- LOCAL_QUESTION использует VoiceQuestionActions. Transcript редактируется;
  только существующая «Ответить» отправляет текущий валидный текст один раз.
  Командоподобный вопрос не читает и не пишет память. Отдельное «Стоп» в обоих
  режимах остаётся отменой, без вызова модели или сохранения.
- Сохранение объявляется только после подтверждённого результата repository.
  Unknown storage outcome сохраняет прежний явный неизвестный исход; никакого
  автоматического повтора, ложного успеха или обещания отката записи.
- Нет модели/прав/гарнитуры либо занятый/карантинный ресурс дают существующее
  объяснение и запрет действия. Выбор назначения не устанавливает модель и
  не делает ошибку успешным результатом. Офлайн локальные маршруты не используют сеть.
- Общая кнопка `voice_cancel_button` остаётся доступной в обоих режимах и явно
  обозначает остановку текущего сценария («Стоп»). Она вызывает существующий
  cancelAndClear: отзывает текущую сессию, отменяет собственную модель/речь,
  очищает review/ответ/предложения. Сам выбранный режим сохраняется до уничтожения
  экземпляра. Новая запись после Stop начинается только по новому нажатию и
  при действующих guards. Отмена не освобождает чужой или незавершённый ресурс.
- Существующие кнопки Stop LLM/generic/full speech сохраняются. При открытой
  модальной панели действуют прежние согласие/отмена/Back; удерживаемые обычные
  кнопки, включая selector и общий Stop, не обходят модальную границу. Отмена
  панели сама не запускает действие и требует нового явного подтверждения речи.

## Privacy и lifecycle

Весь VoiceInputActivity всегда использует FLAG_SECURE, включая debug и начальный
MEMORY: этот host теперь может стать question без пересоздания. Для всего host
выключены восстановление private view state, autofill и персонализированное
обучение IME в редактируемом вопросе. Выбор, owner, правки, transcript, ответ и
согласие не сохраняются в Bundle, Intent, notification, логах или новых файлах.
После recreation начальное назначение снова определяется только фиксированным
entry extra; никакие private данные или consent не восстанавливаются.
Новые production/debug обходы FLAG_SECURE для снимков запрещены. Узкое
instrumentation-only исключение для synthetic fixtures задано ниже.

onStop/recreation, потеря прав, lock, новая диктовка и Stop отзывают текущий
контекст и речь. Давление памяти следует точной матрице совместимости ниже. Для question-ветки сохраняются все более строгие
существующие guards #27/#49, включая pause/focus для полного чтения и trim/low memory.
Переход question→memory не возвращает уже очищенный личный контекст. Ссылки на
private String снимаются; физическое обнуление JVM String не обещается.
Уход/возврат не повторяет запись, модель, сохранение, чтение или switch.

## Критерии приёмки

| ID | Проверяемый результат | Независимая проверка и ожидаемое доказательство |
| --- | --- | --- |
| AC-01 | Launcher→Home→«Сказать» открывает stopped MEMORY с обеими доступными кнопками назначения; direct EXTRA entry открывает stopped LOCAL_QUESTION. Ни permissions, ни capture/LLM/TTS не стартуют. | UI journey через настоящий launcher; counters fake boundaries равны 0, состояние/ID/выбор доступны. Source audit Intent и single-controller. |
| AC-02 | MEMORY: review «Запомни: синтетическая заметка» не пишет до confirm; confirm/double tap дают одну заметку. Новый «Моя память: маркер» после confirm возвращает её без изменения. Unknown/Invalid/SearchWeb не вызывают LLM/сеть. | Один связный UI journey, real repository snapshots, existing synthetic DictationSession и fake speech. Negative cases с counters; никакого seed вместо save. |
| AC-03 | Из того же host допустимый выбор LOCAL_QUESTION удаляет memory controller/старый review. Новый вопрос редактируется и отправляет ровно текущую правку после отдельного tap. Командоподобный вопрос не меняет память; duplicate callback/tap не создают второй запрос. | Existing injected LLM engine, exact input/counters и repository before/after; один Activity identity, старые UI ID. Без настоящего native. |
| AC-04 | После fake LLM answer чтение требует нового выбранного headset и full-speech consent. До confirm driver0; cancel driver0; confirm читает exact answer. Общий Stop останавливает собственную речь/сессию и убирает текст; старое согласие не повторяется. | Fake FullSpeechEnvironment и production consent UI; counters/ack/latches без sleep как барьера. Для памяти короткое сообщение отдельно от полного чтения; полный текст остаётся в MemoryActivity. |
| AC-05 | Busy capture/ASR/memory worker/LLM/TTS/cleanup/quarantine, lock, inactive host или modal отклоняют смену без изменения route/owner/панели и без allocations. Повторный выбор текущего режима — no-op. Без разрешений idle switch пассивен. | Независимая матрица причин по разделу ниже; synchronous retained performClick и state/counters для управляемых случаев. Existing fake leases/latches, без новых bypass/reset. |
| AC-06 | Idle switch, Stop, permission loss, lock и onStop/recreation отзывают старый context; memory pressure следует матрице ниже. Stale ASR/LLM callbacks и held action buttons не показывают текст, не пишут, не генерируют и не говорят. Новая сессия остаётся возможной после подтверждённого cleanup. | Событийные UI/lifecycle tests, captured old refs/generations, assertions до/после late delivery; FLAG_SECURE/view-state/autofill/source audit. Реальные повреждённые storage или native не запускаются. |
| AC-07 | Старые direct entries и IDs, оба старых маршрута, границы прав/модальности/лимиты сохраняются. UI показывает выбранный режим текстом, доступный Stop и объяснение недоступности; офлайн нет сетевых вызовов. | Source diff + relevant legacy UI tests с неизменными assertions и разрешённой test-only подготовкой снимков и новые checks accessibility labels/48dp/selection/negative route. Старые test oracles, pins и workflow не меняются. |
| AC-08 | Exact candidate SHA прошёл независимые проверки, обязательные local checks и собственный CI; ревью того же SHA. Срез и незакрытые зависимости описаны отдельно. | Exact SHA, raw XML/log/hash и reviewer receipt. Первичный #88/main FAIL сохраняется; failed required suite блокирует итог, PASS новых кейсов не равен целому MVP. ASUS OPEN. |

## Уточнение доказательств AC-05 в версии 1.1

Поведение и все причины запрета AC-05 неизменны. Для dictation reserve/pending
cleanup, управляемых audio/inference leases, fake LLM/TTS, audio/inference
quarantine, modal, inactive host и passive selection без permissions тестировщик
задаёт детерминированные runtime checks через существующие seams.

Отдельные состояния service-only running, memory-worker-only busy и lock-only
не имеют независимого управляемого seam в текущем API. Для них обязательны
независимый source audit каждого predicate и полного call chain до изменения
route/controller, включая отсутствие обхода из retained button callback и
сохранение прежнего cancellation/cleanup. Это статическое доказательство,
не runtime PASS этих трёх случаев. Runtime lock/физическое устройство остаётся
OPEN для аппаратной приёмки. Не добавлять hooks, reflection, native execution,
device-policy операции или weakening guards ради изоляции этих состояний.
План и итоговый отчёт явно различают runtime, source-audit и аппаратное OPEN;
общая программная приёмка этого среза не выдаётся за полную аппаратную приёмку.

## Корректирующий контракт 1.2 до исправления кода

Exact candidate `ca81f5a6daca6960ffd7a4076625b29677cd24ad`, CI52307431198/1:
253tests/9failures/0errors/0skips; новые16PASS не означают PASS candidate.
Writer прочитал независимые внешние reports
`89-ca81f5a-reviewer-runtime-failure.json` и
`89-ca81f5a-tester-runtime-failure.json`. Восемь legacy PNG пусты; pressure oracle
получил CANCELLED вместо CONNECTING. Точный screencap errno и конкретная строка
runtime-цикла неизвестны. Это не приписывается ASR59, parser84 или #88.

Сохранение legacy контрактов имеет приоритет над прежним обобщением давления
на весь host и буквальным запретом любой новой screenshot подготовки.
CONNECTING, PNG assertions и старые guards не ослабляются. Исправление требует
нового независимого принятия точных версий спецификации и плана до кода.

### Давление памяти: точная совместимость

Давление — onLowMemory либо onTrimMemory(level>=TRIM_MEMORY_RUNNING_LOW).
При меньшем trim этот путь не добавляет отмену.

| Источник | Текущий маршрут | Требование |
| --- | --- | --- |
| Application-global | MEMORY или LOCAL_QUESTION | Прежний глобальный cleanup/cancellation тяжёлых этапов сохраняется. |
| Activity-only | MEMORY | Не вызывать cancelAndClear только из-за pressure. Retained reservation остаётся CONNECTING; не требуется новое очищение review от одного локального callback. |
| Activity-only | LOCAL_QUESTION | Прежняя строгая отмена/очистка question сохраняется; retained reservation становится CANCELLED. |

Назначение здесь **текущее**, не initial Intent и не ever-question history.
MEMORY→QUESTION даёт question guard; QUESTION→MEMORY даёт memory guard.
Старая question-сессия уже отозвана switch и не возвращается. Не вводить sticky
pressure-policy. FLAG_SECURE/no-private-state остаются для всего host независимо
от истории; lock/permissions/onStop/Stop guards неизменны. Старый
VoiceAdmissionTraceTest oracle CONNECTING менять нельзя. Новые CASE013/AC-06
pressure checks проверяют эту матрицу и оба направления switch, а не всеобщую
Activity-only отмену MEMORY.

### Узкая синтетическая подготовка screenshots

Production VoiceInputActivity всегда FLAG_SECURE, включая debug. Разрешено только
изменение androidTest screenshot helpers AssistUiTest, SpeechUiTest,
VoiceInputUiTest и VoiceMemoryUiTest по существующему образцу VoiceQuestionUiTest.
Никаких app/debug UI, Intent, manifest или production API обходов. Existing
VoiceQuestionUiTest сохраняет свой ограниченный helper.

| Helper: разрешённое имя | Точное разрешённое private содержимое MEMORY host |
| --- | --- |
| AssistUiTest: assistant-voice-stopped.png | Пустые transcript/argument/results. assistant-settings.png не требует изменения secure-флага чужого окна. |
| VoiceInputUiTest: voice-empty.png, voice-no-headset.png | Пустые transcript/argument/results. |
| SpeechUiTest: speech-saved-no-headset.png | Transcript «Запомни: Проверить фильтр в тестовой заметке.», argument «Проверить фильтр в тестовой заметке.», results пусты. |
| SpeechUiTest: speech-search-no-headset.png | Transcript «Моя память: фильтр», argument «фильтр», единственный result «Проверить фильтр в тестовой заметке.». |
| VoiceMemoryUiTest: voice-review-note.png, voice-note-saved.png | Transcript «Запомни: Купить фильтр для воды.», argument «Купить фильтр для воды.», results пусты. |
| VoiceMemoryUiTest: voice-memory-results.png | Transcript «Моя память: ФИЛЬТР», argument «ФИЛЬТР», единственный result «Купить фильтр для воды.». |
| VoiceMemoryUiTest: voice-unsupported.png | Transcript «Запомни:», argument/results пусты. |

До снятия флага helper синхронно подтверждает debug target, точный resumed
VoiceInputActivity, MEMORY route, разрешённое имя и всё private содержимое
по таблице: transcript, argument, список result child texts; question input/answer
отсутствуют. Status/labels содержат только ожидаемые resource strings, не
произвольный private текст. Проверки equals, не общий prefix/contains allowlist.
Проверяется исходный FLAG_SECURE; затем только окно этого Activity временно
очищает флаг на время существующего screencap. try/finally гарантирует добавление
FLAG_SECURE при любой ошибке; после восстановления требуется assert secure.
Новые имена, реальные данные и произвольные payloads не разрешены.

Оригинальные screenshot вызовы, viewport setup, file names и все assertions
успеха/размера/PNG signature/ненулевых dimensions сохраняются. Нельзя подменять
изображение, принимать пустой файл, skip снимок/тест либо подавлять ошибку ради PASS.
Подготовка не снимает consent, не запускает действие и не меняет repository.
Новый запуск — только для исправленного SHA после принятого контракта/плана;
прежние RED evidence остаются FAILED.

## Независимая проверка и откат

Отдельный tester определяет конкретный план AC-01…08 до кода; независимый reviewer
принимает exact commits и SHA-256 спецификации и плана. Значимое уточнение возвращает
документы на принятие. Автор спецификации не принимает свой текст и не выдаёт
готовый план за выполненные проверки. Реализация после принятия документов использует
синтетические заметки и уже существующие fake ASR/LLM/TTS seams; новый тестовый bypass,
сброс занятых ресурсов/карантина и дополнительные native-эксперименты запрещены.

Обязательные команды после кода: целевые проверки, `make android-check`, `make check`,
`git diff --check HEAD` и собственный неизменённый обязательный CI. Тяжёлые проверки
в общей среде выполняются последовательно интегратором. Первый отказ сохраняется
с exact SHA и raw evidence; повтор без объяснённого изменения ради GREEN запрещён.
Если проявился дефект #88/ASR или другой контрпример, зависимая приёмка остаётся
OPEN, причины не угадываются, требуется отдельная согласованная корректировка.

Откат — обычный revert интеграционного коммита с теми же правилами выпуска,
без reset/force, удаления заметок, моделей, секретов или доказательств. Для APK
сохраняются существующие certificate/versionCode правила. Результат с fake движками
доказывает программную связность, а не аппаратную пригодность. Полный MVP и ASUS
AC не закрываются этим issue.
