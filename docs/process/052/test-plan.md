# План независимых проверок #52: голосовая активация

## Версия и независимость

- Issue: #52. Тестировщик: `/root/activation_test_planner`, роль tester. Проверяемую реализацию и её исполняемые тесты не пишет.
- Версия плана: 1.0, до реализации; независимое принятие остаётся открытым. Полный коммит и SHA-256 передаются внешним отчётом, без самоссылки. Этот файл не разрешает реализацию и не является отчётом PASS.
- Исходный S52 v1.1 и строгий parent коммита плана: `5d6377c27fe6e958b00c40d72f2c8512fbb2b835`; предыдущий S52 v1.0: `5f361e76d5f7c544dd6973b75add9fc427e3321b`; база U49: `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`.
- Ветка: `test/52-voice-activation`; worktree: `/Users/trofimchukden/Desktop/projects/samantha-activation-test-worktree`.
- Прочитана спецификация `docs/specs/052-voice-activation.md`, SHA-256 `bde233565c37238ccb041adbec7d43823f5183ecdeae2f2a99b1007ccafe0e9c`; notes `docs/process/052/spec-notes.md`, SHA-256 `e7d133d45fc69fcab5e0663babf7db56a531da9bedc1b684c9fd69ed7f0747a0`.
- Уточнения root/автора сверены с точными документами v1.1: сроки стадий, строгий JSON, common actual begin guard, происхождение полномочия и навигация. Независимого ревьюера назначает root; тестировщик не принимает собственный план.

Прочитанные инструкции и точные входные документы на исходном S52 v1.1:

| Путь | SHA-256 |
| --- | --- |
| `AGENTS.md` | `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403` |
| `agents/README.md` | `3cdeb44d26e0858dd5a40e4a029c7c874a9f80499b9cd89be602269f34fac04c` |
| `agents/tester/INSTRUCTIONS.md` | `ef1b1f8dd76d1dbacbbe8a0d8236606d680ff46189698feeeed6ccbd7595f353` |
| `agents/tester/TOOLS.md` | `bff9b468e55cba96453fdafcc9905c3e1ba3686c0d09bee6c1502ceb27ccdf0f` |
| `agents/templates/test-plan.md` | `ca2cd4fd1fa53d43a5d8bc8f95cb07b2af4f96fa71f988eb929d807e6549a0c7` |
| `docs/specs/052-voice-activation.md` | `bde233565c37238ccb041adbec7d43823f5183ecdeae2f2a99b1007ccafe0e9c` |
| `docs/process/052/spec-notes.md` | `e7d133d45fc69fcab5e0663babf7db56a531da9bedc1b684c9fd69ed7f0747a0` |

Наблюдения исходников относятся к неизменённому дереву S52 v1.1: AudioOwnership/InferenceOwnership и Runtime, FullSpeechConfirmation, VoiceInputActivity, VoskOfflineDecoder, ModelAssets, Manifest, Makefile и Gradle test options. Их чтение не является runtime PASS.

## Матрица проверок до реализации

| AC | Нормальный сценарий и результат | Граница, ошибка, отмена | Cases | Доказательство и среда |
| --- | --- | --- | --- | --- |
| AC-01 | Явное согласие, visible start, microphone FGS | OFF, перезапуск, permissions, replay, 3 s | 001–003 | Core и Android; фактический FGS отдельно от fake |
| AC-02 | Локальный streaming final и точный match | JSON limits, partial, лицензированный real negative | 004–006 | Core parser; реальный pinned Vosk в Android |
| AC-03 | Две аренды, bounded PCM, подтверждённая очистка | Конкуренция, переполнение, зависание, late callback | 007–010 | Core clocks/races; Android native boundary |
| AC-04 | Match → cleanup → один actual VoiceInput begin | 5 s, lifecycle ack, модальное окно, stale callback | 011–014 | Android UI и реальные phase/capture counters |
| AC-05 | Фоновое уведомление → ручной stopped input | 60 s, forged/replayed intent, отсутствие BAL | 015–017 | Android notification + static manifest/call sites |
| AC-06 | События останавливают ожидание | Poll 250 ms, deadline, навигация, process death | 018–020 | Core clock + Android lifecycle/event adapter |
| AC-07 | Честный UI, доступность, старые функции | Quarantine, крупный шрифт, secure view, API границы | 021–023 | UI assertions, актуальные PNG, static audit |
| AC-08 | Независимая точная приёмка | Первичный RED, privacy, regression, postmerge | 024–028 | Raw XML, source inventory, own CI, review |

