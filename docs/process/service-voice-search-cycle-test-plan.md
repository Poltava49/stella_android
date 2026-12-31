# Сервисный голосовой поиск: независимый план P0.2

## Статус и входы

DRAFT / NOT ACCEPTED / NOT_RUN. Tester — `mvp_scenario_acceptance`, writer —
`stream99_independent_tests`, архитектор и интегратор — ROOT. Автор плана не пишет
принимаемые policy/coordinator/adapters. S0.1 с literal TTS TTL уточнением:
`docs/specs/service-voice-search-cycle-draft.md`, commit
`65c481bd1ff367599f385c60965473fa40789cfb`, SHA-256
`320f1527e224ebd3043d85f415124aaea0d405fc3003513f9528a118e5e74b53`.
Этот P не принимает S, не выдаёт source/runtime grant и не меняет parent contracts.
Все восемь AC VS-01…VS-07/VS-H остаются OPEN. Документ готовит конечную проверку,
а не объявляет отсутствующие service API реализованными.

Прочитаны S, общие AGENTS и tester INSTRUCTIONS/TOOLS. Используются точные
принятые зависимости, перечисленные S: 051/068 transport, 069/086 authority,
104 route/capture/wake/cleanup, 106 actual TinyASR, 108 operation/settlement,
92 grounded result/source revision. Их prior FAIL/UNKNOWN и consumed grants
сохраняются. Зависимость не считается принятой по наличию класса или draft.

## Уровни доказательства

**C — controlled software.** Настоящие policy/coordinator/FGS adapters и shared
lease/publication/fence; только официальные constructor control/clock/transport/
capture/native/TTS ports подменяются. Каждая запись trace имеет фактическую
reference identity, phase, event, effect ordinal и monotonic timestamp; никаких
setter `cleanup=true`, fake Activity facts или альтернативного policy algorithm.
Синтетический clock позволяет проверять ровные границы без сна. Свой executor
завершается; shared production worker/authority не сбрасываются. Успех C не
доказывает JNI, реальную гарнитуру, OS timing или качество ответов.

**A — actual API33 software.** Настоящие Application, Activity lifecycle,
notification/permission/channel, framework service/promotion/type и Home/lock.
Заменены только заранее объявленные external source leaves. Route catalog может
быть controlled, но resumed/focused/unlocked/interactive/permission/channel/
startForeground/navigation факты остаются фактическими. Любая такая замена явно
помечена; controlled capture не является real microphone reopening evidence.

**H — поздняя ASUS приёмка.** Отдельный согласованный протокол на ASUS ROG5 8GB и
выбранной гарнитуре. A/C не закрывают H. Native106 quality, scheduler108 и92 quality
имеют отдельные receipts/бюджеты; этот план не открывает новые model eval runs.

## Закрытый набор семейств

Каждый перечисленный вариант — отдельный immutable case ID с suffix до исполнения.
Не строить новые комбинации после просмотра результатов. Указанная матрица V14
конечна; остальные семейства не перемножаются с ней. Source/setup failure —
BLOCKED/UNKNOWN, не semantic PASS. Сильные guards нового mode не переносятся в старые.

