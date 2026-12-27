# План независимой проверки повторяемости ASR — проект до кода

## Версия и независимость

- Версия: 1.0, 2026-12-27. Это проект плана, не результат выполнения и не разрешение на реализацию.
- Issue #59; branch docs/59-vosk-tests; путь docs/process/059/test-plan.md; exact commit фиксируется в принятии.
- Тестировщик: `/root/asr_repeatability_test_plan`. Проверяемую реализацию не пишет.
- Спецификация: `docs/specs/059-asr-repeatability.md`, версия1.0; exact commit/SHA-256 фиксируются в принятии до кода.
- Независимый ревьюер: PENDING. До зависимого кода требуется принятие точных версий спецификации и плана.
- Исходный main H: `9b153ba84e3866496f8857dd0050b9a6685c63eb`.
- Граница: устранить доказанную причину расхождения двух независимых native ASR на фиксированном публичном PCM. Причина сейчас UNKNOWN; отсутствие `dither` в конфигурации является наблюдением, а не доказательством причины.

## Сохранённый исходный RED

Own-main CI `52082875767`, attempt 1: check/android SUCCESS; UI 227 тестов, 1 failure, 0 errors, 0 skipped. В `VoskOfflineDecoderTest.bundledModelRecognizesRussianAndReopensWithoutStoringPcm` строка 41: `first` содержит «углубление», `second` — «углублении». Exact `assertEquals(first, second)` не прошёл.

- Источник теста SHA-256: `ef6916a4f61e2310c08d4517a8367cc94657c42a90ad2b779081f9691051d2f6`.
- Исходный decoder SHA-256: `953e3c53da88bfd8f105fbca57a455708e159e93ccecb64292d6f614f773748b`.
- Saved XML SHA-256: `3da651c6ad7853fe7b22a389d18487809656f23881882f87249b8ca83138a786`.
- Сохранённый факт: первые bounded-Russian / PCM-wipe / CommandIntent.Unknown пройдены. Проверки после строки 41 НЕ достигнуты: command equality, second wipe assertion, no capture files, model ready. Исходный `finally` не заменяет наблюдение этих проверок.
- Evidence: `.git/process-53-artifacts/v12-H-failure-evidence.json` и указанный там raw XML. Эти артефакты не переписывать.
- Старый H не повторять ради GREEN. Успех C и частичные успехи H не принимаются за устранение дефекта.

## Неизменные условия

- Android Vosk `com.alphacephei:vosk-android:0.3.75@aar`; тот же ABI и native binary digest фиксируются перед экспериментом.
- Публичная модель `vosk-model-small-ru-0.22.zip`, SHA-256 `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4`.
- Licensed publisher WAV, SHA-256 `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8`; WAV 226604 байта, PCM 226560 байт, PCM16 mono 16 kHz. Никакого микрофона и пользовательского аудио.
- Chunking 3200 байт, sample rate 16000, свежие `Model` и `Recognizer` на каждый decode; те же JSON parsing и TranscriptAssembler.
- Exact equality, тестовый текст, fixtures, model/runtime pins, existing oracles, RAM, timeout и workflow не менять. Никаких transcript cache, нормализации, grammar restrictions, фиксированного текста или замены модели.

## Ограниченный причинный эксперимент после принятия документов

Проверяемая гипотеза — dithering. Причина конкретного H отказа и exact Kaldi provenance внутри AAR0.3.75 пока UNKNOWN. До принятия документов и diagnostic contract запуск запрещён; неопределённость явно отражается в отчёте.

