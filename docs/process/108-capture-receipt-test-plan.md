# #108: независимый план capture receipt — P0.1

DRAFT / NOT ACCEPTED / NOT_RUN. Tester `mvp_scenario_acceptance`; writer
`stream99_process`; архитектор ROOT; независимый reviewer назначается ROOT.
Точный S: `docs/specs/108-capture-receipt-addendum.md`, commit
`ee5761cf7946334dfa86582c7db7f33790e10342`, SHA-256
`1f8426ba26eea51dc3b60e97fdf0b54a4f76f62b6311f24098952ad2d703434d`.
Прочитаны AGENTS/tester INSTRUCTIONS/TOOLS и actual DictationSession lifecycle.
Это только узкое дополнение: исходные S877/P8b28/APIef3, 7AC/21 families,
сроки, domain и legacy assertions остаются неизменными. Source/runtime grant NONE.

## Конечная проверка четырёх AC

Варианты в строке — закрытый список, без Cartesian expansion. Каждый получает
отдельный case suffix до запуска. Fake clock/scheduler/capture/FFI используются
только через официальные ports; session/gate/lease/publication/supervisor и
coordinator composition настоящие. Нет private mutation, replacement coordinator,
нового owner/authority, reset либо type/String→cleanupKnown shortcut.

| AC | Закрытые cases | Независимый oracle |
| --- | --- | --- |
| CR-01 | R01: successful MANUAL release; successful LIMIT release с samples после capture20000. R02: wrong token; cleanup=false; empty capture; terminal ROUTE_TIMEOUT; duplicate release. R03: `CapturedPcm(returned.bytes, returned.byteCount)`; новый объект с copied equal bytes; exact PCM другой session. | Только actual returned object совпадает со своей session. R03 обязан отказать и не заменить прежний receipt, несмотря на data-class equality/тот же backing array. Негатив R02 не создаёт/не подменяет receipt. Query до transfer=false. LIMIT остаётся прежним valid capture domain: это не failed timeout; новый release timeout не вводится. |
| CR-01 | R04: повтор query в DECODING до/на/после stored decode deadline без tick; clock counter, затем clock throw. | Query не вызывает clock/tick, не renew phase/deadline и не создаёт эффекты. Отдельный existing tick/terminal transition удаляет receipt; query сам не превращает elapsed time в transition. Foreign query также inert. |
| CR-02 | R05: foreign drop; exact drop; repeated drop. R06: complete/cancel/fail; exception в own coordinator decode/finally. | Foreign=false, own reference сохранён; exact=true, затем query=false/repeat=false. Whole transferred PCM contents неизменны после drop/terminal session transition до прежнего decoder-owner wipe. Drop не меняет phase/deadline или gate/admission, не возвращает ownership. Coordinator finally drop проверяется на реальном exception path; тест finally wipes только свой переданный PCM. |
| CR-02 | R07: bounded-retention source/snapshot audit. | Только private nullable CapturedPcm reference; нет buffer copy/content cache, raw snapshot/log/публичного receipt constructor/setter. Source audit дополняет query tests: отсутствие retained reference нельзя доказывать reflection или отсутствием busy. |
| CR-03 | R08: новый overload nullable-owner + exact receipt; прежний decode caller через прежнюю официальную fixture composition. R09: same-valued foreign PCM; foreign session; non-null owner receipt без ACK; wrong-owner ACK; actual own sessionref+owner ACK. R10: Stop после pending/register до retain/dispatch; Stop после dispatch до actual beginUse/enter. | Positive проходит тот же binding→register→returned registration retain→one Runnable→returned actual beginUse→enter; один decoder invocation, не второй gate/use. Exact nullable-owner receipt допустим без fabricated Android owner. Production owner additionally требует свой ledger ACK; negative nativeCalls0, чужой owner неизменён. Stop снимает publication до эффекта; queued job делает только own finally/wipe/drop/settlement. History из official control/worker/factory ports + source identity callgraph; no map setters. |
| CR-04 | R11: source-audited exact resource-free legacy lambda через actual observed factory/invocation; resourceful fixture через actual operation port. R12: returned text при native UNKNOWN; capture-known/native-unknown. | В R11 сохраняются прежние latch/busy/cancel/text/whole-PCM-wipe assertions и semantic IDs. Для literal/latch/PCM-read/cancellation-only lambda source audit доказывает отсутствие acquisition/hidden delegate; marker type не доказательство. R12 не выдаёт known completion/драфт: shared REQUESTED прежде complete/new use, затем sticky quarantine. Factory не подменяет native ledger на Noop/true; production default actual observed TinyASR. |

Уточнение final S ee5761 применяется к тем же R06/R08/R10/R12, без новых cases:
actual exact-session + exact-PCM proof фиксируется до decode/terminal changes и
хранится operation как Boolean+identities до worker finally. Later terminal/drop
session receipt не превращает этот исторический capture факт в UNKNOWN, не стирает
transferred bytes и не даёт native cleanup/publication authority. Проверка late
cleanup отделяет сохранённый capture proof от native/outer uncertainty.

## Область и evidence

Часть R01…R06 — pure core lifecycle на официальных query/drop methods. R08…R12
требуют actual ROOT coordinator integration на exact SHA и принятый supervisor:
пока её нет, BLOCKED, не fake fixture algorithm. Наблюдаемые official ports/API
должны быть frozen до source grant; отсутствие нужного history signal возвращается
ROOT как конкретный prerequisite, а не исправляется private hook.

Каждый handed-off PCM имеет одного test decoder owner; samples и transferred
backing array стираются в finally. Проверка сохранности до wipe выполняется в
памяти, без PCM файлов/логов. Для drop/terminal cases фиксируются actual reference,
read counters, phase/deadline и gate/publication before/after. Expected properties
получены из S/public lifecycle, не из private field read или самоотчёта.

Нужны exact S/P/source/test SHA, immutable ordered history и первый raw failure.
Source review/diff-check не равны compile/runtime. Никаких Gradle/JNI/model/ADB/
network runs этим документом не разрешено. Original108 P06 actual Android scheduler,
native failure/physical cleanup и ASUS остаются отдельно OPEN; прежние FAIL/UNKNOWN
и consumed budgets не переписываются. После accepted source ROOT отдельно назначает
finite checks; отсутствие доказательства не превращается в PASS.
