# #78: post-IME touch preparation — проект T78v1

## Статус и факты

DRAFT_FOR_PRECODE_REVIEW, code/run grant false. Writer unified89_writer прочитал
technical-writer INSTRUCTIONS/TOOLS и AGENTS. Архитектор root. Это отдельный
fixture protocol, не изменение product S78/70cases и не принятие опубликованного
7d023bc3843a090b05d8a9496907303f869b4bf9 по V26. Старые F78 документы не меняются.
Fix source baseline `42ed71b5e9a914acb65c319baff85081d84dc396`.
Root передал independently confirmed actual RED42ed: в одном root.draw scrollY
1846→1765, editor visible143→62h, root/IME283 unchanged. Независимые tester/reviewer
подтвердили raw observation. Pending Scroller — source-гипотеза; точная причина
old7d CI UNKNOWN. Исходный raw RED сохраняется, не переписывается новым GREEN.

## Ровно одна подготовка касанием

Только fontTwo fixture: после actual IME visible и существующей preReveal geometry,
**до** прежнего post-IME UiTestViewport.reveal выполнить ровно один обычный
UiDevice.click в неактивном левом padding актуального ScrollView child.
Не добавлять swipe/fling, retry, private Scroller/reflection, abortAnimation из
app/instrumentation, timeout/wait/sleep, forceFocus, hideIME или animation disable.
Архитектор привёл AOSP13 ScrollView.java ACTION_DOWN/onTouchEvent740–776:
обычное касание штатно прерывает незавершённый Scroller. Это обоснование выбора
действия, не доказательство точной причины RED и не новый внешний source audit.

В существующем main callback взять актуальный ScrollView и его фактический child;
получить child screen location, paddingLeft и actual global visible ScrollView rect.
Точка: `x = childScreenLeft + paddingLeft / 2`,
`y = visibleScrollRect.centerY()` с обычным целочисленным делением.
Перед выдачей координат проверить:

- Child существует, attached/laidOut, ненулевые bounds, paddingLeft≥dp8.
- Visible ScrollView rect непуст; x строго между childScreenLeft и
  childScreenLeft+paddingLeft, то есть в padding, не в interactive content.
- Точка строго внутри фактического видимого viewport и actual child screen bounds,
  вне scrollbar hit area и вне IME/system-bar областей текущего окна.

Используются фактические rect/insets/bounds этого host. Не брать screen constants,
старый screenshot rect, guessed navbar offset или raw query/text. Если координаты
не удовлетворяют условиям — assertion failure, без подбора другой точки/skip/retry.
Метаданные x/y/child padding/viewport/insets допустимы; raw field text не логируется.
Вызов UiDevice.click идёт **вне main callback** по вычисленной immutable точке.
Результат единственного click должен быть true; false — failure, не новый запуск.

Затем **прежние** post-IME UiTestViewport.reveal/waitForIdleSync и совместный5s
predicate выполняются неизменёнными. Нет ожидания «стабильности», новой проверки
дохода ACTION_DOWN или искусственного idle/frame барьера. Касание — подготовка
fixture, не новое условие успешности продукта и не runtime evidence до исполнения.

## Сохраняемые доказательства и бюджет

Все RED42ed oracles остаются: source/query/font2/actual IME/served editor/focus,
full rectangle/secure/privacy48dp, pre/post geometry, marker/readable PNG и cleanup.
F78 observer/logs не расширяются и не получают новые listeners/условия.
Production APK/код/native/модели/provider/deps старые; old45 tests не меняются.
Unchanged native compilation как testAPK dependency не новый native experiment;
production APK не assemble/change. Состояние admission/quarantine не сбрасывается.

Новый ограниченный бюджет после exact S/P precode и observer/fix source grants:
**1 testAPK build + 1 targeted GREEN attempt** на существующем owned5580.
Build/run сейчас не разрешены. При failure stop: raw artifact/exit/oracle сохраняются,
повтор запрещён. Никаких других tests/fullCI/native/live/окружения в этом бюджете.
Предыдущие raw отрицательные попытки и diagnostic evidence сохраняются отдельно.
Старый attempt-all cleanup с primary/suppressed не ослабляется; если primary нет,
cleanup error остаётся failure. Никакого ложного PASS после ошибки касания/геометрии.

## AC и следующий этап

| AC | Независимая проверка и ожидаемое доказательство |
| --- | --- |
| T-01 | Source diff содержит только одно normal click preparation в нужном месте и actual main geometry/immutable point; никаких новых wait/retry/swipe/production/privateScroller изменений. Существующие reveal/5s predicate/oracles42ed побайтно/семантически сохранены. |
| T-02 | Actual point строго в child left padding/viewport/child bounds, padding≥dp8, не scrollbar/IME/system bar; click1/true. Metadata main geometry и one-run raw подтверждают; ошибка bounds/click — failure без альтернатив. |
| T-03 | Existing secure/font2/served/focus/fullrect/exactquery/privacy48dp/draw marker/readable PNG и primary/suppressed cleanup проходят; F78 logs unchanged. Сохранены RED42ed и новый exactSHA/XML/PNG/exit, без нового cause claim. |
| T-04 | Бюджет1build1run соблюдён. Local GREEN не final acceptance: затем отдельные обязательные exact local checks+own fullCI/raw341/PNG+independent exactSHA review, и лишь потом разрешённый merge/main proof. |

Writer → отдельный tester plan → independent precode reviewer → узкий fixture diff →
exact source review grants → root one-build/one-run. Formal78BLOCKED14 остаётся до
финальной приёмки. Аппаратная проверка отложена, но OPEN для full MVP. Этот документ
не даёт mark_tested/merge/fullMVP grant. Откат — isolated diagnostic/fix branch revert,
без reset, удаления доказательств или изменения production/данных пользователя.
