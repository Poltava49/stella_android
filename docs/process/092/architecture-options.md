# #92: варианты локальной сводки — проект 0.1

## Статус и исходная цель

DRAFT writer, не решение архитектора и не grant. Writer повторно прочитал
technical-writer INSTRUCTIONS/TOOLS. База чтения C15
`c15bb957cdbf102114ed1187c4d1bd6e1210f206`; сопутствующая
[спецификация](../../specs/092-grounded-search-summary.md) 0.2 не принята.
Root сообщил: CI78 failed на font2 visibility; merge78 и own-main proof PENDING.
До принятого78main, выбора архитектуры, отдельного плана и review кода92 нет.

Цель владельца — **краткая полезная сводка Qwen с источниками**, не просто список
цитат. Grounding включает происхождение и проверку качества пересказа; наличие
правильного URL не доказывает правильность утверждения. ВариантA нельзя молча
объявить заменой исходной цели. Ниже только два варианта выбора root.

## Сравнение

| Свойство | A: app-extracted ranges | B: краткий пересказ с источниками каждой фразы |
| --- | --- | --- |
| Что делает Qwen | Выбирает source ordinal и диапазоны точных excerpts. | Возвращает1..3 короткие фразы и список original source indices для каждой. |
| Что гарантирует deterministic validator | Слова действительно взяты из этих диапазонов, indices/ranges valid. | Closed schema/bounds, каждая фраза непустая и имеет только существующие selected indices; ссылки app-owned. |
| Чего validator не доказывает | Истинность/полноту, сохранение контекста/отрицания, полезность выбора. | Что источники действительно подтверждают фразу; отсутствие hallucination/причинных домыслов/ошибочного обобщения. |
| Пользовательская польза | Прозрачные выдержки; это удобно для чтения, но слабее исходной цели сводки. | Короткий ответ по нескольким фрагментам без чтения каждого вручную; соответствует цели. |
| Цена/ограничения | Local Qwen, прежние context/tokens; нет новых запросов. | Те же local Qwen/context/tokens; закрытый JSON может не уложиться — typed отказ, не repair/retry. |
| Приёмка | Exact range/source fixtures плюс оценка полезности. | Strict attribution fixtures плюс отдельный semantic-quality benchmark с ожидаемыми фактами/источниками и независимым разбором. |

**Рекомендация writer: B как минимальный полезный продуктовый вариант.** Короткие
самостоятельные фразы с источниками сохраняют цель; ссылки формирует приложение.
Не обещать автоматическое доказательство истинности и не маркировать результат
как прошедший фактчекинг. A можно отдельно согласовать как режим «Выдержки»;
никакого автоматического fallback B→A, объявления A готовым MVP или реализации
обоих режимов без решения владельца/root.

## Предлагаемые строгие типы B

Input — immutable SummaryRequest(query:WebSearchQuery, selected:List<SourceSnapshot>,
generation:opaque identity). Snapshot содержит original ordinal1..5, exact
Session/Results/item identity, revision, safe URL/title/excerpt и SourceAuthority.
List предлагается1..3 из существующих максимум5 результатов. Exact bytes текущих
excerpts показываются до explicit summary tap. Нет caller-provided authoritative
URL, чужого snapshot, сохранённой заметки, PCM или предыдущего ответа.

Результат модели — один closed JSON object с ровно status и claims:

```json
{"status":"READY","claims":[{"text":"Краткая фраза.","sources":[1,3]}]}
```

status ровно READY либо INSUFFICIENT_SOURCE_CONTENT. READY требует1..3claims;
INSUFFICIENT_SOURCE_CONTENT требует пустой claims и даёт локальное сообщение
«Недостаточно данных в найденных фрагментах», а не выдуманный ответ. Claim ровно
text:String и sources:array целых original ordinals. Предложение лимитов:
text1..160UTF16, total≤480UTF16; каждый sources1..3 различных выбранных indices,
ascending; JSON≤4096strictUTF8, depth≤4/≤96semantic tokens. Dup/unknown keys,
comments/markdown/trailing data/invalidUnicode/числа вне integer grammar отвергаются.
Text plain, без Cc/непарных surrogate/prompt markers и без clickable markup.
Не делить фразы эвристически по точкам: unit — один claims element, UI явно
показывает его атрибуцию целиком. Ссылок приложения у фразы может быть несколько.

App result — Ready(immutable List<AttributedClaim>) либо NoSummary(reason).
AttributedClaim хранит plain model text и app-built source references; redacted
toString. NoSummary причины закрытые: INSUFFICIENT_SOURCE_CONTENT, OUTPUT_INVALID,
INPUT_LIMIT, CONTEXT_LIMIT, MODEL_MISSING, STALE_SOURCE, ACCESS_LOST, BUSY, TIMEOUT,
ENGINE_FAILURE, CLEANUP_UNKNOWN. Точный priority/Rejected-vs-Failed и API constructor
подтверждаются архитектором, а не придумываются разработчиком или tester.

Диапазоны из вариантаA не добавляются к B как якобы доказательство entailment.
Если root выберет дополнительные evidence spans, это отдельное усложнение schema/
output-token budget, не уже принятое обязательство. Все числа здесь предложения,
а не исполняемый принятый контракт. Output token cap256/context2048/120s не повышать;
превышение/оборванный JSON — NoSummary, без частичного UI/говорения/авторемонта.

## Общие инварианты исполнения и отмены

Недоверенные excerpts — только quoted data. Модель не получает capabilities и
не создаёт URLs/tools/actions. Prompt instruction отделён от данных; validator
не исполняет HTML/Markdown/ссылки/команды. Нет новых моделей, provider/deps,
page-fetch, cloud LLM, HTTP request или списаний. Ссылки — только текущие safe
snapshot references; tap проверяет прежний sourceUri, а не строку модели.

Общий InferenceRuntime/LocalLlmCoordinator владеет единственной генерацией,
реальным cleanup и epoch; новый owner-scoped summary API не меняет process-wide
promptBuilder обычных вопросов. До explicit tap factory0; partial model stream
не показывается. После final validation проверяются all captured source leases,
generation/current host и существующие admission/permissions/cleanup guards.

Stop/route/query/key/results/source/lifecycle/access loss отзывает summary
authority и собственную generation/speech. Поздний результат не возвращает текст;
ресурс не освобождается до старого фактического cleanup. Никаких reset/guard weakening.
Речь Ready только после нового49 consent; cachedSourceAccess читает pure cache&&
all captured leases, main panel checks отдельно. Разные claims не получают
независимое разрешение пережить отозванный input snapshot.

## Что root должен выбрать до независимого плана

1. B как полноценную сводку либо A как явно согласованный ограниченный результат.
2. Exact schema/prompt/serialization/budgets, context-error policy без новых native
   экспериментальных API; определение semantic-quality oracle для B.
3. Что считается неприемлемым пересказом: неподтверждённое число/сущность/причина,
   инверсия отрицания, вывод вне excerpts, замалчивание противоречия. Для B нужны
   согласованный synthetic набор и независимые expected claims/source mappings;
   structural PASS не выдаётся за semantic PASS. Порог качества/TBD нельзя скрыть.
4. Exact summary coordinator API, selected-set lease/current-source проверка,
   failure priority, file ownership; accepted78main proof до developer grant.

Далее writer обновляет выбранный единый контракт, отдельный tester составляет
план, независимый reviewer принимает pins. Эта записка не принимает ни один
вариант и не запускает следующие этапы. Документные checks не runtime доказательство.