| AC | ID / конечные cases | Oracle и требуемая граница |
| --- | --- | --- |
| VS-01 | V01 / 11: positive; отсутствует новый tap; не main; resumed=false; focused=false; unlocked=false; interactive=false; required permission missing; channel disabled; selection не current; admission не CLEAR. | В новом mode positive выдаёт одну current Session и FGS1; каждый negative даёт FGS/capture/native0. Actual A отдельно подтверждает UI/platform facts; fake C не заменяет A. |
| VS-01 | V02 / 6: replay start; background entry; null session Intent; retired session; foreign issuer; reconstructed same-valued session. V03 / 4: legacy104,069,105,manual — существующие позитивные и отрицательные semantic inventories целиком. | Объекты не создаются из Intent/digest/snapshot. Current owner не меняется. Старые IDs/assertions сохраняются; четыре inventories — не четыре упрощённые replacement tests. |
| VS-02 | V04 / 4: оба cleanup известны; audio held; native held; оба held. V05 / 4: stale READY; stale Match; duplicate Match; partial/добавочные слова вместо exact final. V06 / 2: новая command PCM; повторная попытка перекрыть current capture. | Command capture0 до обоих actual acknowledgements/release. Затем ровно один fresh capture, новые owned backing bytes без wake prefix/history. Old leases/attempts не выдаются за новые; exact final «саманта» — единственный positive. |
| VS-03 | V07 / 9: PREVIEW_CONFIRM/SEND_CONFIRM/SPEAK_CONFIRM × decision44999/45000/45001 от своего actual prior-output-cleanup anchor. | В каждом window fresh route/capture/decode/paired cleanup входят в исходные45000. До срока positive разрешён, на/после — effects0/Stop. Partial/progress/второй prompt не renew. No result/query bytes перед соответствующим consent. |
| VS-03 | V08 / 9: Search / query-readback TTS после PREVIEW_CONFIRM / result TTS после SPEAK_CONFIRM × permit commit999/1000/1001. V09 / 8: duplicate consumption; foreign Session; other Turn; query bytes changed; provider/cost config revision changed; route epoch changed; result digest changed; request/source revision changed. | Same current references и exact UTF8 SHA+length/revisions. Каждый из трёх permits one-use, TTL1000 от своего принятого final; TTL не обновляется при queue delay. На999 один commit, на1000/1001 ноль. Повреждение result не выдаёт TTS; preview не выдаёт Send; Send не выдаёт TTS. |
| VS-03 | V10 / 9: каждая из трёх буквальных confirmation phrases × partial / extra-word-or-synonym / empty final. Positive trim+ROOT-case controls — в V07. V11 / 4: query before preview consent; confirmation capture before output ACK; result request before speech consent; duplicate late result-TTS permit. | Все negatives fail closed. Нельзя substring/LLM угадывание/NFKC rewrite. Neutral prompt ≤256 UTF16 и initial consent не разрешает arbitrary query/result. Audio output и mic capture не перекрываются. Для query-readback и result TTS literal TTL1000 проверяется V08 на actual ownrequest lane; neutral literal prompt не получает arbitrary-text permit. |
| VS-04 | V12 / 6: actual settled answer; settled abstention; offline; transport failure; summary failure; stale unsettled result. V13 / 3: result2048/2049 UTF16; speech60000 boundary. | Success: HTTP1/summary≤1/result-TTS1 с именем источника/оговоркой и тем же source revision. Ошибки не выдают canned answer/provider change/retry/расход. 2049 — neutral error/Stop, без обрезания citation/abstention. На60000 нет нового speech effect и начинается cleanup; physical stop не выводится из clock. |
| VS-05 | V14 / 90: 10 phases STARTING, WAKE, WAKE_CLEANUP, COMMAND, PREVIEW_CONFIRM, PREVIEW, SEND_CONFIRM, SEARCH, SPEAK_CONFIRM, SPEAK × 9 событий UI Stop / own notification Stop / call-or-VoIP / headset loss / privacy loss / permission loss / focus loss / route loss / admission loss. | Каждый case задаёт один official leaf interruption и один удержанный next effect. Revoke permits/fence/publication предшествует следующему commit; no new native/capture/HTTP/TTS, current чужой owner не меняется. Для звонка mode104 не подменяется blanket denial собственного valid COMMUNICATION. Нет acoustic barge-in во время output. |
| VS-05 | V15 / 4: Send Stop перед/после actual network commit; TTS Stop перед/после own request commit. V16 / 9: cleanup anchor normal/accepted Stop/original decode timeout × 4999/5000/5001 при одном held ACK. | До commit эффекта0; после нельзя обещать отзыв уже переданных bytes, но result publication0. Anchor не renew по poll/повтор Stop/второму close. На5000/5001 UNKNOWN/ERROR и same authority REQUESTED до complete/new admission; .isBusy=false не proof. |
| VS-05 | V17 / 5: primary Error+secondary cleanup error; held native return; held search return; held TTS completion; stale notification Stop после нового visible generation. | Все own cleanup branches attempt-all, original ledger/primary identity сохранены. Late callback делает только own close/wipe/settlement и не снимает quarantine. Старый notification Stop не останавливает нового owner. Для нового generation нужен предыдущий known cleanup либо отдельный fresh-process case, не reset sticky state. |
| VS-06 | V18 / 3 A: visible Start→Home; visible Start→screen off; visible Start→actual lock. Один полный fixed synthetic spoken-query cycle на каждый placement, one attempt. V19 / 3 C/A: buffered prompt fed as attempted confirmation; output ACK held; new capture после actual output cleanup. | Та же FGS, Activity-launch count0 после Home/lock; mic/TTS phases и buffer flush фактически прослежены. Self-confirmation не создаёт Send/TTS; fresh capture не получает buffered own output. A использует реальные lifecycle/keyguard; отсутствие микрофона не выдаётся за hardware PASS. |
| VS-06 | V20 / 4 A/source: process death; task removal; system/user service Stop; extra visible Start при busy. | Нет sticky/boot/job/alarm recovery, restored Session/consent/notification capability. Process absence не physical native release proof. Busy не вытесняет existing owner. Новый actual process требует своего finite isolated grant; no kill чужого процесса ради fixture. |
| VS-07 | V21 / один закрытый source/package inventory; V22 / один exact mandatory CI+independent review packet. | Exact source/test/APK/dependency pins; no copied authority/second native pool/Activity-facts=true adapter; microphone/mediaPlayback declarations and nonexported START_NOT_STICKY/service type change на той же FGS. Existing manual/notification regressions intact; native/92/hardware OPEN не скрыты. Ни число методов, ни source review не runtime acceptance. |
| VS-H | VH01 / один отдельный будущий finite ASUS protocol. | Full cycle при допустимом lock/музыке; входящий звонок/VoIP/loss должны безопасно прервать цикл. Locale/offline TTS и agreed quality/cost проверяются отдельно. До отдельного frozen бюджета RAM/latency/thermal/battery/accuracy и actual receipts — OPEN, не процент. |

