# Исходные факты и передача задачи57

Статус: документы до реализации. Это аудит исходников, не приёмка candidate.

База: `6147361646f0f840d797d0b967cc36ff10adfe39`. Issue57; отдельная ветка `chore/57-memory-attribution`. Корневой агент — архитектор/интегратор; отдельные писатель, тестировщик и ревьюер назначены в спецификации.

## Аудит прямых тестовых вызовов pressure callback

Поиск по app/src, tools и workflow: `onTrimMemory`, `onLowMemory`, `send-trim`, `sendTrim`, `scheduleTrim`, `ComponentCallbacks2`. В таблице — прямые тестовые вызовы Application/Activity. Хеш строки — SHA256 UTF-8 исходной строки без LF. Полный хеш файла защищает контекст. Наличие вызова не доказывает его связь с отказом. Ненайденный асинхронный путь не является доказательством невозможности.

| Файл в androidTest/java/com/samantha/assistant | Строка | SHA256 строки | SHA256 файла |
| --- | --- | --- | --- |
| LocalLlmCoordinatorTest.kt | 120 | 9a4bdcc058926d6ec86776d664b4e47feefb7c7c4c952baf9521ff5384f73ec3 | 78fcfebda704e0da3b4456f3a2458bbe2719eb283193d7e07ebb68f19c29b2d1 |
| InferenceAdmissionTest.kt | 141 | 3805555b56f225bd3d01087c2f11ad810a4639d7988ded685f8fe1d6a7997272 | 8b8201d060b8282d2928f229d58bdd51accf6fc8d3a4dce9d304606c387a0a8e |
| InferenceAdmissionTest.kt | 309 | 575235f3d2cd948a192e56e50b8ffd86e804acae8dae8d79bb5c4c402e2f8efb | 8b8201d060b8282d2928f229d58bdd51accf6fc8d3a4dce9d304606c387a0a8e |
| InferenceAdmissionTest.kt | 334 | 575235f3d2cd948a192e56e50b8ffd86e804acae8dae8d79bb5c4c402e2f8efb | 8b8201d060b8282d2928f229d58bdd51accf6fc8d3a4dce9d304606c387a0a8e |
| VoiceQuestionUiTest.kt | 310 | e10465b07b0839f3efd8f5bccdd64c6906b8fad816770af8f5ca3f22c12cf0d4 | 8eb19e1b0c219c30dd320b25a4b12213c8fc0a886b532c9d94908955418b3418 |
| VoiceQuestionUiTest.kt | 316 | 7e1846dde84e9a7f53fad207600f420e65f617d618d1499b1a79d2179316bf62 | 8eb19e1b0c219c30dd320b25a4b12213c8fc0a886b532c9d94908955418b3418 |
| VoiceAdmissionTraceTest.kt | 291 | c88f9d3ffba8e90244c59b6bf70eb640134196df040092ab88d26896d2526ec8 | ef3f9785677094695e1fe7b7f3ea5f7cfa642d8b32a8d9fea2c1368bb20903da |
| VoiceAdmissionTraceTest.kt | 292 | 7d919254b65ff95bb414711346dfd78d6c1db71b73ea36a2cb3845fbabaf57b0 | ef3f9785677094695e1fe7b7f3ea5f7cfa642d8b32a8d9fea2c1368bb20903da |

Прямые вызовы синхронны через runOnMainSync/scenario.onActivity. Конкретный delayed cross-test путь не установлен. Orchestrator в исходном workflow не доказывает фактическую изоляцию каждого процесса в прежнем отказе. Callback caller provenance остаётся UNKNOWN. При изменении исходников повторить аудит до dependent implementation.

## Ограничения передачи

Никаких правок runtime, тестов, workflow, модели, RAM или timeout этим коммитом. Не запускать повтор CI старого SHA. Следующий этап требует независимого принятия точного коммита документов и формального разрешения реализации. Открытие PR до готовности инструментированного candidate запустит обязательный полный CI: сейчас PR не открывается. Ветка документов может быть опубликована без PR; push ветки не является приёмкой и не закрывает issue.

MainB `b111f7a42b141f832b80dbee7903b87de3d11d12` остаётся без изменений. Transfer53 BLOCKED11; PR54 draft OPEN. Исторические аппаратные задачи и отрицательные результаты сохранены.

## Доказательства вне принимаемого коммита

Независимый отрицательный causal report53: `fe730913fa16b409a016fd37acccb5b9b13a95f10a00d18274abd94ee9f659bc`. Resource research: `9f7befe9a3dcfb0be7bf691c997c8db6603a846c7227ecae4eac6d022e5ca17c`. Content-review первой версии: `cd62150ab50576439e962f58eff6d1a9d02a406c57a326a90702c7bbad8ef3ff` (NEEDS_REVISION, не относится к исправленной версии). ExactD review, хеши документов, проверки и публикация будут сохранены отдельно после фактического выполнения.
