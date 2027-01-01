# Первый запуск: план проверки получения модели

## Версия и независимость

Версия P0.2, DRAFT до независимого ревью точных S/P.
Тестировщик: `cleanup_review`; реализацию не пишет. Интегратор: ROOT.
База: `62a0626ba648b730bd38d228e44fedacad58f846`.
Worktree: `/private/tmp/samantha-first-launch-plan-worktree`,
ветка `test/first-launch-model-readiness`. Issue назначает ROOT.

Прочитаны `AGENTS.md`, `agents/tester/INSTRUCTIONS.md`,
`agents/tester/TOOLS.md` и `agents/templates/test-plan.md` этой базы.
Входное исследование: `/private/tmp/first-user-model-readiness-proposal.md`,
SHA-256 `0c7b5b40e3b18e19a2463e74f80e816a3a092e2eb3549b3f21b618018e7573a3`.
Исследование не заменяет спецификацию. S0.1:
`docs/specs/first-launch-model-help-draft.md`, writer `search92_semantic_contract`,
коммит `2de33a469a623a7dfcabc0bffae67b5b4c55193f`, SHA-256
`836c52e5f50e057a3522b01e41a0f83ebf0e30893e611c9e5c691252184bc85f`.
До принятия S/P зависимый код запрещён.

## Фактические пробелы базы

Экран называется `LocalAnswerActivity`; `ModelsActivity` в этой базе нет.
`llm_model_instruction` отсылает к документации проекта, но экран не содержит
ссылки или инструкции получения файла. Существующая `llm_install` открывает
`ACTION_OPEN_DOCUMENT`, `CATEGORY_OPENABLE`, MIME `*/*`.
Production store, проверки размера/SHA, отмена и атомарный импорт уже реализованы.
Менять их ради добавления справки не требуется.

Старый `LocalAnswerUiTest` проверяет synthetic store/engine. Он не подтверждает
реальный DocumentsUI → production `no_backup/llm` → default native engine.
Protected Q7 namespace также этого не подтверждает.

## Закреплённые данные для независимых ожиданий

- Модель: Qwen3-1.7B Q4_K_M; лицензия Apache-2.0.
- Revision: `daeb8e2d528a760970442092f6bf1e55c3b659eb`.
- Размер: `1282439264` байта; SHA-256:
  `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`.
- Единственный URL:
  `https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf`.
- Нужны исходник и приватная копия: примерно 2,57 ГБ плюс место для приложения.
  После успешной установки исходник удаляется пользователем вручную.

Это уже действующие pins из `docs/local-answer.md` и `LocalModelStore.PRODUCTION`.
Ожидания нельзя получать из новых UI-строк проверяемой реализации.

## Матрица до реализации

Привязка S0.1: FL-01 → U1; FL-02 → U2/U3; FL-03 → U4/U5;
FL-04 → U3/U6. Шесть групп проверяются один раз на принятом точном candidate SHA.
Справка — закрываемая inline панель в том же Activity, без Dialog/новой Activity.

