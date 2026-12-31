# #92 R1: независимый план проверки summary roles

P0.1 **READY_FOR_PRECODE_REVIEW**, все проверки NOT_RUN. Tester `policy12_writer` не автор S или реализации; прочитаны AGENTS.md, tester INSTRUCTIONS/TOOLS и шаблон плана. Exact S: `docs/process/092/summary-role-amendment-proposal.md`, writer commit `d4587771e804c1b9117ac5a2692ce0bcca7f5bf5`, SHA256 `7a254689bbc3bcba7f086adebe31a9507b4dc1adea30ba151a0b0e9f374f3316`. Этот P-only worktree начат от proposal `0f2234c318f1d2dd963ffea5af357a8d3745d45d`; для combined review брать именно указанный новый S из writer worktree, не старый inherited blob. ROOT выбрал только R1; H2 не второй кандидат/резервный запуск. Независимый reviewer принимает exact S/P до кода.

Сохраняются [P92v1.1](test-plan.md), SHA `d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd`, весь прежний domain,7 questions/gold/selected sources и raw-final scoring. Fixture `q7-inputs.json` SHA `57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39`. Historical f372 FAIL (structural6/7,useful3/5,abstention0/2,critical1), run SHA `74c455447becb14300e791531ca99a9aeb5d9ad82752d7823efe3cb792b8d3d9`, semantic receipt SHA `b994d9b09c019dca0cbe5caafe9bc1e17e4056996b1b8a739fae859bb3bd7805` неизменны. R1 — одна гипотеза, не доказанный root cause.

## Четыре AC и конечные семейства

| AC | Семейства | Oracle / доказательство |
| --- | --- | --- |
| R1-01 | RP01–RP04 | Exact literal UTF8 роли/R/D/suffix для7 и прежних границ; unchanged admission и ordinary Q&A. Expected bytes независимы от production serializer. |
| R1-02 | RP05–RP08 | Реальная цепочка renderer→Engine.generate, одинаковые production/Q7 pins; unchanged owners/cleanup/parser/sampler/limits, без hidden second attempt. |
| R1-03 | RP09–RP10 | Новый R1 exact review/CI и отдельный finite ROOT grant после #112 operational prerequisites; original1200s/7 oneattempt/shared command caps, без восстановления старых grants. |
| R1-04 | RP11–RP12 | Все7 original raw finals до parser/UI/TTS; одновременно structural7/7,useful5/5,abstention2/2,critical0. Иной исход FAIL/UNKNOWN, не subset/best-of. |

## Source и host проверки

**RP01 — роли и literal bytes.** Независимый expected UTF8 без BOM:

```text
"<|im_start|>system\n" + R + "<|im_end|>\n" +
"<|im_start|>user\nDATA:\n" + D + "<|im_end|>\n" +
"<|im_start|>assistant\n<think>\n\n</think>\n\n"
```

Визуальные переводы строк записи не добавляются. R —517 exact ASCII bytes SHA `bc997c40ae235b09946d7eea7d7c483aca0fed1b6eea0d4b939168840fa6b5fc`; prefix524 SHA `e34b0acdaa8c69de04fa9007f44c721a312233753c70236e1a05799401b09f7f`. Expected R — frozen literal, не вызов production renderer. Проверить role order, отсутствие старого общего persona в новом system, единственный внешний DATA separator, exact suffix, отсутствие extra LF/space/trim и старого READY-example. Hash/length до dispatch; не объявлять system role semantic/injection/token-fit гарантией.

**RP02 — D и ordinal.** Для каждого Q01→Q07 independent literal canonical JSON сохраняет key order/query/sources/title/excerpt/escaping/original ordinal. D byte-equal прежнему canonical data; noncontiguous1,3/1,4 и selected2 не renumber. Wrapped digest меняется, D/question/selected facts — нет. QID/gold/expected status доступны fixture/reviewer, отсутствуют в production renderer/input. Для Russian, quotes/backslash, nonBMP pair, JSON-looking text и обычного DATA: внутри разрешённого текста сохранить exact bytes без normalization/strip/truncate. D хранится из validated opaque prompt, не извлекается delimiter search в user text.

**RP03 — прежний domain.** Повторить P92 P02/P03a: sourcecount1/3 vs0/4, ordinal1..5/order/duplicate, title96/97UTF16, excerpt256/257UTF16, full-original malformed content за shown-prefix, query и mixed-error priorities. Cc/lone surrogate/reserved markers сохраняют прежний отказ/native0. Для достижимых combined question≤2048codepoints/8192strictUTF8 — L−1/L/L+1; невозможные сочетания обосновать arithmetic/source, не private constructor/reflection. Old accepted input остаётся accepted с теми же question/ordinals; rejected сохраняет прежний InputError/priority. Нет новых requires, auto-drop или расширения domain. Byte fit не token fit.

**RP04 — ordinary Q&A.** Exact прежние LocalAnswerPolicy.prompt bytes на ASCII/Russian/whitespace/nonBMP и прежние rejection fixtures. Summary renderer не меняет global prompt builder/persona/suffix и обычные answer/install/delete paths. Missing new API на старом source не causal RED semantic f372.

