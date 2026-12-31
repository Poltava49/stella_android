# #92 Q7: закрепление входов и предлагаемого исполнения — v1.1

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
будущего finite grant, а не выданный budget. GQ01: physically settled model,
structural или semantic FAIL сохраняется, но оставшиеся fixed cases продолжаются
без адаптации prompt/inputs/limits. Semantic assessment может выполняться позже.
Только infrastructure failure, quarantine, hang или unconfirmed cleanup останавливают
оставшиеся cases как NOT_RUN; unknown outcome не превращать в settled failure.
Остаток/новый grant решает ROOT, автоматического rerun/resume нет.
Предлагаемый outer wallclock budget — максимум20минут на весь invocation, включая
setup/collection (7×120с плюс ограниченный overhead); отдельные120с не увеличивать.
При exhaustion безопасно остановить новые cases, сохранить UNKNOWN/NOT_RUN и
cleanup barriers; outer limit не обещает физическое завершение hung worker.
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

## Закрытый synthetic artifact protocol до harness code

Файл `run.json`: UTF8 JSON, duplicate/unknown/missing keys запрещены на КАЖДОМ
уровне. Только явно synthetic fixtures/outputs, без private exception messages,
borrowed buffers, PCM, credentials или иных данных приложения. Root ровно:
`schema_version`, `run_id`, `state`, `pins`, `results`.
`schema_version` ровно1; `run_id` ровно32 lowercase hex;
`state` ровно PREPARING|RUNNING|COMPLETED|STOPPED, это не verdict PASS.

`pins` имеет ровно следующие поля (ниже группы — только описание, не новые keys):

| Exact keys | Тип/значение |
| --- | --- |
| model_bytes, model_sha256, model_revision | 1282439264; exact model SHA/revision из раздела выше |
| fixture_manifest_sha256 | `57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39` |
| source_revision, source_manifest_sha256 | actual40hex source commit; SHA256 frozen source/build manifest |
| app_apk_sha256, test_apk_sha256, native_library_sha256 | SHA256 фактических исполняемых binaries |
| native_source_revision | exact llama.cpp revision из раздела выше |
| device_fingerprint, device_api, device_abi, device_ram_bytes | непустая fingerprint; positive integer API; непустая ABI; positive integer actual RAM bytes |
| top_k, top_p, temperature, seed | ровно20,0.8,0.7,42 |
| context, batch, max_tokens, deadline_ms, output_cap_bytes | ровно2048,128,256,120000,4096 |
| prompts | ровно7 объектов в порядке Q01..Q07, каждый ровно id, canonical_question_sha256, wrapped_prompt_sha256 |

Hash означает64 lowercase hex; revision40 lowercase hex; id ровно соответствующий
Q01..Q07. Только actual ещё не собранные pin values могут быть null в PREPARING;
все keys и7 prompt records присутствуют. При RUNNING/COMPLETED все pins полностью
actual/non-null, без PENDING/фиктивных hashes. STOPPED до generation может сохранять
nulls с явным отсутствием запусков. ROOT проверяет exact pins **до первой generation**,
включая соответствие actual model фиксированным model bytes/hash/revision; expected
constants сами по себе не доказательство actual verification. Изменение frozen pins
после RUNNING запрещено, ошибка pins останавливает run до нового case.

`results` — ровно7 records Q01..Q07 в fixed order. Каждый ровно:

| Exact key | Closed type/value |
| --- | --- |
| id | Q01..Q07 соответствующий позиции |
| phase | NOT_RUN|RUNNING|SETTLED|UNKNOWN |
| attempt | integer0|1 |
| elapsed_ms | null либо nonnegative integer monotonic elapsed case time |
| terminal | null либо Generated|Cancelled|OutputLimit|GenerationLimit|ResourceLimit|EngineFailure|CleanupUnknown|Withdrawn|REJECTED |
| raw_final | null либо immutable Generated final String, strictUTF8 bytes≤4096 |
| raw_final_sha256 | null либо SHA256 exact UTF8 raw_final bytes |
| parse | null либо READY|INSUFFICIENT_SOURCE_CONTENT|INVALID_OUTPUT|OUTPUT_LIMIT |
| cleanup | NOT_STARTED|CONFIRMED|UNKNOWN |
| error_code | null либо ADMISSION_REJECTED|CANCELLED|OUTPUT_LIMIT|GENERATION_LIMIT|RESOURCE_LIMIT|ENGINE_FAILURE|CLEANUP_UNKNOWN|WITHDRAWN|INVALID_OUTPUT|INFRASTRUCTURE_FAILURE |

NOT_RUN: attempt0, elapsed/terminal/raw/hash/parse/error null, cleanup NOT_STARTED.
RUNNING: attempt1 и до завершения terminal/raw/hash/parse null; metadata checkpoint
не выдаёт промежуточный текст. SETTLED: attempt1, elapsed non-null, terminal non-null,
cleanup CONFIRMED; terminal REJECTED означает реальный admission rejection без Job.
UNKNOWN: attempt1, cleanup UNKNOWN, только фактически наблюдённый terminal либо null;
не выдавать uncertainty за success. CleanupUnknown ведёт к UNKNOWN/STOPPED.
`raw_final` и его hash публикуются только вместе и только после settled Generated;
обычный Generated parser reject сохраняет raw и exact parse/error, не делает retry.
Для остальных terminal raw/hash/parse null: partial prefix из limit/error не parse
как EOS. Generated — observable provided completeUTF8 prefix, не hidden full stream.
error_code — generic synthetic class, не exception text; first non-null error
сохраняется, cleanup secondary failures идут в collection report без masking.
Semantic findings отдельно в independent tester/reviewer per-claim reports, не
в этих закрытых records, не в model payload и не как automatic harness PASS.

До dispatch — эксклюзивный owned run_dir по run_id и exclusive start marker:
existing marker отказывает запуску; нельзя удалить/reset/resume для нового budget.
Checkpoint перед каждым case: attempt1/RUNNING до generation; после фактического
settlement сохраняются first final/error и cleanup state. First artifacts не
перезаписываются новой попыткой; значение COMPLETED означает все7 обработаны, даже при quality/structural FAIL.
STOPPED оставляет оставшиеся NOT_RUN; UNKNOWN при незавершённом cleanup сохраняется.
Collection report ссылается на run_id, exact artifact bytes/hash и frozen binaries;
сохраняет checkpoints/first errors и actual outer elapsed, не подменяет run.json.
Attempt-all owned cancel/unsubscribe/shutdown/source detach до удаления owned files;
только confirmed cleanup разрешает deletion. Failure сохраняет files/primary error.
Никакой частный buffer не раскрывается; физическое стирание String не обещается.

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
owned-file deletion только после confirmed cleanup; при failure files сохраняются,
primary failure сохраняется, cleanup не маскирует его.

Открыто: production model отсутствует в inspected cache по proposal, device copy
UNKNOWN; actual build/device/resource/prompt pins **PENDING**. Закрытый artifact
protocol выше и точный independent execution plan подлежат review. Tiny stories — не замена Qwen.
ROOT сначала получает exact independent input/architecture/test-plan review, затем
отдельно разрешает code, download (если нужен), build и finite Android run с
операционным wallclock/collection budget. Здесь нет вызова этих операций.
Q7 NOT_RUN; hardware/live/full MVP и остальные обязательства остаются OPEN.