| Группа | Действия и ожидаемый результат | Ошибка или граница | Доказательство |
| --- | --- | --- | --- |
| U1 — доступность справки | Через Home открыть «Локальный ответ», открыть явную справку. Показаны точные name/revision/bytes/SHA/license, место под две копии и возврат к выбору файла. | Небольшой экран и увеличенный системный шрифт: текст и кнопки доступны прокруткой, ссылка не обрезана без возможности прочитать. | Android UI assertions текста по независимым pins; наблюдение доступности controls. Нет модели, browser/import/native/audio calls0. |
| U2 — явная внешняя ссылка | Открытие справки ничего не загружает. Только отдельное нажатие отправляет один ACTION_VIEW с точным URI. | Повторный запуск Activity не открывает браузер; нет произвольного URL, downloader, автозагрузки или смены модели. | Instrumentation ActivityMonitor блокирует только внешнюю Activity и фиксирует фактический Intent; приложение не получает результат «модель установлена». Source audit сетевых вызовов. |
| U3 — отмена и возврат | Close закрывает inline справку; Back не выполняет внешнее действие. Отмена внешнего перехода или document picker возвращает доступный экран выбора модели. | По возврату импорт/генерация не начинаются, вопрос и ответ не переносятся через background; установленная ранее модель не удаляется. | Реальные UI taps/Back для help и picker; busy snapshot и private files before/after. Для browser interception доказывается только intent, не реальная загрузка. |
| U4 — нет обработчика браузера | При ActivityNotFoundException и отдельно SecurityException виден нейтральный отказ без URI, экран остаётся рабочим, существующий выбор файла доступен. | Отказ не превращается в INSTALLED и не запускает download/store/native; fallback URL отсутствует. | Отдельный чистый emulator profile без ACTION_VIEW handler, но с DocumentsUI; либо минимальный launcher seam, если он отдельно принят до кода. SecurityException также требует воспроизводимой официальной границы. Без условия соответствующая ветка OPEN; не отключать чужие пакеты и не вводить always-success hook ради теста. |
| U5 — lifecycle и актуальность | Открыть help, затем background/recreate; возврат не выполняет действие и не восстанавливает expanded state. Зафиксированная до потери актуальности кнопка не начинает внешний переход после pause/stop/lock/destroy. | Заблокированный экран, отсутствие actual visible/resumed/focused, busy admission и действующий FullSpeechConfirmation не обходятся; private question/answer и FLAG_SECURE сохраняют прежний контракт. | Реальные lifecycle events плюс retained click, если такой listener доступен штатным тестом. Последняя проверка guards находится непосредственно перед startActivity. Считать поздний вызов только при доказанной доставке. Нельзя объявить locked branch PASS по одному background. |
| U6 — сохранение действующего пути | Из справки вернуться к существующей «Выбрать файл модели»; отправлен прежний ACTION_OPEN_DOCUMENT+CATEGORY_OPENABLE с MIME `*/*`. | Не добавлены mic/storage permissions, новый model store/provider или default engine. Заметки, модель, предыдущая успешная установка и consent не меняются от help/link/cancel. | Source diff с базой; реальные picker launch/cancel; SHA/metadata существующих файлов до/после. Нет setForTests/direct install в доказательстве production readiness. |

## Конечный протокол и границы

Для U1–U6: один согласованный emulator API33, отдельный fresh instrumentation
process для каждого selector со sticky globals; deadline каждого selector 30 с,
общий budget 300 с. Нет native inference, модель не загружается и не копируется.
Нет HTTP GET/платных сервисов; внешний ACTION_VIEW в тесте перехватывается до браузера.
Для реального системного picker допускается launch/cancel без выбора файла.
Тесты не вызывают `onActivityResult` напрямую как замену DocumentsUI.

До runtime ROOT фиксирует candidate/APK/устройство, неизменность private notes/model,
exact selectors и отдельное разрешение на UI-действия. Не использовать Orchestrator
clearPackageData на сохранённом устройстве; не выполнять clear/uninstall/force-stop.
Окно с вопросом не фотографировать и не снимать FLAG_SECURE в продукте.
Сохраняются первый raw результат, XML, фактические taps/Intent, SHA и ограничения;
без private URI, пользовательских вопросов и аудио. FAIL/UNKNOWN не повторяются
без новой причины и принятого конечного протокола.

Для исправления discoverability новый selector U1 должен сначала дать настоящий
RED на исходной базе: отсутствует доступная справка/ссылка. Отсутствие модели,
timeout, неработающий fixture или resource compile error не засчитываются как этот
RED. Затем тот же тест без ослабления ожидаемых pins проверяет новый candidate.
Подготовка этого плана не запускала RED или GREEN.

## Отдельно незакрытая приёмка продукта

G2 OPEN: один явно разрешённый реальный DocumentsUI selection закреплённого GGUF
должен завершить production импорт с полным размером/SHA, отсутствием partial и
actual cleanup; затем отдельный конечный default-engine offline вопрос использует
тот же production path. Требуются новые finite grants на staging/import/native;
этот P их не выдаёт. Injected store/engine, run-as cp и Q7 namespace не заменяют G2.

G3 OPEN: Tiny voice → explicit review/Send, поиск и отдельное согласие на озвучивание
проверяются по своим принятым протоколам. U1–U6 не закрывают качество ответов поиска,
физическую гарнитуру, ASUS, микрофон, батарею или полный MVP.

## Принятие и выполнение

Writer готовит отдельный S; reviewer принимает точные SHA S/P до кода.
ROOT связывает issue, AC и ограничения с каноническими функциями процесса.
Только после этого разработчик меняет UI; tester выполняет U1–U6 на точном candidate,
reviewer оценивает тот же SHA и обязательные gates. Не повторять достаточные старые
тесты LocalModelStore ради отчёта. Сейчас все U1–U6/G2/G3 NOT_RUN или OPEN.
