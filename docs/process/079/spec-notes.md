# #79: источники S79 v5.0

DRAFT,автор asr_process_v5_writer,база `34d4f6ee94234b6cdea6e8954c72d86a210dd694`.
Только документы;код/build/native run/CI не выполнялись. Контракт [S79](../../specs/079-asr-process-boundary-v5.md).
Прочитаны AGENTS.md,agents/technical-writer/INSTRUCTIONS.md и TOOLS.md на базе.
Отдельный plan — asr_process_v5_test_planner,review — asr_process_v5_precode_reviewer.
Точные commit/hash выдаются отдельной передачей;автор не принимает собственный документ.

## Обязательные read-only источники

Prefix specs/plans: `/Users/trofimchukden/Desktop/projects/samantha-asr-repeatability-worktree/`.
Prefix Git-artifacts: `/Users/trofimchukden/Desktop/projects/stella_android/.git/`.

| Источник | SHA-256 |
| --- | --- |
| `.git/process-product-mvp-artifacts/samantha-59-process-boundary-feasibility.json` | `2c5237c26646b730ad9ab726713deff9b2796d711ce935e064e9019c8f85a642` |
| `docs/specs/059-asr-repeatability.md` S1 | `f5461cf329b38d0dd6885026a85ee1be83cd62844f08f3ed4719f21cad28ff26` |
| `docs/process/059/test-plan.md` P1 | `16e3d910010dc2002cc53af35401a397146308868e25fb3f863a49dcec485ec7` |
| `docs/process/059/native-bootstrap-spec-v3.md` S3 | `e5763067be6e160dc53912ce0097e2fd7b82e74cd3c039c1274042209480a1c1` |
| `docs/process/059/public-boundary-spec-v4.md` S4 | `e7ce90f701e88b67a420646da2d510b9f35c3ca1661c7c1d0f1edbcfd294f864` |
| `docs/process/059/public-boundary-test-plan-v4.md` P4 | `ae2c1f6a1530f31fdb332cc1a8098cdaf5df0e8173e0679e9d68f0bf04041239` |
| `.git/process-59-artifacts/59-v4-runtime-review-raw.json` | `f3e89ef8cde85a68e3d760cdb46212fdadf252f92fd8c7ef832548698beb2a2a` |

Feasibility указывает полный старый S/P/evidence набор,включая v2/v3 plans;он обязателен,
не новый budget. V1 dither-контраст rejected;v2/v3 native introspection invalid/unsupported;
v4 derived dither0 public-boundary 8pairs/16decodes дал within-pair equality и INCONCLUSIVE.
V5 использует stock assets,production recognize и реальные процессы,не повторяет старые probes.
Нет утверждения,что неподдержанная гипотеза исправила исходный дефект.

## Проверенные факты и пределы

Pinned production recognize создаёт Model/Recognizer на каждый вызов,использует TranscriptAssembler,
.use и PCM/private chunk finally. Нормальный return после этих блоков;публичного native-close/private-chunk
telemetry API нет. Runtime наблюдаем whole owned PCMzero и original Binder death;
остальной порядок source-only. Force-kill не превращает unknown graceful cleanup в success.
Manifest использует SamanthaApplication,не default Application. Нет onCreate override;
memory callbacks отменяют coordinators. Проверяются также service/initializers до recognize.
Gradle fixture подключён только из generated/asrTestAssets в androidTest assets.
Read-only WAV/PCM parse+hash дал226604/226560bytes,mono16LE16000Hz113280frames,pins S79;
никакого decode при этом нет. Fixed package context избегает новых production assets/sourceSets.
Stock manifest/conf/native library pins берутся из generated inputs/actual APK,не native getters.

## Публичные Android API

[Context.createPackageContext](https://developer.android.com/reference/android/content/Context#createPackageContext(java.lang.String,%20int))
допускает flags0 для ресурсов другого package;недоступность не обходится code/security flags.
[Package visibility](https://developer.android.com/training/package-visibility/declaring)
допускает точечный debug queries,не QUERY_ALL_PACKAGES.
[Service.onUnbind](https://developer.android.com/reference/android/app/Service#onUnbind(android.content.Intent))
вызывается после отключения всех клиентов:retiring ACK→explicit unbind→guarded self-kill.
[IBinder.linkToDeath](https://developer.android.com/reference/android/os/IBinder#linkToDeath(android.os.IBinder.DeathRecipient,%20int))
даёт свидетельство смерти original remote Binder;ACK/disconnect не заменяют его.
[Message.sendingUid](https://developer.android.com/reference/android/os/Message#sendingUid)
проверяет actual Messenger UID;unknown UID reject. Handler Binder.getCallingPid не sender proof.
Официальные страницы проверены read-only. Внутренние Android/Vosk ABI не требуются.

## Передача

S79/P79 должны совпасть по API/caps/schema/aggregate snapshot/classifier до accepted code.
Согласовано с root/tester/reviewer:INVALID controls first;любой unequal fresh-first P1/Q1/R1 REJECTED;
равные firsts и unequal P2 EFFECT;иначе INCONCLUSIVE. Это новая диагностическая формулировка,
не изменение old equality oracle. Outcome всегда cause UNKNOWN/no product fix.
Следующий шаг — независимое принятие exact S/P,потом ограниченный debug implementation,
actual APK checks,один accepted run,independent raw classification и unchanged old gates.
