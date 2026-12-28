# Tester notes единого голосового экрана #89

План [test-plan.md](test-plan.md) 1.0 подготовлен `/root/unified89_tester` до кода.
Прочитаны инструкции, S89v1.0 и уточнённая S89v1.1 writer commit
2273c9d48d0e1162c5b39469f216b9ce01846d7d. Продуктовый код, tests, builds, native,
CI, API и credentials не тронуты. Это NOT EXECUTED / NOT ACCEPTED до отдельного review.

## Source audit исполнимости

- AlphaMemoryJourneyTest: launcher/lifecycle navigation, real memory и fake speech.
- VoiceQuestionUiTest: completed DictationSession, fake store/Engine, existing
  coordinator injection. Старый sleep loop не переносится в новые cases.
- FullSpeechIndependentUiTest: production consent, fake driver/chunks/callbacks.
- DictationCoordinator reserve/captureEnqueued/captureCleanupComplete удерживают lease
  до queued cleanup ACK без микрофона/native decoder.
- Existing ownership: controlled leases/quarantine в fresh process, без reset bypass.
- Instance permissionReader доступен; lock-only platform bool seam отсутствует.
  FullSpeechEnvironment.unlockedReader относится только к speech. Service snapshot
  setter и memory worker/busy private. Root и S89v1.1 подтверждают EACH source predicate
  + runtime representatives остальных причин без hooks/reflection/native/device policy.
- Reviewer advisory: VoiceQuestionActions.stop сам не вызывает FullSpeechControls.onPause.
  Только onPause снимает internal refresh. CASE-016 требует teardown до detach плюс
  runtime held-buttons/late-callback отрицания. Новый production hook запрещён.

Все AC OPEN. Root получает exact plan commit/hashes; reviewer принимает документы.
