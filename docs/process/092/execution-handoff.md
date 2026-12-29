# #92: передача принятого контракта к исполнению

## Статус и неизменные входы

**PENDING_ACCEPTED78MAIN; code/eval grant false.** Это checklist передачи, не новая
спецификация и не блокер работы78. Writer unified89_writer прочитал AGENTS и
technical-writer INSTRUCTIONS/TOOLS. База документа:
`2d68bb97c57e86c3509166950c19eddd137e8d1d`.
Content receipt `92-S11-P11-content-precode-review.json`, SHA-256
`7599ef09aeabafc5a2517edc354bfd76527d21f8d5f89c0c317e6cfda6b878e9`:
содержание принято; реализация **AC-01…08 OPEN/NOT_RUN**, продукт не готов.

| Принятый вход | SHA-256 точных bytes |
| --- | --- |
| [S92v1.1](../../specs/092-grounded-search-summary.md) | `ed0ca81b8ba8b0b7907756ee3209ce3ad127b62787eadbfb395865428ece4571` |
| [P92v1.1](test-plan.md) | `d513bc17ce170e239d4a9b183d261d39e60acec7df02c1639a064f0ba6d981dd` |
| [Proposal0.2](runtime-contract-proposal.md) | `377011977f8473954249e8d03c206794e635505af7cfd6f54dadae26755c4809` |

По передаче ROOT: main ещё eee7425, PR91 draft3d, ownCI52528220782 in_progress.
Это не новая проверка API, не CI SUCCESS и не факт merge78/main proof.
Устаревшие исторические P0.1 references внутри S не разрешают старый план:
исполнение использует ровно принятый комплект S1.1/P1.1/proposal0.2 из таблицы.

## Gate до developer grant — выполняет ROOT

- Подтвердить accepted78 exact candidate, фактический merge SHA и tree/ancestry;
  дождаться собственного main CI/raw/PNG/release proof, сохранить первичные отказы.
- Зафиксировать новый полный execution base92; перенести точные принятые content
  docs в отдельные worktrees, повторно сверить все hashes. Ни C15, ни этот docs-base
  не подменяют accepted78main. Расхождение bytes/interface возвращает S/P на review.
- Назначить architect/integrator, отдельных developer A/B/C, independent tester и
  reviewer; закрепить file ownership/controlled seams и exact role handoffs.
- Создать formal bundle/stages процесса с доверенными receipts и новым base;
  проверить precode conditions и отдельно выдать узкий developer grant.
  До завершения gate нет code/eval, production/native/runtime действий92.

## Независимые worktrees и acceptance handoff

| Пакет | File area / точный scope | Зависимость и следующий получатель |
| --- | --- | --- |
| A core | Новые core WebSearchSummaryPolicy/types/prompt/parser/spoken formatter + авторские boundary tests. Closed enums, exact priorities/caps/serialization только S1.1/P1.1. | После grant независим от runtime. Exact API/types и author evidence → B/C + independent tester P01…P15. |
| B runtime | LocalLlmCoordinator и новые controlled tests; per-owner last accepted job/final ticket/events/withdrawal/private owned bytes+String/cleanup. Существующие streaming guards/admission сохраняются; per-owner last accepted job metadata обновляются для ВСЕХ Job types; global-lastJob не используется для settled summary delivery. | Может проектно работать параллельно A по pinned interfaces; сборка B зависит от принятых A types. Worker pure lease checks, без Views/coordinator calls/чужих cancel. → independent tester/reviewer. |
| C UI/source | WebSearchPanel set-capture, новый WebSearchSummaryBinding/UI/strings и scoped callbacks. Whole-Results собственный anchor lease, sourceUri/current generation и новый49 consent. | Только после A+B. Сохраняет Memory/Question/manual/literal49/78 поведение и старые guards; common resources только C. → сквозной independent QA. |

Нельзя смешивать indexes/URL equality с authority, глобальный State.status с
собственным final, early cancellation с settled release или expose mutable buffer.
Никаких новых моделей/provider/deps/page-fetch/cloud/tools/живой сети/сборов оплаты.
Старые 49 consent/Stop/cleanup/revocation и atomic admission не ослабляются.

## Проверки и отдельный Q7 gate

Independent tester применяет P01…P15 ко всем восьми AC и exact candidate, не принимает
свою product реализацию. Author tests не заменяют независимые проверки. После
изменения SHA доказательства обновляются; full exact local/ownCI/raw XML/PNG/release
и независимое review того же SHA обязательны до разрешённого merge/main proof.
Не засчитывать historical/targeted green как целый candidate PASS.

Q01…Q07 — **отдельный finite grant**: ровно семь fixtures в фиксированном порядке,
по одному output, pinned model/native/prompt/device/ABI/sampling. Все7 structurally
accepted, пять answerable useful, critical errors0, conflict/insufficient abstain.
Без best-of/авторемонта/retry-until-PASS; первый failure сохраняется. Этот handoff
не даёт eval budget и не переиспользует exhausted ASR59/79 native budget.

## Роли, функции и завершение

Каждый исполнитель читает свои реальные [INSTRUCTIONS/TOOLS](../../../agents/README.md)
из agents/developer, agents/tester, agents/reviewer либо agents/integrator, по
[шаблону handoff](../../../agents/templates/handoff.md). Реальные tools.process:
validate_spec, validate_test_plan, check_transition, record_evidence,
verify_candidate; инструкции/API в [usage](../033/usage.md). Это не новый MCP и
не обход provider/доверенных receipts/формальных запретов.
ROOT обновляет журнал с SHA/base/grants/AC/evidence/CI/блокерами после этапа.
Content accepted не равно implementation accepted. Hardware/live/free-only/fullMVP
остаются OPEN; закрытие59 не новый software prerequisite. Откат — обычный revert,
без reset/force, удаления заметок/моделей/ключа/исторических доказательств.