## Сценарии

Во всех случаях исходный статус `НЕ ПРОВЕРЕНО`. Automated проверки ещё предстоит реализовать после принятия плана. `android_check` означает `make android-check`, `ui_check` — `make ui-check` в изолированном CI-эмуляторе. Core clocks и fake adapters доказывают контракт переходов, но не поведение ОС, микрофона и native worker.

### CASE-001 / AC-01 / Выключено по умолчанию
Сценарий: чистый процесс, повторный запуск, сохранённый экран, назначение Assist, выдача permissions, возвращение из настроек, смерть процесса и создание заново.
Ожидается: OFF, нет активного attempt/generation, владельцев, microphone FGS, native model/capture и автоматического восстановления. Настройка согласия сама не запускает ожидание.
Доказательство: automated core + Android lifecycle, `android_check`/`ui_check`, счётчики создания и snapshot. Статус: НЕ ПРОВЕРЕНО.

### CASE-002 / AC-01 / Явное включение и предпосылки
Сценарий: unlocked resumed разрешённый экран, явное согласие и Start, выбранные доступные наушники, microphone и нужные BT/notification разрешения и канал. Повторить с отсутствием каждого условия, отказом и отзывом между проверкой и запуском.
Ожидается: только допустимый явный Start начинает один attempt; каждый отказ даёт понятную причину, OFF/blocked state по контракту, без native owner и автоматического продолжения после выдачи permission. Notification permission — дополнительное продуктовое условие, не утверждение о запрете создания FGS самой ОС.
Доказательство: automated UI/adapters + реальный permission flow API33, `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-003 / AC-01 / FGS и доверенный вход
Сценарий: допустимый запуск; null/replayed/untrusted intent, повторный Start, ошибка promotion или service start; clock перед/на/после 3000 ms.
Ожидается: nonexported microphone service, foreground promotion и постоянное уведомление Stop в 3 s, START_NOT_STICKY. Недоверенный вход не включает capture; ошибки закрывают attempt и освобождают либо quarantine ресурсы. Android manifest/service тест дополняет fake clock.
Доказательство: Android service/UI + core deadlines; `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-004 / AC-02 / Только точный final
Сценарий: final `саманта`, пробелы, регистр, пустой text; partial; `саманта привет`, `моя саманта`, `самантаж`, пунктуация и другие слова; final после Stop/EOF либо устаревшего поколения.
Ожидается: match только для trim + lowercase(Locale.ROOT) standalone `саманта` из acceptWaveForm=true/getResult в действующем attempt. Partial и отозванные результаты не вызывают match. Один match закрывает admission.
Доказательство: automated core с fake final event; явно не акустическая проверка, `android_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-005 / AC-02 / Закрытый JSON-контракт
Сценарий: UTF-8 bytes 4095/4096/4097 (с многобайтной кириллицей, не char count); malformed UTF-8/JSON, trailing data, top array, missing text, text=null/number/object, duplicate text и другие duplicate keys, invalid surrogate. Unknown fields с глубиной и tokens у/за пределом 16/512; begin/end/name/primitive считаются по точной спецификации v1.1.
Ожидается: валидный top object с ровно одним text:string; empty string не match. Пределы включительны. Нарушение схемы/лимитов завершает DECODER и cleanup; никакого извлечения первого/последнего duplicate text. Невалидный payload не попадает в лог.
Доказательство: automated pure parser byte fixtures; `android_check`. Статус: НЕ ПРОВЕРЕНО. Depth: root=1; BEGIN/END/NAME/primitive — каждый один token; ровно 16/512 допустимо, превышение даёт DECODER.

### CASE-006 / AC-02 / Реальный Vosk negative и очистка
Сценарий: существующие pinned Vosk 0.3.75 и проверенный model-small-ru-0.22, существующий лицензированный WAV SHA-256 `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8` (привязка из spec-notes; при исполнении сверить реальные байты), streaming PCM 16 kHz mono PCM16 блоками допустимого размера. Отмена на загрузке, обработке и завершении.
Ожидается: реальный Recognizer принимает несколько блоков, не выдаёт ложный `саманта`, native Recognizer/Model закрываются и ресурсы подтверждённо освобождаются. Не использовать выдуманный Model.findWord, новый аудиофайл или fake decoder как доказательство native. Фактический акустический positive keyword остаётся NOT_CHECKED.
Доказательство: Android instrumentation с real native и WAV attribution/hash; `ui_check`; raw XML и native lifecycle observations без PCM/текста в логе. Статус: НЕ ПРОВЕРЕНО.

### CASE-007 / AC-03 / Две аренды и порядок
Сценарий: свободные ресурсы; каждый существующий audio kind DIAGNOSTIC/DICTATION/SPEECH и inference kind DICTATION/LLM занят отдельно/вместе; новые VOICE_ACTIVATION kinds; гонка второго acquire, чужой release.
Ожидается: inference lease перед audio lease; native/capture только после обоих. Если audio отказал, inference откатывается. Любой занятый/карантинный gate исключает параллельность, чужие/поздние releases не освобождают владельца.
Доказательство: core identity/order tests + Android service boundary, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-008 / AC-03 / Bounded PCM и обнуление
Сценарий: блоки <=3200 bytes, два pending, один processing, один capture; worker задержан и приходит следующий блок, oversized block; Stop и ошибка при любом расположении блока.
Ожидается: не более 12800 managed PCM bytes и указанного числа блоков. Backpressure не создаёт неограниченную очередь; overflow завершает DECODER. Все отброшенные/обработанные/очищенные буферы обнулены; после admission close новый PCM не принимается. Нет audio files или истории.
Доказательство: deterministic core/adapter sentinel buffers, queue counters; Android streaming boundary, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-009 / AC-03 / Watchdog вне заблокированного worker
Сценарий: constructor/verify 8 s внутри startup; stalled accept/getResult в LISTENING; blocked cleanup Model/Recognizer/AudioRecord; Stop во время загрузки. Fake time перед/на/после deadlines и native worker действительно блокирован независимым latch.
Ожидается: startup общий 30 s; per-native 5 s относится к LISTENING accept/getResult. Cleanup получает 5 s от Stop; streaming stall даёт немедленную sticky quarantine по истечении watchdog, не ждёт того же worker. Startup timeout требует cleanup и quarantine при неподтверждении за его 5 s. Нет handoff/reacquire; late callback не снимает quarantine. Изоляция процесса теста сохраняет sticky свойство.
Доказательство: core clock + Android blocked-worker adapter, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО. При now >= deadline срок истёк; сначала проверяется общий deadline фазы, затем вызова. Cleanup успех после timeout не превращает timeout в match.

### CASE-010 / AC-03 / Cleanup до handoff и late owner
Сценарий: match одновременно с Stop, timeout, новой ошибкой; audio cleanup и decoder cleanup завершаются в обоих порядках; старый callback приходит после нового owner.
Ожидается: admission закрывается атомарно один раз; AudioRecord, route, focus, Recognizer, Model подтверждены до освобождения обеих аренд и capability/offer. Ошибка одной части исключает handoff. Late callbacks не меняют owner/generation, новый capture или UI; unknown cleanup не OFF-ready.
Доказательство: core race schedule + Android lifecycle counters, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-011 / AC-04 / Полный foreground путь
Сценарий: разрешённый resumed unlocked Home/Settings/activation screen; fake exact final через реальный coordinator; подтвердить cleanup; фактическое открытие VoiceInput question mode.
Ожидается: sequence match→confirmed cleanup→lease release→capability→actual VoiceInput single begin; CAPTURING ровно один раз. Wake PCM не переносится в вопрос. Полученный текст идёт в review; Qwen только после явного Send, прежнее FullSpeechConfirmation сохраняется; нет автоматического TTS. Fake final не выдаётся за acoustic positive.
Доказательство: Android end-to-end UI actual phase/counters и lease observations, `ui_check`. FLAG_SECURE не выключать ради PNG. Статус: НЕ ПРОВЕРЕНО.

### CASE-012 / AC-04 / Одноразовая capability 5 s
Сценарий: попытки перед/на/после expiry от confirmed cleanup, duplicate consume, recreate, stop/new generation, process loss, forged intent flag/extra и объект другого поколения. AUTO origin теряет eligibility; BG origin становится foreground.
Ожидается: только неподлежащее подделке in-process право одного attempt. Consume/reserve не заменяет проверку перед actual begin; expiry не продлевается navigation/ack. AUTO может понизиться в manual offer, BG не повышается в AUTO. Нет второго begin или persistent capability.
Доказательство: core monotonic clock + Android recreation/intent tests, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-013 / AC-04 / Fresh guard у actual begin
Сценарий: после reserve, но до фактического main-thread begin, меняется ticket/generation/expiry/Stop/lifecycle/target/permission/lock/route/любой busy gate; виден FullSpeechConfirmation. Его positive приходит после expiry/Stop либо окно закрывается позже.
Ожидается: общий manual+auto атомарный final guard непосредственно у capture; visible modal отказывает auto, begin=0 и новые leases=0. Нет queued confirmation/deferred callback/повторной попытки после освобождения условий. Ручной Start сохраняет свой законный guard. До кода проверить исправление обхода текущего begin() через прямой вызов.
Доказательство: Android UI controlled callbacks + core clock, `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-014 / AC-04 / Lifecycle ack 1 s
Сценарий: startActivity возвращает успешно, но VoiceInput не resumed/не подтверждает ack; ack перед/на/после 1000 ms, double ack, чужой Activity, источник paused по ожидаемому trusted handoff.
Ожидается: успешный вызов не считается capture. Нет ack — capability отозвана и только разрешённый manual offer. Исключение source pause узкое и не продлевает 5 s; неожиданный pause/Stop/lock отменяет. Late ack не начинает input.
Доказательство: Android lifecycle instrumentation + fake clock для границ, `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-015 / AC-05 / Background только notification
Сценарий: Home/Back в фон или другое приложение при unlocked interactive; exact match с BG origin и confirmed cleanup; затем приложение visible.
Ожидается: только notification offer; нет service startActivity, PendingIntent self-send, trampoline, fullscreen/BAL opt-in или capture. Возврат foreground не преобразует BG origin в auto.
Доказательство: Android task/notification assertions + static call-site audit, `ui_check`/manual audit. Статус: НЕ ПРОВЕРЕНО. Runtime API34–36 отдельно NOT_CHECKED.

### CASE-016 / AC-05 / Manual offer 60 s
Сценарий: тап по immutable explicit PendingIntent до/на/после 60000 ms, повторный тап, новая generation, lost process, lock/screen off. Offer создаётся только после confirmed cleanup.
Ожидается: действительный тап открывает stopped manual VoiceInput; capture требует нового Start. Expiry/consume означает OFF без native owner; повторный/просроченный/утраченный offer не начинает capture. Nullable generation не изображает действующий attempt. Удалённое право не возобновляется.
Доказательство: core clock + Android notification entry UI, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-017 / AC-05 / Недоверенные intents
Сценарий: explicit entry с поддельными extras/ticket, повтор pending intent, попытка внешнего вызова service/entry Activity, null service intent и process recreation.
Ожидается: nonexported компоненты, immutable PI, нет внешнего grant/auto start/доверия к boolean. Допустимый entry открывает только stopped manual UI, отозванный entry не возвращает capability.
Доказательство: Android intent/manifest assertions и static audit, `ui_check`/manual audit. Статус: НЕ ПРОВЕРЕНО.

### CASE-018 / AC-06 / Потеря условий
Сценарий: каждый отдельно Stop, lock, screen off, microphone/BT/notification permission revoke, route loss/change, focus loss, input silenced, audio mode указывает звонок; callback пропущен, событие наблюдает poll.
Ожидается: logical revoke и остановка без autoresume, наблюдение не позже 250 ms при работающем процессе. Все поздние match/ack отозваны. Не читать READ_PHONE_STATE/VOICE_CALL/UPLINK/DOWNLINK; adapter mode test не объявлять доказательством всех реальных звонков.
Доказательство: core event/clock + Android adapters/permission flows, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО; реальные calls/ASUS/BT NOT_CHECKED.

### CASE-019 / AC-06 / Все временные границы
Сценарий: startup 30000 ms с route 5000 ms внутри, listening 600000 ms, native watchdog и cleanup 5000 ms; время до/на/после каждого предела, wall clock скачет, elapsedRealtime идёт, Stop предшествует timeout.
Ожидается: единый monotonic clock, сроки не складываются в дополнительный startup и не сбрасываются callback/дубликатами. Отдельные стадии совпадают с CASE-009; максимум один terminal outcome и cleanup, нет listening после своего deadline.
Доказательство: core deterministic scheduler и Android adapter boundary; `android_check`. Статус: НЕ ПРОВЕРЕНО. Каждый срок истёк при now >= deadline: ответ ровно в deadline не своевременен; общий deadline фазы проверяется раньше deadline вызова.

### CASE-020 / AC-06 / Навигация, память и смерть процесса
Сценарий: Home↔Settings↔activation control; system Home/Back в фон/другое приложение; вход Memory, LocalAnswer, VoiceInput, diagnostics; memory trim, task removal, system Stop/kill без onDestroy.
Ожидается: первые допустимые переходы сохраняют listening при unlocked interactive, фон допускает только notification match. Вход в другие audio screens останавливает ожидание до их acquire; trusted handoff — только узкое исключение CASE-014. Memory/task events останавливают; новый процесс всегда OFF, не рассчитывает на обязательный callback cleanup убитого процесса.
Доказательство: Android Activity/task lifecycle и core events, `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-021 / AC-07 / Честные состояния и Stop
Сценарий: OFF, preparation, route/model pending, LISTENING, stopping, offer, permission block, native unknown/quarantine; Stop на Settings и notification в каждой допустимой стадии.
Ожидается: название/причина/инструкция соответствуют snapshot; LISTENING только после capture+decoder ready, unknown cleanup не изображается OFF-ready. BLOCKED sticky честен, Stop доступен и действует один раз. Уведомление действительно содержит работающую action Stop.
Доказательство: Android UI state assertions и meaningful control/notification PNG, `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-022 / AC-07 / Доступность и private view
Сценарий: Settings control при fontScale2 и малом viewport, доступные labels/focus order/touch targets; secure question mode с proposal. Проверить native view state и запрет сохранения/автозаполнения private text.
Ожидается: Start/Stop/status читаемы, достижимы, без clipping/overlap; accessibility tree осмыслен. FLAG_SECURE/private flags остаются включены; не отключать их ради скриншота. Реальная TalkBack service — отдельная ручная проверка NOT_CHECKED, не вывод из node assertions.
Доказательство: actual UI render bounds + лично просмотренные актуальные PNG; `ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-023 / AC-07 / Совместимость и прежние пути
Сценарий: API33 эмулятор; static compile/target36 manifest/security review; прежние manual VoiceInput/Assist, note dictation/review/Send, audio diagnostics, local answer и независимый web #51 при наличии в integration base.
Ожидается: прежние права, guards, review и запреты capture не ослаблены; новая feature default OFF не меняет привычные пути. #51 не правится этой задачей. API34–36 runtime и actual headsets явно NOT_CHECKED до отдельного прогона.
Доказательство: старые UI/core source inventory + targeted regression, `android_check`/`ui_check`, static audit. Статус: НЕ ПРОВЕРЕНО.

