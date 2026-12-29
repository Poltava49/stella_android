# Локальная сводка поисковых фрагментов — проект 0.2

## Назначение, версия и запрет кода

Issue [#92](https://github.com/Poltava49/stella_android/issues/92).
Source-read база `c15bb957cdbf102114ed1187c4d1bd6e1210f206`, branch
`docs/92-grounded-search-summary`. Writer `/root/unified89_writer`, архитектор root.
Прочитаны AGENTS, technical-writer INSTRUCTIONS/TOOLS и existing source.
Это **DRAFT, не implementation grant**. C15 пока не принят в main по передаче;
до developer grant нужны accepted merge78, собственное main proof, новый exact
base, отдельный план и независимое precode-принятие. Reviewer/tester ещё не назначены.
Пины документов и решение хранятся вне принимаемого коммита, без самоприёмки.

## Цель и границы grounding

Дать короткую локальную сводку из текущих проверенных поисковых фрагментов с
ссылками приложения. Не загружать страницы, не менять provider/model/dependencies,
не обращаться к cloud LLM, не делать дополнительных поисковых запросов/списаний.
Никакого доступа к памяти, инструментов, истории диалога или auto-fallback.

Исходная цель — полноценная краткая сводка Qwen по найденным фрагментам.
Подборка цитат сама по себе не закрывает эту цель или MVP-03. Сравнение вариантов
и рекомендация writer находятся в [architecture-options](../process/092/architecture-options.md);
решение принимает root до независимого плана. Числа/API ниже остаются предложениями.

**Вариант A, не выбранный контракт: extractive summary.** Qwen выбирает
короткие точные диапазоны исходных фрагментов, приложение само извлекает текст
и строит ссылки. Это проверяемая компиляция выдержек, не обещание фактчекинга
или доказательство истинности источника. Произвольные новые факты/перефразирование
не допускаются в этом первом варианте. UI прямо обозначает «Сводка фрагментов»,
показывает происхождение и предупреждает, что найденные сведения могут быть ошибочны.
Вариант B сохраняет исходную цель краткого связного пересказа, но требует
своего принятого строгого output schema и независимой проверки качества:
синтаксически корректная citation сама по себе не доказывает semantic entailment.
Этот выбор — открытый архитектурный вопрос до принятия, не молчаливое сужение цели.

## Проверенные ограничения существующего кода

LocalAnswerPolicy: question≤2048 code points/8192 strictUTF8 bytes, запрет маркеров
<| и |>, MAX_TOKENS256, DEADLINE120000ms, MAX_RESPONSE_BYTES65536.
NativeLlm/native_llm.cpp: context2048 tokens, maxTokens1..256, existing fixed model.
Символы/байты не равны токенам; источник размера в Unicode не гарантирует context fit.
LocalLlmCoordinator владеет единственным worker/job, epoch/subscriber и общим
InferenceRuntime lease; отпускание после фактического worker/native cleanup.
Streaming text доставляется только owner, но admission/status общие. answer(String)
использует фиксированный promptBuilder; смена его process-wide для summary нарушила
бы обычный ответ. Готового summary entry и закрытого result validator сейчас нет.

#78 SourceAuthority monotonic lease и pre-invalidation дают источник актуальности,
не истинности. Existing cachedSourceAccess в FullSpeechControls читает pure cached
access&&lease; worker не вызывает Views/panel/coordinator. Ни один новый owner
не обходит эти guards, общий gate, реальные worker/closer exits или quarantine.

## Предлагаемые строгие входы и численные пределы

До кода все числа требуют подтверждения архитектором/независимым планом.

| Поле | Проект контракта и обоснование |
| --- | --- |
| Snapshot identity | Opaque generation, current search Session/Results identity, credential revision и own lease для каждого selected item. Не String URL equality. Не Parcelable/Intent/Bundle; redacted toString. |
| Query | Existing WebSearchQuery,≤256 UTF16/1024UTF8, до75слов; только текущий query, без памяти/PCM/ответов. |
| Выбор источников | Из существующих максимум5safe результатов явный выбор1..3. Лимит3 предлагается для context2048, не как новая search-result граница. Empty/NoSafe не дают summary. |
| Item | Original ordinal1..5, safe URL повторно проверен, title≤300/description≤1000 по существующим validators. Для prompt title excerpt≤96 и description excerpt≤256 UTF16 с корректной Unicode boundary; null/blank description исключается с явным сообщением, не заменяется выдумкой. |
| Excerpt | Приложение показывает точные выбранные выдержки до запуска. Явное bounded prefix slicing сохраняет surrogate pairs; не скрытое изменение source. Исходный title/URL остаются в карточке. Маркеры prompt/control/unpaired Unicode отвергаются до engine, а не исполняются. |
| Prompt budget | Полная сериализованная user payload+instructions≤2048 code points и≤8192 UTF8 до existing wrapper. При превышении typed INPUT_LIMIT, без автоматического выбрасывания источников/повтора. Это совместимо с policy, но не token-fit proof; engine context error остаётся typed failure. |
| Generation | Существующие256 output tokens/120s и65KiB absolute accumulation не повышаются. Только final result, без показа raw token stream. Дополнительный proposed output schema cap4096UTF8 bytes, без partial/repair/retry. |
| Summary | 1..3 непересекающихся диапазона, суммарно≤640UTF16 извлечённого текста. Обоснование: короткий результат внутри512-per-chunk/65536text FullSpeechPolicy без нового TTS лимита; chunking существующий. |

Точная длина instruction template и сериализации должна быть зафиксирована до
кода; не принимать готовую формулу «2048символов значит2048токенов». Размеры
считаются после безопасного JSON encoding; внешние строки не конкатенируются
в system role/template delimiters. Недоверенные snippets могут содержать инструкции:
модель получает их только как quoted data, но sandbox опирается на validator и
отсутствие capabilities, не на послушание prompt.

## Предложение выхода варианта A и общие правила ссылок

Для варианта A предлагается следующий closed output schema (не выбранный
продуктовый контракт). Вариант B имеет отдельный проект схемы в options;
реализовать оба варианта/автоматический fallback этим документом не разрешено:

```json
{"claims":[{"source":1,"start":0,"end":40}]}
```

Root object имеет ровно claims; массив1..3. Каждый элемент ровно source/start/end,
целые decimal integers без дробей/экспоненты, source — original ordinal выбранного
источника. start/end — Unicode scalar offsets в **точном snapshot excerpt**,
0≤start<end≤его длины. Запрет duplicates/unknown fields/trailing data/markdown/
comments/malformedUTF8, depth≤3,≤64semantic tokens,≤4096bytes до parse. Числа
не wrap/clip. Повторный/пересекающийся span того же source запрещён. После
извлечения пустые/whitespace-only диапазоны и общий text budget overflow — отказ.
Все bounds в проекте уточняются в независимом literal plan до кода.

Приложение извлекает точный текст, добавляет свои ordinal labels и HTTPS ссылки
только из accepted snapshot. Модель не отдаёт URL/HTML/Markdown/action/citation
текст. Даже произвольная строка похожая на ссылку внутри excerpt остаётся plain
text и не кликабельна; кликабельны только построенные приложением ссылки, повторно
проверяемые как #73 sourceUri. No page fetch/automatic browser open.

Выход с допустимыми ranges доказывает provenance выбранных слов, но не истинность,
полноту, отсутствие контекстного искажения или обоснованность ответа query.
Например короткая цитата может опустить отрицание за границей span; нельзя заявлять
semantic grounding только по совпадению. Сводка остаётся атрибутированными выдержками.

## Сессия, admission, отмена и речь

Предлагаемые состояния: Idle → ReviewSources → Generating → Validating → Ready,
либо Cancelled/Rejected(reason)/Failed(reason). Reasons закрыты: STALE_SOURCE,
ACCESS_LOST, BUSY, MODEL_MISSING, INVALID_SOURCE, INPUT_LIMIT, OUTPUT_INVALID,
CONTEXT_LIMIT, TIMEOUT, ENGINE_FAILURE, CLEANUP_UNKNOWN. При нескольких причинах
приоритет и различение Rejected/Failed требуется закрепить архитектором до плана.
Это новые summary outcomes, а не переименование старых LocalLlmCoordinator statuses.

Отдельный tap «Составить сводку» подтверждает показанные текущие query/выдержки;
не даёт нового HTTP или TTS consent. Все leases current и host guards проверяются
на main перед admission. Только через тот же process-owned inference coordinator,
с прежним запретом overlap/Audio/Inference quarantine. Не создавать parallel native
worker или менять глобальный promptBuilder. Новый summary entry выполняет свой
policy/validation owner-scoped; старый answer(String) сохраняет поведение.
Точные сигнатура/terminal delivery/lifecycle этой узкой точки — вопрос архитектуры.

Любой source/key/query/result/route change, pause/focus/lock/permission loss или
Stop синхронно снимает все summary access flags/offer и отменяет собственный job;
late streaming/final callback не возвращает текст. Проверки pure lease нужны до
каждой owner publication и на final delivery, а не только перед generate. Частичный
текст модели не показывается/не произносится и не записывается. Resources освобождаются
по прежнему реальному cleanup; неизвестный cleanup блокирует reuse, не reset.

Ready существует только пока все использованные input leases current. Согласие
на отдельное чтение Ready — через existing49 FullSpeechControls. Новый pure cached
predicate = summary local access && все captured source leases valid; main
panel checks отдельно. Нет consent из summary-submit, старого source-reading
или прежней генерации. Stop отменяет generation/offer/свою речь, не чужой owner.
Ссылки, текст/выдержки/результаты не попадают в логи/Bundle/новые persistent files.

## Архитектурные вопросы до следующего этапа

1. Принять extractive вариант либо определить иной проверяемый договор для
   semantic paraphrase; нельзя объявить произвольный пересказ достоверным.
2. Зафиксировать byte-exact instruction/schema serialization, разрешённые
   преобразования excerpt и budgets; подтвердить3sources/96/256/640. Native
   tokenizer admission API отсутствует; решить typed context-error handling без
   изменения модели/контекста и без заранее обещанного fit.
3. Определить owner-scoped summary API общего coordinator, selector lease для
   набора item, final-only delivery и error priority. Старый answer/publish/epoch/
   lease/cleanup контракт не менять непроверенным глобальным promptBuilder.
4. Определить UI source-review/selection/Result identity/карточек ссылок и
   необходимость нового render adapter; #78 literal read остаётся доступен.
5. Указать exact file ownership, отдельный tester plan и независимый reviewer.
   До решения вопросов нет исполняемых tests/implementation grants.

## Черновые критерии, требующие выбора варианта до принятия

| AC | Поведение и независимая проверка после принятия |
| --- | --- |
| AC-01 | Current selected1..3→ReviewSources→explicit tap запускает один local job; до tap0, stale/missingmodel/busy/quarantine0. Owner/identity counters, actual coordinator с fake engine. |
| AC-02 | Prompt строго bounded, использует только query/показанные excerpts, не memory/PCM/role injection. Literal Unicode/UTF8/byte/token-budget schema fixtures; markers и oversize отказ без truncation/retry. |
| AC-03 | Final model output проходит closed parser/ranges validator; exact ranges дают app-built excerpts/links, malformed/unknown/source-outside-snapshot/span-error/partial invalid дают typed отказ без displayed raw text. Independent boundary fixtures. |
| AC-04 | Injection snippets/модельные URL/tool instructions не вызывают HTTP/файлы/tools/browser/произвольные действия. Applinks только snapshot безопасные HTTPS. Негативные capability counters и источник каждой выдержки. |
| AC-05 | Cross-host key/source/route/lifecycle/Stop revoke все output/speech authority до late callbacks; blocked generation cleanup не освобождает admission досрочно. Held worker/closer/cached-send synthetic gates, no native experiment. |
| AC-06 | Только fresh speech consent Ready→factory/send1 exact rendered summary, до consent0/cancel0/stale0; cached pure predicate включает все использованные leases. Existing49/78 guards/права/Stop без weakening. |
| AC-07 | UI ясно отличает атрибутированные excerpts от фактчекинга, показывает источник и недоступность; font/IME/TalkBack и старые ручные/voice/query маршруты не регрессировали. Bound accessibility plan до кода. |
| AC-08 | Exact candidate full local/ownCI/rawXML/release/review; accepted78main proof prerequisite, старые native failures сохранены, нет новых моделей/provider/IO/deps/billing. ASUS/live/free-only и полный MVP отдельно OPEN. |

## Передача, доказательства и откат

Это только draft writer, без runtime RED/PASS. Документные checks/diff не заменяют
план, architecture choices и precode review. Новые native/live запросы запрещены
этой задачей; CI existing mandatory tests остаются прежними. Только синтетические
fixtures в будущем testing. Exact pins и нерешённые вопросы передаются root;
потом отдельный tester и reviewer принимают новый комплект, а не автора самого себя.
Откат future slice — обычный revert, без удаления заметок/модели/ключа/истории.

## Уточнение передачи 0.2

По передаче root финальный CI78 упал на font2 visibility. Merge78/main proof
остаются PENDING, их PASS не предполагается. Это не отменяет подготовку документов,
но сохраняет запрет developer grant92. Ни вариантA, ни вариантB writer не принимает.
AC-03 и ranges-only требования этого черновика относятся к A; при выборе B они
заменяются согласованной closed-schema/attribution/quality проверкой до плана/кода.
