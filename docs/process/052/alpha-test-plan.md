# План alpha-среза #52 — 1.0

Tester `/root/asr_repeatability_reviewer` не пишет реализацию и не принимает собственный план.
Вход: [alpha 1.1](alpha-slice.md), commit `318a4a301c2b7dda7421541a98aa15378b2ef654`; база `9b153ba84e3866496f8857dd0050b9a6685c63eb`.
Дополняет [исторический план](test-plan.md) и [полный spec](../../specs/052-voice-activation.md); это только isolated lifecycle primitive, не VoiceActivationSnapshot/Invocation и не wake feature.
AGENTS/tester INSTRUCTIONS/TOOLS и шаблон прочитаны. NOT EXECUTED / NOT ACCEPTED; exact docs/hash принимает другой reviewer до кода.

## Матрица

| AC | Нормальный результат | Граница/ошибка | Проверка и evidence |
| --- | --- | --- | --- |
| A52-01 | OFF/null/null/null; all-ready start→STARTING | Каждый admission отказ отдельно, несколько по приоритету → BLOCKED/reason | Explicit facts table, fake clock, exact snapshot assertions |
| A52-02 | BUSY не меняет сессию; новые generation растут после cleanup | Stale/foreign/duplicate callback inert, clockreads0 | Snapshot equality и clock-call spy; late callbacks после нового start |
| A52-03 | Ready до срока→LISTENING, deadline не продлевается повтором | Ready/tick на/после срока→STOPPING/TIMEOUT | Fresh fake-clock boundary tables и оба порядка race |
| A52-04 | Stop→STOPPING, cleanup true до deadline→OFF | False/late cleanup→sticky ERROR, late true не снимает | State/deadline/generation и отсутствие нового start до cleanup |
| A52-05 | Checked arithmetic, no reuse/autoresume | Negative/backwards clock и overflow→ERROR/CLEANUP_UNKNOWN | Boundary tables + узкая разрешённая unit reflection counterMAX |
| A52-06 | Pure primitive, app не подключён | Нет leases/effects/PCM/text/Android/dependencies | Source/API diff и сохранённые core regression IDs/XML |

## Fixtures и точные ожидания

Один сериализованный caller, mutable fake elapsed-ms clock и отдельный счётчик чтений, без sleep/threads.
All-ready StartFacts: все affirmative facts true, quarantined=false, knownInterruption=false; ни один default true не использовать.
Начало now=1000: accepted generation>0, STARTING/reason null/deadline31000. Сохранять generation как g, не навязывать начальное числовое значение.
По одному false: userAction/consent/resumed→STALE; unlocked/interactive→LOCKED; permissionsReady→PERMISSION; notificationsReady→NOTIFICATIONS; headsetReady→HEADSET; audioIdle/inferenceIdle→BUSY. knownInterruption true→AUDIO_INTERRUPTED, quarantined true→QUARANTINED.
Для каждого отказа exact BLOCKED/null/reason/null; потом новый явный all-ready start разрешён. Несколько отказов проверяются в полном приоритете A52, включая knownInterruption перед quarantined перед idle.

- В STARTING/LISTENING/STOPPING повторный start → BUSY, snapshot полностью прежний, clockreads0 даже если fake clock уже отрицательный.
- Stale g-1/g+1 и callbacks текущего g в недопустимой фазе: ready/cleanup/stop inert, snapshot тот же, clockreads0. Не отбрасывать только по знаку токена, сравнить identity generation.
- Допустимые операции start(all-ready), ready, stop, tick активной фазы и cleanup читают время ровно один раз; spy возвращает разные значения на последующих чтениях для обнаружения повторного чтения.
- Ready(g) в свежих STARTING с now30999 → LISTENING/deadline630999; now31000/31001 без предварительного tick → STOPPING/TIMEOUT/deadline36000/36001. Generation g сохранён.
- Отдельно ready при1001 → LISTENING/deadline601001. Tick при601000 не отзывает; при601001/601002 → STOPPING/TIMEOUT/deadline606001/606002. Повторный ready не продлевает срок и не читает clock.
- Race на31000: ready→tick и tick→ready приводят к одной STOPPING/TIMEOUT с deadline36000; поздний ready не возобновляет. Clock-call counts учитывают только допустимые операции.
- Stop(g,USER_STOP) при2000 → STOPPING/g/USER_STOP/deadline7000. Повторный stop/old ready/new start не меняет deadline; start BUSY.
- Cleanup(g,true) при6999 → OFF/null/null/null; при7000/7001 → ERROR/g/CLEANUP_UNKNOWN/null. Cleanup false до7000 также ERROR. После ERROR любые late true/ready/stop не снимают sticky state; start DENIED(CLEANUP_UNKNOWN).
- Tick STOPPING на7000 и порядок cleanup→tick/tick→cleanup при7000 дают sticky ERROR; до deadline successful cleanup→OFF. Отзыв не выполняет фактическую очистку ресурсов.
- После successful cleanup новый явный start даёт generation>g; stale callbacks g не изменяют новый snapshot и не читают clock. Никакого autoresume после OFF/BLOCKED/ERROR.

## Clock и overflow

Negative initial clock и backwards eligible observation fail closed без raw exception. Backwards пример: start1000, ready999 → ERROR/g/CLEANUP_UNKNOWN/null. После такого отказа последующий корректный clock не восстанавливает состояние.
Граница start: now=Long.MAX_VALUE-30000 даёт representable deadlineMAX; now=MAX-29999 overflow→ERROR. Отдельно setup для ready +600000 и stop +5000: последняя безопасная сумма разрешена, следующая overflow→ERROR, wrap/reuse запрещены.
Counter exhaustion: только bounded unit setup через reflection private generation-counter=Long.MAX_VALUE, затем start→ERROR/CLEANUP_UNKNOWN без выдачи новой generation. Никаких production hooks/новых constructor args/backdoor. Source audit checked increment дополняет unit case; миллиарды переходов не выполнять.
При clock/deadline failure текущий g сохраняется, deadline null; если текущей попытки нет — generation null. Старые generation не освобождают чужой owner; primitive owners вообще не трогает.

## Выполнение и пределы

До кода reviewer принимает exact alpha1.1+этот delta-plan; отсутствие нового класса не RED. Снять актуальные tracked core IDs базы до реализации, не переносить старые численные totals как доказательство.
Target после создания класса: `./gradlew --no-daemon :core:test --tests 'com.samantha.core.ActivationLifecycleTest'`.
Затем root последовательно запускает полный `./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification` и обязательные checks/own CI; tester сохраняет exact SHA/exit/log/XML IDs/первый отказ отдельно от исправления.
Source whitelist: только ActivationLifecycle.kt и его новый test; прежние tests/gates/enums/CommandParser/AudioRuntime/manifest/UI/CI/deps не меняются. Snapshot/StartFacts не несут PCM/text/device IDs и не выдают capabilities.
Никаких service/permission/wake/native keyword/ASUS/BT/battery PASS, full #52 остаётся открытой. Caller facts не доказательство реальных прав; stale callback tests — pure core, не Android runtime.
