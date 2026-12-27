# План независимой проверки native-наблюдения #59 — 2.0

## Версия и независимость

База `094c9986b1554c34dcf9ff63537ac0366719c47c`, ветка `docs/59-native-observation-tests`. Тестировщик `/root/asr_repeatability_test_plan` не пишет проверяемую реализацию. AGENTS и tester INSTRUCTIONS/TOOLS прочитаны. Спецификация: [native-observation-spec-v2.md](native-observation-spec-v2.md), версия2.0. Exact commits/SHA-256 документов и research report фиксируются внешним решением независимого reviewer до кода. Статус NOT EXECUTED / NOT ACCEPTED до независимого решения; dependent code запрещён. Research: `/tmp/samantha59-observation-abi-contract.json`, SHA-256 `4b5ff7fe4fbb869e022b6b99913fa877f130b6f6f0dbcca39e8e06c2bc77a43b`; reviewer принимает эти точные bytes вместе с документами.

Прежний run52088240564 — REJECTED: unequal A1=0/B=6/A2=2, Bdistinct2. Raw evidence сохраняется; старый опыт не повторять, production dither0 запрещён. Авторские asset RED tests базы094 не менять и не принимать за PASS. #59 BLOCKED.

## Матрица до реализации

| AC | Нормальный результат | Ошибка/граница | Проверка и evidence |
| --- | --- | --- | --- |
| AC-01 | Exact ABI/read schema принята до кода | Неподтверждённые offsets/lifetime закрывают чтение | Independent research/source/schema review, exact docs decision |
| AC-02 | Ровно2 fresh Model, stock/derived isolated public copies в последовательных owner-thread use scopes, no mutation | Wrong input hash/лишний diff/общий handle → INVALID | Hashes всех14 файлов, единственный conf diff, lifecycle и source review |
| AC-03 | Raw effective MFCC samplefreq/dither и post-Collapse dropout flags по schema | Недопустимые count/ranges/type не разыменовываются | Typed bounded records/counts/guards двух моделей; без guessed values, ASR/PCM/frame hash |
| AC-04 | Один run ≤5min, ресурсы прежние, handles закрыты до удаления копий | Guard failure/native fault/timeout/cancel → INVALID и stop | Synthetic guard tests, raw XML/stdout, durations/cleanup; no private audio |
| AC-05 | Independent report exact diagnostic SHA: OBSERVED/INVALID | Неполные records/неизвестный исход не OBSERVED | Самостоятельный parse/pins/raw hashes; прежний REJECTED сохранён, #59 BLOCKED, no product PASS |

## Протокол и границы

1. До native model construction/read gate: API33, только x86_64, pointer size8, little-endian, установленный libvosk.so SHA `139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f`, symbols/relative addresses и ABI schema по принятому research report. Wrong gate → INVALID; запасные offsets не пробовать.
2. Pins: AAR0.3.75 SHA `ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad`; archive SHA `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4`; source conf SHA `1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4`. Реально проверенный installed binary hash отличать от archive/AAR provenance pins.
3. Из verified public model создать owned A/B copies. B — только append ASCII `--dither=0` и один LF0x0a к исходным conf bytes. Проверить все14 hashes; остальные13 неизменны. Production assets/cache/weights/native memory не мутировать. Ровно2 свежих Model, по одному stock/derived; никаких Recognizer/ASR/PCM/seed/native writes.
4. Финальная research schema: samplefreq float Model+0x2c0; dither float +0x2cc; Nnet pointer +0x6a8; vector begin/end Nnet+0x18/+0x20, element size8, count1..512; GeneralDropout vptr=exported vtable+16, flag byte component+9. Vtable symbol relative address `0x9ca130`, SetDropoutTestMode symbol `0x74bab0`: resolve только внутри того же loaded module, учитывать ASLR; setter НЕ вызывать. Schema разрешает reads только после принятия. До каждого dereference проверять alignment, overflow и весь mapped readable span. Lifetime строго внутри живого Model; после close reads запрещены.
5. Для каждого варианта — config/native/schema hashes, effective floats с типом/raw bits, проверенные node counts и bounded typed dropout records по spec. Zero matching GeneralDropout components записать count0 и dropoutState UNKNOWN: это OBSERVED, не доказательство disabled dropout. Required Model/Nnet/component pointer null и flag byte вне0/1 → INVALID. Нормальные values заранее не подгонять под гипотезу. Неподтверждённая безопасность не является UNKNOWN metadata value и запрещает read.
6. Optional frame hash полностью исключён: lifetime/history/getter safety не доказана. Никаких C++ getter calls, native dumps/process addresses/user data. Хранятся только public-model metadata/hashes, SDK/ABI, run/commit IDs, guards и cleanup.
7. Отмена проверяется до construction и между reads; следующие reads прекращаются. Владелец сначала закрывает каждый созданный Model ровно один раз, затем удаляет только owned public copies. Guard failure и исключение используют тот же cleanup path. Crash может прервать finally: отсутствие cleanup evidence — INVALID, не successful cleanup.

