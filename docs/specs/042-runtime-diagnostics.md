# Ограниченная диагностика голосового runtime-теста

Задача: #42. Версия: v2, проект совместимого уточнения, НЕ ПРИНЯТ.
Историческая v1 сохраняется; revision не меняет разрешение реализации F задним числом. Отдельный PR в integration/android-process.
Пути документов: docs/specs/042-runtime-diagnostics.md и
docs/process/042/test-plan.md.
Автор документа: migration-writer; архитектор/интегратор: root.
База: `32d60736315ada0f5eee6d669b5b7e1c1a15cbec`, target
`integration/android-process`. По исходным проверкам дерево базы равно candidate
`15f2586c18435088f905854135f8a84f91c7d0bc`. Новая ветка — отдельное ограниченное
исключение из main-base, поскольку Android stack ещё не принят в main.

Прочитаны AGENTS.md и фактические agents/technical-writer/INSTRUCTIONS.md,
TOOLS.md и два независимых отчёта developer/tester о runtime-отказе #39.
Исходные отчёты интегратор сохраняет в private Git artifacts вместе с первичным RED;
они не содержатся в продукте. Документ не принимает свою реализацию.
Отдельный tester готовит план AC-01..AC-08; reviewer принимает точный doccommit
обоих документов до зависимого кода. Подготовка документа не разрешает реализацию.

## Подтверждённая проблема и неизвестное

