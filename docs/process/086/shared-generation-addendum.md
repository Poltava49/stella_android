# #86 R86-S01: общий admission slot поколений — addendum v1

**DRAFT_FOR_INDEPENDENT_PRECODE_REVIEW / NOT ACCEPTED / NO FIX GRANT.**
Technical writer summary92_ui_developer; архитектурный выбор ROOT. База:
`a65a2777a5e7c696ee107a4faedb4efacc7f535b`.
Этот документ дополняет узкую границу replacementForTests; полный S86 и его
восемь AC не переписываются. Зависимое исправление ждёт принятия exact addendum
и отдельного плана, затем применимого формального изменения версии. Независимая
app-работа в рамках уже принятого S86 остаётся разрешённой своим прежним grant.

## Основания и сохранение истории

Принятый bundle: `6e228158dc99317987c26abae59a05a7a4f53a4c`:

- [S86 v2](../../specs/086-shared-runtime-admission.md), SHA-256
  `5116c2a65c5cb2517d17d238178f03d576c666f63d3017118ae0063a460ff989`.
- [P86 v2.1](retained-attempt-test-plan.md), SHA-256
  `7e950616b3b0cdd90aa986cc3350832b1ddd9c99e2c42cbd56bd19416c8894a9`.
- Решение `86-6e228158-reviewer-precode-final.json` в CENTRAL: принятие прежнего
  контракта, а не этого addendum. Canonical spec `c21d1ed0b4a2aee9b79f206eafc50aa4c9711e161c66ec60f401a2cd19fcaa96`.
- Первая реализация `e20d2f28c225b56af2e27b1206570322ec3c4a8b` сохраняется.
- R86-S01: `86-a65a2777-reviewer-core-allocator-source.json`, SHA-256
  `7374a73d493fab5b2cc05f6b19a86b497533e3afc07e19287225461094442d43`.

Доказанный source counterexample: resetForTests проверяет old.kind под одним
monitor, cached old.acquire берёт authority monitor; acquire между проверкой и
присваиванием нового gate позволяет два active grants в независимых gates.
Нельзя исправлять это новым requires caller quiescence, retirement старого clear
facade, глобальным reset/quarantine или уничтожением уже выданного ресурса.
Исходный отказ и последующий RED должны сохраняться, не оформляться задним числом
как покрытые старым принятием. Native/ASR budget и прежние first failures неизменны.

## Цель и точный API

Добавляется один публичный core метод:
`InferenceOwnership.replacementForTests(): InferenceOwnership?`.
Имя не делает его production recovery: единственный допустимый app caller —
существующий instrumentation hook InferenceRuntime.resetForTests.
Другие сигнатуры, kinds и constructor defaults S86 не меняются.

InferenceOwnership становится facade с private immutable identity, собственной
legacy-local quarantine и ссылкой на private admission slot. Default constructor
каждый раз создаёт **независимый** slot, даже при той же переданной authority.
Только replacementForTests делит существующий slot; slot не публикуется через API,
не извлекается по owner/lease и не копирует физические ресурсы.

Slot содержит active lease, issuer facade identity, operation attempt и текущую
lease→PublicationReceipt association. Все операции семейства facades и authority
используют один authority monitor. Factory выполняет проверку и создание facade
в этом critical section; никакие callback/clock/I/O/native/join под ним не допустимы.

| Условие в точке factory | Возврат / изменение |
| --- | --- |
| В shared slot любого facade есть active lease или operation attempt. | null; никаких мутаций, новый facade не публикуется. |
| Slot не содержит active lease/attempt. | Новый facade, та же authority и тот же private slot; его local quarantine=false. Старые facades и slot не изменяются. |
| Slot пуст, global REQUESTED/COMMITTED. | Допускается новый facade по той же строке; global phase/first reason неизменны, его acquire/canExecute/beginUse/publication по-прежнему DENIED. |
| Allocation нового facade завершилась OutOfMemoryError. | Ошибка распространяется без изменения slot/authority/local state/Runtime reference; не выдавать null как ложный busy и не скрывать Fatal. |

Factory не сбрасывает quarantine старого facade, не вызывает cleanup/release и
не отзывает PublicationReceipt. Повторные factory при пустом slot могут вернуть
разные facades, разделяющие один slot; admission у них всё равно взаимоисключающий.
После successful factory нет обещания, что slot останется пустым до Runtime assignment.

## Линеаризация replacement и cached acquire

Acquire под authority monitor проверяет shared active lease/attempt, local quarantine
именно вызывающего facade и global CLEAR. Успех фиксирует новый lease и issuer
вызывающего facade в **общем** slot. Ни retired/generation-current флага, ни проверки
«facade совпадает с текущим InferenceRuntime.ownership» не добавляется.

