# Native-наблюдение Vosk — #59, спецификация 2.0

## Назначение и версии

Задача [#59](https://github.com/Poltava49/stella_android/issues/59); база `094c9986b1554c34dcf9ff63537ac0366719c47c`. Технический писатель: `asr_repeatability_spec`; архитектор/интегратор: основной агент; отдельные tester и reviewer назначаются интегратором.

Статус: проект до независимого принятия. Native-observability контракт зафиксирован ниже; зависимый код и запуск запрещены до принятия точных версий документов. Автор не принимает себя. Полные commit SHA и SHA-256 обоих документов фиксируются во внешнем решении, без самоссылочного SHA.

Формы: [спецификация](../../spec-template.md), [задание](../../../agents/templates/handoff.md), [решение](../../../agents/templates/review.md). Отдельный [план проверок v2](native-observation-test-plan-v2.md) составляется до кода.

## Цель и границы

Предыдущий run `52088240564` завершён REJECTED: 6 из 16 пар B расходятся. Повторять его и применять dither=0 в production запрещено. Причина не локализована; #59 остаётся BLOCKED.

Цель — одно observation-only Android-наблюдение реальных effective MFCC sample-frequency/dither и post-Collapse GeneralDropout flags двух свежих моделей. Stock и dither0 — диагностические варианты изолированных копий публичной модели. Результат не обязан подтверждать ожидаемую гипотезу.

Не входят production-исправление, запись в native-память модели, seed, изменение oracle/PCM/весов/runtime, новые framework или машина приёмки. Старые asset author RED tests базы 094 сохраняются исторически: не менять, не удалять и не выдавать за product PASS. Аппаратные проверки отложены.

## Контракт

### Входы и доверие

Сохраняются API33/x86_64, exact ABI и model/fixture/weights/runtime pins прежнего опыта, workflow resources и существующие timeout/RAM. Единственное разрешённое изменение конфигурации — диагностическая B-копия с dither0; production assets и установленные пользовательские данные не меняются.

JNA выполняет только доказанные read-only metadata reads. До финального контракта исследователя запрещено назначать offsets, типы, длины и layout по догадке. MFCC frame hash и ASR/PCM полностью исключены: getter не доказывает безопасные lifetime и границу кадров. Нужны только metadata двух свежих моделей.

Контракт исследования: `/tmp/samantha59-observation-abi-contract.json`, SHA-256 `4b5ff7fe4fbb869e022b6b99913fa877f130b6f6f0dbcca39e8e06c2bc77a43b`. Это immutable вход независимого ревью, не доказательство выполненного probe.

- Native SO SHA-256: `139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f`; AAR SHA-256 `ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad`; runtime `com.alphacephei:vosk-android:0.3.75@aar`.
- Model archive SHA-256 `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4`; fixture SHA-256 `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8`. Все 14 файлов, остальные веса/лицензии и runtime неизменны. Source conf SHA `1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4`; B conf SHA `0fae68884a6bd62a86d0be65a7fd6e266de9262ea2ffb395e8a4561d8bf33ec0`.
- Один fresh stock Model, затем один fresh dither0 Model; owner-thread scope после успешного конструктора и до close. Pointer только через унаследованный JNA `PointerType.getPointer`, без Recognizer.
- Float32 sample-frequency читается Model+0x2c0, dither Model+0x2cc; Nnet pointer Model+0x6a8; vector begin/end Nnet+0x18/+0x20, stride 8. Сохраняются raw float bits как unsigned 32-bit значения, ожидаемые значения не навязываются.
- Symbols в том же загруженном module: `_ZTVN5kaldi5nnet323GeneralDropoutComponentE` ELF-relative 0x9ca130; `_ZN5kaldi5nnet318SetDropoutTestModeEbPNS0_4NnetE` 0x74bab0. Проверить relative адреса с учётом ELF base/ASLR и readable mapping. Setter не вызывать.
- До создания: SDK33, только x86_64, pointer size 8, little-endian, exact installed SO/hash и config/model hashes. До каждого dereference: nonnull, alignment 8 для pointers, overflow-safe offset/span, полный readable span по `/proc/self/maps`, живой owner, без concurrent close.
- Только после проверки Nnet читать vector header; begin/end выровнены, ordered, разность кратна 8, count 1..512, весь vector readable до element reads. Null required Model/Nnet/component, bad layout или hash — INVALID.
- После безопасного component header сравнить vptr с адресом GeneralDropout vtable+16. Только совпадение разрешает byte component+9; тип unsigned byte, допустимы только 0/1, иначе INVALID. Другие классы не получают layout-specific reads. Ноль совпадений — OBSERVED с dropoutState UNKNOWN, без вывода all-disabled.

Выход — закрытые записи из research schema: header{kind,runtime,aarSha,nativeSha,sdk,abis,pointerBytes,endianness,sourceConfigSha,derivedConfigSha,abiContractSha}; model{kind,condition,configSha,sampleFrequencyBits,ditherBits,componentCount,generalDropoutCount,components:[{index,testModeByte}],dropoutState}; summary{kind,status,observationsComplete,limits}; cleanup{kind,ownedDirsRemoved}. Не добавлять arbitrary memory dump/addresses в артефакты.

### Выполнение, ошибки и данные

Один временный отдельный instrumentation test/workflow; один run, probe не более 300000 ms (5 минут), без blind retries и изменения прежних ресурсов. Бюджет: два fresh Models, 0 ASR, 0 PCM, без feature hash. Объекты и публичные model copies изолированы; native handles закрываются владельцем. Отмена останавливает дальнейшие чтения и освобождает ресурсы.

Пины и guards проверяются до чтений. Native fault, hash/layout mismatch — INVALID и остановка. Неизвестные metadata, безопасно полученные по принятому контракту, сохраняются как наблюдение с явной неопределённостью; не подменяются ожидаемыми значениями. Неподтверждённая безопасность чтения не считается неизвестным metadata value и запрещает чтение.

Хранятся только public-model metadata, hashes, SDK/ABI, run/commit идентификаторы, guards и cleanup status. Нет пользовательской речи, PCM persistence и полных дампов native memory. Итоги: OBSERVED или INVALID, никогда PRODUCTPASS. Даже OBSERVED не закрывает #59 и не разрешает production delta.

## Критерии приёмки

| AC | Ожидаемое поведение | Проверка и доказательство |
| --- | --- | --- |
| AC-01 | До кода принят точный bounded observability контракт, соответствующий pinned ABI/binary. | Независимый reviewer проверяет researcher evidence, read-only symbols/layout/offsets/guards, обе версии документов и внешнее решение. Фактическое выполнение до запуска остаётся открытым. |
| AC-02 | Два fresh Models stock/dither0 наблюдаются в изолированных public copies без production/native-memory mutation. | Tester проверяет pins, effective config hashes, независимые handles, разрешённые JNA reads и diff; исходные веса/runtime/fixture и author RED tests неизменны. |
| AC-03 | Effective MFCC values и post-Collapse dropout flags записаны точно либо с допустимой неопределённостью. | Raw structured observations, типы/guards/provenance по принятому research контракту; отсутствие выдуманных offsets, подстановок, seed и oracle drift. Frame hash, ASR и PCM не используются. |
| AC-04 | Единственный run соблюдает бюджет и прекращается при небезопасном состоянии. | Run/attempt SHA, SDK/ABI/resources, durations, cancellation/close, INVALID на native fault/hash/layout mismatch; нет повторов и пользовательских данных/PCM persistence. |
| AC-05 | Отчёт различает наблюдение и приёмку продукта. | Независимые tester/reviewer отчёты на точном diagnostic SHA: OBSERVED/INVALID, предыдущий REJECTED сохранён, #59 BLOCKED, нет production fix или product PASS. |

## Независимая проверка и откат

Отдельный tester завершает план, независимый reviewer принимает точные SHA документов до зависимого кода. Существенное изменение чтений/бюджета требует повторного принятия. Используются существующие роли и tools.process без обхода этапов. Непроверенные AC открыты. Отрицательные проверки wrong ABI/SO hash/schema отвергаются до Model construction/native access: 0 native calls/reads. Некорректные count/range, полученные из проверенного header, допускают эти header reads, но требуют 0 reads отвергнутого span/array и остановку. Test-only syntheticReader guards внутри instrumentation допустимы; fake pointers, production/core-изменения, новая инфраструктура и небезопасные native эксперименты запрещены.

Риски: неверный ABI/layout вызывает native fault; metadata после Collapse может быть недоступна через разрешённые границы. Неустранённый риск оставляет реализацию закрытой либо даёт INVALID согласно контракту. Наблюдение не доказывает причинность и качество распознавания.

Откат — прекращение временной диагностики и удаление только принадлежащих probe временных model copies после закрытия handles. Production не изменён. Без reset/force push/удаления доказательств. При неизвестном исходе внешней записи сначала read-only сверка.
