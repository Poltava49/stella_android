# #81: заметки технического писателя

Версия 1.2, DRAFT / NOT ACCEPTED, 28.12.2026.
Роль `wake_session_writer`, архитектор root. База `34d4f6ee94234b6cdea6e8954c72d86a210dd694`.
Ветка `docs/81-service-session-spec`, отдельный worktree. Область записи — только этот файл
и [спецификация](../../specs/081-wake-service-session.md). Реализация/Android/build/CI запрещены.
Полные SHA/SHA-256 точных документов передаются вне принимаемого коммита без самоссылки.

## Прочитанные входы

- Корневой AGENTS.md, agents/technical-writer/INSTRUCTIONS.md и TOOLS.md; docs/spec-template.md.
- S52v1.1: docs/specs/052-voice-activation.md; явный foreground start, конечные сроки,
  stale/revoke/cleanup, notification-only background и отдельная аппаратная приёмка.
- S69v1.2: docs/specs/069-wake-invocation.md; foreground Invocation требует unlocked/resumed,
  owner identity, TTL, отдельный final gate и не является Android permission.
- S72v1.0: docs/specs/072-product-mvp.md; locked конечная цель, privacy/unlock и открытые MVP AC.
- Research74v1.0: docs/research/074-locked-screen-activation.md; заранее включённая microphone
  FGS как кандидат, start ≠ continuation, отсутствие BAL/ASUS proof, service authority отдельно.
- Actual core: ActivationLifecycle.kt и WakeInvocationPolicy.kt на указанной базе.
  Они pure caller-serialized policies, не Android adapter. Их boolean facts/ack не являются
  доказательством реального foreground/capture/cleanup; новый контракт их не переписывает.

Новых утверждений о платформе не добавлено; для scope использовано принятое исследование74.
Ссылки на issue и относительные входы служат traceability, а не новым platform evidence.
Автор не выполнял микрофон, APK, native, сетевой поиск или аппаратные эксперименты.

## Решения границы

Root согласовал консервативный срез: match только завершает wake session, без command capture
или handoff. START_WAKE/STOP_WAKE — чистые описатели; core ничего не исполняет.
Отдельные opaque Session/Effect не используют Invocation069; новые права на личные заметки,
чтение, TTS, сеть, UI/BAL отсутствуют. Lock/background допускают только продолжение ранее
подтверждённого LISTENING; STARTING теряет admission при context loss.

Сроки startup30s/listen600s/cleanup5s не увеличивают прежние limits; свежесть snapshot1000ms
и effect ids1/2 делают admission и replay bounded. Once-only claim моделирует отзыв queued
Start до исполнения; это не доказательство отсутствия Android race. Typed ack моделирует
adapter fact и не выдается за реальную проверку очистки. Unknown sticky, без reset/auto-rearm.

## Изменения 1.1 после precode-review

Архитектор root принял три исправления blocker до реализации:

- B1: Effect явно раскрывает public read-only kind/id/session/reason для dispatch и проверки;
  issuance, private implementation и проверка identity остаются закрытыми.
- B2: событие Stop(session) не принимает Reason; только USER_STOP определяется самим событием.
- B3: первый expired либо clock-failed claim pending Stop даёт DENIED/sticky ERROR и сохраняет
  тот же unclaimed Stop. Следующий claim в ERROR без clock допускает единственный cleanup;
  новых Stop нет, повторы/ack не снимают ERROR и не разрешают запуск. При fatal Error сохранение
  handle/fail-closed происходит до проброса. Reason старого descriptor неизменен.

Это новая версия контракта, а не исправление кода. План и независимое precode-принятие должны
ссылаться на точные S81v1.1 bytes; версия1.0 не является разрешением зависимой реализации.

## Изменение 1.2 после precode-review

B4: архитектор root сохранил общий priority с START_CONTEXT_LOST последним. Невалидный timestamp
и потеря foreground/unlocked/interactive в STARTING добавляют context-кандидат без раннего return.
Поля hazards проверяются до выбора общей причины. Literal: LISTENING, now=10000,
observedAtMs=8999 либо10001 и permissions=MISSING → PERMISSION; при прочих допустимых facts
те же timestamps → START_CONTEXT_LOST. Уточнение устраняет неоднозначность пунктов3/4 без
расширения scope; код не меняется. План и precode-review должны ссылаться на exact S81v1.2.

## Передача и проверки

AC-01…AC-08 — software contract, не product runtime PASS. Следующий адресат — отдельный
тестировщик: составить plan по exact версии spec, затем независимый reviewer до кода.
Дальнейшая реализация только после принятия документов. Full make check выполняет root
после интеграции. System `python3 checks.py` не запустился: отсутствует PyYAML. Повтор тем же checks.py
через существующий `/Users/trofimchukden/Desktop/projects/local_voice_agent/.venv/bin/python`
(PyYAML6.0.4) прошёл; чужой env не менялся. `git diff --check` прошёл. Коммит и hashes
передаются root отдельно; подготовленный план и ещё не написанные тесты не считаются PASS.

Неизвестны реальные Android FGS/audio ownership/permission facts, locked capture, route,
ASUS, resource budgets и runtime cleanup. Эти ограничения сохраняются NOT_CHECKED.
Откат docs — обычный revert; данные, core и приложение на этом этапе не меняются.
