# #92: source-history handoff до dependent receiver seam

## Статус и область

**DOC_ONLY; не developer/runtime/eval grant.** Writer `unified89_writer` прочитал
AGENTS.md, technical-writer INSTRUCTIONS/TOOLS. База этого handoff:
`4d002a291aeb4481306c59c88a369c251cbf49cb`. Это история и gate передачи,
не изменение исходных S/P, supplemental контракта или старых разрешений.

## Неизменные документы и прежняя реализация

| Вход | Exact pin |
| --- | --- |
| [S92v1.1](../../specs/092-grounded-search-summary.md) | SHA-256 `ed0ca81b8ba8b0b7907756ee3209ce3ad127b62787eadbfb395865428ece4571` |
| [P92v1.1](test-plan.md) | SHA-256 `d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd` |
| Original docs assembly | `4549126a75476dc15878b8562f90188b926f5409`; original precode accepted |
| Original first implementation | `2e41e6bc788c5e8b38b5f61236d81962f653b77c`; прежний grant/journal сохраняются |
| [Supplement S](final-delivery-seam.md) | author commit `0ae8fdc41f9af14c17ecea7fa3dbd75eaaa577f2`; SHA-256 `9065b841fc74f0f077c713406e08e8e69858f3e13868b211ade47eaa7583bcc4` |
| [Supplement P](final-delivery-seam-plan.md) | author commit `f109e83d2d9b0a107b69c1b0f176e0be2b0e53e1`; SHA-256 `f4477f3a04159e8f9a8c0bd1dec858bd3223bb357d355e23b4b015818e351d2a` |

Supplement S/P accepted **content**, не formal reauthorization. История A/B/C
по прежнему grant не переписывается: C source
`610bbd3fb81d5a80b0108f129e7a7f9e2d18805e`, затем fix
`af7865b61e7ec0329017180a8d2cbbf2ae601fab`, incorporated в базе `4d002a2`.
C negative R92C01/R92C02 и compiler FAIL исторического
`797e464786cb283dbb40314aeee61d3a72e31c8b` сохраняются как отказы,
не как успешные runtime evidence и не задним числом под новым seam grant.

## Точный RED и незавершённые проверки

RED candidate `30d9bbd28929198d80e64612af138cce2bdfe430` использует old production
610bbd3 и safe test revision `9fb18170297e1e5e3366dbe21d3640738ecd1741`.
CENTRAL `92-ui-red-30d9bbd2.json` и соответствующий `.log` сохраняют actual failure:
`queuedOldFinalAndProgressCannotDestroyFreshReview`, assertSame fresh Generate
button / actual null, `WebSearchSummaryUiAuthorTest.kt:230`; 1 test / 1 failure.
Log SHA-256 `a60cbad6970ea1eb00783b4155e5b77a9c5bf0bc6fcdca0f6a928593fa1ee150`.
Это настоящий RED, не compiler failure и не доказательство GREEN.
По передаче ROOT на момент задания GREEN exact `4d002a2` **IN_PROGRESS**:
здесь нет заявления PASS/принятия. Voice-journey author test независимо идёт
под старым S/P grant; это не реализация нового receiver seam.

## Gate нового ограниченного цикла — выполняет ROOT

1. Завершить текущую QA и собрать actual docs/source assembly после cherry-picks;
   exact новый assembly SHA пока **PENDING**, его нельзя заменить базой handoff.
2. Сверить exact документы и draft projection v2: все старые 8 AC / 23 cases
   сохраняются, supplemental F8 даёт 31 case. Draft/count не formal receipt.
3. Получить strict independent review exact assembly/projection; выполнить formal
   invalidate/reprepare/authorize по действующему процессу, сохранив прежние journal,
   grants, negative proofs и original first implementation `2e41e6b`.
4. В НОВОМ цикле `first_implementation_sha` означает первый **DEPENDENT receiver
   seam** implementation commit после принятой closed assembly и нового grant.
   Он не переименовывает, не отменяет и не редатирует первую старую реализацию.

Scope нового grant — только узкий optional final receiver/posted wrapper из S,
SOURCE-only G01 wrapper exception proof и mandatory old P07 actual listener Fatal
runtime на main через captured production Runnable. Не расширять старые guards,
не менять streams/progress/native; exact S/P регулируют детали и ошибки.
Этот handoff не выдаёт build/run/eval budget. Q7/hardware/live остаются OPEN;
финальные exact candidate CI/review и старые обязательства не заменены документом.
Откат — обычный revert соответствующего slice без reset/удаления доказательств.