В [postintegration run51779763334](https://github.com/Poltava49/stella_android/actions/runs/51779763334) suite завершился103 tests/1failure/0errors/0skips.
VoiceQuestionRuntimeTest не дождался непустого accessibility-поля за45000мс.
Редактирование и Qwen-проверки после этого assertion не достигнуты. Закрытие
ActivityScenario произошло после исчерпания ожидания; ранний lifecycle stop как
причина не доказан. Trim в других PID не доказывает trim процесса Саманты.
[Passing candidate run51776183997](https://github.com/Poltava49/stella_android/actions/runs/51776183997)
и одинаковые деревья сами по себе не доказывают
flaky test, инфраструктурную причину или отсутствие дефекта production.

Первопричина исторического отказа неизвестна. Нет данных, различающих decode
error/timeout/cancel, недоставленный callback и заполненное, но недоступное
accessibility-поле. Эта задача добавляет наблюдение, а не исправляет первопричину.
Первичные логи/RED и оба отчёта сохраняются без изменения и задних дат.

## Цель, область, запреты

Только test-side изменение
`app/src/androidTest/java/com/samantha/assistant/VoiceQuestionRuntimeTest.kt` и
один небольшой test-only helper и его focused тесты в том же androidTest source set,
если нужны для изоляции formatter/sink/main-sample. Новая диагностическая подсистема,
реестр, service, generic recorder или переиспользуемое production API не создаются.
Документы спецификации, плана и итоговых доказательств допустимы в отдельной задаче.
Для будущего G допускается дополнительно только принятый D0: C spec/план и
собственная042 revision/план по точной compatibility карте ниже. Никаких новых
изменений уже реализованного test diff относительно F эта revision не разрешает.
Новые production hooks, зависимости, ресурсы, разрешения, telemetry, APK версии,
модели, runtime/native код, workflow, timeout и Make-профили не меняются.
Не выполняются действия на ASUS или другом пользовательском устройстве.
Instrumentation разрешён только на прежнем одноразовом CI-эмуляторе.

Сохранить реальный лицензированный WAV → настоящий Vosk/coordinator → production
callback/showProposal → редактирование review → отдельный explicit ask → настоящий
Qwen/JNI. Не подменять semantic boundary presentation-проверкой или наоборот.
Прежний oracle — UiDevice.hasObject по voice_question_input с nonblank TEXT,
ожидание ровно45000мс. Он не заменяется прямым чтением EditText или callback-count.
Все исходные assertions остаются, включая русский текст, wipe, release ownership,
ноль Qwen handles до подтверждения, edited prompt, single native session после
двойного нажатия, native result, непустой корректный ответ и отсутствие memoryfile.
Decode30000мс, test300000мс, Qwen await120сек и guards/cancellation не меняются.
Не добавлять sleeps, retries, повтор распознавания или автоматическую прокрутку.

## Контракт наблюдения

Test удерживает ссылку на тот же production DictationSession, который получен
reserve/bindSession и передан decode. Ссылка не заменяется synthetic session.
В test callback оборачивается только существующий вызов activity.showProposal:
атомарный entered++ до вызова, exited++ в finally. Изменять callback result,
подавлять его исключение, повторять вызов или менять listener/coordinator нельзя.
Счётчики относятся лишь к этому case/session; это не наблюдение внутренних native
шагов или недоставленного callback. Owner-token не публикуется: достаточно
sessionPresent и callbackSourceMatchesRetained boolean.

Ровно две обязательные точки попытки snapshot внутри живого scenario:

1. Сразу после исходного45000мс wait, при true или false, до исходного assertion.
   Результат исходного wait сохраняется неизменным; snapshot не запускает wait снова.
2. Внутренний finally тела scenario на любом достигнутом выходе success/failure,
   до ActivityScenario.close и до внешней отмены/cleanup. Повторный snapshot в этой
   точке отличает review-состояние от состояния после Qwen/позднего assertion.

Если setup падает раньше создания scenario/session, допускается одна bounded
запись unavailable с point=setup; отдельного поля stage нет. Нельзя объявить её полноценным
snapshot activity или приписать setup-отказ decoder. Всего максимум3 записи/case.

Часть view читается только на main thread без изменения views. Session snapshot
читается через существующий accessor; counters — атомарно. Это последовательное
наблюдение, не транзакционный snapshot всего production состояния. Не вызывать
session.tick/cancel/complete/canPresent ради диагностики, не удерживать production
locks и не запускать worker barriers или дополнительные idle waits.

Для main-thread sample post используется общий лимит2000мс на одну попытку,
без бесконечного runOnMainSync/onActivity ожидания. При отказе/таймауте остаются
безопасные non-view поля; существующие sample/diagnostic_error отражают
unavailable/timeout, все ненаблюдённые view-поля равны null. Поля viewSample нет. Поздний task после
таймаута/начала close проверяет test-local отмену и не читает Activity. Не ждать
его повторно. Эти2000мс не продлевают45000/30000/300000мс deadlines и не разрешают
перезапуск операции. Diagnostic path не меняет production state и scheduling gates.

## Закрытые поля и приватность

Выход — test-only logcat JSON под фиксированным tag `SamanthaVoiceRuntimeDiag`, максимум2048 UTF-8 bytes на
snapshot и6144 bytes/case. Никаких files/screenshots/view hierarchy dumps.
Один объект содержит только заранее заданные primitive поля или null:

- schema_version=1, case="voice-question-runtime", point=review_wait/test_exit/setup;
- sample=ok/partial/unavailable/timeout, outcome=pass/fail/unknown;
  outcome для review_wait — сохранённый результат исходного wait: true→pass,
  false→fail. Для test_exit — исходный исход тела до close: нормальное завершение
  всех assertions→pass, выход с исходным Throwable→fail. Для setup или
  ненаблюдаемого исхода — unknown. Это не итог suite, не диагноз и не вывод о
  первопричине; reporter не меняет данный результат.
- pid; elapsed_ms относительно старта case; все времена0..300000;
- session_present, callback_source_matches_retained, phase, error;
- callback_entered, callback_exited; целые saturating counters0..1000;
- dictation_busy, audio_busy, pcm_present, pcm_wiped;
- qwen_created, qwen_generated; целые0..1000;
- activity_state из существующего lifecycle enum либо null;
- permissions_ready и unlocked как boolean/null, только через read-only platform
  проверки, без запросов разрешений и без callbacks/side effects;
- input_present, input_nonblank, input_visibility, input_is_shown;
- input_width/input_height, global_rect_available и четыре coordinate поля;
- ask_present, ask_visibility, ask_enabled;
- scroll_y, viewport_width/viewport_height и font_scale либо null;
- diagnostic_error только none/main_unavailable/timeout/read_failed/size_limit.

phase/error — только существующие enum names; неизвестный enum не превращается
в произвольный toString. Размеры0..16384, coordinates/scroll−65536..65536;
выход за диапазон → null/partial, не исключение. font_scale — конечное число
0.1..10, максимум2 десятичных знака. PID положительный integer.
Точная схема закрыта: schema_version — integer1; case/point/sample/outcome и
diagnostic_error — перечисленные строки, без иных значений. pid — positive integer;
elapsed_ms — integer0..300000. session_present — boolean. callback_source_matches_retained,
dictation_busy, audio_busy, pcm_present, pcm_wiped, permissions_ready, unlocked,
input_present, input_nonblank, input_is_shown, global_rect_available, ask_present,
ask_enabled — boolean|null. callback_entered/callback_exited/qwen_created/qwen_generated
— integer0..1000. phase — CONNECTING/CAPTURING/WAITING_FOR_RELEASE/DECODING/COMPLETED/
CANCELLED/FAILED|null. error — ROUTE_TIMEOUT/INVALID_PCM/EMPTY_AUDIO/NO_SPEECH/
TRANSCRIPT_LIMIT/DECODE_TIMEOUT/ROUTE_LOST/CAPTURE_ERROR/CLEANUP_ERROR/ENGINE_ERROR/
BUSY|null. activity_state — INITIALIZED/CREATED/STARTED/RESUMED/DESTROYED|null.
input_visibility и ask_visibility — visible/invisible/gone|null.
input_width/input_height/viewport_width/viewport_height — integer0..16384|null.
Четыре coordinate поля имеют ровно имена global_left/global_top/global_right/
global_bottom; вместе с scroll_y это integer−65536..65536|null. font_scale — finite
number0.1..10|null с максимум2 знаками после точки. Все перечисленные ключи
присутствуют ровно один раз; отсутствующие наблюдения — null, кроме фиксированных
идентификаторов и enum diagnostic status. Unknown keys/types, arrays, nested objects,
NaN/Infinity и произвольные строки запрещены.

Nullable sample не должен выдавать отсутствие наблюдения за false или success.
Идентификаторы views фиксированы тестом, не сериализуются из UI.

Запрещены transcript, PCM/WAV/samples, recognized/confirmed text, prompt, answer,
text length/hash, proposal.toString, modelpath, filesystempaths, package dumps,
window title, exception messages/stacks и любая пользовательская информация.
pcm_wiped — лишь boolean проверки уже удерживаемого PCM; не копировать buffer.
Нельзя сериализовать DictationSession/Throwable/View целиком. Serializer принимает
только маленький типизированный snapshot DTO: фиксированные enums, bounded numbers,
booleans и nullable варианты. Входы String, Map, Any, произвольные keys/values,
Throwable, View, Session или byte buffers не допускаются. Строковые литералы case/
tag/keys заданы внутри formatter; enum names берутся только из типизированных enum.
Внутренний JSON builder может использовать только эти фиксированные поля. JSON строится из
whitelist полей; ошибка сериализации выдаёт фиксированную bounded unavailable
запись, а не сырой payload. Никаких дополнительных внешних uploads или сетевых
каналов: прежний CI уже сохраняет test logcat. Production APK диагностики не содержит.

## Ошибки, отмена, неизменность oracle

Reporter не бросает исключений в test/production callback. Ошибка чтения/записи
или отсутствующий view остаётся диагностическим статусом. Исходный Throwable
assertion/runtime/cleanup не заменяется reporter-исключением и не поглощается.
Если исходный wait=false, исходный assertion всё равно падает, даже когда snapshot
показывает nonblank view или успешный callback. При success исходный тест выполняет
все прежние assertions; diagnostic unavailable не превращается в успех приёмки
диагностики. Неполные обязательные доказательства оставляют соответствующий AC open.

Проверки reporter выполняются на синтетических безопасных полях/контролируемых
ошибках без подмены decoder в исходном runtime case. Приватный sentinel-текст,
если нужен для проверки whitelist, синтетический; его отсутствие в output проверяет
tester. Тестовые faulty observer/clock/sink не включаются в production.

## Критерии приёмки

- AC-01. Diff ограничен test-only диагностикой и документами; все прежние assertions,
  engines,45s/30s/300s/120s deadlines и guards сохранены. Проверка: независимый
  diff baseline32d6073, build/lint и инвентарь исходного oracle.
- AC-02. Snapshot использует удержанный real session и callback entered/exited
  вокруг исходного showProposal ровно один раз; снимается до close при wait=true
  и false, а также при позднем assertion/setup failure. Проверка: отдельные
  детерминированные тесты обеих веток и точных точек cleanup.
- AC-03. Reporter main/read/sink/serialization failure и timeout не меняют исходный
  false/Throwable и не повторяют wait/callback/decode. Все попытки/выходы bounded,
  поздний main task после закрытия не читает Activity. Проверка: synthetic failures,
  fake clock/sink/main dispatcher, assertion identity и отсутствие side effects.
- AC-04. Выход содержит только whitelist primitives/null,≤3×2048bytes, без запрещённых
  данных, paths/messages или raw buffers. Проверка: adversarial synthetic sentinel,
  enums/null/bounds/large sink/error tests, независимый просмотр реального output.
- AC-05. Исходный realVosk→explicit edited review→realQwen case сохраняется в полном
  Android/UI наборе; диагностический запуск не пропускает failures. Проверка:
  прежние103 tests/25PNG по именам плюс N новых reporter tests,0skips, actual CI logs
  и snapshots; N фиксируется по реальному инвентарю после реализации, не угадывается.
  Failed original oracle остаётся failed CI; snapshot — наблюдение, не GREEN.
- AC-06. Сохранены исходный RED/run51779763334 и causal reports. Разрешена одна
  обоснованная диагностическая CI-попытка нового candidate с принятым наблюдением,
  не повтор того же SHA ради зелёного статуса. Проверка: task/run SHA, решение
  до запуска, actual результат. Новый success не объявляет историческую причину
  установленной или production дефект исправленным.
- AC-07. До merge отдельный tester проверил код, reporter tests и logs; независимый
  reviewer принял тот же exact candidate, что обязательный завершённый успешный CI.
  Для нового G все042 candidate проверки, tester/reviewer/CI receipts выполняются
  заново; F evidence не переносится. Target/expected head G/base M/разрешение сверены. Неуспех original runtimecase
  блокирует принятие candidate и merge, даже если диагностика полезна.
- AC-08. После разрешённого merge отдельно сверены actual parents/tree/targetref и
  dispatch CI точного T, snapshots/исходные oracle и отдельный042 postreport
  с собственной AC-картой по compatibility разделу ниже. Вся диагностическая
  задача остаётся открытой до postintegrationreport. Это не main_ci/integrated,
  не аппаратная приёмка и само по себе не закрывает #39 или не разрешает код #40.

## CI-попытка и дальнейшее решение

Один новый run оправдан изменением наблюдаемости после двух независимых разборов,
которые показали конкретный пробел доказательств. До запуска нужны принятые
спецификация/план, reporter проверки, точный candidate и решение интегратора.
Слепые rerun того же candidate или неограниченный перебор окружения запрещены.
Если run снова падает, сохранить snapshot+первичный Throwable и разобрать причинную
ветку; новый fix/контракт требует отдельного causal RED и независимого принятия.
Если проходит, snapshot характеризует только этот run. Не называть проблему flaky
или устранённой. Следующая попытка/действие требует нового конкретного обоснования,
не автоматического повтора. Postmerge dispatch — отдельная обязательная проверка
нового merge SHA после принятия candidate, не rerun для сокрытия первого отказа.

## Фазы процесса, зависимости и откат

Нормализованный candidate Bundle содержит только premerge AC-01..AC-07.
AC-08 — отдельная обязательная postintegration часть полного плана, не условие
candidate accepted. В candidate metadata нет обещания уже совершённого merge;
полная задача остаётся открытой до AC-08-report. Это разделение фаз, не waiver.
После независимых тестов/review/CI journal может достигнуть accepted. Полная задача
закрывается только отдельным AC-08-report; journal не получает integrate #31,
поскольку target не main. Если CI падает, candidate не принимается и журнал честно
blocked, диагностика может быть сохранена как полезное непринятое изменение.

#39 whole/postintegration остаётся blocked до отдельно принятого разрешения отказа;
#40 зависимый код остаётся blocked. Новая задача не меняет эти условия даже при
успешной диагностике. Откат — новый revert-коммит только диагностики в отдельной
ветке с review/diff/проверками, без reset/forcepush, изменений телефона или удаления
исходных artifacts/journal. Исторический root cause остаётся unknown до доказательств.

## Совместимость с новым corrective предметом C (#45)

Эта v2 — точное ограниченное расширение документов и интеграционного subject,
не runtime fix и не признание старого039 завершённым. До принятия v2, её полного
пересмотренного плана, нормализованных metadata042 и C spec/плана/metadata прежний
hold действует. F остаётся условным компонентом до actual completed exact CI,
отдельных tester/reviewer и принятия. Документы можно готовить параллельно;
зависимые merge/G/T операции до actual F и D0 acceptance запрещены.

Единственный граф: D0 создаётся отдельным docs-коммитом от exact M
`32d60736315ada0f5eee6d669b5b7e1c1a15cbec`; после независимого принятия обычный
merge D0 в exact F `f6768cd9c0c2c30a809ffab09d135c3fd5868097` образует G с
родителями [F,D0]. PR43 получает head G/base integration/android-process с
ожидаемым actual targetref M. После полной новой042 candidate приёмки G и отдельной
candidate C приёмки тот же PR43 обычным merge образует T с родителями [M,G],
tree(T)=tree(G), actual targetref=T. Иной граф/parent/subject требует новой revision
до действия; никакого squash/rebase/cherry-pick/reset/force или выбора T43.

Разрешённый diff G против F — ровно четыре файла принятого D0:
docs/specs/045-corrective-integration.md,
docs/process/045/test-plan.md,
docs/specs/042-runtime-diagnostics.md,
docs/process/042/test-plan.md. Собственные строгие metadata042 и C хранятся вне
проверяемого дерева в private Git artifacts, связаны с document_commit D0 и
actual G после его появления. Самоссылочный committed SHA не конструируется.
Test diff M..G побайтно равен M..F. Production, workflow/Make, engines/models/assets,
dependencies/permissions, deadlines/guards и все reporter privacy/schema лимиты
этого полного документа неизменны. Другие файлы/новый test fix запрещены.

D0 не выдаётся за предкодовое разрешение F: F имел принятые v1 spec/план и
собственную историю. При новом G все042 candidateAC01..07, code/test/CI receipts и
provider bindings относятся заново к exact G, не наследуются от F. Совместимость
не принимает F или G одним наличием документа или чужим accepted boolean.

На G обязательны полные три jobs check/android/ui, Python/process/asset checks,
core/JaCoCo/lint/APKs, coverage thresholds, настоящий Vosk→productioncallback→
explicit editedreview→реальный Qwen,103 прежних Android tests плюс22 reporter
(всего125 выбранного F),25PNG и две полноценные runtime записи review_wait/test_exit:
sample=ok, diagnostic_error=none, outcome=pass, остальные поля проверены042 plan.
Синтетические snapshots error-path тестов не заменяют эти real записи. Инвентарь
сверяется по именам/assertions; несоответствие F требует уточнения до интеграции.
Никакие skips/mocks или рост timeout не допускаются. Полная CI/review G проводится
после actual принятия F и D0; старый CI F не доказательство G.

Затем один workflow_dispatch exact T на integration/android-process проверяет тот
же полный набор и runtime записи. Один actual T/run разрешено использовать в ДВУХ
раздельных postintegrationreport:042AC08 и C postconditions. Их subject и gates
заранее одинаковы; отдельные AC-карты, tester observations и reviewer decisions
обязательны. Никакого общего bool PASS вместо двух отчётов. До successful actual T
и собственного postreport #42 остаётся OPEN; журнал042 после G accepted, без
core integrate/main_ci на промежуточной ветке. Успех G не заменяет dispatch T.

Предел будущих запусков C: один предусмотренный candidate G и один обязательный
postmerge T. Это новый заранее принятый предмет интеграции, не повтор failed M
или F ради GREEN. Первый failure/unknown/missing останавливает следующий этап,
логи сохраняются; изменение docs/SHA само по себе не разрешает следующий retry.
Дополнительный запуск требует нового конкретного обоснования и независимого
решения. Эти действия не стирают лимиты прежних диагностических попыток042.

Исторический M/run51779763334 остаётся failed, причина UNKNOWN. Старый039AC08 не
PASS; #39 и #44 остаются OPEN, journal39 BLOCKED rev8
без recover/смены истории. Репортёрские дефекты042 не являются установленной
причиной старого ASR-отказа. Reviewer до D0 integration отдельно принимает границу
нового software предмета при сохранённом риске; advisory о принципе не заменяет
его решение по точным документам. Main/PR28/issue27, hardware и данные неизменны.
Код40 остаётся blocked по действующей040; эта revision не обновляет её зависимость
и не готовит её новый контракт. Успешные F/G/T не доказывают историческую причину,
устранение production дефекта или аппаратную приёмку.

## Поддерживаемый путь журналов #31 для revision042 и C45

Этот порядок использует только существующие операции/переходы #31. Он не
обходит document binding, E_ANCESTRY или проверки candidate. До любых переходов
нужен фактически принятый exact F по v1 #42: actual completed CI и независимые
tester/reviewer receipts. Интегратор архивирует полные v1 Bundle, evidence и
receipt bytes/pins, journal entries/HEAD/state/revision и фактические Git SHA.
Архив и прежние hashes сверяются; история v1/F не удаляется и не перепривязывается.
Условный F в проекте документа не является выполнением этого барьера.

После реальной приёмки F создаётся отдельный новый v2 Bundle042,
document_commit=D0, с hashes принятой042 v2 spec/plan и проверенными metadata.
В нём first_implementation_sha=null, candidate_sha=null, evidence=[]: прежние
v1/F evidence не копируются как доказательства новой revision. Append-only
invalidate_documents получает этот NEW v2 D0-bound Bundle и прежний actual state
accepted F с актуальными expected_revision/head. Старый v1 Bundle нельзя подавать
для этой операции: неизменные document/spec/plan bindings вызывают E_BINDING.
Полный новый plan допустим на invalidate_documents; затем prepare_spec использует
новый Bundle с plan=null, а prepare_checks — с полным новым plan. Таким образом
переход в spec_draft не подменяется повторным принятием старых документов.
Сначала сверяются actual state и результат операции; unknown outcome не повторяется
вслепую. Далее prepare_spec → prepare_checks → authorize привязаны к точным
D0/doc/plan/metadata и новым действительным независимым решениям. Документы
принимаются до зависимой операции. update_candidate сам по себе не используется
для замены document binding.

Append-only registry сохраняет все прежние evidence IDs. Для новых042 v2 evidence
используются только новые уникальные IDs с prefix issue42-v2-; старые issue42-*
не переиспользуются даже после invalidate_documents: это E_EVIDENCE_CONFLICT,
а не основание чистить registry/history или менять API. Prefix — правило новых
ID этой revision, не способ аутентификации. C45 использует отдельный task и свои
уникальные IDs. После каждого принятого шага сохраняются реальные revisions/heads.

Все042 v2 переходы выполняются в ТОМ ЖЕ существующем journal42 в worktree
`/Users/trofimchukden/Desktop/projects/samantha-runtime-diagnostics-worktree`,
где реально принят v1/F. Git metadata paths в linked worktree являются
worktree-private. Интегратор получает путь штатным Git-resolved metadata_path
действующего инструмента и Git rev-parse --git-path для его фактического имени,
сверяет task42/state/revision/HEAD с сохранённым v1 head и immutable entries.
Абсолютный внутренний subpath не угадывается. D0 docs-worktree не получает пустой
journal42 вместо существующей истории. Нельзя копировать, сбрасывать или очищать
journal ради новой привязки. Git commit objects D0 доступны в общем repository;
доступность D0 проверяется без смены места журнала. Отдельный task journal45
может находиться в том же runtime worktree, не заменяя task42 или task39.

Только после actual F acceptance и принятия/authorize точного D0 допускается
обычный merge D0 в F, образующий G. Для v2 #42 start получает
first_implementation_sha=G и candidate_sha=G. Это первая зависимая ИНТЕГРАЦИОННАЯ
операция новой revision, а не первый код диагностического компонента F.
D0 является предком G; это проверяется настоящим Git. Ни D0, ни новый журнал не
объявляют разрешение реализации F задним числом. Отдельный journal45 проходит
свои prepare_spec/prepare_checks/authorize по C45 Bundle D0-bound, затем start
с first_implementation_sha=G и candidate_sha=G как первой операции C45.

Результаты переходов, actors/provider observations и Git bindings сверяет
интегратор действующими функциями #31; строки этого документа не являются готовым
запросом API или подтверждением исполнения. Если реальный state/schema/ancestry
не допускает названный переход, зависимые действия останавливаются для разбора
root и независимого reviewer; не подменять IDs, hashes, expected head, документы
или API ради успеха. Изменений публичных функций/схем/provider не допускается.

После новых exact G checks/CI/review каждый собственный журнал042 v2 и45 может
достигнуть accepted. Postintegration T подтверждается двумя отдельными отчётами,
не core integrate/main_ci промежуточной ветки. Journal39 BLOCKED revision8 не
затрагивается: никакого recover, invalidate или принятия старого M по потомку.
