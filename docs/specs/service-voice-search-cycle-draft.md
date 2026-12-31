# Один сервисный цикл голосового поиска

## Назначение и версии

Версия **0.1 DRAFT, NOT ACCEPTED; code/runtime grant NONE**. Parent —
[продукт #72](https://github.com/Poltava49/stella_android/issues/72) и
[сборка #83](https://github.com/Poltava49/stella_android/issues/83); child ID назначает ROOT.
Автор этого S — `stream99_independent_tests` в отдельно назначенной роли writer;
архитектор — ROOT. Другие исполнители готовят P и независимое precode-review.
Автор S не принимает себя и не является независимым tester этого нового контракта.
База tracked main: `83dc30dd5e97bb30e3e38357d1d6afc37c752075`.
Локальный ref main831fbcc устарел; новый пустой worktree переведён на tracked main.

Вход архитектуры — `/private/tmp/106-handsfree-next-slice-proposal.md`, SHA-256
`c0920164f584e965fba2999d3555f7236a753fe7dd17ac15305c868c5f97994a`.
Это не receipt принятия. Существующие S72/74/83/104/105 прочитаны; research74
не повторялось. Данный S не объявляет новые зависимости уже вошедшими в main.

| Зависимость / граница | Повторное использование и открытая приёмка |
| --- | --- |
| [S72](072-product-mvp.md), [research74](../research/074-locked-screen-activation.md) | Конечная цель и платформенные ограничения; не доказательство lock/OEM/ASUS. |
| External S83 `docs/specs/083-wake-service-android.md`, S104 `docs/process/083/wake-service-assembly-spec.md` | Visible start, actual platform/routes, FGS, lanes, ownership/paired cleanup; новый service branch ниже требует отдельного принятия. |
| S105 v0.2, external `samantha-105-manual-offer-execution-worktree/docs/specs/105-manual-notification-offer.md` | Уведомление остаётся отдельным ручным fallback; не service capability. |
| #106 S0.4 `tinyasr-migration-draft.md`, SHA `b7d6690ba3d85625754aafa05ccf236685691eca7a82d1a221fd9bb663ee20ee` | Actual pinned TinyASR wake/dictation, bounded PCM/conversion/wipe и own native cleanup; parser/driver fake не равен native PASS. |
| #108 S0.2 `dictation-native-lifecycle-draft.md`; API-freeze S commit `877f46707bf738b4d3374fcbd56f68324beb2888` | Existing actual DictationCoordinator/factory/supervisor, original decode deadline/attempt/publication и O/F/R/M/U observations; без второго worker/authority. |
| #92 external S92 `docs/specs/092-grounded-search-summary.md`, accepted supplements/quality gates у ROOT | Actual bounded search/summary/source revision/settled final delivery. Semantic qualification OPEN; нельзя заменить canned answer или молча объявить принятым. |
| 049/051/068/069/078/086/089 | Прежние manual/UI consent/admission/lease/publication contracts сохраняются. Новые service adapters не подделывают Activity facts. |

## Цель и границы

Один явно включённый пользовательский цикл: visible Start → microphone FGS →
«Саманта» → голосовой web-query → проверка услышанного → голосовое Send →
бесплатный поиск → отдельное голосовое согласие TTS → ответ в гарнитуру → OFF.
После Start допустимы background/screen-off/lock только в новом заранее объяснённом
service scope. Activity из фона не открывается. Это программный вертикальный срез,
не always-on, не завершение MVP-02 и не аппаратная приёмка.

Не входят память/заметки, сохранение данных, чтение персонального контекста,
произвольные tools модели, crawler, облачная LLM/ASR, новый provider/платёжный режим,
boot/job/alarm/sticky recovery, роль assistant/DSP/root/overlay/BAL exceptions.
Один цикл не rearm-ит wake; следующий требует нового visible Start.

## Контракт

### Authority, старт и неизменные старые guards

Новый `ServiceVoiceCyclePolicy` выдаёт непрозрачный process-local `Session`, один
`Turn` и одноразовые `EffectPermit`. Реализации приватны; reference identity и
current registration проверяются вместе с содержимым. Snapshot/generation/Intent,
callback boolean или digest сами по себе не grant. Нет persistence/serialization,
публичного reset/issuer, восстановленного согласия или импорта069/105 capability.

Production issuer — один application-owned `ServiceVoiceCycleCoordinator`.
Его `startFromVisibleUi` вызывается на actual main только после нового явного tap,
resumed+focused+unlocked+interactive, необходимых permissions, enabled channel,
current выбранной гарнитуры и CLEAR admission. Видимое согласие объясняет запись
команды при lock, отсутствие аутентификации голосом, query-only отправку после
Send, локальную речь в гарнитуру, предел сессии и Stop. Отказ любого факта → start0.
Старый Start104/069 и обычный manual Start не получают новых requires.

До этого branch не используется: существующий104 Match по-прежнему завершает
wake/foreground handoff. После отдельного принятия этот новый mode явно выбирается
на visible экране; только его current Session сохраняет ту же FGS при Match.
Это additive новый branch, не удаление terminal/lock checks старого mode.

Одна nonexported START_NOT_STICKY FGS promotion из visible start. Она остаётся той
же во всех фазах, не перезапускается после release recorder. Manifest/type permissions
для microphone и playback объявляются явно; перед speech добавляется применимый
mediaPlayback type через startForeground той же FGS. Отказ promotion/type/focus —
Stop, без fallback на background service/Activity. Реальное mic reopening при lock,
добавление типа и TTS routing требуют software instrumentation и отдельно ASUS.

### Конечный автомат и лимиты

На control lane только один current turn; native/capture/HTTP/TTS не исполняются
под policy lock. Каждый callback связан с actual own registration и phase permit.
Старый/чужой/повторный callback inert для current owner и не читает новый clock.

| Phase | Допустимый следующий результат и предел |
| --- | --- |
| STARTING / WAKE | Прежние startup30000, promotion3000, route5000, LISTENING600000ms. Только trusted exact final match «саманта»; partial/добавочные слова не Match. |
| WAKE_CLEANUP | Actual paired audio+decoder cleanup и release обоих own leases в5000ms; только затем COMMAND. |
| COMMAND | Fresh command capture, route5000/capture20000/decode30000 по106/108; final transcript≤4096 UTF-16. Только search intent, validator051 до любых query effects. Иной intent/empty/error → neutral Stop. |
| PREVIEW_CONFIRM | После нейтрального вопроса точный final «повтори запрос» разрешает один readback immutable query. Нет HTTP. |
| PREVIEW | Один локальный query readback, затем actual output-stop/cleanup acknowledgement. Нельзя начать confirmation capture до него. |
| SEND_CONFIRM | Только точный final «отправить поиск» разрешает один search commit по тому же immutable query. Иной ответ/пауза/ошибка/отмена завершают цикл. |
| SEARCH | Один bounded HTTP по051/068, затем максимум одна summary92 по прежним пределам; без повторного запроса/repair/provider fallback. Готовый result или явный abstention/error. |
| SPEAK_CONFIRM | Нейтральное «Результат готов. Озвучить?»; точный final «озвучь результат» разрешает только этот immutable settled result. Отказ/ошибка → Stop. |
| SPEAK | Один ответ с кратким именем источника/оговоркой abstention; не более2048 UTF-16 и60000ms. Нельзя обрезать citation/отказ до выдуманного ответа: larger result → neutral error/Stop, ссылки доступны потом в UI. |
| STOPPING / OFF / ERROR | Attempt-all own cleanup; OFF только при known cleanup. Unknown/timeout → ERROR+sticky quarantine, не новый Start. |

Весь цикл имеет абсолютный `cycleDeadline = acceptedVisibleStart + 900000ms`;
это parent cap, не renewal child deadlines. В любой фазе более ранний child/parent
предел выигрывает. Checked elapsedRealtime, now>=deadline запрещает эффект.
Negative/rollback/overflow/clock Throwable → revoke/Stop; Error после bookkeeping
пробрасывается тем же объектом. Control poll≤250ms не зависит от main/native worker.

Каждое из трёх confirmation windows начинается после actual cleanup последнего
нейтрального prompt/output, deadline=anchor+45000ms. В него входят fresh route≤5000,
confirmation capture≤5000, decode≤30000 и own cleanup≤5000; parent не расширяет
прежний108 decode. На final decision нужно now<deadline и known paired cleanup.
Граничные44999/45000/45001 обязательны. Window/turn не перезапускается по partial.
PREVIEW и literal prompts имеют output cap60000ms, каждый prompt≤256UTF-16.
Системная suspension не даёт обещания физической остановки по wall clock:
при возвращении Tick/revoke должны опередить любые новые эффекты.

### Query, Send и отдельное согласие на речь

После existing validator051 замораживаются **точные отправляемые UTF-8 bytes**.
Связка каждого Send permit: current Session/Turn object, query SHA-256+byte length,
provider/config/cost revision, selection epoch и phase. Digest — защита от подмены
payload внутри приложения, не аутентификация говорящего. Нет NFKC/LLM rewrite
после preview; изменение query/config/route/session отзывает все permits.
Confirmation text сравнивается только trim+lowercase(Locale.ROOT), без substring,
partial/синонимов/угадывания моделью. Всё остальное означает отказ без retry.

Нейтральные literal prompts разрешены initial visible consent; arbitrary query
readback требует своего fresh PREVIEW_CONFIRM. Result TTS требует SPEAK_CONFIRM,
связанного с result text digest, request/source revision и тем же route/turn.
Send не даёт TTS; preview не даёт Send; согласие не наследуется другой фазой.
Используется заранее проверенный локальный offline русский TTS, не engine с
неизвестной сетевой обработкой. Нет отправки запроса в TTS до preview consent.
Подтверждения и PCM не попадают в поиск; сеть получает только frozen query.

Search permit после принятого final confirmation имеет TTL1000ms и тратится
ровно один раз на actual transport commit после свежих guards на его lane.
До commit Stop/expiry/revision mismatch → HTTP0. После commit сеть могла получить
bytes: Stop закрывает own job/transport, поздний результат не публикуется;
невозможно обещать отзыв уже переданных данных. TTS permit после принятого final
confirmation PREVIEW_CONFIRM либо SPEAK_CONFIRM имеет TTL ровно1000ms от этого
принятия и тратится один раз непосредственно перед own TTS request после свежих
guards. При now>=deadline запрос запрещён; постановка в очередь TTL не продлевает.
Двойной callback/late worker не создаёт второй commit. Неиспользованный permit
не переносится в другой job.

Никакого arbitrary-query текста в notification/diagnostics. Voice не является
аутентификацией: при lock допускается только явный этот web scope, не заметки/
личный контекст или запись. Автоматически распознать чувствительность query не
обещается; пользователь слышит точный preview и отдельно подтверждает передачу.
Пока нет approved scope/voice consent, такой locked branch выключен, а старые
foreground/notification paths сохраняют прежнее поведение.

### Владение, прерывания и очистка

Reusable106 wake driver и108 actual dictation operation/factory/supervisor работают
на прежних worker/shared authority, без второго native pool и copied resource owner.
Переход capture→decode/confirmation→TTS следует actual ownership contracts.
Own COMMUNICATION не считается звонком только по принятой104 mode classification;
чужой mode/call/silencing/unknown не превращается в valid route.

Каждая запись использует новый owned bounded PCM, никаких prefix/history/ring из
wake/TTS в command. После каждого TTS ждём actual output stop acknowledgement,
release audio lease, затем fresh route/capture и новую108 operation. Микрофон не
слушает пока TTS говорит; acoustic barge-in/голосовой Stop во время TTS не обещаются.
Проверка отсутствия buffered self-confirmation входит в integration AC.

Stop из visible UI/neutral FGS notification доступен всегда. Голосовой «стоп»
действует в capture фазах, не заменяет кнопки. Notification Stop привязан к own
process/session, stale Stop не трогает новый owner. Новый visible Start при busy
не вытесняет старый цикл. Звонок/VoIP, headset loss, silencing, privacy/permission/
focus/route loss, low memory/task removal/user/system Stop, deadline и process loss
сначала логически отзывают permits/fence/publication/consents, затем best-effort
cancel/cleanup без automatic resume/rearm. Разблокировка не выдаёт новые permits.

Cleanup пытается независимо: capture stop/release, decoder108 close/session/model/
actual finishUse, own search/summary cancellation/settlement, TTS stop/completion,
route/focus/callback/wake-lock release. Known требует actual acknowledgements и
отсутствие in-flight use; supplied boolean/.isBusy false/отсутствие PID не proof.
Held/failed/unknown шаг не освобождает чужой owner; earliest revoke anchors5000ms
cleanup. По deadline request quarantine до нового admission/complete; REQUESTED
уже запрещает entry. Original failure ledger/primaryError identity сохраняются,
secondary cleanup errors не маскируют primary и не дают false OFF. Late return
выполняет только own cleanup/wipe, не снимает quarantine и не публикует речь.
Процесс после смерти OFF; native outcome физически не объявляется доказанным.

## Границы реализации и доказательств

После accepted S/P: pure policy и один service coordinator; typed service consent
binding, narrow UI opt-in/status/Stop, service-mode branch104, own speech adapter
и own search adapter. Они используют актуальные validators/transport/summary и
publication/resource machinery, но не Activity-only wrappers с `true` facts.
Глобальный removal unlocked/resumed, смена model/provider, reset admission,
подмена current owner, автономный tool executor и hidden test mode запрещены.
Новые literal constructor/API declarations уточняет архитектор с tester до кода;
если для них меняются смысл/observability/лимиты — S/P принимаются заново.

#106 packaging/runtime и #108 settlement должны быть независимо приняты на
интегрируемых exact SHAs; их drafts/синтаксис/fixtures не доказывают native behavior.
#92 first actual quality FAIL и consumed H2 invocation сохраняются: этот S не даёт
новых eval runs/retries и не обходит quality gate. Сначала controlled adapter
integration, затем отдельно согласованные реальные dependencies/runtime.

## Критерии приёмки

Все AC **OPEN/NOT_RUN**; tester готовит конечную матрицу до кода.

| AC | Проверяемый продуктовый результат | Независимое доказательство |
| --- | --- | --- |
| VS-01 | Новый visible tap единственный issuer. Replay/background/null/stale/missing-permission/foreign Session→FGS/capture0; старые104/069/105/manual положительные и отрицательные исходы прежние. | Actual UI/service entry, manifest/source audit, malformed Intent/lifecycle, separate legacy regressions; synthetic facts не равны platform proof. |
| VS-02 | Один exact wake→known paired cleanup→fresh command; buffers/leases не перекрываются, stale READY/match не начинают command. | Actual coordinator controlled106/108 ports, held audio/native barriers и each partial cleanup; trace identities/attempts/counters, не fake prefilled UI. |
| VS-03 | Query preview consent, digest-bound Send и result TTS consent раздельны; без нужного final exact response effects0, successful turn даёт HTTP1/TTS-result1. | 3independent windows,44999/45000/45001, permit999/1000/1001, duplicate/foreign/cross-turn/config/query/source mutation, partial/no-speech/unknown and wrong phrase; exact request bytes/source revision. |
| VS-04 | Search→actual settled92 result/abstention→голосовой ответ и источники; offline/limit/transport/summary failure не выдаёт ложный ответ/новый provider/расход. | Controlled real coordinator paths с HTTP/LLM leaf fakes, current delivery fence и failure fixtures; actual provider/quality runs только отдельным finite grant после gates. |
| VS-05 | Stop/call/headset/privacy/focus/route/admission loss в любой фазе отзывает permits до новых commits, поздние completion не возобновляют цикл; unknown не выдаёт OFF. | Finite phase×interruption matrix, before/after commit barriers, original errors и own cleanup attempts/deadlines4999/5000/5001, REQUESTED/COMMITTED shared callers, stale notification Stop. |
| VS-06 | Background/lock cycle не запускает Activity, не раскрывает заметки/PCM/токены и не подтверждает себя TTS; process death не восстанавливает Session. | API33 actual visible Start→Home→lock с controlled source ports и real lifecycle/notification; Activity-launch count0, files/network/logs audit, no-TTS capture/flush proof; real mic reopen отдельным approved protocol. |
| VS-07 | Exact candidate проходит обязательные software checks и independent review; migrated106/108/92 bindings pinned, old guards и hardware UNKNOWN не скрыты. | Source inventory/independent API review, CI и applicable integration tests с exact APK SHA; каждый test отмечает real platform vs fake source. |
| VS-H | ASUS8GB/выбранная гарнитура действительно выполняют полный цикл при lock/музыке/звонках, с русским TTS и согласованными расходами/качеством. | Отдельный поздний аппаратный протокол, бюджеты RAM/latency/battery/thermal/accuracy до запуска. Всегда OPEN до actual evidence, эмулятор не заменяет. |

## Независимая проверка и откат

Теперь разрешены только этот draft и docs/diff check. ROOT назначает child issue,
архитектор закрывает literal API, другой tester пишет P по VS01–07/VS-H, independent
reviewer принимает exact S/P. Это не authorize/prepare_checks или runtime grant.

Откат — отключить новый mode, revoke own Session/permits, attempt-all cleanup;
при UNKNOWN сохранить quarantine. Затем revert только нового branch/adapters.
Не восстанавливать capture-only false cleanup, старые consent, Vosk fallback,
user data/models или consumed runtime budgets. Доказательства сохраняются один раз.