### CASE-024 / AC-08 / Полный baseline и новые tests
Сценарий: exact candidate, свежие `make check`, `make android-check`, `make ui-check`; перечень core/UI test methods и свежий raw XML.
Ожидается: прежние 167 core и 199 UI test methods сохранены; новые counts считаются по источникам candidate, XML соответствует реальному запуску, ноль failure/error/skip и JaCoCo branch>=70%. Если integration base добавил #51, сохраняется и его принятый inventory. Новый plan не выдаётся за 28 уже написанных тестов.
Доказательство: exact SHA, command exits, raw XML/source-ID comparison, coverage. Статус: НЕ ПРОВЕРЕНО.

### CASE-025 / AC-08 / Данные не покидают pipeline
Сценарий: synthetic sentinel PCM/decoder payload/ticket во всех success/error/timeout путях; inspect app storage, logs, intents, saved state, history, network interfaces и private views после Stop.
Ожидается: нет PCM/audio files/user text/key phrase/capability в логах, истории, network или persistent state. Public verified model files допустимы. Managed buffers zeroed; вывод доказательств сам не раскрывает sentinel audio/text. Не заявлять forensic wipe native/OS памяти по проверке managed array.
Доказательство: automated buffer/storage/log assertions + static dataflow audit, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

### CASE-026 / AC-08 / Приёмка exact candidate
Сценарий: parent запускает собственный CI check/android/ui для принятого exact candidate; тестировщик получает raw artifacts и source/XML inventory.
Ожидается: чужой старый PASS/CI run не зачитывается. Реальные PNG показывают off/listening/block/notification/large-font, лично просмотрены и связаны с утверждениями. Существующий PNG inventory сохранён; нет механического требования девяти новых PNG. Secure question compositor может быть black; фазовые assertions доказывают capture, без снятия FLAG_SECURE.
Доказательство: CI run URLs+SHA, artifact hashes, review и evidence report. Статус: НЕ ПРОВЕРЕНО.