| Расписание | Разрешённый исход |
| --- | --- |
| Cached old acquire первым; factory после. | Old получает lease, factory null, Runtime reference остаётся прежней. |
| Factory на пустом slot; old acquire до Runtime assignment. | Old может получить lease. Присвоенный new facade уже видит shared busy; его acquire null. |
| Factory; Runtime assignment; old/new acquire конкурируют. | Побеждает ровно один. Старый clear cached facade не запрещается только из-за замены Runtime reference. |
| Old владелец подтверждённо complete; затем new acquire. | New может получить lease; foreign old.complete(newLease) не освобождает его. |
| Старый facade local-quarantined, slot пуст; factory. | Новый facade local-clear; старый навсегда local-quarantined. Новому доступ разрешает только прежний global CLEAR. |

Runtime hook сначала вызывает factory своего текущего facade. null означает отказ
замены: прежний hook check/refusal сообщает generic test setup failure, без overwrite
текущего source/gate, forced release, повторной попытки или нового ресурса. При успехе
он присваивает именно returned facade. OOM до присваивания оставляет старую ссылку.
Сам Runtime assignment не очищает slot. Hook serializes собственные параллельные
вызовы прежним monitor; cached acquire использует authority monitor и не нуждается
в Runtime monitor. Нового ребра leaf→Runtime/coordinator не возникает.

## Identity, snapshots и cleanup

Все операции проверки/использования lease сопоставляют **обе** identities:
active lease по reference и issuer facade по reference. Одного знания lease object
недостаточно для действий через чужой facade. Slot attempt также связан с issuer;
foreign/replayed finishUse не снимает его и возвращает прежний IGNORED.

| Вызов через facade, не являющийся issuer активного grant/attempt | Результат |
| --- | --- |
| complete(lease,true/false) | false, без смены active/local/global/attempt/receipt. |
| canExecute(lease) | false. |
| beginUse(lease), publication(lease) | null. |
| finishUse(attempt) | IGNORED. |

Для собственного issuer все прежние exact S86 таблицы CURRENT/REVOKED/IGNORED,
complete true/false при pending/no pending, local quarantine и cleanup barriers
сохраняются. Complete(false) не становится автоматически process quarantine.
Factory не разрешена до фактического удаления active lease и operation attempt;
unknown/late cleanup не объявляется settled ради замены facade.

Каждый facade snapshot отражает active kind общего slot, даже когда issuer другой.
Snapshot.quarantined = OR(собственная local quarantine, global phase!=CLEAR).
Поэтому старый quarantined facade видит busy kind новой работы, но не её authority;
новый local-clear facade видит shared busy и не выдаёт второй lease. Lease/attempt
не мигрируют к new facade; cleanup остаётся доступен только исходному issuer.

Retained PublicationReceipt не является resource occupancy и после подтверждённого
release остаётся независимой publication identity по S86/P92. Slot association может
сбрасываться при следующем собственном acquire, но уже выданная receipt не revoke-ится
factory/new facade и не получает новый payload permission. Receipt уже удерживается
своим coordinator, не извлекается чужим facade из slot. Старый held A final и новый
B resource сохраняют P92/P05-P07: resource busy не продлевается до listener ack;
matched pending cancel/redacted Finished/глобальные REQUESTED/COMMITTED остаются
по принятому R86-03. PublicationReceipt не делает factory busy сама по себе.

## Узкие критерии дополнения и независимый план

Исходные восемь AC86, old oracles, #31 и accepted S92/P92 неизменны. Следующие
доказательства уточняют AC02/03/04/06/07, но не заменяют исходную приёмку:

- GS01. Controlled RED старого reset: cached old acquire между check и assignment
  показывает двойное владение; после fix тот же сценарий допускает только один
  active lease. Сохранить первый RED и exact unchanged assertions.
- GS02. Обе factory/assignment границы из таблицы, old/new clear facade acquire в
  обоих порядках; default constructors с общей authority остаются независимыми.
- GS03. Pending attempt/active lease любого issuer → factory null/no mutation;
  foreign lease/attempt и replay не complete/finish/issue чужую публикацию.
- GS04. Legacy local false→settled→factory возвращает clear facade, old sticky;
  concurrent own cleanup, pending false/finish и snapshots сохраняют старые таблицы.
- GS05. Global REQUESTED/COMMITTED, cached/new facade и MAX first reason не reset;
  factory allocation OOM по source proof либо принятому test-only allocation seam
  без новых production hooks: нет мутации при отказе. Конкретный способ независимого
  доказательства выбирается и принимается в плане до зависимого кода.
- GS06. Retained A receipt после physical release/new facade/B acquire сохраняет
  P92/P05; private payload/mandatory redacted terminal и Fatal/primary unchanged.
- GS07. Source audit: factory caller только existing instrumentation hook; refusal
  не overwrite, production reset/retirement/нового caller requires/двух slots в
  одном family нет. Полный regression inventory и формальные gates остаются отдельными.

До independent exact S/P addendum content review и формального version binding
зависимый generation-slot fix закрыт. ROOT определяет актуальный #31 переход:
не переписывать first implementation e20/history или журналы #92 и не расширять
старый grant задним числом. Отдельная app работа по старому принятому S86 этим
addendum не отменяется. Автор не принимает документ; фактические runtime результаты
здесь отсутствуют. Откат документа — revert; будущий fix rollback требует сохранить
активных issuer/cleanup и не создавать конкурирующие resource slots.
