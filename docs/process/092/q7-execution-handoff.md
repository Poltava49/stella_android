# #92 Q7: additive exact-assembly execution handoff

## Статус и неизменные входы

**DOC_ONLY; не code/download/build/run grant.** Writer unified89_writer прочитал
AGENTS, technical-writer INSTRUCTIONS/TOOLS и исходные S/P с supplement.
База передачи: `7eb78b8b202227a9756ab80f4237b283d3b29c3c`.
Этот документ фиксирует additive Q7 scope, не меняет oracle/limits/старые grants.

| Принятый Q7 content input | SHA-256 точных bytes |
| --- | --- |
| [Protocol v1.1](q7-execution.md) | `7fd1eaf6c6ef7826280d856712e1738636105408b4440dbbad57f424a6ff3fc3` |
| [Closed inputs](q7-inputs.json) | `57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39` |
| [Independent plan v1.1](q7-test-plan.md) | `40bcdb63e14d223eaa1379fd7498187299a4fabfafa6e05f1e8377ca50de532d` |

Content acceptance не формальная запись и не выполненный Q7. Исходные S92v1.1
SHA `ed0ca81b8ba8b0b7907756ee3209ce3ad127b62787eadbfb395865428ece4571`
и P92v1.1 SHA `d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd`
остаются обязательны. Supplemental S/P bytes `9065b841…3bcc4` / `f4477f3a…351d2a`
не меняются; полные pins и предыдущая история — в
[seam handoff](final-delivery-seam-handoff.md).

## История разрешений без редатирования

| Прежний цикл | Docs assembly / first implementation |
| --- | --- |
| Original S/P grant | `4549126a75476dc15878b8562f90188b926f5409` / `2e41e6bc788c5e8b38b5f61236d81962f653b77c` |
| Final receiver seam grant | `de7f3a5578ab0beaa11526ec72670c5d9a62a2a4` / `ddfab2f7bdda054e884b9a0908a384c168f39cf4` |

Все прежние grants/journal/negative evidence сохраняются. Original 8 AC и все31
formal cases сохраняются дословно. Q7 исполняет существующую обязательную часть
AC-07, не заменяет P01..P15/P03a/F8 и не создаёт новый acceptance oracle.
`first_implementation_sha` НОВОГО Q7 цикла означает будущий первый **DEPENDENT
Q7 harness** commit после соответствующего exact assembly review/ROOT grant;
это не новая дата первой реализации core/UI/seam и не отмена прежних разрешений.
Сам handoff commit не означает acceptance последующего candidate или Q7 PASS.

## Минимальный scope и раздельные разрешения ROOT

Только явно вызываемый test-only Android Instrumentation component, не JUnit,
не auto-discovery/conditional skip и не production entry. Component/class/manifest
исключены из release APK; default JUnit inventory неизменен. Default NativeEngine,
production LocalModelStore/coordinator/promptBuilder и реально выданный current
source lease обязательны; fake fixed search только для закреплённых synthetic inputs.
Host CLI не заменяет Android gate; нет новых моделей/provider/deps/native API,
admission bypass/изменения guards/parser repair. Детали — exact protocol/plan выше.

ROOT отдельно разрешает harness code, download при необходимости, build и finite
run; ни content acceptance, ни этот handoff не выдаёт эти разрешения автоматически.
Run — максимум один invocation/семь cases в Q01..Q07 порядке/один attempt на case,
outer максимум20минут включая setup/collection; отдельные256tokens/120s/cap4096 и
sampling20/0.8/0.7/42 не меняются. Actual model/source/APK/native/device/все7 question
и wrapped-prompt pins проверяются до generation; сейчас execution pins PENDING.
Safe physically settled failures сохраняются и не отменяют оставшиеся fixed cases;
unsafe infra/quarantine/hang/unconfirmed cleanup останавливают remaining NOT_RUN.
Exclusive marker/checkpoints/no resume/retry, closed run.json и cleanup barriers
используются строго по protocol; никакого нового budget/условия этот handoff не вводит.

Independent tester/reviewer оценивают каждый claim отдельно от structural результата.
Неизменный gate7 structural/5 useful/0 critical, Q04/Q05 abstain; первые outputs/errors
сохраняются. Q7 NOT_RUN; hardware/live/full MVP и прочие открытые обязательства не
закрываются документом. Откат — обычный revert slice без удаления данных/доказательств.
