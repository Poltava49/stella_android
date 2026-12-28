# #83: предварительная оценка проверяемости

Роль: независимый tester `mvp_acceptance_planner`. PRELIMINARY / NOT ACCEPTED.
База `1496cd46401cfaba02ca0171614cfdade2d5c7c4`, ветка `test/83-wake-service-plan`.
Worktree перед работой clean. Exact S83 ещё не получена: это source/testability notes,
не финальный P83, не новый контракт и не разрешение реализации. Продукт/тесты/CI не менялись.

Прочитаны AGENTS.md, tester INSTRUCTIONS/TOOLS, принятая S81v1.2,
[S52](../../specs/052-voice-activation.md), [S69](../../specs/069-wake-invocation.md),
[research74](../../research/074-locked-screen-activation.md), actual app/core на указанной базе.
Подготовка только read-only source analysis; Gradle/build/native/emulator/network/CI не запускались.
Все software runtime и аппаратные результаты OPEN / NOT_CHECKED. Финальный план — после exact S83.

## Что есть в базе и чего пока нет

- `core/.../WakeServiceSessionPolicy.kt`: принятая pure authority с claim, typed ACK,
  deadline, revoke, sticky ERROR. Не наблюдает Android и не исполняет эффекты.
- `app/.../AudioDiagnosticService.kt`: реальный microphone FGS для diagnostic/dictation;
  notification Stop привязан к owner/token; route проверяет capture source и communication sink;
  samples очищаются, cleanup пытается каждый release. Это не готовый wake service.
- `app/.../AudioRuntime.kt`: общий owner namespace, AudioOwnership и единственная audio HandlerThread.
  Stop/watchdog, ожидающие тот же blocked worker, не докажут своевременный логический revoke.
- `app/.../DictationCoordinator.kt`: резервирует inference до capture; pending capture ACK
  адресован token+owner; фактическое завершение native worker удерживает lease до finally.
- `app/.../VoskOfflineDecoder.kt`: recognize принимает полный CapturedPcm, не новый streaming
  wake lifecycle. Model/Recognizer принадлежат одному worker; finally zeroes PCM/chunk.
  Нельзя объявить этот метод готовым wake decoder или выполнить новый ASR эксперимент ради notes.
- `core/.../AudioOwnership.kt`: DIAGNOSTIC/DICTATION/SPEECH, identity owner и sticky quarantine.
  `InferenceOwnership.kt`: DICTATION/LLM, identity lease и sticky quarantine. Wake kind/wiring
  пока отсутствуют; отдельный принятый контракт должен определить совместимость и владение.
- `app/.../SamanthaApplication.kt`: memory callbacks отменяют dictation/LLM, wake не подключён.
  `AndroidManifest.xml`: только AudioDiagnosticService microphone, нет wake service/VIS.

## Уровни доказательства

| Уровень | Что действительно можно проверить после принятия S83 | Чего такой результат не докажет |
| --- | --- | --- |
| Pure coordinator / controlled driver | Детерминированные input snapshots, очереди, leases, claim order, deadlines, exception/cleanup paths, late callbacks, PCM zeroing по spy buffers | Реальный microphone capture, выбранную headset source, acoustic keyword, OS permission enforcement |
| Android instrumentation с controlled driver | Настоящие Activity/service lifecycle, explicit Intent/manifest, framework FGS promotion, notification content/Stop PendingIntent и их dispatch, отсутствие Activity launch после Match, UI opt-in/Stop; отдельно реальные доступные permission/keyguard/navigation события | Fake driver не становится реальным recorder/Vosk; simulated route/call/silence не дают device PASS; голый вызов onStartCommand вручную не framework FGS proof |
| Instrumentation с доступной реальной платформой | Фактический permission refusal, отсутствие capture при missing headset, actual service/notification/task state; release наблюдаемого ресурса, если среда его предоставляет | Emulator без selected headset не доказывает positive headset capture; API33 не доказывает runtime34–36/OEM |
| ASUS и выбранная гарнитура | Route source/sink, wake acoustic precision/misses, screen-off/keyguard continuation, BT/multipoint, calls/VoIP/silencing, battery/thermal/RAM и main-phone coexistence | Один удачный запуск не доказывает always-on или все OEM/OS; отдельные бюджеты/протокол ещё обязательны |

У каждого будущего evidence явно указать слой: actual framework / controlled driver / hardware.
Observed success одного слоя не переносить в другой. Screenshots подтверждают UI, а не физический
route/cleanup. Численные акустические/ресурсные пороги S83 не придумываются этими notes.

## Критические fault fixtures для exact будущего контракта

1. Explicit foreground/unlocked admission → pending service start → Home/lock/screen-off
   до фактического исполнения. Проверять повторный actual platform snapshot и claim непосредственно
   перед side effect; stale queued start после Stop запрещён. Только подтверждённое LISTENING
   по81 допускает context loss. Ни роль assistant, ни launch, ни granted permission сами не opt-in.
