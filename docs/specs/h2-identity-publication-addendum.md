# #107 / #92: identity до отдельного publication grant

## Назначение и версии

S0.1 **DRAFT, НЕ ПРИНЯТО; CODE/RUNTIME GRANT НЕТ**. Base `28a96239c5f1e098da651785f877e50c2559f04c`. Writer/architect `search92_semantic_contract`, tester `policy12_writer`; независимого reviewer назначает ROOT. Прочитаны role INSTRUCTIONS/TOOLS и AGENTS. Принятые [S107](../process/092/h2-collector-budget-draft.md) SHA256 `51151d6000e9aa33ae1fd0c5f7371c1a7e48fc6c0beaaedbd4f23f5963b0fffa` и [P107](../process/092/h2-collector-budget-test-plan.md) SHA256 `02f024408174eb0a8e7b5313ad1eb017cfcdd40b3c495b6925e9a3bbcb8895d2` неизменны. Основа предложения `65c2b596736c89aa4f21a9c59687a22f046b07c3d63103b6d564cf0cf20adaa7`. Новый P передаётся отдельно; автор не принимает S/P.

## Цель и границы

Текущий `publish_once` получает ROOT operation grant, consumes его, читает identity2 и сразу публикует approval. Требуется независимое ревью actual PID/UID/starttime **до** отдельного grant. Ручной prepare плюс нынешний publisher повторяет2reads и exclusive identity output. Исправление только host `h2_publish.py` и тесты: перенести существующие2reads в отдельный public prepare, заменить их в publisher проверкой принятых host evidence. Collector/control/budget/guarded approval, Android84eb, модель/native и семь cases не менять. Никаких новых device observations или freshness-гарантий.

## Контракт

### Prepare и review

Новый public entry `prepare_identity(packet_path: Path, *, trusted_packet_sha256: str, runner=None)` использует существующие `load_packet`, `Collector(..., resume=True)` и `observe_live_identity()`. Нужен отдельный явный ROOT operational scope для этих2reads того же run; один документ их не разрешает. Вход — exact trusted packet с прежним inner grant, original run/journal/start/deadline. Выход — существующий identity result и raw evidence в том же work.

Pure host precheck: полный committed PREPARING с exact manifest pins,7 NOT_RUN/attempt0, непрерывным cached prefix и тем же preapproval digest; original remaining>0; identity reservations=0; identity output отсутствует. Это чтение host evidence, не новый remote snapshot.

Затем exclusive создаётся `identity-prepare.intent.json`, file fsync и parent fsync **до** первого read. Closed8 keys: `schema_version=1`, `candidate_sha`, `packet_sha256`, `run_id`, `preparing_sha256`, `start_monotonic`, `deadline_monotonic`, `state="CONSUMED_BEFORE_IDENTITY"`. `candidate_sha` — Git SHA lowercase40hex; поля `*_sha256` — lowercase64hex; runID32hex; source/run/time строго прежние, времена конечные. Intent — одноразовый claim preparer, не grant. Второй actor/replay/partial outcome отказывает до runner. Intent не удалять при ошибке; нет refund/resume недостающей доли или automatic retry.

Победитель один раз вызывает существующий observe: ps(PID/UID/NAME), затем own-package `/proc/thatPID/stat`, phase identity. Сохраняются существующие `live-android-identity.json` и отдельные argv/intent/reservation/stdout/stderr/result. Старые schema/UID/starttime/clock проверки не ослабляются. Ни approval, ни другой instrumentation prepare не вызывает.

Назначенный независимый reviewer читает actual полный PREPARING/history, identity result, две успешные raw identity команды и привязки исходного packet. Проверяет PID/UID/NAME/starttime из raw, owner UID, exact scoped argv, rc0/пустой stderr, observation в original interval и отсутствие generation до approval. Выдаёт immutable exclusive+file/parent-fsync `identity-independent-review.json`. Closed9 keys: `schema_version=1`, непустой `reviewer`, `decision="ACCEPTED_PREPARING_IDENTITY"`, `run_id`, `candidate_sha`, `packet_sha256`, `preparing_sha256`, `identity_sha256`, `identity_commands_sha256`. `candidate_sha` — Git SHA lowercase40hex; `*_sha256` — lowercase64hex. Числа/строки имеют те же строгие типы; чужие поля запрещены.

