# Решения по единому голосовому экрану #89

## Версия и статус

Спецификация [089-unified-voice.md](../../specs/089-unified-voice.md) 1.2.
База `c147dd263406bd2d55f8b191e0856eebf0076327`. Writer
`/root/unified89_writer`; root — архитектор/интегратор. NOT ACCEPTED до
независимого плана и precode review; продуктовый код не написан в этом worktree.
Точные commit/SHA-256 и решение находятся во внешнем журнале, не в самом документе.

## Source audit и выбранные решения

- HomeActivity уже открывает default VoiceInputActivity через «Сказать».
  LocalAnswerActivity открывает ту же Activity с фиксированным EXTRA_LOCAL_QUESTION.
  Текст через этот extra не передаётся.
- VoiceInputActivity.onCreate выбирает один из VoiceMemoryActions/VoiceQuestionActions.
  showProposal проверяет identity/права, обрабатывает Stop и направляет review
  только выбранному controller. cancelAndClear отзывает owner и чистит actions.
- VoiceMemoryActions.confirm запускает существующий MemoryCommandSession;
  некомандный текст не исполняется и не идёт к LLM. Worker process-wide busy.
  Старые held listeners имеют private owner и должны отклоняться после clear.
- VoiceQuestionActions имеет scoped subscription и FullSpeechControls; clear/stop
  снимают предложения и cancel own job. Начало subscription не запускает модель.
  Его нельзя держать активным в memory режиме только ради выбора маршрута.
- Spec027 запрещает память в question режиме. Поэтому выбрана lazy замена панели,
  а не одновременное создание двух controller. Пока question выбран, memory
  controller/repository не создаются; после выхода question unsubscribe обязателен.
- Архитектор root подтвердил explicit selector, lazy replacement и синхронный
  modal guard. Из допустимых вариантов выбрана **отмена смены при busy**:
  сначала пользователь нажимает Stop, затем ждёт существующий cleanup и выбирает
  другой маршрут. Нет ожидания неизвестного cleanup внутри switch и pending switch.
- Две кнопки маршрута предпочтительнее Spinner/авторазбора: фиксированный выбор
  без late selection callbacks, без Unknown→LLM и без переноса private transcript.
  Selector располагается до capture. Текстовый selected-state доступен TalkBack.
- Усиление FLAG_SECURE/no saved private state относится ко всему unified host:
  исходный memory экземпляр теперь может стать question без recreation.
  Это не разрешает новый screenshot bypass и не меняет другие Activity.
- Память озвучивает существующий generic Saved/SearchCount; полное чтение заметки
  остаётся в MemoryActivity. FullSpeech consent локального ответа сохраняется.
  Срез не обещает автоматический голосовой ответ сразу после распознавания.

## Ограничения и передача

Главный product gap — единый доступный из Home маршрут с выбором назначения,
а не отсутствие всех внутренних модулей. Этот issue делает первый интеграционный
срез; его завершение не закрывает фоновый wake, web voice, shared admission,
реальные двигатели, аппаратные измерения или все release AC #72.

#88 имеет неизвестную причину UI failure в текущем main; это не доказанная
регрессия parser #84 и не доказанный ASR дефект. #86 требует отдельного принятия
контракта. Оба исходных статуса и failed evidence сохраняются. Поиск остаётся
phone-only и без списаний; новая сеть/провайдер здесь не добавляются.

Следующий адресат — отдельный tester: план каждой AC-01…08 с synthetic journey,
retained listeners, busy causes, cleanup и exact assertions. После него отдельный
reviewer принимает точные версии до кода. Открытая работа — план, независимое
принятие, реализация и проверки. В архитектурном выборе этой версии TBD нет;
невозможность проверки оставляет соответствующий AC OPEN.

## Уточнение 1.1 до кода

Архитектор root запретил новые hooks/reflection/native/device-policy для изоляции
service-only running, memory-worker-only busy и lock-only. Поведение AC-05 не
меняется: все три причины по-прежнему запрещают switch. Независимый план требует
source audit каждого predicate и полного call chain для этих состояний; остальные
управляемые busy/quarantine/modal/inactive/permissions cases проверяются runtime
через existing seams. Статический результат не называется runtime PASS;
аппаратный lock остаётся OPEN. Изменённый способ проверки принимается заново
отдельным reviewer с точными pin спецификации и плана до кода.

Также явно уточнён teardown: старый question controller получает onPause до
stop/unsubscribe и удаления панели, чтобы его periodic refresh не переживал
замену. Старый controller не получает последующий resume/refresh. Поведение
single-controller, очистки контекста и синхронных guards не ослаблено.

## Корректирующая версия 1.2

Writer повторно прочитал инструкции technical-writer на базе
`ca81f5a6daca6960ffd7a4076625b29677cd24ad` и оба независимых runtime-failure
reports. Этот worktree меняет только спецификацию и notes. CI52307431198/1
остаётся FAILED253/9; новые16PASS не разрешают merge.

R89-01/T89-R01: восемь пустых legacy PNG конфликтуют с always-secure host и
прежним запретом новой подготовки screenshots. Сохранён production always-secure;
разрешена лишь узкая androidTest synthetic подготовка четырёх helpers с точной
таблицей имён/показанного текста, secure-before, try/finally restore и secure-after.
Оригинальные assertions и требования настоящего непустого PNG сохраняются.
Точный системный errno не заявляется установленным.

R89-02/T89-R02: исходный VoiceAdmissionTraceTest требует CONNECTING при MEMORY
Activity-only pressure. Предыдущее обобщение S89/нового CASE013 этому противоречило.
Версия1.2 сохраняет legacy oracle и Application cleanup; QUESTION Activity
pressure сохраняет строгую отмену. Политика определяется текущим маршрутом,
не initial extra/ever-question. Оба направления switch проверяются отдельно.
Это восстановление точного старого контракта, не снижение guard.

До исправления кода tester обновляет план, reviewer принимает новые exact pins.
Прежняя precode-приёмка и runtime16PASS не заменяют эту процедуру. ASUS OPEN.
