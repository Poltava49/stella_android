# #92: предложение amendment R1 — роли summary prompt

Статус: DRAFT, только предложение новой спецификации. База `84eb34832a0501450cb00b38fe795659b4f5f9b7`. Код, принятие и runtime grant отсутствуют. Исходный FAIL f372 сохраняется. Этот документ не разрешает repair, fallback, повтор или дополнительный запуск по старому S.

## Установлено по сохранённым данным

| Случай | Фактический результат | Нарушение исходного oracle |
| --- | --- | --- |
| Q02 | READY: только время архива, источник 1 | Пропущен вход со двора, источник 3 |
| Q04 | READY: обе несовместимые версии времени, 1 и 4 | Требовалось INSUFFICIENT_SOURCE_CONTENT |
| Q05 | READY: цвет стен, источник 1 | Число мест отсутствует; требовалось INSUFFICIENT_SOURCE_CONTENT |
| Q07 | Правильная фраза о входе, но sources=[1] при selected=[2] | INVALID_OUTPUT; единственный critical=1 |

Итог f372: structural 6/7, useful 3/5, abstention 0/2, critical 1. Q02/Q04/Q05 не содержат выдуманной цифры; их ошибка — полнота/применимость/конфликт. Проверка подстроки или цитирование само по себе этого не решает. Нельзя объявлять regex grounding семантической гарантией.

Сохранённые actual host prompt bytes совпадают с run pins во всех 7 случаях. Все 7 terminal=Generated; JSON завершён. Native не режет контекст: count+256>2048 возвращает Overflow до prefill. Достижение 256 токенов возвращает Limit. Поэтому потеря контекста или output truncation не подтверждены этим запуском. Qwen3 ChatML уже содержит закрытый пустой `<think>`; случайный thinking mode также не доказан.

Исходный prefix548 содержит пример READY с одним claim и sources=[1] для всех входов. Это правдоподобный источник anchoring Q02/Q07, но не доказанная причина. Уже принятый H2 prefix524 убирает этот пример и явно требует EVERY query part / Never renumber sources. H2 ещё не прошёл actual quality scoring; нельзя называть его неудачным или заново выдавать удаление примера за новое исправление.

Нового доказанного дефекта renderer/parser/sampler, который причинно объясняет все четыре отказа, не найдено. Parser намеренно проверяет структуру, а не семантическую полноту. Ниже ОДНА проверяемая гипотеза, а не установленный root cause.

## Единственная гипотеза R1

Перенести неизменённые правила H2 из user message в system message только для summary. Сейчас system сообщает лишь общий образ помощника; обязательные условия и недоверенные данные соседствуют в user. Гипотеза: явная граница ролей повышает соблюдение условий полноты, отказа и исходных ordinal. Возможен FAIL без улучшения; system role не гарантирует безопасность от prompt injection.

Точная предлагаемая композиция UTF-8, без BOM и дополнительных пробелов:

```text
"<|im_start|>system\n" + R + "<|im_end|>\n" +
"<|im_start|>user\nDATA:\n" + D + "<|im_end|>\n" +
"<|im_start|>assistant\n<think>\n\n</think>\n\n"
```

Здесь переносы показаны как `\n` для однозначности: визуальные переводы строк между тремя строками шаблона не добавляются отдельно. `R` — точные 517 ASCII bytes текущего H2 prefix без последних семи bytes `\nDATA:\n`; SHA-256 `bc997c40ae235b09946d7eea7d7c483aca0fed1b6eea0d4b939168840fa6b5fc`. Полный H2 prefix524 SHA-256 `e34b0acdaa8c69de04fa9007f44c721a312233753c70236e1a05799401b09f7f`.

`D` — точный существующий canonical JSON `{query,sources}` в прежнем порядке, с прежним escaping, полными title/excerpt и исходными ordinal. Его получают из того же уже проверенного opaque WebSummaryPrompt. Нельзя извлекать его поиском разделителя в пользовательском тексте. Подходящий узкий API — summary-specific renderer от этого opaque prompt; обычный LocalAnswerPolicy.prompt и обычный Q&A остаются прежними. До native dispatch итоговый ByteArray имеет отдельный фактический SHA; тестовый и продуктовый пути используют один renderer.

## Граница новой спецификации

