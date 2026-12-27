# Повторяемость Vosk — #59, спецификация 1.0

## Назначение и версии

Задача: [#59](https://github.com/Poltava49/stella_android/issues/59). База H: `9b153ba84e3866496f8857dd0050b9a6685c63eb`. PR #54 уже merged; его не повторять. Это отдельное исправление поверх актуальной main, без расширения #53.

Технический писатель: `asr_repeatability_spec`; архитектор/интегратор: основной агент; отдельный тестировщик: `asr_repeatability_test_plan`. Независимого ревьюера назначает интегратор. Используются [шаблон спецификации](../spec-template.md), [задание](../../agents/templates/handoff.md), [план проверок](../process/059/test-plan.md) и [решение](../../agents/templates/review.md).

Статус: проект до независимого принятия. Полные commit SHA, версии и SHA-256 точных байтов обоих документов фиксируются во внешнем решении до зависимого кода. Автор не принимает себя. Исследование: `/tmp/samantha-asr-repeatability-research.json`; исходный отказ: Git common-dir `.git/process-53-artifacts/v12-H-failure-evidence.json`.

## Цель и границы

Собственный CI H `52082875767`, attempt 1: 227 UI-тестов, 226 PASS, 1 FAIL, 0 ERROR/SKIP. `VoskOfflineDecoderTest.bundledModelRecognizesRussianAndReopensWithoutStoringPcm` падает на строке 41:

```kotlin
assertEquals("Independent native model instances should agree on fixed PCM", first, second)
```

Получены «углубление» и «углублении». Последующие проверки второй команды, очистки второго PCM, отсутствия файлов и `.ready` не достигнуты. Старый H не принят задним числом.

Цель — проверить гипотезу dithering и минимально исправить повторяемость независимых native Model/Recognizer на неизменной публичной фикстуре. Причина UNKNOWN: общие исходники Kaldi/Vosk не доказывают точную ревизию native AAR и причину этого отказа. Изменения UX, поиска, активации, модели/PCM и energy-floor не входят. Аппаратные проверки и качество другой речи отложены.

## Контракт

### Пины и преобразование assets

- Runtime неизменен: `com.alphacephei:vosk-android:0.3.75@aar`, те же native ABI.
- Архив `vosk-model-small-ru-0.22.zip`: SHA-256 `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4`.
- WAV-фикстура: SHA-256 `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8`; revision `4d68c4017bcfa44e2a79581f7933339e916a35da` источника `alphacep/vosk-model-small-ru/test.wav`. Лицензии, атрибуция и их файлы неизменны.
- Единственный production delta: только для pinned production MODEL проверить source SHA-256 `conf/mfcc.conf` = `1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4`, затем добавить ровно UTF-8 строку `--dither=0` и один LF (0x0a); буквальные backslash+n не добавляются. Остальные байты conf неизменны; повторная подготовка из архива детерминирована.
- Пересчитать только SHA/size manifest entry этого файла. Сохранить schema v1, 14 entries и остальные 13 файлов. Архив, fixture, runtime и лицензии неизменны. Synthetic/custom archive API и его поведение не менять.
- Неверный source conf SHA: fail-closed до publish, без частичного нового набора assets. Runtime ModelAssets по-прежнему проверяет все manifest hashes. Namespace `asr-model-ru-${MODEL_SHA}` неизменен. Старый conf с `.ready` должен вызвать rebuild по несовпадению manifest; исходный `.ready` oracle не менять. Патч после runtime-проверки запрещён.

### Native ASR, ошибки и приватность

Вход: PCM16 mono 16 kHz, byteCount положителен, чётен, не превышает массив и 640000 байт. Выход, чанки, ограничение результата, ошибки и callback отмены неизменны. Каждый decode создаёт независимые Model/Recognizer. Сохраняются worker-owned close, очистка всего принадлежащего worker PCM и промежуточного чанка при успехе, ошибке и отмене. PCM/WAV/raw пользовательской речи не сохраняются.

Запрещены transcript cache, ответ по хешу PCM, подстановка текста, нормализация сравнения, изменение исходного Vosk-теста и tail assertions, таймаутов, RAM/CI-лимитов, отключение тестов и пропуски ради GREEN. SHA-256 исходного теста: `ef6916a4f61e2310c08d4517a8367cc94657c42a90ad2b779081f9691051d2f6`.

### Ограниченный причинный опыт до production-кода

После принятия документов разрешён один native diagnostic run на отдельной временной ветке: instrumentation harness и focused workflow dispatch. Локально нет эмулятора, свободно около 1.4 GB. Диагностика не входит в итоговый candidate workflow и не заменяет исходный тест.

A/B/A: исходный conf, тот же conf с UTF-8 строкой `--dither=0` и одним LF (0x0a), восстановленный исходный conf. Ровно 16 пар свежих Model/Recognizer на состояние, всего 48 пар / 96 decode. Instrumentation probe ограничен 10 минутами; существующие job/test timeout не увеличиваются. Нет повторов диагностического run и полного CI H ради поиска GREEN. Runtime, архив, PCM, чанки, SDK/ABI и окружение одного run фиксированы.

Наблюдения: effective conf bytes/SHA, manifest/model/fixture/runtime, SDK/ABI, независимые создания native объектов, точные результаты пар публичной фикстуры, cleanup. Пользовательская речь не используется.

SUPPORTED: оба контрольных A показывают хотя бы одно расхождение, все 16 пар B совпадают точно, других причинных переменных нет. Нет RED в любом A — INCONCLUSIVE. Расхождение в B — REJECTED. Таймаут, ошибка целостности, неподтверждённое окружение или иная переменная останавливают опыт. UNKNOWN/INCONCLUSIVE не переименовываются в PASS; продолжение требует нового принятого плана.

## Критерии приёмки

| AC | Ожидаемое поведение | Проверка и доказательство |
| --- | --- | --- |
| AC-01 | При фиксированных пинах один A/B/A опыт различает гипотезу. До SUPPORTED production-исправление закрыто. | Отдельный tester проверяет raw run, 96 decode, SHA/config/ABI, RED обоих A и точный GREEN всех 16 пар B; иначе остановка. Исходный отказ H сохраняется. |
| AC-02 | Только разрешённое преобразование pinned MODEL; неверный source отвергнут до publish; custom API неизменен. | Целевые тесты exact source/derived bytes, manifest SHA/size, schema1/14 entries, неизменности 13 файлов/лицензий, повторяемости подготовки и fail-closed; независимый diff пинов и custom API. |
| AC-03 | Исходный native тест полностью проходит; старый conf с `.ready` перестраивается в прежнем namespace. | Неизменённый `VoskOfflineDecoderTest`, exact line41 и все tail assertions; stale install/rebuild проверка; raw XML, SHA теста и assets. Host Python не заменяет native Android. |
| AC-04 | Успех, ошибка, PCM-границы и отмена сохраняют close, PCM/chunk wipe и no persistence. | Независимые существующие cancel/copy/bounds тесты и достигнутые cleanup/file assertions на точном candidate SHA; raw результаты и diff. Нет пользовательских транскриптов в доказательствах. |
| AC-05 | После SUPPORTED итоговый candidate исключает временную диагностику и проходит полную проверку. | Отдельные tester/reviewer отчёты, необходимые локальные проверки и один full own-CI candidate: check/android/ui, исходные 227 IDs и новые регрессии, 0 FAIL/ERROR/SKIP. Candidate workflows и исходный Vosk-тест неизменны. Raw результаты привязаны к точному SHA и пинам. |

## Независимая проверка и откат

Отдельный tester готовит план AC-01–05 до кода. Независимый reviewer принимает точные версии и байты обоих документов и контракт; решение вне принимаемого коммита. Существенное изменение требует повторного принятия до зависимого кода. Используются существующие роли и `tools.process`, без нового framework, provider и машины приёмки.

Непроверенный обязательный AC остаётся открытым. Риск: снятие dithering меняет распределение признаков; SUPPORTED/GREEN не доказывают качество всей речи, всех ABI и устройств.

#59 имеет отдельные review/PR/CI поверх актуальной main. Последующие проверки привязаны к новому actual main SHA, не старому H; условия продолжения #53 сохраняются. Неизвестный исход внешней записи сначала сверяется read-only, без слепого повтора.

Откат: отдельно проверенный обычный revert изменения #59 с восстановлением исходного manifest/conf и проверкой rebuild. Без reset, force push, удаления веток/worktree/данных и повторного отката H. RED/GREEN доказательства сохраняются; возвращённый дефект остаётся открытым.