Последний digest — SHA256 ASCII `json.dumps(rows, sort_keys=True, separators=(",", ":"))`. Две rows по journal index для phase identity: `index` и SHA256 actual файлов `reservation.json`, `intent.json`, `stdout.raw`, `stderr.raw`, `result.json` с ключами `reservation_sha256`, `intent_sha256`, `stdout_sha256`, `stderr_sha256`, `result_sha256`. Reviewer не публикует approval. Поле reviewer не доказывает личность: ROOT отдельно проверяет действительную независимость перед grant, как ранее.

### Grant и publication

Closed OP_FIELDS добавляет **только** `identity_sha256`, `identity_review_sha256`. Пути фиксированы внутри existing work; произвольных новых paths нет. Все прежние root/externally trusted operation SHA, actual PREPARING SHA, fresh owner/capability/packet/wrapper bindings и max_operations1 сохраняются. ROOT создаёт отдельный operation grant только после независимого принятия exact evidence.

`publish_once` signature прежний. После прежних packet/operation/PREPARING checks он сохраняет прежний exclusive consumed marker **в прежней точке**, до новой identity verification и remote effects. Поэтому отказ/UNKNOWN после consume остаётся consumed. Повторный owner/grant/потерянный результат не даёт retry.

Прямой observe из publisher удаляется. Вместо него pure host validation проверяет prepare intent, ровно2 successful identity reservations, identity/review hashes и closed schemas, accepted decision, все run/candidate/packet/PREPARING bindings, regenerated raw-command digest и original interval/deadline. Missing/mutated/foreign/partial evidence отказывает до remote. Review не заменяет проверки исходных raw/pin bindings. Snapshot — наблюдение **до review**, не live identity на момент publish; нового максимального возраста нет. Нельзя выдавать hostPID, stale cached observation или отсутствие процесса за физическую очистку.

Затем выполняются неизменные source/capability checks и guarded approval:28 live-pin observations +18 remote actions =46. Новая проверка не заменяет ни одну. Новый digest не публикуется автоматически.

### Лимиты и ошибки

15+1+2+46+132+18+24=238≤256, protected46/24,44 offsets anchored actualL, original t0+1200, skip missed slots и прежние command timeouts сохраняются. Review расходует original time; expiry/clock error/IO/unknown → отказ/UNKNOWN без продления, kill, повторного launch или repair. Host metadata не увеличивает device command count. Нет обещания timePASS.

Q01→Q07, ≤1attempt/case,≤7generation, те же prompts/model/sampler/native/output bounds/provider/domain и thresholds structural7/7,useful5/5,abstention2/2,critical0 неизменны. Старый semantic FAIL, consumed H2 и hardwareOPEN сохраняются.

## Критерии приёмки

- IP-01. Fake full PREPARING → prepare → отдельное peer принятие → новый grant → publish: identity ровно2 до review, publisher46 после grant, total≤238/256, original1200; evidence — raw order/phase ledger/identity/digests, без actual device/model.
- IP-02. Два preparer/replay/partial/UNKNOWN/save failure: один exclusive winner, отсутствие повторных reads/refund/publication; evidence — конечные fake interleavings и неизменные consumed/raw records.
- IP-03. Missing/foreign/mutated prepare/identity/review/raw/schema/hash/binding, wrong phase/count или expired original envelope:0 remote publication; valid consumed grant остаётся consumed после новой verification. Evidence — finite negative tests; прежние source/capability/owner/inode/46 checks сохранены.
- IP-04. Diff/source audit и прежний finite full collector scenario подтверждают неизменность всех caps/7cases/oracles/final24 и отсутствие ложной freshness/quality/physical-release claim. Проверки S/P и exact candidate независимы от автора.

## Независимая проверка и откат

Отдельный P и независимое exact S/P принятие предшествуют source grant; synthetic tests не разрешают actual H2. После кода repin publisher/packet/operation wrapper, fresh operational review и exact integrated CI. Остальные pins сохраняются лишь при byte equality. Откат отключает новый путь и оставляет publication заблокированным; старый combined path не обход для порядка ревью. Intent/journal/raw/consumed данные не удалять. Неизвестный исход требует отдельной согласованной reconciliation, не автоматического retry.
