# Запись решений спецификации #49

Версия записи 1.0. База `a2af1f074fb754f64855b11f53c3e00f32666580`.
Писатель прочитал AGENTS.md, agents/technical-writer/INSTRUCTIONS.md и TOOLS.md,
docs/spec-template.md, agents/templates/handoff.md на указанном HEAD; HEAD совпал.
Область записи — эта запись и docs/specs/049-full-speech.md. Продуктовый код, GitHub,
commits, Make, Android и телефон не изменялись/не запускались писателем.

## Входы и роли

- Владелец отложил аппаратную проверку и запросил продолжение продукта.
- Issue49: полное чтение выбранной заметки/завершённого ответа, отдельный start/stop,
  явная граница системного TTS, неизменные старые guards/tests, без новых моделей.
- Изучены docs/specs/017-speech-output.md, SpeechSession/Coordinator/Driver,
  VoiceQuestionActions, VoiceMemoryActions, MemoryActivity, LocalAnswerActivity,
  MemoryRepository и LocalAnswerPolicy текущей базы.
- Исследовательский отчёт /tmp/samantha49-speech-research.md SHA256
  `37d4143ce4971673e7b26e41afc50c5f2fb020d9d40f69391fefa8655b2e1df5`
  прочитан целиком; primary API links перенесены в спецификацию. Проверки веба
  выполнял исследователь, писатель не выдаёт чтение отчёта за собственный browse.
- Формальные роли: technical_writer=full-speech-writer; architect=root;
  developers=[full-speech-core-developer, full-speech-app-developer];
  tester=process-tester; reviewer=full-speech-reviewer; integrator=root.

## Принятые архитектором решения до кода

Отдельный FullSpeechPolicy/Plan/Session/Request и закрытый FullSpeechError, legacy
SpeechMessage/SpeechSession5/5/60 и errorenum не меняются. Точные методы/fields
нового core и driver extensions зафиксированы в спецификации для параллельных
областей core/app. Один current chunk, done требует issued+begin+onStart;
intermediate done допускает ровно следующую выдачу, finaldone→STOPPING.

Driver.speakText defaultfalse/maxTextLength default0/Listener.onStopped defaultnoop;
native override имеет wholeplan runtime-cap preflight после init до первого текста,
и voiceidentity/localinstalled/cap recheck на каждой отправке. OnStop неуспех.
AudioRuntime lease/worker, stickycleanupquarantine сохранены; новый fullcleanup
watchdog5s независим от зависшего Binder, lateworker всёравно пытается nativecleanup,
но не очищает stickyquarantine. Native errors отображаются в safe enum без текста.

Три источника: noteMemory, textanswer и voiceanswer. DONE и LIMIT пригодны с явной
пометкой LIMIT; остальные статусы не дают speech offer. У LLM финальный status
может прийти с text=null отдельно от последнего text callback: UI хранит текст
только своего текущего поколения и связывает его с finalstatus. Poll не создаёт
новый offer/consent и не возвращает устаревшие ответы.

StrictUTF16/nonblank, max65536UTF8bytes и65536UTF16units, части512UTF16, max128,
joinoriginal/no trim. Init5s/route5s/chunk60s/whole1200000ms до finaldone/STOPPING;
cleanup отдельно5s. Firstchunkclock startsfirstconfirmRoute; intermediateaccepted done сразу запускаетclocknextchunk, subsequentconfirmRoute/begin не продлеваютего; pendingguards входятв60s. Eventprocessingпроверяетtotalсрокпервым; TOTAL_TIMEOUT имеетприоритетприравенстве. STOPPING tick/cleanupComplete учитываютсобственный5sdeadline, latecleanupнепревращаетquarantineвуспех. На deadline boundary событие уже просрочено. В STOPPING whole
не переписывает подтверждённый finaldone. Payload refs снимаются без zeroizationclaim.

До положительного consent нет driverinit/lease. Consent одноразовый на exact
sourceidentity/generation/snapshot/headset. Согласие не переживает stop; актуальный
видимый offer может остаться для нового ручного диалога. Screenleave/privateclear
убирает все ссылки. OwnAlertDialog focusloss не равен host revocation; после его
dismiss native запуск требует нового focus/RESUMED/unlock/identity/route check.

Новые Memory/LocalAnswer playback не требуют microphone/notification/FGS. Bluetooth
CONNECT только для выбранного SCO/BLE, wiredUSB не блокируется самим отсутствием
Bluetooth grant; список сначала запрашивается безопасно, SecurityException даёт
понятный отказ, CRUD не зависит от audiopermissions. Voicehost сохраняет прежние
ASR guards. Explicitpermissionbutton без scan/pair. Network/physicalroute пределы
обязательны в consent и пользовательской документации.

Версия0.6.0/code7, только два поля версии в app/build.gradle.kts, pins не менять.
Обе ABI/noGGUF/debug-test-release/productionprivacy проверяются. Root сохраняет
точный acceptedcandidate debugAPK отдельно с SHA/sourceproof. Kitr2/manifest0.5
не перепаковывается. README/docs/full-speech.md обновляются при реализации.

После acceptedcandidate ordinary merge вintegration с expectedparents/tree, один
точный postmergeCI/check+android+ui и отдельная сверка доказательств/closure/report.
Core journal остаётся acceptedcandidate, intermediateintegration не main_ci.
Hardware appendix вне обязательных softwareAC по прямому решению владельца;
родительские аппаратные вопросы и39BLOCKED/44UNKNOWN остаются открытыми.

## Отозванное замечание писателя

Первоначально писатель предположил коллизию max65536UTF16/max128chunks при
surrogate-safe split, но предложенный пример превышал совместный UTF8 byte bound.
Замечание снято до принятия; пределы архитектора не менялись. Это не продуктовый
дефект и не воспроизведённый отказ реализации.

## Передача и статус

Версия1.0 подготовлена, но не принята писателем. Открытых архитектурных выборов нет.
Отдельный тестировщик готовит docs/process/049/test-plan.md/cases с expected results;
затем независимый reviewer принимает точные версии обоих документов до code.
Документы могут потребовать уточнения по замечаниям tester/reviewer. Каждый такой
контрактный diff до зависимого кода получает новое независимое принятие.

Будущие checks/CI/merge не выполнены писателем. Хеши точных документов сообщает
интегратору внешний отчёт. Software AC не доказывают реальный голос, сеть движка,
физический выход или пригодность основного ASUS.

## Уточнение precode review до коммита документов

Общее «закрытие диалога» в Memory host hook уточнено без нового продуктового
требования: закрытие delete-dialog отзывает прежний source/чтение, negative/back
не меняет память. Успешный dismiss подтверждённого consent не отзывает identity:
согласие потреблено, перед запуском повторяются прежние source/snapshot/headset
checks. Negative/back/dismiss consent без positive только снимает согласие и не
запускает речь; актуальное видимое предложение может потребовать новый диалог.
Это снимает противоречие host hook с уже заданным positive-consent запуском.