1. До запуска записать candidate SHA, exact native/runtime/PCM/model/config hashes, единственный параметр воздействия и ожидаемый механизм. Одни лишь сведения об upstream по другой версии не доказывают механизм AAR 0.3.75. Если provenance установить нельзя, явно оставить этот предел в отчёте.
2. Создать из pinned публичных файлов изолированные экспериментальные каталоги A и B. A — исходная конфигурация; B отличается ТОЛЬКО подтверждённым research воздействием. Для гипотезы dithering это только `--dither=0`, без `energy-floor` и прочих настроек. Список файлов/хешей должен показать единственное различие. Verified production cache не править на месте; модельные файлы и исходный manifest сохранять. Production: fail closed wrongsourceconfSHA `1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4`; append только `--dither=0\n`; regenerate только SHA/size одной manifest entry; schema1/14entries/остальные13 неизменны. Custom API, namespace/.ready сохраняются; stock/stale/corrupt cache fullhashverify/rebuild.
3. Один последовательный A/B/A проход на том же закреплённом Android окружении и в одном процессе, без параллельной нагрузки. В каждом состоянии РОВНО 16 пар decode; в каждой паре два новых native Model+Recognizer и две копии одного licensed PCM. Итого 96 decode; не расширять лимит при неудобном результате. Закрывать native resources и проверять wipe после каждого decode. В A2 вновь выбрать исходную конфигурацию; проверить её hash, а не полагаться на имя каталога.
4. Сохранить для каждой пары состояние/номер, config hash, exact first/second, equality и cleanup outcomes. Разрешён вывод только фиксированного licensed fixture. Сравнение всех 32 результатов B между собой — дополнительная диагностика, без задания эталонной фразы. Не сбрасывать глобальный random state и не подбирать seed.
5. Причинно поддержанный результат: обе исходные фазы A имеют хотя бы одно расхождение, B имеет exact equality во всех 16 парах и один общий результат, все инварианты выполнены, единственное вмешательство независимо проверено. Это поддерживает гипотезу в заданных условиях; не доказывает универсальную детерминированность.
6. Если A1 или A2 не воспроизводит расхождение, результат причинности INCONCLUSIVE. Если B расходится — гипотеза/исправление отвергнуто. Нарушение пинов, вмешательство вне единственного фактора или ошибка cleanup — INVALID/FAIL. Сохранять первый отказ. Не запускать повторные раунды до появления удобного результата; перед новым экспериментом нужен пересмотр гипотезы и плана.

Оригинальный RED остаётся доказанным независимо от воспроизведения в малой выборке. GREEN одной B без возвращаемого RED не является доказательством причины. Этот эксперимент не заменяет неизменённый Android тест и полную CI.

## Матрица AC спецификации1.0

| AC | Нормальный результат | Ошибка/граница | Проверка и evidence |
| --- | --- | --- | --- |
| AC-01 Причина | A/B/A16пар/state48пар96decode поддерживает гипотезу | Нет RED в A1 или A2 → INCONCLUSIVE; B diverges → FAIL; не один фактор → INVALID | Полный raw журнал, exact hashes/refs, сохранённый H RED |
| AC-02 Derived MFCC | Только exactsource append dither0; одна SHA/size entry schema1/14entries/остальные13 unchanged; custom API сохранён | Wrongsource/повреждённые inputs не получают valid derived output | Author и independent exact bytes/hash/diff и negative tests |
| AC-03 Repeatability/cache | Exact line41 и ВСЕ tails проходят; namespace/.ready прежние | Stale stock/corrupt/partial cache не принят | Исходный VoskOfflineDecoderTest без edits/skips; independent fullhash/rebuild checks и rawXML |
| AC-04 Privacy/cancel | PCM/chunk wipe, native close, no persistence, reopen | Invalidbounds; cancel до работы/во времяcopy/decode boundaries | Исходные cancellation/bounds tests; minimal newpath tests; independent ownership/finally review; tail oracles |
| AC-05 Full checks | make check, make android-check, focused+independent checks exactSHA; один full candidate CI SUCCESS | Failure/error/skip или инойSHA блокирует | RawXML/logs, исходные227IDs+новыеtests, exact candidate; исходныйVoskтест/finalworkflow bytes unchanged |

## Exact diagnostic execution — один временный run