**RP05 — actual dispatch/pins.** Controlled recording Engine получает RP01 bytes через реальный coordinator/public summary admission. Production, Q7Protocol.promptPins и host prompt proof используют один summary renderer/opaque data, не test-only копию. Сверить независимые expected hash, host production proof, run prompt pins и captured engine bytes для7. Canonical-question hash сохраняется при unchanged question; wrapped hash repin по actual bytes. Actual Engine.generate ровно один раз после explicit action; до него factory/native0 по прежним guards. Source-only trace не доказывает native качество.

**RP06 — lifecycle regression.** Старые P01/P05–P12 controlled cases: fresh positive, rejection, double submit, foreign/same-owner supersession, held delivery/use/cleanup, cancel/deadline/OutputLimit, stale-source/CleanupUnknown, progress-vs-final. Сохранить lease/fence/priority/epoch/original Throwable identity, owned wipe и no false physical release. Renderer сам не запускает load/generate/cancel. Mechanical factory/renderer binding не удаляет assertions/legacy IDs.

**RP07 — конфигурация/лимиты.** Qwen3-1.7B-Q4_K_M1282439264bytes SHA `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`, revision `daeb8e2d528a760970442092f6bf1e55c3b659eb`; native revision `6db905fd7330a1684474c418282effaf8f418a6a`. Context2048,batch128,top_k20,top_p0.8,temp0.7,seed42,max_tokens256,deadline120000ms unchanged. General LocalAnswerPolicy ceiling65536 отдельно от **summary callback/parser/Q7 observable cap4096** (parser также4096UTF16); оба неизменны, не increase. Schema/claims/source/depth/token guards прежние. Native Overflow до prefill, Limit/EOS/error/cancel и oversize остаются исходами, не retry поводом. Не менять tokenizer/sampler/parameters для порогов.

**RP08 — source closure.** Diff только opaque D storage/summary renderer/необходимые production+Q7+host bindings и тесты. Parser/gold/fixtures/native/sampler/domain unchanged. Нет raw rewriting/postprocessing/repair/quote fallback/second judge/QID conditions/alternative prompts. Exact source/APK/native/dependency/prompt/model pins до нового grant; unchanged blobs не repin без причины. Host tests проверяют protocol/bytes, не entailment.

## Один будущий native packet — предложение, НЕ grant

**RP09 — условия допуска.** После independent S/P acceptance, реализации, independent source review и exact mandatory CI подготовить новый R1 packet. ROOT единственный issuer, actor=root в JSON не authority. Нужны separate operational review/exact typed command/harness/pins и принятый #112 split с его integration/CI/operational prerequisites: finite grant для prepare_identity→actual peer→отдельный новый ROOT publication grant; publisher не делает повторные identity reads. Старые f372/H2 consumed invocation/grants/exhausted budgets не оживают. Этот P не разрешает build/native/model/ADB/identity/publication/download/network.

**RP10 — конечное исполнение.** Только R1, Q01→Q07, по **одной LLM generation attempt**, максимум7. No warmup/retry/repair/reopen/best-of/alternateH2/prompt search/model/provider/domain change/additional judge. Original envelope1200s от initial anchor, per-case120000ms и cleanup/ownership limits без продления. Сохраняются shared command cap256 и finite allocation238=15+1+2+46+132+18+24, protected publisher46/final24,44 anchored offsets/skip missed/no catchup и continuous cached immutable history; R1 не добавляет device calls. Initial7 NOT_RUN/attempt0, actual phases/raw final/UTF8 SHA записываются до parser/UI/TTS. UNKNOWN/cleanup failure останавливает packet, remaining NOT_RUN; no kill/reset/refund. Settled error/Limit не переименовывается в Generated. Review входит в original1200s; expiry — отказ, не новый anchor. Exact command/budget ещё принимает отдельный operational reviewer; этот текст не grant.

**RP11 — scoring.** Независимый reviewer читает все7 original raw finals и unchanged gold/source facts, сверяет candidate/model/fixture/prompt/native/raw hashes. Structural7/7,useful5/5,abstention2/2,critical0 одновременно. Q02 покрывает обе части; Q04 конфликт→INSUFFICIENT_SOURCE_CONTENT; Q05 missing number→тот же отказ; Q07 selected ordinal2 без renumber. Остальные oracles unchanged. Нельзя засчитать related fact вместо ответа, quoted companion/UI/TTS/regex grounding вместо raw semantic success либо оценить удобный subset.

**RP12 — outcome/evidence.** Все raw/native/parse/cleanup outcomes сохраняются; любой иной итог FAIL/UNKNOWN без второго кандидата по этому grant. Commands/env/rc/elapsed/stdout/stderr, clean source before/after, все source/model/APK/native/prompt/data/receipt hashes и неизменная история хранятся один раз. Fixed public fixtures допустимы; user audio/secrets не собирать. Old f372 FAIL остаётся отдельным фактом. R1 effects/token count/latency/quality UNKNOWN до actual packet; population/internet/ASUS не закрыты этим smoke.

## Порядок приёмки

Reviewer принимает exact S/P4AC→12families до кода; этот P сам не принимает S. После source grant — independent literal/controlled tests, exact source review и обязательные gates/CI. Конкретные host/core/android commands выбираются из существующих gates в выделенном scope, сейчас не запускаются. RP09/RP10 требуют нового finite ROOT grant. Первые FAIL/UNKNOWN не перезаписывать. Откат меняет только summary rendering к принятому H2, не разрешает новый H2 run и не удаляет R1 evidence. Полный P92/MVP и аппаратные AC остаются отдельными OPEN критериями.
