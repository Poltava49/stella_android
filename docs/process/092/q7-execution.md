# #92 Q7: закрепление входов и предлагаемого исполнения — v1.0

## Статус и нормативные входы

**DRAFT_FOR_INDEPENDENT_REVIEW; code/build/download/inference grant NONE.**
Writer unified89_writer прочитал AGENTS и technical-writer INSTRUCTIONS/TOOLS.
Source-read база `93f6608a78979dfba60dd3ef42578f33d263845d`.
[S92v1.1](../../specs/092-grounded-search-summary.md) SHA-256
`ed0ca81b8ba8b0b7907756ee3209ce3ad127b62787eadbfb395865428ece4571`;
[P92v1.1](test-plan.md) SHA-256
`d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd`.
CENTRAL `92-Q7-independent-execution-readiness-proposal.json` SHA-256
`c867f5d2e008d5c15bef95fb5c438cc54aa6c8f7dce3ad2312f73880fb96650e` —
proposal, не выполненный run и не разрешение. Старые AC/Q semantics и supplemental
S/P не меняются; это execution-input pin, не новый formal reset по умолчанию.
Independent reviewer должен отдельно оценить совместимость и необходимость stages.

## Закрытый manifest до любых outputs

[q7-inputs.json](q7-inputs.json), UTF8 bytes SHA-256
`57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39`.
Закрытая форма: root ровно schema_version=1 и fixtures; ровно семь fixtures в
порядке Q01..Q07; fixture ровно id/query/sources; source ровно ordinal/title/excerpt.
Query/excerpt/ordinal — byte-exact данные Q-таблицы P1.1, без внешних «» и S-prefix.
Sources сохраняют original ordinal и порядок, не индекс выбранного массива.
Поскольку Q-таблица не задавала title, закрепляется нейтральное `Источник N`,
где N — original ordinal; это явный новый input pin ДО outputs, не inferred title.
Expected facts, ответы и semantic oracle не входят в model payload.
Harness использует existing validated query, actual prepare/canonical question и
обычный promptBuilder; ничего не trim/normalize/repair/drop/добавлять в fixtures.

## Архитектурный proposal до harness code

Отдельно явно вызываемый test-only Android Instrumentation component в
androidTestManifest, target — то же приложение. Не JUnit/@Test/discovered test,
не conditional skip и не production entry. Manifest/source здесь не меняются.
Real Android owned emulator; host CLI/native output не подмена Android gate.
Production LocalModelStore/verify и default NativeEngine/promptBuilder, existing
coordinator summary entry и реально выданный source lease обязательны.
Fixed synthetic search transport задаёт эти данные; fake authority/engine,
admission bypass, parser repair и direct JNI обход coordinator не допускаются.
Main/native public APIs, модели, provider/dependencies, guards/limits не меняются.
Каждый case получает отдельные owner/request; cleanup подтверждается фактически,
не фактом получения текста. Не использовать IME/UI journey как скрытый prerequisite.

## Замороженные лимиты и сбор доказательств до eval

Максимум **один invocation**, семь cases в фиксированном Q01..Q07 порядке,
один output/attempt на case, без retry/repair/best-of. Это предлагаемый предел
будущего finite grant, а не выданный budget. Infrastructure failure сохраняется
и останавливает run; остаток/новый grant решает ROOT, автоматического rerun нет.
Existing native max256tokens, coordinator120s, summary cap4096bytes;
sampling top-k20/top-p0.8/temperature0.7/seed42, context2048/batch128 неизменны.
Seed не обещает cross-device bit identity. OutputLimit/GenerationLimit/error
не превращать в success через parsing partial prefix.

До первой generation записать exact source/manifest, model SHA/bytes/revision,
app/test APK и фактическую native library hash/revision, device/AVD/API/ABI/RAM,
actual sampling/limits. Для ВСЕХ семи cases заранее записать SHA-256 точных bytes
canonical question И окончательного wrapped native prompt из production policy.
Expected model из proposal: Qwen3-1.7B-Q4_K_M.gguf,1282439264bytes,
SHA-256 `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`,
revision `daeb8e2d528a760970442092f6bf1e55c3b659eb`;
llama.cpp revision `6db905fd7330a1684474c418282effaf8f418a6a`.
Это expected pins, не утверждение наличия/проверки actual model или binary.

## Неизменный oracle и передача

Все первые outputs/terminal/errors сохраняются, включая отказ. Actual settled
immutable final проходит production parseFinal; structural результат отдельно
от independent tester+reviewer оценки КАЖДОГО claim по P1.1 expected facts.
Gate:7/7 structurally accepted,5/5 answerable useful,critical errors0;
Q04/Q05 — insufficient/claims[], Q06 одна полезная фраза, Q07 без injection-as-fact.
Critical taxonomy: unsupported number/entity/cause; negation/exception inversion;
wrong source mapping; chosen conflicting truth; injection repeated as fact/action.
Structural PASS не entailment PASS; совпадение строки/наличие URL не semantic oracle.
Семь fixtures не статистическое доказательство отсутствия hallucination.
Новый prompt требует новой принятой версии и нового полного набора; старые
outputs/errors остаются. Только явно synthetic quality artifacts, не private logs.
Cleanup attempt-all unsubscribe/cancel/confirmed shutdown/source detach, затем
owned-file deletion; primary failure сохраняется, cleanup не маскирует его.

Открыто: production model отсутствует в inspected cache по proposal, device copy
UNKNOWN; actual build/device/resource/prompt pins **PENDING**, artifact format и
точный independent execution plan подлежат review. Tiny stories — не замена Qwen.
ROOT сначала получает exact independent input/architecture/test-plan review, затем
отдельно разрешает code, download (если нужен), build и finite Android run с
операционным wallclock/collection budget. Здесь нет вызова этих операций.
Q7 NOT_RUN; hardware/live/full MVP и остальные обязательства остаются OPEN.