## Время: факты контракта и rationale

Все значения ниже — **пределы продукта из S**, а не измерения ASUS/эмулятора.
`now >= deadline` запрещает эффект; earliest parent/child выигрывает. Rationale
объясняет выбранную границу, не выдаёт её происхождение из экспериментальных данных.

| Предел | Факт S / цель | Конечная проверка |
| --- | --- | --- |
| startup30000; promotion3000; route5000; wake600000; command capture20000/decode30000 | Сохранённые104/106/108 интервалы; новый branch их не расширяет. | Source pins + inherited exact deadline tests; в vertical reuse, не повтор native59/моделей. |
| cycle900000 | Один parent cap accepted visible Start; не сумма с renewal. | C:899999/900000/900001 в WAKE и SEARCH; delayed queue не получает свежий anchor. |
| confirmation45000 | Budget5s route+5s confirmation capture+30s decode+5s cleanup после actual prior-output ACK. | V07. Все части входят, не получают45s каждая. Confirmation capture5000 — отдельный более короткий mode limit, не замена command20000. |
| Search/query-readback/result TTS permit1000 | Literal S65c481: ограничивает задержку между своим принятым final consent и actual transport/TTS commit. | V08 + held commit lane; повтор read callback/queue delay TTL не renew, now>=deadline deny. |
| output60000; literal prompt256; result2048UTF16 | Конечная занятость output/размер произносимого текста без обрезания evidence. | C:59999/60000/60001; prompt256/257; result2048/2049. Byte count не подменяет UTF16; output ACK обязателен. |
| cleanup5000; poll≤250 | Исходный revoke/normal-exit anchor и независимый control; no new use до actual settlement. | V16; clock negative/rollback/overflow/throw по одному; schedule rejection один. В trace actual poll работает при held worker/main. Configured250 не жёсткий OS jitter SLA. |

Дополнительный закрытый time set: parent cap шесть cases; output clock три;
prompt длина два; invalid clock четыре; scheduler rejection один. Эти cases не
перемножаются с V14. Ошибка clock/scheduler сохраняет первое raw failure и revoke;
Error после bookkeeping остаётся тем же объектом. Каждая исходная deadline
сохраняется в ordered trace; Tick не вызывается observer-ом для создания timeout.