### CASE-027 / AC-08 / Отдельная postmerge проверка
Сценарий: после разрешённого merge определить фактическую разрешённую целевую ветку и её postmerge SHA, actual parents/tree, свой postmerge CI и новые raw результаты; hardware gate отдельно.
Ожидается: candidate PASS не заменяет postmerge; tester и отдельный reviewer проверяют точный postmerge SHA разрешённой целевой ветки до закрытия software задачи. main не меняется в #52; перенос в main относится к отдельной задаче. Отложенная аппаратная приёмка не объявляется пройденной и не исчезает из остатка работ.
Доказательство: разрешённая целевая ветка, exact postmerge SHA/parents/tree, own CI, postmerge tester/reviewer conclusions. Статус: НЕ ПРОВЕРЕНО.

### CASE-028 / AC-08 / Ошибка и возврат к OFF
Сценарий: воспроизводимый отказ одного принятого case, затем исправление причины; обычный Stop/restart после успешной сессии, попытка включить после sticky quarantine.
Ожидается: первичный RED сохранён с exact SHA, cause и отдельный GREEN исправления; нет удаления/skip старого теста, слепого retry или увеличения timeout ради PASS. Обычная сессия завершена OFF без изменения заметок/старых функций; sticky quarantine требует нового процесса и не сбрасывается тестовым helper во время assertion. При поставочном revert отдельно проверить выключение/cleanup либо завершение quarantined процесса, OFF после restart и старые manual VoiceInput/Assist/Memory/TTS/LLM; заметки не мигрируются.
Доказательство: связанный defect/evidence и fresh checks exact исправленного SHA, `android_check`/`ui_check`. Статус: НЕ ПРОВЕРЕНО.