## Отрицательные проверки

Test-only synthetic Reader/guard helpers внутри instrumentation до actual reads; без нового host JUnit framework, production/core edits и передачи настоящих плохих pointers в JNA. Автор пишет проверки; независимый tester повторяет существенные cases и сверяет source.

- Wrong ABI/SO hash/schema/SDK/pointer size: INVALID до Model new/native access, native calls/reads0.
- Null/misaligned pointer, unreadable/overflow span, invalid type/offset: stop до соответствующего dereference. Для count/range из прочитанного header допустимы предшествующие valid header reads; требование — reads отвергнутого span/array0, а не всех reads0.
- End<begin, длина не кратна8, count0/513/overflow: INVALID до обхода; допустимые границы1/512 ограничены mapped range. Несовпадающий vptr не разрешает dropout byte read; schema-invalid value обрабатывается согласно spec без guessed replacement.
- Cancellation до первого read/между reads и исключение после первого Model: нет дальнейших reads, созданные handles закрыты, owned copies очищены. Отсутствие write APIs/native mutation подтверждается source review.

## Единственный запуск и независимый отчёт

Команда: `./gradlew --no-daemon :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.samantha.assistant.VoskNativeObservationTest`.

Temporary branch от принятых docs, focused existing workflow: API33/x86_64/RAM4096/disk4096/job35min/build steps прежние. Probe cap300000ms; исходные timeout не увеличивать. Локального эмулятора нет, local full build не требуется. Root закрепляет exact commit/ref/dispatch/run/attempt в существующем evidence до запуска. Один run без retry. Итоговый product workflow, исходный Vosk test/pins/author RED tests неизменны.

До dispatch independent reviewer проверяет exact diagnostic SHA. Tester затем сам читает raw XML/stdout: header с ABI contract/native/config hashes и endianness; две model observations с condition/configSha/sampleFrequencyBits/ditherBits/componentCount/generalDropoutCount/components[{index,testModeByte}]/dropoutState; summary со status/observationsComplete/limits; guard outcomes и cleanup ownedDirsRemoved; пересчитывает hashes/one-file diff и не доверяет author summary. Отсутствие crash не заменяет layout proof. OBSERVED — только полное разрешённое наблюдение. Любой fatal guard/read/cleanup/protocol defect — INVALID. Безопасно полученные permitted values сохраняются без подмены; они не доказывают причину transcript расхождения.

Отчёт: exact code/docs/run SHA, AC outcomes, raw paths/SHA-256, ограничения и разрешение root архивировать только фактический результат через существующий tools.process. Диагностический CI не заменяет full product CI и не разрешает production fix. Старый REJECTED, asset RED, #59 BLOCKED и аппаратные ограничения сохраняются. Другие ABI/ASUS не проверены. Изменение ABI/read scope/budget требует нового принятия до кода; план не заявляет PASS.