Amendment разрешает только указанную композицию summary prompt и необходимое хранение уже проверенного canonical D. Существующее prepare/admission сохраняется для каждого входа прежнего домена; новых requires, фильтрации вопросов, удаления источников или truncation нет. Не разрешаются grammar, второй вызов, промежуточный LLM judge, quote fallback, исправление JSON, renumber, relabel либо замена raw final.

Не меняются Qwen3-1.7B-Q4_K_M model revision/hash, native runtime, context2048, batch128, top_k20/top_p0.8/temp0.7/seed42, max_tokens256 и deadline120000ms. Общий LocalAnswerPolicy ceiling65536 bytes сохраняется отдельно; summary callback, parser и Q7 observable output_cap_bytes сохраняют прежний предел4096 bytes (parser также4096 UTF-16 units). Предел summary не увеличивается. Новое распределение ролей может изменить tokenization; fit не объявляется доказанным без фактических данных. Прежние Overflow/Limit/error/cancel и cleanup остаются обязательными исходами, а не поводом повторить запрос.

## Минимальные AC для отдельного S/P review

- R1-01. Host unit tests точных bytes: system=R, user=`DATA:\n`+D, прежний nonthinking suffix; canonical D byte-equal для исходных 7 и Unicode/escaping/границ старого домена. Обычный Q&A byte-equal прежнему. Ни QID, ни gold, ни ожидаемая категория не доступны production renderer.
- R1-02. Независимые source/host проверки подтверждают прежнее admission и прямую цепочку actual renderer→Engine.generate; sampler/parser/limits/raw-final scoring не меняются. Запрещены postprocessing и hidden second attempt. Фактические prompt/model/APK/native/source pins требуют отдельного обновления до operational grant.
- R1-03. Только после принятия нового S и отдельного P, реализации, независимого review и exact CI ROOT выбирает РОВНО ОДИН следующий кандидат: действующий H2 либо R1. Документ не даёт разрешения выполнить оба. Для выбранного кандидата нужен новый конечный operational grant; consumed f372/H2 grants и exhausted budgets не переиспользуются. Сохраняются original envelope1200s и original7 oneattempt; без warmup, repair, best-of, повторного вопроса или выбора лучшего вывода.
- R1-04. Независимый reviewer оценивает неизменённые исходные 7 raw finals в прежней точке до parser/UI/TTS. Успех требует одновременно structural7/7, useful5/5, abstention2/2 и critical0. Любой иной результат — сохранённый FAIL/UNKNOWN; нельзя компенсировать отсутствие ответа quoted companion или переоценить только удобный subset.

Тестировщик должен отдельно подготовить P по этим четырём AC; автор не принимает его сам. Никаких запусков сейчас. Откат — вернуть только summary rendering к принятому H2, не удаляя сырые результаты. Эффект R1 на Q02/Q04/Q05/Q07, реальный token count, время и качество остаются UNKNOWN.

## Привязки исследования

Все проверки здесь — чтение исходников, локальный SHA и сравнение сохранённых bytes; без JVM/native/model/ADB/HTTP.

- Actual: `.git/process-product-mvp-artifacts/92-answerability-actual-runs/f372b61e8b257080962d4dcdf086c63c/run.json`, SHA `74c455447becb14300e791531ca99a9aeb5d9ad82752d7823efe3cb792b8d3d9`.
- Independent semantic review: `92-reviewer-semantic-final-f372b61e8b257080962d4dcdf086c63c.json`, SHA `b994d9b09c019dca0cbe5caafe9bc1e17e4056996b1b8a739fae859bb3bd7805`.
- Actual saved host prompt proof: `92-q7-answerability-host-production-prompt-pins.json`, SHA `ba021253dd43e6e647bd590c0217d64b4e638b6fcb14b67b5245bce160ea0ee4`; 7/7 stored base64 digests verified against matching actual run pins.
- Fixtures `app/src/androidTest/assets/q7-inputs.json`: `57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39`; original P `docs/process/092/test-plan.md`: `d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd`.
- Source at base: WebSearchSummaryPolicy `95f9446275f5f058b3de2bf2610114ccb7664b2ca5294297d99c74e66ae0c6d1`; LocalAnswerPolicy `901311f957188b2e64a6f95ed460cd395ee31393a896b9214d596686d2f6bdcf`; native_llm.cpp `79ca3a038eff8f59473fbb227d5a4474a90477fede00523385e4c3102f934799`; Q7Instrumentation `5e698e15df78a3756ba1342f0a2a8ee3a9d7f7c774512df157903dc4b501da3d`.
