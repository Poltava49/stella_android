# Короткий голосовой результат через гарнитуру

Issue #17. Версия 1. База c1c4d04b7fe9502077f15b68f2a5a7e2e39ca570.
Спецификация принимается независимым asr_review до реализации. Основной агент —
интегратор. Ветка feat/17-speech-output, PR в feat/15-voice-memory, без main merge.

## Цель, границы и ограничения

После подтверждённого сохранения заметки либо локального поиска пользователь
может отдельно нажать «Озвучить результат». V1 передаёт установленному системному
TTS только типизированные Saved либо SearchCount(0..100). Текст заметок, запрос,
распознанная фраза, UUID и даты не передаются движку. Автовоспроизведения нет.
Личное чтение заметок, wakeword, web, LLM и голосовой Stop во время воспроизведения
не входят в этот этап. Остановка — отдельная кнопка и обычная «Отмена».

TextToSpeech не предоставляет AudioTrack/AudioRouting фактической фразы.
CommunicationDevice — выбранный маршрут связи; подтверждать им физический sink
нельзя. [AudioPlaybackConfiguration](https://developer.android.com/reference/android/media/AudioPlaybackConfiguration#getAudioDeviceInfo())
также не является доказательством: документация API36 указывает, что данные
устройства никогда не заполнялись. При отключении гарнитуры возможна смена
маршрута до callback. Нулевая утечка на динамик не обещается. Поэтому V1 не читает
приватный текст. Для него нужен отдельно проверенный путь воспроизведения.

Свойство Voice.isNetworkConnectionRequired=false — метаданные установленного
движка, не сетевой sandbox. Отсутствие INTERNET у Саманты не лишает разрешений
другое приложение. Выбирается только заявленный локальный установленный русский
голос; сетевой fallback и автоматическая установка запрещены. Реальная локальность,
голос и физический маршрут остаются отдельной аппаратной проверкой.

## Контракт

### Типы и core

- SpeechMessage — закрытые Saved и SearchCount(count), count строго 0..100.
  Raw text API отсутствует. Native driver сам форматирует только эти два сообщения
  из ресурсов приложения, максимум 256 UTF-16. Нет усечения и личных аргументов.
- SpeechSession(token,message,nowMillis) хранит фазы INITIALIZING, CONNECTING,
  SPEAKING, STOPPING, COMPLETED, CANCELLED, FAILED. Snapshot — только phase/error.
  Некорректный count не создаёт native driver и не отправляется в TTS.
- initialized(token,offlineVoiceReady) переводит INITIALIZING в CONNECTING;
  confirmRoute(token) выдаёт один SpeechRequest(message,utteranceId) и переводит
  в SPEAKING. begin — явная граница отправки native speak. Повторный confirmRoute
  или callback не создаёт вторую отправку. started не продлевает срок.
- Init timeout 5 секунд, затем route timeout 5 секунд. Playback timeout 60 секунд
  с выдачи SpeechRequest, даже если onStart не пришёл. Монотонные часы. Tick
  независим от native/binder worker: логический timeout инвалидирует результат,
  но не обещает прерывание зависшего Binder-вызова.
- Чужие token/utteranceId, callbacks после отмены и старой сессии игнорируются.
  Done/error/cancel/timeout сначала ведут в STOPPING. cleanupComplete устанавливает
  terminal state. Cancel сразу запрещает ещё не начатый speak и поздний успех.
  Cancel уже очищенного terminal результата не запускает повторный cleanup.
- Ошибки различают invalid message, init/voice unavailable/init timeout,
  route rejected/timeout/lost, focus lost, access lost, engine error,
  playback timeout и cleanup error. Неизвестный native исход не считается успехом.

### Shared runtime и платформа

- Один AudioRuntime предоставляет прежний общий AudioOwnership, одну worker queue
  и единый генератор audio owner token для диагностики, диктовки и SPEECH.
  Notification ID остаётся отдельным Int, owner — уникальным Long. Stale cleanup
  не освобождает чужую lease. До освобождения старого audio новый не начинается.
- Speech резервирует lease синхронно до native init. BUSY ничего не ставит в очередь
  и не создаёт driver. Не более одной audio operation. Shared queue сохраняет
  cleanup-before-new-start. Старые Service/ASR контракты и тесты не ослабляются.
- Native SpeechDriver — отдельный адаптер. Автотесты используют FakeSpeechDriver,
  который никогда не создаёт Android TextToSpeech и не генерирует звук/файлы.
  Android coordinator и UI имеют внутреннюю factory dependency с настоящим
  адаптером по умолчанию, без intent/extras/exported/debug bypass. Для активных UI
  тестов instance speechHeadsetReader моделирует выбранный ID, а route остаётся
  fake в драйвере. Production default читает реальный выбор; native whitelist и
  source/permissions/lock guards сохраняются. Это synthetic route, не аппаратный sink.
- Драйвер создаётся после lease, init callback возвращается на shared worker.
  GetVoices фильтрует ru, !isNetworkConnectionRequired и отсутствие
  Engine.KEY_FEATURE_NOT_INSTALLED; предпочтение ru-RU, затем порядок имени.
  SetVoice и getVoice должны подтвердить выбранный подходящий голос.
  Ошибка/отсутствие голоса — текстовое сообщение, без сетевого fallback.
- Выбранное устройство повторно ищется в availableCommunicationDevices, isSink,
  тип SCO/BLE headset/wired headset/USB headset. Speaker/earpiece запрещены,
  автоматической замены выбранной гарнитуры нет. Используется выбор существующего
  voice_devices и явное обновление списка.
- Драйвер подписывается на device removal и communication device change.
  Запрашивает AUDIOFOCUS_GAIN_TRANSIENT без delayed focus, MODE_IN_COMMUNICATION,
  setCommunicationDevice. Focus и TTS используют одинаковые attributes:
  USAGE_VOICE_COMMUNICATION и CONTENT_TYPE_SPEECH. SetAudioAttributes проверяется.
- До speak требуется getCommunicationDevice с совпадающими id/type выбранного
  устройства. Это проверка control plane, не actual sink. Rejected/timeout/mismatch
  до отправки не вызывают speak. При mismatch во время SPEAKING, removal либо
  любом focus loss, включая duck, речь останавливается без возобновления.
- Непосредственно перед native speak повторяются source/lifecycle/permissions/
  unlock guards и проверка маршрута. Listener callbacks сериализуются на worker,
  привязаны к request/token/utteranceId. Разрешена одна QUEUE_FLUSH фраза на request,
  нет очереди озвучивания, synthesizeToFile и пользовательских файлов.
- Stop/cleanup запускается ровно один раз для request. Независимо попытаться
  stop TTS, shutdown, unregister listeners, clear собственный communication request,
  restore previous mode, abandon focus. Ошибка одного шага не пропускает остальные.
  Stop ERROR до любой попытки speak не считается неподтверждённым воспроизведением;
  после попытки speak ошибка stop означает cleanup error.
- Lease освобождается только после успешного cleanup. При его ошибке остаётся
  quarantined BUSY до завершения процесса; UI предлагает остановить приложение
  через настройки. Нельзя объявлять доказанную тишину или запускать другое audio.
  Sticky quarantine распространяется на любую audio lease, включая прежнюю
  диагностику и диктовку. Повторный Service.onDestroy cleanup и raw release не
  снимают quarantine. Cleanup чужого/неполученного owner не меняет текущую lease.
  Speech request не меняет чужую lease/route до получения своей lease.

### UI, источник результата и отмена

- VoiceMemoryActions создаёт offer только из MemoryCommandResult.Saved либо
  Results.size. До подтверждения записи/поиска, при Unknown/Failure/Unsupported
  speech controls не появляются. Нет передачи произвольного текста в offer.
- «Озвучить результат» видна только для актуального offer; без выбранной гарнитуры
  недоступна. Любой вызов проверяет active/current owner/canPresent/unlocked и все
  три прежних permissions ASR. Поле factory не меняет эти guards.
- Двойной tap не создаёт две фразы, пока lease занята. После успешного cleanup
  пользователь может отдельно повторить короткий результат новым request/token.
- «Остановить озвучивание» отменяет только текущий token. «Отмена», новый owner,
  onStop/recreate, блокировка, потеря любого разрешения, отзыв source owner убирают
  offer и останавливают текущий request. После возврата предложения не возрождаются.
- Новый захват не начинается при speech/BUSY/quarantine. Stop не сохраняет/удаляет
  заметки и не повторяет MemoryCommandSession. Текстовый исход записи сохраняет
  смысл: ошибка речи не превращает подтверждённую запись в ошибку хранения.
- Нет нового FGS: воспроизведение только при активном открытом экране. На target35+
  focus запрашивается верхней Activity. Нет автозапуска/фонового воспроизведения.
  Добавляется только queries TTS_SERVICE для package visibility, без INTERNET.

## Критерии приёмки

| AC | Дано / Когда / Тогда | Проверка и доказательство |
| --- | --- | --- |
| 01 | Типизированное сообщение, init/route/playback 5/5/60, один request, stale/cancel | Core fake clock tests, invalid count и exact bounds |
| 02 | Общая lease/queue/token не допускает capture + speech и stale release | Core ownership + Android production coordinator с fake driver и общей lease |
| 03 | Voice/route/focus/setup failure не отправляет речь; done/stop/errors выполняют cleanup | FakeDriver events/counters, все cleanup шаги даже при исключении, quarantine |
| 04 | Только Saved/count после явного tap, без текста заметок; no-headset/no-permission блокируют | Android real encrypted save/search UI + factory fake/spy, no real TTS |
| 05 | Stop/onStop/recreate/source/permissions и stale callback не возобновляют | Core и Android deterministic fake callback tests; прежние regressions |
| 06 | Полные проверки, PNG, exact SHA review и CI | make format/check/android-check, debug/test/release, coverage >=70%, прежние 30 Android tests + новые, XML и PNG без skips |
| 07 | Реальный голос/локальность/громкость/гарнитура/отключение/звонок/блокировка ASUS | Ручной checklist владельца на телефоне. Открыт до реальной проверки; PR draft |

## Доказательства, источники и откат

Код не является записью готового звукового материала. В этом цикле звук не создаётся:
ни native speak, ни синтез, ни аудиофайлы в автотестах не вызываются. Автотесты
подтверждают протокол с FakeSpeechDriver, не звучание или native TTS runtime.
AC07 остаётся открытым, native adapter ограничен static review до аппаратной проверки.
Никакие личные данные в тестах не используются. Debug PNG содержат синтетические записи.

Primary sources: [TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech),
[Voice](https://developer.android.com/reference/android/speech/tts/Voice),
[Engine](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine),
[AudioManager](https://developer.android.com/reference/android/media/AudioManager),
[Focus](https://developer.android.com/media/optimize/audio-focus),
[Callbacks](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener).

asr_contract — core/tests, asr_research — Android adapter/fake tests после согласования
интерфейса, основной — runtime/coordinator/UI/instrumentation, asr_review — независимое
принятие spec и exact SHA без правок. Зоны записи разделяются; Gradle запускает только
основной. При дефекте сохраняется RED и добавляется regression до исправления.

Формат memory/Keystore не меняется. Откат — предыдущий APK с прежней подписью,
без очистки данных. После quarantine обычное закрытие Activity не сбрасывает BUSY;
нужен конец процесса. Предыдущие аппаратные AC #5/#9/#13 остаются открытыми.
