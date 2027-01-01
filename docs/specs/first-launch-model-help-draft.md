# Первый запуск: как получить модель

## Назначение и границы

S0.1 DRAFT, NOT ACCEPTED. Writer `search92_semantic_contract`, архитектор/интегратор ROOT; независимый tester `cleanup_review`, reviewer назначается отдельно. База `62a0626ba648b730bd38d228e44fedacad58f846`. Исследование `/private/tmp/first-user-model-readiness-proposal.md`, SHA256 `0c7b5b40e3b18e19a2463e74f80e816a3a092e2eb3549b3f21b618018e7573a3`, не является приёмкой. Parent [025](025-local-llm.md), [027](027-voice-local-answer.md), [руководство](../local-answer.md) сохраняются.

Цель — пользователь из LocalAnswerActivity узнаёт, где получить единственный поддерживаемый GGUF, и возвращается к существующему SAF import. Scope только локальный help control/текст и явный ACTION_VIEW; не downloader, readiness framework или переписывание store/native. Веса вне APK. Нет новой модели/provider, автоматической загрузки/копии, background задачи, расходов либо неявного импорта.

## Контракт

Рядом с существующей «Установить модель» появляется доступная кнопка «Как получить модель». Её явное нажатие раскрывает локальную закрываемую панель в том же Activity, без отдельного Dialog/Activity. Открытие Activity/help не создаёт network/URI/import/native/mic/TTS работу. Пояснение содержит неизменные сведения:

- Qwen3-1.7B Q4_K_M; Apache-2.0; revision `daeb8e2d528a760970442092f6bf1e55c3b659eb`.
- Размер `1282439264` bytes; SHA256 `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`.
- Загрузка выполняется внешним браузером по отдельному действию; исходный файл и приватная копия требуют примерно2.57GB плюс запас приложения. После успешной установки исходник можно удалить вручную; private model/notes help не удаляет.
- Затем вернуться в Саманту, нажать существующую «Установить модель» и выбрать файл. Саманта проверит размер/hash. Открытие браузера не означает успешную загрузку, установку или готовность ответа.

Только отдельная кнопка «Открыть загрузку» создаёт `Intent.ACTION_VIEW` с точным immutable HTTPS URI:

```text
https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf
```

Нет URL из Intent/пользовательского текста, дополнительных providers, DownloadManager/WebView/HTTP-клиента, автоповтора или fallback URL. Платформа выбирает внешнее приложение; отсутствие доступного handler либо SecurityException даёт нейтральное сообщение «Не удалось открыть ссылку» без URI/секретов. Existing SAF option остаётся доступен; pre-resolve/package visibility не требуется для замены обработанного отказа startActivity. За сетевую доступность/редиректы/поведение браузера success не заявляется.

Каждое открытие help/browser требует прежнего unlocked UI и `!FullSpeechConfirmation.blocksUserActions`; browser dispatch дополнительно выполняется только при actual visible/resumed/focused Activity и существующем canStart (idle/admission) непосредственно перед startActivity. Stale help tap после lock/onPause/destroy не запускает browser. Help не сохраняет expanded state/action/URI-permission в saved state и не возобновляет dispatch при resume. Закрыть/Back ничего не устанавливает. Возврат браузера не вызывает SAF/inference; пользователь выбирает import заново. Existing onStop/cancel/private-text clearing сохраняются.

LocalModelStore, production allowlist/default noBackup/llm path, atomic partial/commit, один LocalLlmCoordinator и все cancel/cleanup guards025 неизменны. Нет setForTests, импорта из protected q7-quality-model или вывода file-exists как semantic/native readiness. Реальная fresh SAF→production default-engine acceptance и Tiny/search composition остаются отдельными открытыми задачами.

## Критерии приёмки

- FL-01. Missing-model экран показывает существующую инструкцию и новый help; все name/license/revision/bytes/hash/space/import сведения совпадают с pinned контрактом. Проверка: actual UI текст/кнопка, static literal comparison; открытие/help дают запрещённые effects0.
- FL-02. Только отдельный актуальный tap «Открыть загрузку» отправляет один ACTION_VIEW exact URI; Back/Close/browser-return не дают повтор/import/inference. Проверка: finite intent/UI flow, forbidden in-app network/download/import counters; controlled intent observation не выдаётся за скачивание файла.
- FL-03. No handler/SecurityException дают нейтральный отказ, существующий picker доступен; lock/background/stale positive дают browser dispatch0. Проверка: finite actual lifecycle и воспроизводимый handler-negative путь. Если approved emulator/official boundary не позволяет handler fault, соответствующий результат OPEN; нельзя добавить глобальный always-success hook ради PASS.
- FL-04. Picker Cancel, help закрытие и Activity recreation не меняют установленную модель/notes и не восстанавливают browser/import/consent. Existing SAF и busy/cancel/cleanup/native contracts сохраняются. Проверка: preservation source diff и finite controlled UI flow; actual production import/inference по этому S не запускаются и не объявляются проверенными.

## Проверка и откат

Отдельный P до кода, затем независимое принятие точных S/P. Минимальный будущий source scope — LocalAnswerActivity, llm_strings и нужные UI tests; изменение других runtime/storage/native API требует конкретного отдельного основания. Достаточные прежние store/native PASS повторять не нужно. Этот docs commit не разрешает build/device/network/model calls. Откат удаляет только help/browser control, сохраняя прежний SAF importer, модель, заметки и parent AC. Actual G2/G3, качество92/114 и ASUS остаются OPEN без собственных доказательств.
