# #60 — source audit альфа-сценария памяти

База `9b153ba84e3866496f8857dd0050b9a6685c63eb`. Только read-only source/tests; build/CI/phone/audio не запускались. Карта — реализация/существующее покрытие, не новый runtime PASS. Paths в таблице: `app/src/main/java/com/samantha/assistant/` и `app/src/androidTest/java/com/samantha/assistant/` соответственно.

| Участок | Source file:line | Существующий test file:line |
| --- | --- | --- |
| Launcher/Home | `app/src/main/AndroidManifest.xml:15`; `HomeActivity.kt:67` explicit Voice button | `ShellUiTest.kt:54` launcher/no audio; `:77` Voice stopped/back |
| Permission UX | `VoiceInputActivity.kt:134` refresh/request explicit; `:206` proposal authorization | `PermissionLifecycleTest.kt:46` clean/disabled, `:54` deny OS prompt; `VoiceMemoryUiTest.kt:180` loss after review |
| Review/save | `VoiceInputActivity.kt:209` reparses completed proposal; `VoiceMemoryActions.kt:80` review/`:133` worker execute | `VoiceMemoryUiTest.kt:51` confirm/doubletap/repeated callback/one note |
| Memory search | `VoiceMemoryActions.kt:175` results и generic speech count | `VoiceMemoryUiTest.kt:85` local matches/no mutation; `SpeechUiTest.kt:61` count/recreation |
| Навигация/Memory | `UiStyle.kt:139` navigation/task flags; `MemoryActivity.kt:74` search | `ShellUiTest.kt:98` memory без audio rights; `MemoryUiTest.kt:46` save/search/reopen/delete |
| Полный текст TTS | `MemoryActivity.kt:218` selection; `FullSpeechControls.kt:180` consent/`:195` start | `FullSpeechUiTest.kt:105` note seeded в repository, direct Memory launch, consent/stop/no mutation |
| Lifecycle/privacy | `VoiceInputActivity.kt:277`; `MemoryActivity.kt:281`; `FullSpeechControls.kt:147` pause clear | VoiceMemoryUiTest stale/recreation/loss; FullSpeech consent/loss independent tests |

**Доказанный gap — покрытие, не product-дефект.** В изученных tests нет одного journey, который сохраняет note через reached-from-Home Voice, ищет эту note и читает её через достигнутый навигацией Memory экран. Shell tests не выполняют voice save/TTS; VoiceMemory tests непосредственно запускают Voice; FullSpeech note test заранее создаёт note и непосредственно запускает Memory. Раздельные tests не доказывают связность этой цепочки.

Минимальная доработка — один новый test-only AlphaMemoryJourneyTest: real navigation/storage/controllers/consent + existing synthetic completed dictation/fake speech seams. Production UX менять не требуется. Нельзя объявлять отсутствие класса failure приложения или создавать fake RED missing-class.

Ограничения: без native ASR/микрофона/Bluetooth/TTS/аппаратной приёмки. Grant permissions в combined test — fixture setup, denial dialog покрыт отдельно. Voice search предлагает generic count; full-note reading доступен через Memory tab/выбор note. Это существующая граница UX, не заявленный defect и не scope изменения #60.

#51/#52 отсутствуют в main payload по `docs/specs/053-main-transfer.md:20`; данный test их не добавляет/закрывает. ASR-исследования не входят; старые main/CI не переоцениваются. Следующий этап: отдельный tester plan по [спецификации](../../specs/060-alpha-memory.md), independent exact docs acceptance, затем test-only реализация. Сейчас AC NOT EXECUTED.
