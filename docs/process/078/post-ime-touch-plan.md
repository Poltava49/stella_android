# TP78v1: независимый план post-IME touch

DRAFT_FOR_PRECODE_REVIEW. Tester unified89_tester; AGENTS и tester INSTRUCTIONS/
TOOLS прочитаны. Только план, code/build/run grant false, все runtime NOT_RUN.
Вход [T78v1](post-ime-touch-preparation.md), writer commit
`c1a4e97d806828f045ed57be216edab30ad1b346`, SHA-256
`6154af46b18a8d3054d5f2c65ffb1a582ce44b689d15d38ea0b8aff4e634e2e0`.
Fix base `42ed71b5e9a914acb65c319baff85081d84dc396`, production source exact7d.
Старые F78 S/P и product S78/70cases неизменны. Formal78BLOCKED14 остаётся.

## Исходный контрпример и готовность точки

Actual RED42ed raw SHA `a47e814f7b2a45d3ad418008894e76cdd0b4e3fae2c6fb68d4dfcb2dcf5aa423`:
preDraw editor visible143h/scrollY1846 → postDraw visible62h/scrollY1765,
root/IME283 unchanged; fullrect assertion327 отказал, marker oracle не достигнут.
Диагностический PNG SHA `318d332fbc9d98e68c5f20b51647dd7773c30170bc15d485c9a1c2435a5ef1f2`
лично просмотрен: редактор обрезан. Pending Scroller — гипотеза, не causal proof.
Почему old7d CI bitmap не показывал actual editor — UNKNOWN.

Source-readiness: VoiceInputActivity создаёт vertical LinearLayout с padding20dp;
UiStyle.card снова задаёт20dp; UiStyle.install создаёт ScrollView с единственным
actual child MATCH_PARENT/WRAP_CONTENT. Child controls лежат внутри его padding.
Root inset bottom=max(IME,bars). Это делает точку возможной по source, но не
подменяет actual main-thread bounds. При source-review проверить, что actual child
остаётся этой неинтерактивной card, без listener/clickable overlay в левой полосе;
direct child/control bounds не пересекают выбранную полосу. Не менять product,
layout или требуемые условия приложения ради точки.

## Матрица до кода и после одного разрешённого запуска

| AC | Кейсы | Строгий ожидаемый результат |
| --- | --- | --- |
| T-01 | P01 | Только fontTwo fixture получает ровно один normal UiDevice.click после existing actualIME/preReveal geometry, до прежнего postIME reveal. Нет swipe/fling/privateAPI/retry/wait/forceFocus/hideIME/animation disable. |
| T-02 | P02–P03 | Main actual geometry даёт одну immutable точку, все strict bounds верны; outside-main click ровно1/true. Invalid bounds/false завершают failure без альтернатив. |
| T-03 | P04 | Все прежние42ed predicates/oracles/cleanup сохранены; raw outcome и лично просмотренные PNG соответствуют точному SHA. Непройденное не PASS. |
| T-04 | P05 | После exact precode/source grants максимум1testAPK build+1targeted attempt; failure stop. Local GREEN ещё не product acceptance/merge. |

**P01 source-only gate.** Сверить exact base/diff: один approved testfile,
production/core/debug/native/old45tests без изменений. Existing F78 metadata/5s/
reveal/waitForIdleSync и прежний body после reveal сохраняются. Нового predicate,
extra onActivity, listener, synchronization/stability wait нет. Получение точки
добавлено в существующий main callback; immutable coordinates передаются наружу.
Касание outside-main до существующего reveal, один вызов, assert true.

**P02 actual safe point.** В main взять actual os1_scroll и actual child;
attached/laidOut, ненулевые child bounds и visible viewport, paddingLeft≥dp8.
Расчёт ровно `x=childScreenLeft+paddingLeft/2`, `y=visibleScrollRect.centerY()`.
Strict x внутри child left padding; x/y строго внутри actual visible viewport и
actual child screen bounds; вне actual scrollbar hit area и текущих IME/system-bar
областей. Проверить использование screen coordinates и actual window insets;
никаких фиксированных320x640/старых rect/guessed offsets. Запись только rect/padding/
insets/x/y без query. Невозможная точка — assertion, не skip/другая точка/новый run.

**P03 click boundary.** Source count ровно1 UiDevice.click, не main thread;
return false — primary failure. Нет вызова private Scroller/abortAnimation или
проверки «доставлен ACTION_DOWN» как нового requires. Обычное касание не доказывает
причину RED. После касания неизменённый postIME reveal/idle/совместный5s predicate.

**P04 unchanged acceptance oracles.** При достижении обязательны actual query,
font2/IME/served/focus, secure/private Bundle+Intent, fullrect/48dp, same actual
editor, pre/post geometry equality, marker pixels и readable complete query PNG.
Старые attempt-all cleanup/primary/suppressed и F78 terminal FAIL при ошибке остаются.
Проверить first failing assertion/raw, а не shell EXIT0; normal и diagnostic PNG
различать. Marker не доказывает readable query, geometry не заменяет просмотр PNG.
Root/tester независимо читают raw timeline и fresh PNG, без выдачи автора за приёмку.

**P05 collector/budget.** Reuse accepted O06 collector structure: новые exact source/
testAPK/receiptpaths/pins, productionAPK hash прежний3244faf9…dbd0f3. Полные pre/post
window/power/policy/logcat, every COMMAND/EXIT, readiness launcher/Awake/unlocked,
owned5580 ABI/display/density, ровно1 instrumentation, raw result и PNG hashes.
До exact S/P/source grants build/run запрещены. После failure сохранить evidence и
остановиться без retry/timeout increase. Нет fullCI/native/live/окружения в бюджете.

## Передача и предел

План → independent precode reviewer → узкий fixture diff → exact source grants →
root one-build/one-run → independent raw/PNG audit. Все P01–P05 runtime NOT_RUN.
Local GREEN требует последующих отдельных mandatory local gates/own fullCI/raw341/
fresh PNG/exactSHA review до разрешённого merge/main proof. Старые negatives
сохраняются. Нет mark_tested/merge/fullMVP/hardware PASS; аппаратные AC OPEN.