## Actual API33: конечный будущий протокол без разрешения на запуск

Сначала ROOT закрепляет literal entrypoints, exact candidate/APKs/test selectors,
controlled source kinds, owner serial и baseline. V18 — ровно3 platform invocations,
каждая fresh process с одним cycle и без retries/warmups/provider/model changes.
Native/HTTP sources controlled, реальные FGS/platform facts не заменяются.
Device/API/package/PID/UID/events/notification type/Activity lifecycle trace и
actual prior-output ACKs сохраняются. Activity-launch observer считает реальные
framework creations/resumes после Home/lock, а не только вызовы fake navigator.

Предлагаемый wall cap **120s на normal fixed synthetic cycle,360s всего для V18**:
это budget наблюдения выбранного немедленного сценария, не новый product cap и не
тест900s parent expiry. Clock-boundary/cleanup cases C не ждут wall delays. Positive
A не должен зависеть от native model/интернет-качества; actual microphone reopening,
mediaPlayback type change и TTS routing требуют отдельного протокола проверки
реальных аудио-компонентов; fake audio их не закрывает. P не выдаёт эти дополнительные invocations.

До любых install/launch/keyguard действий: отсутствие чужого in-flight owner;
точные original app/test APK hashes/signatures/version/data compatibility; protected
files manifest, note/database/preferences/private credentials metadata, model
stat+SHA, UID и process baseline. Задачи выполняются последовательно на явно
выделенном device. Existing5580 не трогать по этому P. Никаких pmclear/uninstall/
force-stop/Orchestrator clearPackageData=true/modelcopy/reset/global cache cleanup.
Не выводить приватный текст в raw/public logs. Использовать approved snapshot
whitelist/tool pin; новый scope не читать broad app data без grant. Before/after
snapshot нужен после каждого разрешённого packet; restore — отдельное действие,
не auto-repair. UNKNOWN сохраняется и останавливает зависимые действия.

Синтетические фразы и queries — заранее frozen публичные fixture bytes; сеть fake,
никаких пользовательских заметок. Trace redacted: IDs/digests/lengths/revisions,
без PCM/transcripts/query text/tokens/ключей. Actual request wire assertion работает
в памяти test fixture и не пишет query в notification/diagnostics. Receipt хранит
ровно declared effects и причины отказов, не bearer EffectPermit.

## Обязательные prereqs до авторизации кода

1. **Literal API OPEN.** S называет policy/coordinator, но не закрывает constructor,
   opaque Session/Turn/EffectPermit operations, official phase/action/cleanup
   observations, mode selection entry, service callback registration, platform
   permission/type/navigation ports и negative-fixture injection. ROOT/writer
   фиксируют эти declarations и exact old/new callgraph до кода. Tester не
   придумывает API и не получает private field setter/extra authority.
2. **TTS TTL CLOSED в тексте S65c481/P0.2, actual NOT_RUN.** Query-readback и result
   TTS получают literal TTL1000 и one-use; V08 расширен только этими six placements.
   Остальная finite matrix и limits не изменены.
3. **Зависимости OPEN.** Exact integrated106 native packaging/cleanup,108 actual
   same-operation coordinator/ledger и92 semantic quality gates принимаются отдельно.
   Controlled service adapter не закрывает их actual requirements и не обходится
   canned outputs; отсутствие принятой зависимости блокирует только зависимый gate.
4. **Platform matrix OPEN.** API33 first; permissions/FGS type для targetSDK/API34–36
   требуют отдельной frozen software matrix до заявленной совместимости, не
   автоматически H. Existing legacy tests продолжают исполняться своим scope.

После prereqs независимый reviewer принимает exact S/P. Все непройденные
обязательные software cases остаются OPEN и блокируют соответствующую software
приёмку; аппаратный VS-H остаётся отдельно OPEN. Нет правила «hardware OPEN блокирует
написание всего software» и нет правила «эмулятор закрыл ASUS». Первый genuine
semantic FAIL сохраняется; после accepted минимального исправления выполняется
тот же oracle на новом exact SHA. Достаточные unchanged PASS не повторяются ради
отчёта; CI и независимое ревью exact candidate не отменяются.
