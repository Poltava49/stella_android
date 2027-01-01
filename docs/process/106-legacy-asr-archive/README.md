# Архив четырёх тестов Vosk

Исходный файл сохранён побайтово как `VoskOfflineDecoderTest.kt.txt`, вне
исполняемых Android sourceSet. Git blob —
`a0919d84934dd0029aa9298804ec519232d54771`. Исходные результаты Vosk, включая
ошибку repeatability в CI 52902019219, остаются историей. Это явная замена
backend, не `Ignore`, skip или ослабление проверки.

Основание — принятый план `1d948d0f98dce38348122a63706b3a6519991ea6`,
независимое source review SHA256
`17e5919ad45d4245149e4797d8f2f2b35c7945987f568e88a017cbdf9af2402a`.
Этот коммит меняет исходники. Приёмка итогового APK и runtime остаётся открытой.

| Старый метод `VoskOfflineDecoderTest` | Преемник и граница доказательства |
| --- | --- |
| `bundledModelRecognizesRussianAndReopensWithoutStoringPcm` | `TinyAsrNativeDictationThreeFixtureTest#fixedThreeHumanReferenceClipsUseActualNativeDecoderOnceEach`. Требуются явные bounded Russian, `CommandParser.Unknown`, полный PCM wipe и отсутствие записанного аудио; их добавляет отдельный блок. Человеческие references и исходные WER thresholds Tiny сохраняются. Равенство двух строк Vosk и его машинный baseline явно выведены из приёмки Tiny. |
| `cancellationBeforeModelWorkWipesOwnedCapture` | `TinyAsrDictationDecoderIndependentTest#alreadyCancelledInputDoesNotPrepareOrCallNativeAndIsFullyWiped` и `TinyAsrModelAssetsIndependentTest#initialCancellationAndExactSpaceMinusOneNeverCopy`. Нулевые native calls здесь доказывают отмену до native, не качество JNI. |
| `cancellationDuringModelCopyDoesNotPublishPartialAssets` | `TinyAsrModelAssetsIndependentTest#cancelledAfterAsrAndExtraAsrByteCannotPublish`; отдельно положительный `#actualPairPublishesAfterSyncAndVerifiedReuseDoesNotRename`. Сохраняются проверенная старая пара и UNKNOWN при неизвестном исходе публикации. |
| `invalidPcmBoundsFailAndWipeTheWholeOwnedArray` | `TinyAsrDictationDecoderIndependentTest#invalidPcmFailsBeforePreparationAndStillWipesWholeBacking`. Неверные границы отвергаются до prepare/native; очищается весь backing array. |

## Сохранённая интеграция UI

`VoiceQuestionRuntimeTest` остаётся побайтово прежним. Его историческое имя
`licensedSpeechPassesRealVoskThenExplicitEditedReviewToRealQwen` и строки
диагностики не выбирают decoder: текущий production default уже TinyASR.
Отдельный `TinyAsrVoiceQuestionRuntimeIndependentTest` из `e09bdf5` также не
меняется. В обоих файлах не ослабляются assertions review/edit, нового
explicit Send, того же Qwen, нулевой генерации до подтверждения, единственной
генерации при двойном подтверждении, cleanup, PCM wipe и отсутствия записи
Memory без согласия. Фактический новый UI/runtime запуск этим коммитом не принят.

## Закрытие production source graph

Удалены только `ModelAssets`, `VoskOfflineDecoder`, `VoskWakeNativeDriver`,
`AndroidWakeModelPort` и прямые Vosk/JNA AAR/lock rows. По исходникам вне этих
классов и архивируемого теста нет импортов или обращений к ним. Tiny dictation
и wake factories, #99/#108 guards и backend-neutral тесты не изменены.
Проверка resolved dependency graph ещё не выполнялась.

Gradle больше не вызывает `prepareAsrAssets`/`prepare_asr_assets.py`, не
подключает `generated/asrAssets` или старый `generated/asrTestAssets`.
Новый `prepareAsrFixture` публикует только прежний licensed WAV, его
provenance JSON, Apache-2.0 text и собственный marker в новом test-only
`generated/asrFixtureAssets`. SHA WAV не изменён:
`d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8`.
Cache hit не делает GET; cache miss допускает только один тот же pinned
public WAV с лимитом 1 MiB и общим GET deadline. Vosk model не запрашивается.

`tools/prepare_asr_assets.py` и его старые host-тесты сохранены как неактивная
история. Они не входят в Gradle/CI asset invocation. Makefile продолжает
проверять их исходники и host-тесты; новый publisher добавлен к точным
инвентарям проверок без снижения порогов.

## Что ещё обязательно проверить

- Независимая source-проверка этого SHA и композиция с отдельным Tiny test patch.
- Host fake-тесты WAV publisher; фактическое исполнение этим коммитом не заявлено.
- Final debug/release/androidTest ZIP/DEX/resolved-dependency inventories:
  нет Vosk/JNA runtime classes/libs/model; Tiny JNI двух ABI, 16 KiB, pair/notices
  сохранены; licensed WAV находится только в test APK.
- Mandatory CI/UI и реальные Tiny dictation/wake/Qwen calls под отдельным
  конечным runtime-разрешением. Старое Tiny3 доказательство не подтверждает
  итоговый APK. Headset/FGS/ASUS остаются открытыми.
- Старый пользовательский installed Vosk namespace не удалён: отдельная
  ownership migration policy этим source patch не вводится.
