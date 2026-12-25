# Ограниченная диагностика голосового runtime-теста

Задача: #42. Версия: v1, проект до принятия. Отдельный PR в integration/android-process.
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
  Target/expected head/base/разрешение сверены. Неуспех original runtimecase
  блокирует принятие candidate и merge, даже если диагностика полезна.
- AC-08. После разрешённого merge отдельно сверены actual parents/tree/targetref и
  dispatch CI точного merge SHA, snapshots/исходные oracle. Вся диагностическая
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