2. Согласие и выбранное устройство изменились между UI и startForeground/capture. Нет default
   handset fallback. Started нельзя выводить из одного startForeground или recorder constructor:
   exact S83 должна определить наблюдаемый composite readiness barrier и mapping failure.
3. Реальное notification Stop: current owner работает; saved old PendingIntent, foreign owner,
   repeated tap, replacement service и Stop после process recreation не отменяют чужую сессию
   и не запускают capture. Content intent/Stop action без private text, экспортированного auto-start
   или скрытого background Activity. Нужно согласовать authority binding, не только Intent extras.
4. Stop/Match при STARTING, route setup, decoder init, LISTENING, acceptWaveForm, cleanup;
   logical revoke прежде любого delayed callback. Match даёт только stop+cleanup:0 command capture,
   handoff, Invocation069, private text, TTS, memory или network effects. Старый PCM не команда.
5. Startup/listen/cleanup boundaries по принятой81:30000/600000/5000ms, now>=deadline истёк;
   age1000 допустим,1001 нет. Вектор deadline−1/= /+1, delayed event, repeated Stop без продления.
   Adapter watchdog/route/decoder deadlines и их precedence должны быть exact S83, сейчас TBD.
6. Permission/notifications/headset loss, CALL/AUDIO_INTERRUPTED, silencing/focus loss,
   competing recorder, memory pressure: отдельно каждый hazard, representable pairs/all-invalid;
   actual и injected events разделены. Context+hazard priority наследует81, не ранний context return.
7. Стоп при blocked native/AudioRecord call: отдельный наблюдатель логического revoke;
   resource lease остаётся до доказанного release. Очередь bounded, Stop не стоит за бесконечным PCM.
   Нельзя закрывать native object с чужого worker или выдавать его принудительную прерываемость.
8. Cleanup: independently fail stop/release/unregister/clear route/restore mode/abandon focus/
   wake lock/Recognizer close/Model close. Проверять все последующие release attempts, once-only ACK,
   matching owner, отсутствие overlap. UNKNOWN/FAILED/timeout sticky; late success не снимает latch.
   Pending Stop в ERROR допускает один cleanup-only claim без clock по81, не restart.
9. Rejected enqueue/main/audio callback, listener removal failure, callback после onDestroy,
   process kill/relaunch и null Intent: нет auto-resume, no stale cleanup чужого owner. Пересоздание
   policy не снимает shared quarantine. Existing ServiceCleanupFailureTest действительно завершает
   общий looper: такой destructive fixture требует изоляции процесса, не ломает соседние oracles.
10. Decoder boundary: final/partial/substring/extra words/malformed/oversize JSON, duplicate final,
    zero/negative/oversize read, chunk disposal/zeroing, queue overflow и match-vs-Stop race.
    Exact schema/queue bounds/match normalization из принятой будущей S83; synthetic positive
    не акустический keyword PASS. Нет PCM files/logs/transcripts или native reruns в подготовке.
11. Resource conflicts с diagnostic/dictation/LLM/TTS по обоим leases; successful release ещё
    не разрешает stale session. Проверить блокировку нового wake и обратное направление конфликтов.
    Старые manual capture/review/unlock/consent guards052/069/49 и tests остаются неизменными.
12. UI opt-in объясняет finite session/lock continuation/Stop; states не обещают recording при
    unknown route/readiness. Stop доступен с экрана и notification; lifecycle recreation без старого
    согласия. Accessibility labels/font/layout отдельно от actual TalkBack на hardware.

## Что writer/root должны определить до финального P83

- Exact разрешённая область S83 против исторического более широкого S52: Match только stop,
  отдельная81service authority, никаких ослаблений foreground Invocation069/личных unlock guards.
- Service admission/owner binding, claim→actual action serialization и источник fresh platform facts.
- Composite Started/RELEASED, порядок audio+inference lease release и global quarantine recovery.
- Worker/watchdog topology, bounded PCM queue/zeroing и exact adapter timeout/clock fault semantics.
- Какие реальные instrumentation positives обязательны при отсутствии headset и какой controlled
  evidence допустим; hardware/unsupported OS строки должны оставаться OPEN, а не получать fake PASS.
- Exact candidate/old-test inventory/artifact hashes и независимое review до реализации.

Следующий шаг: получить frozen S83 SHA/bytes, лично прочитать и составить независимый P83 по его AC.
Новые неоднозначности вернуть writer/root до кода. Этот preflight не принимает контракт за автора
и не назначает процент/срок MVP. Phone-only/free quota/zero-charge/no own server ограничения
сохраняются; нынешний wake-only scope не разрешает сеть вообще. Hardware отложен, не отменён.
