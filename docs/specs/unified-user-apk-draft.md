# Единый пользовательский APK Саманты

## Назначение и версии

S0.1 DRAFT, NOT ACCEPTED. Writer — `search92_semantic_contract`, архитектор/интегратор — ROOT; независимый tester — `resource86_gap_tests`, reviewer назначает ROOT. Документ композиционный: не заменяет AC106/113/114/116 и их source/runtime/quality gates.

Docs base: main `74068044ccb36ed87b32ba0dc5eb76f008f80883`. Источники интеграции:114 `62a0626ba648b730bd38d228e44fedacad58f846`;106 no-Vosk `8b16912d261487421cfb6b55b9104ed3ccedc6f6`;116 execution `b673687f3b84853d324ddb80e693a8a8223c57f5`, storage `6c9abf98e25e6806a2d6e506945c200616b19269`, UI `236b1d4c7b393d71c8dbd2d3b8050a4ea2fe7752`, tests `bcbf487b6d16cda90053654e2cc3b3064bcf4425` — последние pending review, не приняты автоматически. ROOT фиксирует final merge/source pins отдельно. Parent S025/027/049/072,106 migration/no-Vosk,113 service cycle/own-mode,114 R1 и116 S0.2/P0.4/literal0.2 сохраняются.

## Цель и границы

Один обычный пользовательский APK с доступными из приложения экранами модели/текстового ответа, поиска, ручной памяти и голосового ввода. Принятые функции соединяются без test APK, developer shell или переключения test singleton. Это software composition, не обещание законченного MVP, качества ответов или готовности ASUS.

Новых providers, команд, grammar/repair, оплаты, серверов, автоматической копии/загрузки модели, автосохранения ответа, обхода lock/consent и второго cycle/worker нет. Память не становится контекстом LLM. Предложение отдельного model-download help не включается в этот контракт без своего принятия.

## Контракт

| Экран/вход | Доступное поведение в том же APK |
| --- | --- |
| Главная/навигация | Открывает существующие LocalAnswer, web search, Memory и VoiceInput destinations; Back возвращает по прежнему контракту, не перезапускает запрос. |
| Модель/текстовый ответ | LocalAnswerActivity → явный SAF выбор → default LocalLlmCoordinator → private noBackup/llm/LocalModelStore. Только прежний production Qwen1282439264 bytes/SHA d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5; GGUF вне APK. Инструкция/Cancel/ошибка без модели не выдают ready/ответ. Native verify/load/cleanup, original caps и privacy025 сохраняются. |
| Поиск | Existing manual preview/Send и service113 сохраняют прежнее ограничение бесплатного лимита без списаний и отдельный speech consent. Наличие Brave API key не доказывает no-charge; без фактического подтверждения допустимой конфигурации live online проверка BLOCKED, controlled transport не закрывает стоимость. Без сети/config/provider availability — честное существующее error/unsupported, без замены платным или выдуманным ответом. R1 summary114 использует тот же production LLM store, quality92 остаётся отдельной. Web search не называется офлайн-функцией. |
| Ручная память | Existing create/search/select/delete в MemoryActivity с encrypted storage, прежним delete dialog и отдельным049 consent на exact selected note. Нет автоматического чтения первого результата. |
| Голос | Tiny106 actual command parsing: SaveNote/SearchMemory → точный review и явная соответствующая кнопка Save/Search116; SearchWeb → прежняя ветка113. Текст/модель не выдают authority. Unknown/Invalid/Stop в service не становятся произвольным tool или автоматическим локальным вопросом. Existing отдельный manual voice-question027 → явный review/Send → local LLM сохраняется. |
| Личное чтение | Только явный выбор записи и fresh049 положительный диалог, actual выбранная гарнитура/route и addressed actual output settlement. Voice service memory требует visible/unlocked UI; фоновый113 web scope не даёт разрешения на личные заметки. |

Установленный source gap:11462a COMMAND принимает только SearchWeb;116 storage/UI/contracts в отдельных ветках сами не создают memory E2E. До UA-04 нужны actual COMMAND→REVIEW→IO→RESULTS→READ в coordinator и App/Activity ports/attach wiring по116 literal0.2. Pending integration не считается существующим пользовательским путём.

Одна actual App-owned композиция: общие inference/audio admission, actual source/route readers, storage lock/worker и current registration сохраняются. Функции не получают test-only adapters/фиктивные capabilities ради доступного UI. Пока ресурс занят/STOPPING/UNKNOWN, новое действие получает прежний busy/deny, не второй worker. Original child/parent deadlines и finally cleanup не продлеваются navigation/recreate; late callbacks не публикуются новому экрану. Process death не восстанавливает consent/session/question/audio; committed note и явно импортированная модель сохраняются. Апгрейд/откат не очищают данные.

Model-missing, ASR asset unavailable/unsupported device route, отсутствие permissions, search configuration и native/cleanup failures показывают существующие корректные состояния. Контролы не сообщают успех до actual accepted результата. Если leaf ещё pending review или не проходит интеграцию, ROOT устраняет blocker; нельзя скрыть обязательный путь либо назвать заглушку поддержкой. Упаковка не снимает prerequisite принятия leaf.

## Критерии приёмки

- UA-01. На одном exact APK через обычную UI-навигацию доступны пять указанных destinations; открытие само не запускает download/import/mic/model/query. Проверка: конечный navigation/Back сценарий, real UI и effect counters.
- UA-02. Model-missing → инструкция/явный SAF import → actual default store → явный текстовый вопрос; cancel/invalid/import busy не дают ложного ready. Проверка: настоящие UI/result/provider и source/load-path evidence; маленький fixture доказывает wiring, но не production Qwen. Actual model import/inference требуют отдельного бюджета, не копирования protected Q7 namespace.
- UA-03. Manual/service search сохраняют preview/Send/summary/read consents, configuration/error states, default LLM binding и R1 role bytes. Проверка: controlled functional transport/engine composition плюс неизменные отдельные92/114 quality gates; fake output не становится semantic PASS.
- UA-04. Manual note CRUD и natural voice Save/Search доходят до того же storage; выбор записи+049 consent — до actual output owner. Invalid/Stop/negative consent дают effects0, text-команда внутри заметки не исполняется. Проверка: approved106/116 fixtures и finite UI/job/cleanup trace без fabricated issuer.
- UA-05. Переход/Back/lock/отмена/late callback сохраняют privacy/admission/ownership/UNKNOWN semantics предков. Проверка: отдельный конечный interleaving каждого нужного transition, source review и actual ledger/settlement; скриншот не доказывает cleanup.
- UA-06. Один final source SHA и полученный из него APK имеют зафиксированные bytes/hash/package/version/signature/ABI/assets, проходят обязательные exact CI и независимое review композиции; production no-Vosk граф106 и прежние notices сохранены. Проверка: artifact/source mapping и finite software flow одного того же APK. Emulator PASS не закрывает ASUS/ASR accuracy/physical TTS/native/semantic gates, которые не выполнены отдельно.

## Независимая проверка и откат

Tester составляет компактный P до зависимой интеграции; reviewer принимает точные S/P. ROOT отдельно выдаёт необходимые code/build/device/model grants и собирает единственный кандидат; этот docs commit их не выдаёт. Переиспользуются неизменные достаточные proofs предков, новые integration gaps получают actual evidence; исходные FAIL/UNKNOWN и открытые AC сохраняются. Внешние ссылки/сеть этим этапом не проверяются и не используются. Откат — отдельная совместимая сборка по прежним правилам version/signature, без удаления заметок, GGUF, ключа или подмены старых доказательств.
