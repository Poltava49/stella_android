# Спецификация #64: пассивное наблюдение двух Shell Back

## Назначение и версии

- Задача: [#64](https://github.com/Poltava49/stella_android/issues/64).
- Версия контракта: 1.1; исходный SHA: `4f1ee4203ee8a01d5c14413df542fd9fa356847a`.
- База изменения транспорта v1.1: `d3e512042cd3c8595b4fca61eccbfbf66aec56e4`.
- Ветка: `chore/64-back-observation`; worktree: `samantha-back-observation-worktree`.
- Технический писатель: отдельный агент `back_spec`; архитектор и интегратор: основной агент.
- Тестировщик и независимый ревьюер назначаются отдельно. Автор не принимает документ.
- План проверок: [docs/process/064/test-plan.md](../process/064/test-plan.md), версия и хеш фиксируются при передаче.
- Исходное задание и ограничения: [spec-notes.md](../process/064/spec-notes.md).
- Полный коммит и SHA-256 точных байтов документов фиксируются в отчёте передачи вне принимаемого коммита. До независимого принятия точных версий спецификации и плана зависимый код запрещён.

## Цель и границы

Добавить ограниченную диагностику только в существующий тест
`ShellUiTest.diagnosticsRemainReachableAndBackReturnsThroughSettingsToHome`
и его test-only helper с контрольными тестами. Цель — получить наблюдения вокруг
двух существующих shell `KEYCODE_BACK`, если исходный отказ повторится.
Это срез наблюдаемости исходников, а не исправление причины.

Сохраняются маршрут Home → Settings → Diagnostics → Settings → Home, оба вызова
`input keyevent KEYCODE_BACK`, их количество и порядок, все прежние assertions,
проверки отсутствия аудио и прежний timeout 15 секунд. Нельзя добавлять sleep,
новые ожидания готовности, retry, skip, catch-and-retry или менять predicate
`waitForScreen`. Нельзя менять production app, core, guards, CI или другие UI-тесты.
Focus служит только наблюдением. Он не разрешает отправку команды и не заменяет
`RESUMED` в assertions. Производственные Back handlers не добавляются.

Исходный RED — run `52161239869`, attempt 1, exact main
`fc4a197e46f4af6be5195151f2b3a458b0cc4810`: существующий тест не дождался Home
после второго Back. Settings `RESUMED` и второй shell Back записаны в одну
миллисекунду `19:55:05.957`; Main `STOPPED`/`DESTROYED` — через 101–102 ms.
Raw log SHA-256: `d42fb76a1e5adc0ced33bf3656b1b3c42c37147d7649a1be2d0010d00541587a`.
В нём нет достаточных данных о key/focus delivery. Гонка — гипотеза; причина
`UNKNOWN`. Нельзя придумывать новый production RED или считать отсутствие
нового отказа доказательством исправления. Исходный RED хранится отдельно.

Основание пересмотра транспорта: по переданному отчёту run `52174126333` на
`d3e512042cd3c8595b4fca61eccbfbf66aec56e4` имеет CI SUCCESS, 244/0 и 7 PASS
control fixtures. Однако target logcat содержит лишь 372 System.out строки;
JSON обрывается после record 28 без `]}`. Независимая проверка retention BLOCKED.
Уровень потери UNKNOWN. Это не доказательство ошибки collector или причины
исходного Shell RED. До принятия S64/P64 v1.1 sink code запрещён.

## Контракт

### Источники и доверие

Наблюдатель существует только в androidTest и только в пределах одного исполнения
целевого теста. Он слушает lifecycle и окна фактически достигнутых Activity этого
сценария. Установка wrapper и чтение snapshot допускаются только внутри уже
существующих main-barriers `waitForScreen`/`onResumed`. В body нельзя добавлять
`runOnMainSync`, ожидание очереди или другой barrier ради диагностики. Единственное
исключение — cleanup-only roundtrip после исходного body outcome, описанный ниже. В иных
тестах probe отсутствует и не создаёт побочных эффектов. Наблюдатель не запускает
Activity, не запрашивает UI-готовность и не меняет маршрут. Максимум три одновременно удерживаемые ссылки на окна и три wrapper.
Ссылки и lifecycle listener освобождаются в cleanup `finally`; pending markers ограничены и закрываются gate.

Activity преобразуется явным сравнением с тремя известными классами:
Home → `HOME`, Settings → `SETTINGS`, Main → `DIAGNOSTICS`.
Иная Activity → `OTHER`; отсутствие известного источника → `UNKNOWN`.
Имена классов, объектные адреса и идентификаторы окон не экспортируются.
`RESUMED` — состояние lifecycle; focus — отдельный факт окна. Нельзя получать
focus из lifecycle или называть lifecycle input target.

`Window.Callback` wrapper делегирует каждый вызов оригинальному callback ровно
один раз, передаёт исходные аргументы и возвращает его неизменённый результат.
Исключение delegate передаётся без замены. Ошибка наблюдения отмечает
`observerError`, но не препятствует ровно одному вызову delegate; итоговый
диагностический отказ поднимается только после body. Wrapper наблюдает только
`dispatchKeyEvent` для `KEYCODE_BACK` и `onWindowFocusChanged`.
Остальные callback не создают запись. Non-BACK события, текст и аргументы прочих
методов не сохраняются. Нельзя consume, reinject, менять return, вызывать extra
Back dispatch или регистрировать system Back handler.

Запись `BACK_CALLBACK` означает только вход в `Window.Callback.dispatchKeyEvent`
с ключом BACK. Она не доказывает OS origin, доставку shell-команды, результат
обработчика или consumption. System Back может обойти key callbacks. Отсутствие
такой записи не равно `undelivered`. Нельзя связывать callback с конкретной shell
командой по времени как с доказанным источником.

### Закрытая схема

Каждая запись имеет ровно следующие ключи. Иные ключи и произвольные строки
запрещены. Числа сериализуются десятичными целыми без форматирования из входов.

| Ключ | Тип и допустимые значения | Смысл |
| --- | --- | --- |
| `seq` | integer 1..64 | Порядок принятия записи хранилищем main |
| `elapsedRealtimeMs` | integer >= 0 | Монотонные часы `SystemClock.elapsedRealtime` в момент наблюдения источником |
| `testPid` | integer > 0 | `Process.myPid()` процесса теста; не PID/имя чужого процесса |
| `kind` | `LIFECYCLE`, `FOCUS`, `SNAPSHOT`, `BACK_CALLBACK`, `COMMAND_BEGIN`, `COMMAND_END` | Закрытый вид записи |
| `activity` | `HOME`, `SETTINGS`, `DIAGNOSTICS`, `UNKNOWN`, `OTHER` | Обезличенный источник; command markers используют `UNKNOWN` |
| `stage` | `PRE_ON_CREATE`, `CREATED`, `STARTED`, `RESUMED`, `PAUSED`, `STOPPED`, `RESTARTED`, `DESTROYED`, null | Для lifecycle callback и snapshot; иначе null |
| `resumed` | boolean или null | Для lifecycle/snapshot при известном stage: `stage == RESUMED`; иначе null |
| `focused` | boolean или null | Для FOCUS: аргумент callback; для SNAPSHOT: фактический `hasWindowFocus()` в момент snapshot; иначе null |
| `backAction` | `DOWN`, `UP`, `MULTIPLE`, `OTHER`, null | Только action BACK callback; числовой action не экспортируется |
| `command` | 1, 2, null | Индекс исходной shell-команды только для command markers |
| `commandStatus` | `REQUESTED`, `RETURNED`, `THREW`, null | BEGIN: REQUESTED; END: RETURNED либо THREW; иначе null |

Null означает «поле неприменимо или факт не наблюдался», а не false.
Нельзя заполнять пропуск догадкой. `REQUESTED` означает достижение места перед
исходным вызовом, `RETURNED` — возврат shell API, `THREW` — его исключение.
Ни один статус не означает подтверждённую доставку BACK приложению.

До четырёх command markers захватывают время/PID на test thread непосредственно
до и после каждого фактически достигнутого исходного вызова. Нормальный body даёт
ровно четыре marker. Если первый вызов бросил, второй не выполняется и его markers
не создаются. Они неблокирующе enqueue на main; никакого
ожидания доставки marker нет. Командные записи всегда имеют `stage`, `resumed`,
`focused` = null. Lifecycle/focus из snapshot или callback истинны только в своём
`elapsedRealtimeMs`; это не синхронный focus в момент shell send.
`seq` отражает приём main, а timestamp — наблюдение источником. Поэтому timestamps
в порядке seq могут убывать. Нельзя сортировкой или догадкой создавать точный
межпоточный порядок. Неуспешный enqueue или marker, не принятый до export,
требует `dropped=true`, `status=INCOMPLETE`. Нельзя flush очередь, ждать marker
или создавать отсутствующую запись при export.

### Лимиты, ошибки и вывод

Запись выполняется в заранее ограниченное хранилище на main: максимум 64 записи
на весь тест, включая команды, lifecycle и callbacks. При заполнении новые
записи отбрасываются; нельзя кольцевым буфером стирать уже принятые факты.
Нет дискового I/O, логирования, reflection или сетевых запросов внутри callbacks.
После заполнения наблюдатель выполняет только фиксированные операции и делегирование.

Итог содержит ровно `schemaVersion` = 1, `status` = `COMPLETE` или `INCOMPLETE`,
`overflow` boolean, `dropped` boolean, `observerError` boolean, `cleanupError`
boolean, `records` (0..64 записей). `overflow` означает отказ из-за cap;
`dropped` — хотя бы одну потерянную запись. `overflow` требует `dropped=true`.
Любой флаг true требует `INCOMPLETE`; при всех false используется `COMPLETE`.
COMPLETE означает только отсутствие известных потерь наблюдателя; это не
доказательство полноты системных событий. Нет текста исключений и произвольных payload.

Итог экспортируется один раз после нормального завершения или отказа assertions,
в `finally`, после cleanup, с фиксированным префиксом `SHELL_BACK_OBSERVATION_V1 `
и закрытым JSON в фиксированный файл по контракту v1.1 ниже.
Не выводятся raw stack, dumpsys, window titles, UI text, адреса, аудио, ключи API,
command stdout/stderr, имена пакетов или иные исходные данные.

Установка wrapper и восстановление выполняются с учётом владельца callback.
В `finally` исходный callback возвращается только если текущий callback всё ещё
наш wrapper. Чужая последующая замена не перезаписывается; флаг `cleanupError`
сообщает неполное восстановление. Повторная установка поверх собственного wrapper
запрещена. Каждый observer удаляется ровно один раз; после закрытия записи не принимаются.

Ошибка диагностики не скрывает и не заменяет primary assertion/исключение shell
или delegate. При исходном отказе итог теста остаётся FAIL с исходным исключением;
дополнительный отказ cleanup/export не превращает его в PASS. Если исходного отказа
нет, диагностический сбой приводит к FAIL наблюдателя, а не к тихому PASS.
Экспорт при невозможности вывода не считается успешным; недоступный артефакт
остаётся ограничением доказательства. Нет бесконечных listener, очередей или повторов. Pending command tasks ограничены
четырьмя за весь тест. Mutable records меняются только main; источники на test
thread создают только фиксированные metadata и ограниченную bookkeeping состояния.
Export читает безопасно опубликованный ограниченный snapshot без нового main wait.
После закрытия gate поздние command tasks не дописывают уже экспортированный trace.
После исходного body outcome (успех либо уже захваченный primary failure), перед
существующим `ActivityScenario.close`, допускается ровно один cleanup-only main
roundtrip: `Handler.post` восстановления и bounded await не более 5 секунд только
на instrumentation thread. Это единственный новый barrier. Он не меняет WAIT_MS
или бюджет navigation и не находится до/между двумя Back. До enqueue cleanup
атомарно закрывается gate наблюдений и фиксируется конец trace. Marker, не принятый
к этому моменту, уже потерян: `dropped=true`, `INCOMPLETE`. Обработка очереди во
время cleanup не может дописать marker или улучшить этот статус до COMPLETE.

Cleanup roundtrip только снимает listeners, проверяет ownership и восстанавливает
wrapper, освобождает ссылки и подтверждает завершение. Нет retry, drain или flush.
Если post не принят, cleanup бросил либо подтверждение не пришло за 5 секунд,
фиксируются `cleanupError=true` и `INCOMPLETE`; итог теста FAIL. При primary failure
сохраняется исходное исключение, cleanup failure можно присоединить `addSuppressed`
без текста в экспортируемом JSON. Если main недоступен, гарантировать физическое
удаление listener нельзя: это явный cleanup failure и ограничение отчёта, а не PASS.
Новые callbacks после closed gate прозрачно делегируются, но не пишут записи.

### Файловый экспорт v1.1

Это изменение контракта вывода относительно v1.0/R2. Один логический экспорт
сохраняет префикс `SHELL_BACK_OBSERVATION_V1 ` и прежнюю закрытую схему v1.
Pretty JSON/println, sendStatus и дублирование JSON в stdout/Logcat удаляются
из sink. Версия документа 1.1 не меняет `schemaVersion=1`.

Единственный артефакт:
`/sdcard/Download/samantha-ui/shell-back-observation-v1.txt`.
Он содержит ровно UTF-8 bytes префикса и compact JSON, без BOM, перевода строки,
pretty whitespace, суффикса или второй копии. Весь payload — не более 32768 bytes.
Числа ограничены типами источников: `elapsedRealtimeMs` 0..Long.MAX_VALUE,
`testPid` 1..Int.MAX_VALUE; остальные ограничения схемы сохраняются.
Максимальный пример 64 записей с длинными enum и числами обязан помещаться в cap.
Нельзя усекать записи или строку ради транспортного лимита; превышение — export FAIL.

Порядок неизменяем: исходный body outcome → закрытие gate → существующая попытка
cleanup (и её подтверждение либо timeout/failure) → единственная попытка export →
существующий ActivityScenario.close. При cleanup failure экспортируется доступный
INCOMPLETE snapshot; primary failure сохраняется. До/между Back нет новых shell,
ожиданий или файловых операций. Экспорт не является main-barrier и не дополняет
trace поздними markers.

Sink вызывает существующий `UiDevice.executeShellCommand` ровно один раз, только
на instrumentation thread, после body/cleanup. Аргумент строится только из
фиксированных токенов и проверенного payload. Каноническая структура команды:

```text
mkdir -p /sdcard/Download/samantha-ui && rm -f /sdcard/Download/samantha-ui/shell-back-observation-v1.txt && printf '%s' 'PAYLOAD' > /sdcard/Download/samantha-ui/shell-back-observation-v1.txt && cat /sdcard/Download/samantha-ui/shell-back-observation-v1.txt
```

`PAYLOAD` — место подстановки, не буквальные байты файла. `printf` имеет постоянный
формат `%s`; payload передаётся одним аргументом в single quotes. Пути, формат,
операторы и имена команд не принимают внешние значения. До вызова sink проверяет
закрытые ключи, типы, enum, null и лимиты всей схемы; строка должна быть compact
JSON от этого producer с единственным префиксом. Дополнительно обязательны cap
UTF-8, отсутствие apostrophe U+0027 и управляющих символов U+0000..U+001F/U+007F..U+009F.
Текущая закрытая схема содержит только ASCII; иные символы также отклоняются.
Неверная схема или transport guard — FAIL до shell, без записи или fallback.
Запрещены произвольный input, shell escaping по догадке, base64, native utilities,
новые permissions, зависимости, threads и изменение CI.

`&&` прерывает цепочку при ошибке mkdir/rm/printf. Старый файл удаляется до write;
при неуспешном удалении запись и cat не выполняются. `cat` возвращает readback;
он внутренний, не печатается в другой sink. Возвращённая строка должна точно
совпасть с исходным payload, включая длину и каждый символ/UTF-8 byte; запрещены
trim, нормализация, принятие одного лишь префикса либо частичного JSON. Ошибка
API, любой несовпадающий readback, пустой, старый, усечённый или дополненный вывод
означают export FAIL. Нельзя повторять запись/чтение ради успеха. При primary
failure сохраняется его identity, export failure присоединяется как suppressed;
без primary тест FAIL. Текст readback, stderr и исключений в диагностику не попадает.

Лимит payload ограничивает command size постоянной надбавкой шаблона и объём
ожидаемого readback. Baseline executeShellCommand не задаёт отдельный deadline
или лимит чтения чужого вывода. Число вызовов — один; fixed mkdir/rm/printf/cat
обрабатывают только bounded данные при штатной файловой системе. Гарантия времени
и памяти при зависании/порче платформенного shell I/O отсутствует. Нельзя выдавать
это за hard timeout или добавлять новые threads/waits для обхода ограничения.
Любой наблюдённый платформенный отказ остаётся явным ограничением приёмки.

Shared external storage — существующая граница доверия screenshot-каталога.
Payload обезличен; каталог и файл не выбираются пользователем. Запись после body
не доказывает неизменность файла до позднего adb pull. Независимая проверка обязана
взять файл из артефакта именно текущего run/job/candidate, проверить ровно один
префикс, весь JSON до EOF, закрытую схему, flags и хеш точных bytes. Missing файл,
неполный JSON или неустановленное происхождение блокируют AC-06 даже при зелёном CI.
Успешный readback — подтверждение только локальной записи, не доставки в CI artifact.
Существующий adb pull/upload screenshot-каталога используется без изменения CI.

## Критерии приёмки

- AC-01. Дано исходное исполнение целевого теста. Когда добавлен наблюдатель, тогда маршрут, две shell-команды, прежние assertions, 15 s и порядок остаются теми же. Проверка: независимый diff к базе и одна обычная реализация теста в полном UI-наборе; отсутствуют sleep, новые waits внутри body, retries и production diff; единственный cleanup roundtrip выполняется после body outcome и ограничен 5 s; единственный export-only shell call выполняется после cleanup и не влияет на navigation.
- AC-02. Дано достигнутое окно с delegate. Когда идут произвольные callbacks, тогда каждый callback делегируется ровно один раз с неизменёнными аргументами, результатом и исключением. Только BACK и focus создают разрешённые записи; non-BACK не записывается. Проверка: контрольный delegate fixture для всех методов целевого API, true/false returns, nullable возвращаемых значений, исключений, BACK action и non-BACK; порядок и отсутствие сохранения input data проверяются явно.
- AC-03. Дано lifecycle и focus с противоположными значениями. Когда они наблюдаются, тогда записи сохраняют независимые факты, закрытые enum/null и часы/PID; command markers отражают ровно исходные команды и не подтверждают delivery. Проверка: fixture с RESUMED без focus, focus без RESUMED, всеми допустимыми категориями и событиями; независимая проверка JSON и толкования callback.
- AC-04. Дано 64 принятые записи. Когда поступают дополнительные события, тогда cap сохраняется, старые записи не стираются, `overflow=true`, `dropped=true`, `status=INCOMPLETE`. Проверка: fixture на 0/1/64/65 и большое число событий; закрытые поля, отсутствие произвольных payload, ограниченное число ссылок и pending work.
- AC-05. Дано normal/failing исполнение, замена callback третьей стороной либо исключение delegate/observer/cleanup/export. Когда выполняется `finally`, тогда wrapper восстанавливается лишь при сохранённом владении; listeners удаляются, primary failure сохраняется, итог экспортируется однократно при доступном sink, потери честно обозначены. Проверка: fault fixtures для каждой точки, retained-reference и foreign-callback проверки, cleanup post/throw/timeout ≤5 s, closed gate до roundtrip; отказ диагностики без primary не даёт PASS. Для v1.1: actual-sink fixtures проверяют одну команду, fixed path/format, delete-before-write, точный readback, schema/apostrophe/control/non-ASCII/cap guards, zero shell при invalid payload, отсутствие fallback/JSON stdout, stale/truncated/extra readback и API exception с сохранением primary.
- AC-06. Дано исходный RED и candidate SHA. Когда полный штатный UI-набор выполнен один раз без catch-and-retry, тогда сохранены его первый исход и ограниченный trace целевого теста. При невоспроизведении целевого отказа вывод об исходной причине — `INCONCLUSIVE`; при воспроизведении вывод основан только на доступных наблюдениях. Проверка: независимый отчёт с точным SHA, run/job/artifact и хешем точного файлового trace, полным schema parse до EOF и pin текущего artifact; один CI SUCCESS без сохранённого файла не проходит AC. #64 не закрывается автоматически и исправление причины не объявляется.

## Независимая проверка и откат

Отдельный тестировщик связывает каждое AC с ожидаемыми доказательствами до кода.
Ревьюер принимает точные версии спецификации и плана независимо от авторов.
Реализация требует прозрачной делегации полного `Window.Callback` API выбранного
compile SDK. Если API не позволяет это проверить или требует изменения обработки
Back, это блокер архитектору, а не основание угадать поведение.

Измерение само может сдвинуть временной интервал. Это ограничение наблюдаемости;
запрещено компенсировать его ожиданиями в body или считать улучшение частоты доказательством
причины. Cleanup roundtrip разрешён только после body и сам может завершиться отказом; он не улучшает полноту trace. Неполный trace ограничивает выводы. Аппаратные AC ASUS и прежние задачи
не закрываются этим изменением. Отсутствующий обязательный AC оставляет приёмку открытой.

Откат v1.1 возвращает предыдущий sink отдельным revert, но оставляет известный retention blocker открытым; прежний pretty-stdout не считается проверенным транспортом. Полный откат — удалить только добавленные test-only observer, его control tests и точки
подключения/вывода целевого теста. Проверить diff к исходному ShellUiTest: маршрут,
команды, assertions, timeout и production файлы совпадают с базой. Исходный RED и
отчёт наблюдения сохранить; rollback не переписывает результат предыдущего запуска.