- Diagnosticbranch от accepted docscommit; test-only VoskRepeatabilityProbeTest и focused dispatch временного existing check.yml. Итоговый candidate check.yml побайтноH. Production decoder API не добавлять.
- Временный workflow сохраняет ui runner/API33/x86_64/RAM4096 и buildAPKsteps, запускает толькоprobe безQwenpush. Локального эмулятора нет, disk около1.4GB; локальный fullbuild не требуется. Один dispatch exactcommit/ref, безretry.
- Команда: `./gradlew --no-daemon :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.samantha.assistant.VoskRepeatabilityProbeTest`.
- Test-only harness reuse private VoskOfflineDecoder.decode через reflection `(File,CapturedPcm,Function0)`; свежие Model/Recognizer создаёт реальныйdecode. WrapperPCMwipe finally+check. Production ownership отдельно проверяют исходные tests.
- Separate isolated A/Bdirs из verifiedpublicmodel; B exactappend. Compare все14filehashes, толькоconf отличается; noverifiedcachemutation. FixtureSHAverified; проверить AAR/nativeSO hashes/ABI. AAR0.3.75SHA `ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad`.
- Ровно16пар/state48пар96decode; `@Test(timeout=600000)`, cap10min новогоprobe. Исходныеtimeout/RAM не увеличивать. Timeout/fatal/invariantfailure → partialevidence FAIL/INVALID; неполныеpairs неPASS. Обычный controlmismatch не сокращает проход.
- Фаза/номер/configSHA/exactfirst/second/equality/cleanup outcomes сохраняются длявсех 48пар. ОбаA должныиметьunequalpair; иначеINCONCLUSIVE. B:16equalpairs ивсе32outputequal безэталоннойфразы. A2hashпроверяетвозвратstock. Никакихseed/grammar/transcriptcache.
- Ref/run/attempt и exact commands закрепляетroot вreview evidence ДОзапуска. Независимыйreviewer принимаетdocs/protocol; послеединственногоопыта принимаетрезультат доproductionfix. GREENB безcontrolRED недостаточен. Новыйопыттребуетпересмотраипринятия, неслепогоповтора.

## Author checks и независимые проверки

Автор: минимальные тесты только нового причинного пути. Если появится derived configuration, проверить точный допустимый diff, source archive/model hash preservation, явную identity/version эффективной конфигурации с сохранением проверяемого исходным тестом install path и `.ready`, old cache handling, tampered config rejection/rebuild и cancellation без публикации partial ready. Точное ожидаемое поведение stale/corrupt cache должно быть определено в AC до кода. Не писать тест, который лишь повторяет implementation; проверить observable integrity/recovery outcome. Существующие cancellation, bounds и wipe tests сохраняются.

Тестировщик: независимо проверить diff исходных test/fixture/model/runtime/workflow и exact candidate SHA, самостоятельно получить experimental log и полные результаты неизменённого ASR класса, проверить tail oracles по raw XML, собственными действиями проверить выбранный integrity/cancellation boundary. Author output само по себе не является независимым PASS. Перед full CI focused execution может быть частью одного согласованного локального запуска; не создавать отдельную инфраструктуру. Команды существующего project test runner и instrumentation selector закрепить после назначения worktree и принятия спецификации; в этом draft никакие команды тестирования не выполнялись.

После focused GREEN и независимого code review: один полный CI для нового candidate SHA в исходных условиях. Если он RED, сохранить отказ и вернуть задачу на диагностику; не retry до GREEN. После изменения SHA актуализировать проверки и независимое ревью. Merge/main acceptance остаётся обязанностью основного агента по существующему процессу.

## Среда, очистка и пределы

Исходная CI среда API33 x86_64 google_apis, RAM4096, disk4096, UI timeout35min сохраняется. Пины SDK/JDK/NDK и runner фиксировать из существующего workflow, не менять ради эксперимента. Не использовать внешнее ASR, Python baseline или иной ABI как замену actual Android проверки. Python baseline в исходном тесте — diagnostic, не oracle.

Временные экспериментальные каталоги содержат только публичную модель; удалить после фиксации manifest/log evidence. PCM находится только в памяти и обнуляется во всех выходах; не сохранять WAV/PCM/RAW. Эксперимент не требует личных заметок, credentials или сброса основного приложения/пользовательских данных. Сохранить raw evidence и первые отказы; не добавлять записей пользовательской речи.

ASUS hardware проверка отложена пользователем. Эмуляторная проверка не доказывает поведение других native ABI, Bluetooth/микрофона и работу под реальной нагрузкой; эти пределы явно записать. Это не основание объявлять выполненными аппаратные AC. Аппаратные тесты не добавлять как условие этого локального причинного исправления без изменения принятого scope.

## Принятие и выполнение

Сейчас NOT EXECUTED / NOT ACCEPTED. Exact specification/plan hashes и commits, диагностическийref, проверяемая причина и независимое принятие ещё ожидаются. Уточнение механизма и команды проверок фиксируются до зависимого кода. Существенное изменение эксперимента или контракта требует нового принятия. План не заявляет PASS и не снимает BLOCKED main H.
