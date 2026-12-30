# P95: независимый план pure route core · v1.0

Статус: **DRAFT, до независимого принятия точных S/P код запрещён**.
Issue: [#95](https://github.com/Poltava49/stella_android/issues/95), дочерняя часть A
[#85](https://github.com/Poltava49/stella_android/issues/85).
Тестировщик: `route95_test_planner`; реализацию не пишет и не принимает свою работу.
Исходный SHA: `cac1b64112a2c44e63e1918a6c62a4d7a92277c7`.
Ветка: `test/95-route-core-plan`; отдельный worktree
`/Users/trofimchukden/Desktop/projects/samantha-95-route-core-plan-worktree`.
Запись разрешена только в этот новый документ. Primary checkout не изменяется.

Прочитаны `AGENTS.md`, `agents/tester/INSTRUCTIONS.md`, `agents/tester/TOOLS.md`,
`agents/templates/handoff.md`, `agents/templates/test-plan.md` из исходного SHA.
Нормативный вход: [S85 v1.0](../../specs/085-selected-audio-route.md), полный коммит
`cac1b64112a2c44e63e1918a6c62a4d7a92277c7`, SHA-256 точных байтов
`49a6a6a8748556c359b2e53e19c7b807abab6fdeaafafca0a7b302d4e61dd42c`.
S85 — нормативный контракт; #95 — отдельная проекция части A с AC этого плана.
Отдельный S95 не требуется; root подтвердил эту границу до кода.
Независимый ревьюер назначается root. Принятие и проверки реализации ещё OPEN.

## Область и отдельные AC части A

Эти AC проверяют только A. Они не заменяют семь родительских AC85 целиком.
Verifier не обращается к authority и не является разрешением PCM. Для любого verdict
`physicalPairing == UNKNOWN`, включая положительный. Нет Android, UI, PCM, native,
ASR, модели, I/O, callback, timer, обращения к часам или аппаратного доказательства.

| AC части A | Условие и ожидаемый результат | Независимая проверка и доказательство |
| --- | --- | --- |
| AC-95-A01 | Только выданные authority opaque owner/epoch/selection; reference identity, отзыв и snapshot immutability соблюдены | Матрица authority и snapshots ниже; source review visibility; журнал case → exact expected → actual |
| AC-95-A02 | Literal verifier даёт первое правило из 12; malformed/time fail closed; positive даёт только reported consistency | Матрица V01–V12, приоритетов и времени; точные assertions всех трёх полей verdict |
| AC-95-A03 | Production-used `nextRouteGeneration` имеет конечные границы; authority точно компонует helper без seed/wrap/reset | Конечные helper fixtures и независимый source proof присваиваний; не runtime MAX authority |
| AC-95-A04 | Ядро additive, pure, bounded; legacy surface/fixtures и аппаратные ограничения сохранены | Diff/source/API review и существующие legacy регрессии на exact candidate; ни одного hardware claim |

## Literal fixtures verifier

Все данные синтетические. `p(id,role,family)` означает три буквальных поля RoutePort,
не поиск hardware и не сравнение address/name. Каждый case создаёт новый authority A,
вызывает `o=A.openOwner()`, `e=A.enumerate(o,E)`,
`s=A.select(o,e,20,10).selection`. Отсутствие результата в setup — отказ теста.
`E.inputs=[p(20,INPUT,SCO)]`; `E.outputs=[p(10,OUTPUT,BLE_HEADSET)]`.
Выбор разных разрешённых families и разных ids намеренный и положительный.

Базовое `B`: `selection=s`, `epoch=e`, `beginMs=100`, `endMs=101`, `ports=E`,
`recording=true`, `ownConfiguration=true`, `silenced=false`,
`communicationOutput=p(10,OUTPUT,BLE_HEADSET)`, `routedInput=p(20,INPUT,SCO)`,
`configurationInput=p(20,INPUT,SCO)`, `nowMs=1099`.
Каждая строка ниже меняет только перечисленные поля B. `U=UNKNOWN`, `M=MISMATCH`,
`R=REPORTED_ROUTE_CONSISTENT`; третье поле каждого expected — `UNKNOWN`.
Actual ports в строках 8–11 намеренно не обязаны входить в E: правило 3 проверяет
присутствие selected ports; нельзя расширять его проверкой actual ports.

| Case / первое правило | Literal delta к B | Exact expected status / reason / physicalPairing |
| --- | --- | --- |
| V01 / 1 | `selection=null` | U / IDENTITY / UNKNOWN |
| V02 / 2 | `beginMs=-1` | U / TIME / UNKNOWN |
| V03 / 3 | `ports=null` | U / ENUMERATION / UNKNOWN |
| V04a / 4 | `recording=null` | U / RECORDING_UNKNOWN / UNKNOWN |
| V04b / 4 | `recording=false` | M / NOT_RECORDING / UNKNOWN |
| V05a / 5 | `ownConfiguration=null` | U / CONFIGURATION_UNKNOWN / UNKNOWN |
| V05b / 5 | `ownConfiguration=false` | M / NOT_OWN_CONFIGURATION / UNKNOWN |
| V06a / 6 | `silenced=null` | U / SILENCING_UNKNOWN / UNKNOWN |
| V06b / 6 | `silenced=true` | M / SILENCED / UNKNOWN |
| V07 / 7 | `routedInput=null` | U / ROUTE_UNKNOWN / UNKNOWN |
| V08 / 8 | `communicationOutput=p(10,INPUT,BLE_HEADSET)` | M / FORBIDDEN_PORT / UNKNOWN |
| V09 / 9 | `communicationOutput=p(11,OUTPUT,BLE_HEADSET)` | M / OUTPUT_CHANGED / UNKNOWN |
| V10 / 10 | `configurationInput=p(21,INPUT,SCO)` | M / INPUT_DISAGREEMENT / UNKNOWN |
| V11 / 11 | `routedInput=configurationInput=p(21,INPUT,SCO)` | M / INPUT_CHANGED / UNKNOWN |
| V12 / 12 | нет изменений | R / NONE / UNKNOWN |

Приоритет проверяется без кода implementation: для каждой строки 1–11 добавить
все совместимые ошибки более поздних строк, expected остаётся у первой строки.
Буквальные смежные collision fixtures: `selection=null + begin=-1 → IDENTITY`;
`begin=-1 + ports=null → TIME`; `ports=null + recording=false → ENUMERATION`;
`recording=false + ownConfiguration=false → NOT_RECORDING`;
`ownConfiguration=false + silenced=true → NOT_OWN_CONFIGURATION`;
`silenced=true + routedInput=null → SILENCED`;
`configurationInput=null + communicationOutput=p(11,INPUT,OTHER) → ROUTE_UNKNOWN`;
`communicationOutput=p(11,OUTPUT,OTHER) + routedInput=p(21,INPUT,SCO)
→ FORBIDDEN_PORT`; output11 + routed21/config22 → OUTPUT_CHANGED;
output10 + routed21/config22 → INPUT_DISAGREEMENT;
output10 + routed21/config21 → INPUT_CHANGED. Здесь output/routed/config shorthand
сохраняет family и role из B, если они не переопределены явно.

Дополнительные обязательные literal cases:

- V01: `epoch=null`; чужая epoch B; новая epoch того же owner; selection B;
  прежняя selection после повторного select. При несовпадении observation с expected
  всегда U/IDENTITY. Новый объект RoutePort с равными полями разрешён; новая opaque
  selection с теми же полями не равна прежней reference.
- V03: inputs пуст; selected input20 отсутствует; output10 отсутствует;
  selected input20 меняет family на USB_HEADSET; selected output10 меняет family;
  selected порт имеет неверную role; duplicate id в одном направлении; 129 элементов.
  Expected U/ENUMERATION; list не обрезается до первых128.
- V07: по одному null для каждого из трёх actual ports и все три null → U/ROUTE_UNKNOWN.
- V08: actual output с INPUT; каждый actual input с OUTPUT; каждый из трёх actual
  с OTHER → M/FORBIDDEN_PORT. Даже одинаковые wrong input fields дают FORBIDDEN_PORT.
- V09: output с тем же id и role, но другой разрешённой family → M/OUTPUT_CHANGED.
- V10: routed/config отличаются только разрешённой family при одинаковом id
  → M/INPUT_DISAGREEMENT. Wrong role/OTHER первыми дают FORBIDDEN_PORT.
- V11: оба actual input имеют id20, INPUT и одинаковую разрешённую USB_HEADSET
  вместо SCO → M/INPUT_CHANGED.
- V12: обе стороны SCO; обе BLE_HEADSET; обе WIRED_HEADSET; обе USB_HEADSET;
  разные разрешённые families; одинаковый id20 в INPUT и OUTPUT — R/NONE при
  точном соответствии своим selected ports. Все Int ids, включая MIN/MAX/0/-1,
  разрешены; сами по себе не дают malformed. Пустой address не вводится: поля нет.
- После `revoke(s)`, `closeOwner(o)` и выдачи новой epoch: `verify(s,B,1099)`
  по-прежнему R/NONE; отдельно `A.isCurrent(s)==false`. Повторение immutable B
  детерминировано. Нельзя превратить старый verdict в capability или читать flags.

## Время и безопасная арифметика

У V12 менять только указанное время. Таблица содержит exact expected reason;
при NONE status R, при TIME status U; physicalPairing всегда UNKNOWN.

| begin / end / now | Expected reason |
| --- | --- |
| 100 / 101 / 1099 | NONE (возраст999) |
| 100 / 101 / 1100 | NONE (возраст1000 включён) |
| 100 / 101 / 1101 | TIME (возраст1001) |
| 0 / 0 / 0 | NONE |
| -1 / 0 / 0; 0 / -1 / 0; 0 / 0 / -1 | TIME в каждом case |
| Long.MIN_VALUE / 0 / Long.MAX_VALUE | TIME до вычитания |
| 2 / 1 / 2; 0 / 2 / 1 | TIME в каждом case |
| MAX / MAX / MAX | NONE |
| MAX-1000 / MAX / MAX | NONE |
| MAX-1001 / MAX / MAX | TIME |
| 0 / MAX / MAX | TIME, без overflow |

MAX здесь `Long.MAX_VALUE`. Source review подтверждает проверку знака и порядка
до `now-begin`, без `begin+1000` с overflow, abs и переполненного вычитания.
Future begin/end, negative now и неверный порядок не могут достигнуть success.
Внешние часы, sleeps и elapsed runtime для этих проверок не нужны.

## Snapshots, bounds и формы данных

- Конструктор E копирует два отдельных caller mutable lists. После создания очистить,
  заменить и дополнить исходные lists: E и verdict не изменяются. Изменения caller
  не меняют authority enumeration. Не сохраняются исходные List references.
- Mutation попытки через Kotlin mutable cast, Java List add/set/remove/clear и iterator
  remove не изменяют E; не предписывается исключение при самом cast, immutable содержимое
  обязательно. Свойства read-only, wrappers unmodifiable; RoutePort immutable/final.
- Для inputs и outputs отдельно проверить размеры 0,1,128,129. E0 валидна, но select
  нужного отсутствующего id → PORT_UNAVAILABLE; verifier со старым s → ENUMERATION.
  E128: id20 плюс127 уникальных INPUT, id10 плюс127 уникальных OUTPUT → Selected и
  R/NONE. E129 с selected первым и последним → INVALID_ENUMERATION и ENUMERATION.
- Duplicate ids в INPUT и отдельно OUTPUT (равная либо другая family) делают enumeration
  invalid. Cross-direction id equality разрешена. Wrong role в каждом списке invalid.
  OTHER в невыбранном порте разрешён; selected OTHER → UNSUPPORTED_PORT.
- При равных наборе/полях, другом порядке lists verifier остаётся R/NONE. Вызов
  enumerate даже с полностью тем же E выдаёт новую epoch и отзывает s.
- Caller List, бросающий при size/get/iterator/copy, приводит к ошибке конструктора;
  прежняя authority остаётся current. Ошибка не превращается в valid empty snapshot.
  Никакие caller List методы не исполняются под authority leaf monitor: source proof,
  при необходимости инструментированный List с наблюдением monitor в независимом тесте.
  Конкурентная мутация caller во время copy не имеет deterministic content oracle.

## Матрица authority

Проверки используют только public выдачу объектов; ни private factory, ни reflection,
ни serialization, ни test seed. A и B — разные authority. Наблюдается current через
isCurrent(s), возвращённые references, reason и generation; не private state.

| Case | Действия | Exact expected |
| --- | --- | --- |
| A01 | A.openOwner дважды, после первого создать e/s | второй owner свежий; первый o/e/s stale; isCurrent(s)=false |
| A02 | enumerate с foreign B owner либо закрытым A owner | null; current A selection не меняется |
| A03 | enumerate текущего o с прежним E, invalid E, пустым E | каждый раз свежая epoch; прежняя selection false; invalid E даёт epoch |
| A04 | select с foreign/старым owner и одновременно stale epoch/invalid E/нет ids | Rejected(STALE_OWNER); текущая чужому вызову selection остаётся true |
| A05 | current o + old/foreign epoch, invalid enumeration/нет ids | Rejected(STALE_EPOCH); current selection true |
| A06 | current o/e при duplicate/129/wrong role E и отсутствующих ids | Rejected(INVALID_ENUMERATION) |
| A07 | valid E с отсутствующим input20 либо output10 | Rejected(PORT_UNAVAILABLE) |
| A08 | valid E, выбран OTHER и одновременно отсутствует другой id | Rejected(PORT_UNAVAILABLE), раньше UNSUPPORTED_PORT |
| A09 | оба ids найдены, любой selected family OTHER | Rejected(UNSUPPORTED_PORT) |
| A10 | повторить select тех же ids в current e | свежая reference, generation+1; предыдущая s false; новая true |
| A11 | revoke(current s) дважды; revoke foreign/stale s | true только первый current; затем false; foreign/stale inert |
| A12 | closeOwner(current o) дважды; close foreign/старого o | true только первый current; epoch/s отозваны; прочие false/inert |
| A13 | select после revoke при прежних живых o/e | Selected со следующим generation; revoke не закрывает owner/epoch |
| A14 | stale select/revoke/close после нового owner и epoch | current selection новой цепочки остаётся true; replay не оживляет старую |
| A15 | две authority с одинаковыми ids/generation | selections не взаимозаменяемы; isCurrent foreign=false, revoke foreign=false |

Любой отказ select с текущими o/e отзывает прежнюю selection; stale/foreign отказ
её сохраняет. Чтобы проверить это при отсутствующем/OTHER id без новой enumerate,
исходная valid E содержит одновременно input20(SCO), input21(OTHER), output10;
создать s20/10, затем select21/10 → UNSUPPORTED_PORT и s20/10 false;
заново select20/10, затем select99/10 → PORT_UNAVAILABLE и s20/10 false.
Для INVALID_ENUMERATION нет живой selection той же e (enumerate уже отозвал её);
не фабриковать невозможное состояние ради теста.

Allocation/OOM: независимый source proof для openOwner/enumerate/select устанавливает,
что все новые объекты создаются до публикации и отзывов, а throw оставляет прежние
owner/epoch/selection/counter неизменными. Не ловить Fatal как Selected/null/success.
Детерминированный бросающий caller List покрывает только snapshot allocation boundary,
не выдаётся за принудительный OOM всех authority. Exhausted/openOwner MAX и select MAX
проверяются ниже композиционно; source proof честно отделён от runtime matrix.

## Generation: конечные тесты и композиция

| Literal input helper | Exact expected |
| --- | --- |
| Long.MIN_VALUE, -1 | null для каждого |
| 0 | 1 |
| 1 | 2 |
| MAX-2 | MAX-1 |
| MAX-1 | MAX |
| MAX | null |

Исходный counter0 наблюдается через первый Selected.generation=1. После revoke,
closeOwner, openOwner и enumerate следующий успешный select даёт2, затем3; эти
операции не расходуют и не сбрасывают counter. Проверить обе authority независимо.

Для всех достижимых source paths независимый ревьюер подтверждает:

1. `nextRouteGeneration` production-used, pure internal, без state writes, корректен
   на полном Long domain; тест не проверяет копию helper.
2. openOwner проверяет helper без расхода generation; null при MAX не меняет ничего.
3. select после literal priority вызывает helper; null даёт EXHAUSTED и отзывает только
   свою selection, не owner/epoch/counter. Более ранний rejection сохраняет свой reason.
4. Успех select присваивает helper result counter и generation ровно один раз после
   успешного allocation. Прочие операции counter не пишут; нет wrap/reset/seed.

Это конечное доказательство композиции helper и authority. Достижение MAX всей
выполняемой authority за 2^63 вызовов не заявляется. Для EXHAUSTED priority на MAX
нужен source path review для STALE_OWNER → STALE_EPOCH → INVALID_ENUMERATION →
PORT_UNAVAILABLE → UNSUPPORTED_PORT → EXHAUSTED → Selected. Не добавлять stronger
requires, test constructor/factory, reflection или отдельный production seed.

## Родительские AC85 и незакрытая часть B

| Родительский AC | Покрытие только A в этом плане | Остаток / статус родительского AC |
| --- | --- | --- |
| AC-85-P01 | A01–A15, snapshot/source/OOM/generation | actual host два явных выбора, UI lifecycle: OPEN |
| AC-85-P02 | V12 и разные id/family, physical UNKNOWN | аппаратная связь и actual Android сообщения не доказаны: OPEN |
| AC-85-P03 | V01–V12, collisions; legacy oracles неизменны | полная app/legacy entrypoint регрессия для B: OPEN |
| AC-85-P04 | time/bounds/null/identity, pure vs authority | delivery liveness и route callback/poll wiring B: OPEN |
| AC-85-P05 | pure core не делает PCM assertion | probe/wipe/append/Stop/cancel/lease/quarantine B: OPEN |
| AC-85-P06 | diff подтверждает additive surface и no new dependencies | actual host UX, accessibility/privacy/consent и compatibility B: OPEN |
| AC-85-P07 | отдельный A статус, отсутствие hardware claims | весь B, ASUS, pairing, no-phone-PCM, S83 Ready: OPEN |

Legacy APIs/signatures/fixtures в неизменных файлах сравниваются с базой; положительные
и отрицательные старые oracles не переписываются под новый путь. Existing checks
на exact candidate после кода назначит root. Одно новое зелёное ядро не закрывает #85.
При изменении старого допустимого вызова остановить зависимую миграцию и дать
counterexample, не менять oracle. Права, consent/lease guards и сроки не усиливать.

## Неоднозначности, исполнение и передача

Перед кодом уточнены следующие пределы, без выдуманного результата:

- S85 не обещает консистентный snapshot при конкурентной мутации произвольного List;
  deterministic oracle содержимого отсутствует. Ошибка copy должна оставить authority
  неизменной; не требовать результата успешного race copy.
- MAX authority и принудительный allocation OOM без hooks не являются runtime fixtures.
  S85 прямо задаёт source proof; отсутствие runtime injection нельзя скрыть coverage claim.
- Лимит128 ограничивает решение verifier, но не allocation конструктора: конструктор
  копирует весь caller List до проверки. Общий bounded allocation не обещан. Большой
  List может дать OOM; ошибка пробрасывается без изменения authority. Нельзя требовать
  safe iteration hostile List или приписывать конструктору лимит128 до копирования.

Блокирующего противоречия в буквальных expected S85 для части A не обнаружено.
Этот вывод не является независимым принятием спецификации. Новая неоднозначность
передаётся writer/root до зависимого кода и остаётся OPEN до решения.

Сейчас выполнена только подготовка документов. Запрещены Gradle, adb, hardware/native,
ASR/model/CI и тяжёлые проверки. Для документа выполняются `python3 checks.py`,
`git diff --check`, сверка scope и хеша S85. Команды не являются unit/runtime evidence.
После кода root назначает exact candidate и принятый S/P; тестировщик записывает
каждый case, exact expected/actual, первую ошибку, команды и версии инструментов.
Фактические проверки, CI и независимое ревью нового SHA остаются OPEN до выполнения.
Откат документа: revert его одного атомарного коммита. Адресат: root и независимый
ревьюер до кода; изменившийся контракт возвращается писателю.
