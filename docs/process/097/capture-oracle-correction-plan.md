# План точечной коррекции oracle P01

Статус: **DRAFT / требуется независимое принятие exact версии до правки теста**.
Роль автора: независимый tester `capture97_coverage`; production не изменял.
Основание: поручение root после независимого подтверждения source-контрпримера
reviewer `mvp_increment_review`. Это план проверки, не разрешение менять oracle.

Исходный candidate: `15f1d263ff64a278b393c49f68e182aded63ebdb`.
Принятые документы сохраняются побайтово:

- S: `docs/specs/capture-backend-draft.md`, SHA-256
  `a7f6ad55b4965d65308ff0bfae72256b33a5af25cfb44fc9d383f51a4041c86b`.
- P: `docs/process/capture-backend-test-plan.md`, SHA-256
  `5c1b308a4b1c7fce02a0c24f60f5c424e09b27fd7ca7391f8602b9ff22510bfd`.

## Контрпример и граница изменения

Единственное спорное ожидание находится в
`app/src/androidTest/java/com/samantha/assistant/CaptureDelegateIndependentTest.kt`,
метод `p01HeldReadRevokeWipesReturnedArrayAndCannotAppendOrDecode`, строка238
исходного candidate. На этой строке находятся два assertion:

```kotlin
assertFalse(f.trace.contains("decode")); assertFalse(f.acks.any { it.success })
```

Коррекция касается только второго assertion. Запрет decode сохраняется.
P02 не содержит спорного ACK assertion и не меняется. Остальные прежние тесты,
assertions, S/P, production, разрешения, зависимости, CI и бюджеты неизменны.

Принятый P01 запрещает append/decode/level после наблюдённого revoke, требует wipe
всех1600 samples и адресованный cleanup после settlement. Он не запрещает успешное
подтверждение фактически завершённого cleanup при глобальном REQUESTED.

Source-контрпример:

1. Held read вошёл в operation. Controller вызывает requestQuarantineUnknown.
2. После возврата read `AudioOwnership.finishUse`, строки31–35, сбрасывает attempt
   и возвращает REVOKED. `CaptureDelegate.operation` бросает IllegalStateException;
   poll переходит в прежний finish, без append/decode/level.
3. Все собственные cleanup effects подтверждены. `CaptureDelegate.cleanup`,
   строки223–258, передаёт `released=true` в completeCleanup.
4. `AudioOwnership.completeCleanup/release`, строки48–56, проверяет свой owner,
   локальный quarantine и unsettled attempt. При отсутствии этих препятствий
   подтверждённый cleanup возвращает true даже при глобальном REQUESTED.
5. `CaptureDelegate.cleanupAndAcknowledge`, строки272–289, передаёт true;
   CAS в acknowledgeCaptureCleanup, строки264–269, допускает одну попытку ACK.
6. Глобальный REQUESTED сохраняется. Новый acquire остаётся запрещённым:
   `AudioOwnership.acquire/executable` проверяет authority.isClear.

Это source-доказательство против старого тестового ожидания. Оно не является
runtime PASS, изменением S/P или разрешением получать PCM после revoke.

## Предлагаемое новое ожидание

После независимого принятия точного SHA этого плана root может отдельно разрешить
исправление только спорного P01 assertion. Вместо «ни одного ACKsuccess» проверить
один подтверждённый адресованный ACK и сохранение глобального запрета:

```kotlin
assertEquals(1, f.acks.size)
val ack = f.acks.single()
assertEquals(73L, ack.token)
assertEquals(71L, ack.owner)
assertTrue(ack.success)
assertSame(f.worker, ack.thread)
assertTrue(f.ownership.snapshot.quarantined)
assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
```

Эти ожидания применимы только после возврата held read и sentinel cleanup.
До settlement успешный ACK и release не допускаются. Сам requestQuarantineUnknown
не доказывает cleanup success и не разрешает повторное приобретение ресурса.
Чужой owner не освобождается. Повторный cleanup не создаёт вторую попытку ACK.

Wipe, sampleCount0, decode0 и действующий запрет level после revoke сохраняются.
Нельзя удалять или ослаблять существующие отрицательные проверки ради GREEN.
Ветка UNKNOWN либо локально неуспешный cleanup сохраняет ACKfalse и sticky
quarantine; существующие C01–C14/R04–R20 отрицательные oracle не меняются.

## Порядок проверки и принятия

1. Независимый reviewer принимает exact SHA и SHA-256 этого нового документа.
   До такого принятия P01 и все прежние assertions остаются побайтово прежними.
2. Root отдельно разрешает единственную коррекцию P01. Исполнитель сохраняет
   исходный отказ и проверяет diff: изменено только спорное ожидание с его точными
   адресованными assertions, остальные тестовые методы неизменны.
3. На новом exact candidate root выполняет разрешённую последовательную проверку.
   Запись команды, exit, первичного отказа, XML и hashes обязательна; отсутствие
   runtime оставляет результат OPEN. Уже выполняющийся CI не перезапускается автором
   этого плана. Новый candidate требует актуализации evidence и review.
4. Reviewer проверяет тот же exact candidate. Изменение production или S/P требует
   отдельного задания и нового принятия; этот план такого изменения не разрешает.

Автор плана не запускал build, runtime, native, ASR, модели, ADB, сеть или CI.
Проверки этой версии: pins S/P и `git diff --check`. Принятие и коррекция тестового
кода остаются OPEN. Откат документа: revert его отдельного docs-only коммита.
