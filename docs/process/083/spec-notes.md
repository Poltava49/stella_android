# #83: заметки технического писателя

Версия1.0, DRAFT / NOT ACCEPTED, 28.12.2026. Writer wake_session_writer, архитектор root.
База `1496cd46401cfaba02ca0171614cfdade2d5c7c4`, ветка docs/83-wake-service-spec.
Область записи — только этот файл и [спецификация](../../specs/083-wake-service-android.md).
Назначение — specification preparation, не implementation authority. Точный commit/hash вне файлов.

## Прочитанные входы и actual boundary

AGENTS, role INSTRUCTIONS/TOOLS и spec-template прочитаны. S52v1.1, S69v1.2, S81v1.2 и
research74v1.0 используются с прежними ограничениями. Исследование74 уже содержит source evidence;
нового web research/platform proof, native/Gradle/emulator/network операций не было.

- core/src/main/kotlin/com/samantha/core/WakeServiceSessionPolicy.kt: pure81 enum/opaque effects,
  fresh1000ms/deadlines, immutable snapshots, claim/cleanup latch. Accepted Start возвращает
  session через Effect.session, actual Transition не имеет отдельного Session результата.
- core/src/main/kotlin/com/samantha/core/WakeInvocationPolicy.kt и ActivationLifecycle.kt:
  старые guards не сервисная authority; не использовать token69 под lock.
- app/src/main/java/com/samantha/assistant/AudioRuntime.kt: process shared handler/gate,
  AtomicLong.incrementAndGet owner без checked overflow; будущий83 обязан закрыть wrap.
- core/src/main/kotlin/com/samantha/core/AudioOwnership.kt и InferenceOwnership.kt:
  нет VOICE_ACTIVATION; quarantine owner/lease-specific. InferenceRuntime.kt process gate и
  instrumentation-only reset не дают production recovery. Нужен cross-admission sticky latch.
- app/src/main/java/com/samantha/assistant/AudioDiagnosticService.kt: non-exported capture pattern,
  notification/owner cancellation, communication sink/audio routedDevice, independent cleanup
  attempts; это не существующий wake service. onBind=null, нет Binder cleanup proof.
- app/src/main/java/com/samantha/assistant/VoiceInputActivity.kt: manual admission/permissions и
  отдельная dictation path, её guards не ослабляются. DictationCoordinator.kt, ModelAssets.kt,
  VoskOfflineDecoder.kt — boundary references, не доказательство готового streaming wake parser.
- app/src/main/AndroidManifest.xml: исходные permission/service declarations; новый отдельный
  microphone service должен быть рассмотрен в будущем diff, manifest сейчас не меняется.

## Независимый input тестировщика

Прочитан preflight `docs/process/083/tester-notes.md` из отдельного worktree тестировщика,
commit `ccf74f6d31543237af1080a39b5d3b98ded01941`, SHA-256
`2e19bc1017da808a478ff8e6fb530fd7c35d54046c95af0dcdc2d4caf3d957ef`.
Это12 fault groups/4 proof layers, не финальный план и не принятие S83. Учтены отдельный watchdog
вне общего audio looper, composite readiness/release, Stop binding, controlled-vs-real route proof.
Файла нет в ветке writer; ссылка по пути не создана до интеграции, exact pin достаточен для передачи.

## OPEN blockers перед precode/реализацией

B1 — route evidence. У communication sink и recorder source не обязан совпадать id.
Нужна принятая точная mapping table и проверяемые признаки выбранного input для каждого
разрешённого headset family. Доступность sink/setCommunicationDevice=true не доказывают
no-phone-fallback. Невозможно честно объявить route contract implementation-ready до этого.
Архитектор должен ограничить поддерживаемые маршруты или определить корректное доказательство;
неподтверждённые семейства fail-closed. Hardware доказательства всё равно отдельно OPEN.

B2 — shared quarantine. Unknown acquisition/cleanup может вернуться после освобождения lease,
тогда existing gate APIs не latch-ят весь процесс. Архитектор должен принять точный API
process latch и inventory всех audio/inference admission points, включая manual paths.
Без него coordinator recreation может обойти ERROR81. Сброс при живом процессе запрещён.
Предложенные правила spec — проект, не свидетельство принятого API/готовой защиты.

B3 — streaming/native. Actual VoskOfflineDecoder.recognize принимает полный CapturedPcm,
собирает TranscriptAssembler и JSONObject без полного bounded S52 parser; он не wake streaming
adapter. Проект S83 задаёт managed PCM queue и stall бюджет, но точный интерфейс/реализация
strict parser и допустимый validation protocol/native allocation bounds требуют принятия архитектора.
Новых native экспериментов/синтетического акустического PASS не выполнялось. Нельзя наследовать
готовность из batch path или приравнять managed12800bytes к пределу всего native RAM.

## Проверки и передача

AC-01…08 — будущий software inventory с отдельными runtime/hardware границами. Доказательства
пока отсутствуют, precode не принято. Программные fake facts нельзя выдать за capture/locked/native
успех; ASUS/BT/акустика/OEM/calls/resources OPEN. Никаких платных API/расходов, новых моделей,
изменений052/069/081, CI/deps/build или пользовательских данных.

Следующий адресат root (B1/B2/B3 и архитектура), затем отдельный tester и независимый reviewer.
Fast static checks и exact SHA/hash передаются отдельно. Full heavy checks не запускались
по заданию. Изменения замечаний требуют новой версии обоих документов, не silent contract drift.
Откат — обычный revert docs; app/core не изменены.