## Среда, риски и пределы

- Только синтетические данные и существующий лицензированный WAV; pinned Vosk/model. Не скачивать/придумывать keyword fixture.
- Core fake clocks охватывают граничные времена; Android tests доказывают реальные Activity/service/worker boundaries. Latch тест native-stall не заменяет естественный зависший Vosk, но доказывает независимость watchdog worker.
- Раздельные test processes/Android Test Orchestrator сохраняют sticky quarantine; не reset gate посреди сценария. Очистка данных между test cases не является production recovery.
- На precode этапе сборки и runtime не запускались. Не выдавать pending test cases за PASS.
- Runtime API34–36, фактическое акустическое `Саманта`, настоящий TalkBack, ASUS ROG5/8GB, Bluetooth/SCO, screen-off OEM policy, реальные calls и battery/temperature: NOT_CHECKED, отдельная аппаратная матрица позже. Наличие эмулятора не закрывает эти пункты.
- Скриншоты содержат синтетические данные. Private question экран остаётся secure. Нужные meaningful PNG выбираются по состояниям, а не для количества.

## Принятие и выполнение

До реализации независимый reviewer принимает exact spec v1.1 + exact plan по шаблону review. План привязан к S52 v1.1 выше; независимое принятие ещё не получено. Изменение контракта возвращает зависимые cases на новое принятие.

После реализации заполняется отдельный evidence report exact candidate. Первичный RED→cause→исправленный GREEN хранятся отдельно. Любой новый candidate SHA требует актуализации доказательств, затем отдельного postmerge review. Аппаратные NOT_CHECKED остаются видимыми.
