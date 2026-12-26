# Установочный комплект Саманты 0.5.0

Задача: #40, отдельная от миграции #39.
Версия: v2, проект до независимого принятия. Технический писатель:
`project_status_writer`. Архитектор и интегратор: `root`.
Отдельный тестировщик: `process_tester`; независимый ревьюер: `next_scope_review`.
Канонические пути: `docs/specs/040-install-kit.md`, `docs/process/040/test-plan.md`.
Исходный checkout #40: `eee6b23f9608d21fc9780073601ccb031add00ad` (E40).
До зависимой реализации отдельный tester готовит v2 план; отдельный reviewer
принимает точные spec/plan/doccommit, нормализованные metadata и новый риск ниже.
Решение хранится вне проверяемого коммита; заранее неизвестные SHA D40/K/U
фиксируются после реального получения без самоссылочных обещаний.
Подготовительный J40 уже создан после preliminary reviewer decision:
`d7fe34cd31451784fe81cb189df069f6386fa3fe`, родители [E40,T], treeT плюс два
неизменных040 v1 docs blobs. Это не final D40 acceptance и не разрешение кода.

## Основание revision и изменение зависимости

V1 требовала принятой миграции #39. Это условие НЕ выполнено и не объявляется
выполненным: исходный M `32d60736315ada0f5eee6d669b5b7e1c1a15cbec`,
run51779763334 завершился отказом; #39 остаётся OPEN, её реальный журнал —
BLOCKED revision8. Историческая причина UNKNOWN, дефект #44 OPEN. История,
первый RED, прежние receipts/решения и журнал39 сохраняются без recover/reset.

V2 явно меняет зависимость до кода #40: новый разрешённый software subject —
точный T `0aedae66fe1d7550e5e7ea0ea14d672d3a052284`, принятый по совместимой
042v2 и корректирующей #45. Его фактический workflow_dispatch run51802572541
успешен по check/android/ui, 125 Android tests без failures/errors/skips,
с реальным Vosk→edited review→Qwen и двумя полными безопасными снимками.
Отдельные postintegration-решения #42 и #45 приняты; эти две задачи закрыты.
T — результат PR43 в integration/android-process, НЕ main и НЕ успешный M.
Ссылки на принятые контракты: [042v2](042-runtime-diagnostics.md),
[#45](045-corrective-integration.md); отдельные исходные решения/digests сохраняются
в private Git artifacts и привязываются к заданию v2 перед разрешением кода.

Новый dependency gate требует фактических exact-T CI, отдельных tester/reviewer
решений 042v2 и45, проверки production equality с757187e и отдельного принятия
v2 #40/плана/metadata/риска. Ни строка accepted, ни закрытие issue, ни старый039
receipt не заменяют эти доказательства. Успех T сам по себе ранее не разрешал #40;
такое разрешение возникает только после принятия ЭТОЙ новой revision и authorize.

Открытый риск: исторический ASR-отказ может повториться. Новые успехи G/T не
установили его причину и не доказали исправление production. Reviewer до кода
отдельно принимает допустимость подготовки artifact-only комплекта из T при
UNKNOWN. При отказе reviewer зависимый код #40 заблокирован. Принятие v2 не
изменяет прежнее разрешение #39, не принимает M задним числом и не закрывает #44.

## Явное уточнение XMLtree oracle до кода

Дополнительно к source/dependency/provenance/phasegraph v2 исправляет установленное
противоречие XML grammar v1 с реальным SDK35. До кода прочитан сохранённый raw
`aapt2 dump xmltree` обычного APK G, созданный pinned build-tools35.0.0/JDK17:
он содержит `N: android=http://schemas.android.com/apk/res/android (line=2)` и
`A: http://schemas.android.com/apk/res/android:versionCode(0x0101021b)=5`.
В v1 A: NAME принимал лишь ASCII XML-name без slash; потому реальный положительный
APK не укладывался в прежний oracle. Это precode finding, не исправление runtime.
V2 явно допускает ниже только наблюдаемую Android URI-qualified форму A и
отдельный optional line suffix N. Неизвестные URI-qualified attribute формы,
токены/неполные строки/плохие отступы остаются отказом. Все bans testOnly и
instrumentation сохраняются независимо от VALUE. Reviewer принимает точные
обновлённые grammar и tester cases до зависимого parser code. Свидетельство G
показывает форму SDK output, но не подменяет происхождение будущего APK T/R6.

## Цель и границы

Подготовить конкретный комплект для ручной установки на ASUS ROG Phone5 8ГБ и
будущей аппаратной приёмки. Не подключать и не менять телефон при подготовке.
Комплект содержит подписанный обычный debug APK0.5.0, подписанный rollback APK,
машиночитаемый manifest, инструкции и лицензии. Веса Qwen остаются отдельно.
Не включать test APK, Orchestrator, ключ подписи, реальные заметки, WAV пользователя
или приватные логи. Не менять UI, функциональность, формат данных или аппаратные AC.

Приёмка комплекта не означает приёмку ARM, микрофона, Bluetooth, TTS, скорости,
памяти, нагрева или батареи ASUS. PR28 остаётся draft, issue27 и аппаратные критерии
предков — открытыми. Слияние app stack в main этой задачей не разрешается.

## Артефакты и происхождение

Основной APK собирается из точного T
`0aedae66fe1d7550e5e7ea0ea14d672d3a052284`, с исходной software base
`757187eac6b4dda2e450b1627c80d19e5ded8ef9`. applicationId строго
`com.samantha.assistant`, versionName0.5.0, versionCode5, minSdk33, ARM64 поддержан.
current.build_commit строго T; current.software_base_commit строго757187e.
Произвольный потомок T/#39, G или K вместо T этой revision не разрешён.
Старый APK G с равным production tree нельзя переименовать в build из T:
нужны реальные build logs точного T, независимая связь итогового digest с T и
SDK-проверки. Сборка выполняется отдельно, без смены пользовательского checkout.
Побайтового равенства разных APK из равных деревьев исходников не предполагается.

В пределах v1 source guard `app/core/gradle/gradlew/gradlew.bat/gradle.properties/
settings.gradle.kts/build.gradle.kts` production/runtime/build/model pins T равны
757187e. Единственное явное test-only исключение при сравнении757187e..T — ровно
четыре принятых пути, с точными Git blobs закреплённого T:

- app/src/androidTest/java/com/samantha/assistant/VoiceQuestionRuntimeTest.kt;
- app/src/androidTest/java/com/samantha/assistant/VoiceRuntimeDiagnostics.kt;
- app/src/androidTest/java/com/samantha/assistant/VoiceRuntimeDiagnosticsIndependentTest.kt;
- app/src/androidTest/java/com/samantha/assistant/VoiceRuntimeDiagnosticsTest.kt.

Это изменение source guard v1 принимается явно до реализации v2, а не скрывается
под словом production. Нет исключений для app/src/main, core, Gradle/build-файлов,
permissions, модели, зависимостей или иных test paths. Несовпадение любого такого
blob/пути либо неизвестный дополнительный diff блокирует подготовку.
Инфраструктура/документы вне указанного guard берутся из закреплённого T и уже
приняты в 042v2/45; это не разрешение менять их в #40.

Rollback соответствует коду `e92350dd06a1a0c5fd72697b58f7135bb523f4e1` версии0.4.0,
с отдельным реальным patch-коммитом, потомком этого SHA, и единственным
разрешённым изменением версии: versionCode6, versionName
`0.4.0-rollback.6`. Он собирается отдельно и не меняет пользовательский checkout.
Если уже установленная версия окажется≥6, этот rollback не пригоден; требуется
новая проверенная сборка с ещё большим code. В комплекте нет автоматического
выбора/повышения версии по ответам подключённого телефона.

Оба APK имеют один фактически проверенный сертификат. Его SHA-256 сверяется с
известным ранее предоставленным APK; только совпадение имён файлов недостаточно.
Наличие совпадающей локальной пары не доказывает совпадение с установленным на
ASUS приложением. Если предыдущий установочный APK/сертификат неизвестен, manifest фиксирует
`unverified`; комплект может быть принят только как проверенные артефакты, а
соответствие установленной версии остаётся открытой ручной проверкой до установки.
Сертификат (публичный digest) допустим в manifest; приватный keystore/пароли — нет.
Не пересоздавать ключ, не отключать signature check и не предлагать uninstall для
обхода несовпадения. При неизвестном сертификате установленной версии блокируется установка,
но не проверка артефактов. При невозможности подписать оба APK общим ключом
приёмка артефактов блокируется.

Это воспроизводимая процедура сборки с закреплёнными исходниками, инструментами
и зафиксированными итоговыми digest. Побайтовая воспроизводимость повторной
сборки не объявляется без отдельной фактической проверки.

### Веса модели

Используется ранее выбранная Qwen3-1.7B Q4_K_M, Apache-2.0:

- revision `daeb8e2d528a760970442092f6bf1e55c3b659eb`;
- имя `Qwen3-1.7B-Q4_K_M.gguf`;
- размер1282439264 байт;
- SHA-256 `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`;
- URL: `https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf`.

GGUF не включается в APK, ZIP комплекта или Git. Инструкция содержит закреплённую
ссылку, размер и digest, локальную проверку размера/digest без подключения телефона
и отдельную установку через существующий системный file picker. Проверенный файл
из разрешённого локального cache можно использовать; не объявлять наличием модели
одну ссылку. Состояние `downloaded=false` в manifest не означает установленную модель.
Для импорта нужны исходник и приватная копия, примерно2,57ГБ плюс приложение и
запас. После успешного импорта исходник удаляется пользователем вручную, если нужно.

## Manifest и проверки

Комплект хранится вне Git в выделенном каталоге артефактов. В Git входят спецификация,
инструкция, схема/образец manifest и команда воспроизводимой подготовки. Manifest
UTF-8 JSON, не более1MiB, без duplicate keys/NaN, канонические SHA256 lowercase64hex,
SHA commits lowercase40hex, положительные целые bytes/versionCode, minSdk=33.
Закрытый корень: `schema_version`, `application_id`, `apks`, `model`, `build`,
`acceptance`. schema_version=1. Неизвестные поля отклоняются при проверке.

`apks` — закрытый JSON object с ровно двумя ключами `current`, `rollback`;
каждое значение — объект, не список. Каждый имеет ровно поля:
`file`, `bytes`, `sha256`, `certificate_sha256`, `build_commit`,
`software_base_commit`, `version_code`, `version_name`, `min_sdk`, `abis`.
`file` — basename обычного файла внутри kit, без symlink, пути/.. и управляющих
символов. `abis` — уникальный список из arm64-v8a/x86_64 с обязательным arm64-v8a.
Фактические bytes/digest/version/applicationId/minSdk/ABI/certificate берутся из
готового файла, не из имени, отчёта сборки или скопированного примера. Main и rollback
проверяются Android SDK apksigner и APK metadata tool с фиксированной версией SDK.
Manifest не исполняется; поля не подставляются в shell как код.

`model` имеет ровно поля `file`, `url`, `revision`, `bytes`, `sha256`,
`included_in_kit`, `downloaded`. Первые пять точно равны pin выше;
`included_in_kit=false`; `downloaded` булево и описывает лишь проверенное наличие
в отдельном локальном cache на момент подготовки, без утверждения про телефон.

`build` имеет ровно поля `jdk`, `sdk`, `build_tools`, `ndk`, `cmake`, `gradle_wrapper`,
`rollback_version_patch_sha256`, `kit_commit`. Все значения build — JSON strings. Точные значения: jdk="17", sdk="36",
build_tools="35.0.0", ndk="28.2.13676358", cmake="3.31.6",
gradle_wrapper="https://services.gradle.org/distributions/gradle-8.14.9-bin.zip".
rollback_version_patch_sha256 — lowercase64hex; kit_commit — lowercase40hex
реального Git-коммита с принятой инструкцией комплекта. Integer/bool/null вместо
строки и другие значения отвергаются. Gradle wrapper properties current commit
также содержит distributionSha256Sum
`a74b0d619ee5e00f660528209c00d653b176ff2bdd98f449573c5817c74cb8ff`.
Лог сборки фиксирует фактическую полную версию JDK17 отдельно; поле jdk хранит
требуемый major, не притворяется полным выводом java -version. Patch для rollback сохраняется рядом с
доказательствами; его diff меняет только оба поля версии.

`acceptance` имеет ровно поля `software_ci_url`, `software_candidate_commit`,
`hardware_status`, `installed_certificate_status`. В v2 первые два строго равны
`https://github.com/Poltava49/stella_android/actions/runs/51802572541` и
`0aedae66fe1d7550e5e7ea0ea14d672d3a052284`; это исходный принятый software subject T,
а не будущий CI кода упаковщика K или postmerge U. Локальный checker сравнивает
эти pins без сети; фактические completed SUCCESS, отдельные решения 042v2/45 и
связь subject проверяет интегратор вне checker. `hardware_status="pending"`.
`installed_certificate_status` равен `unverified` или `matches_prior_artifact`;
второе требует сравнения с прежним предоставленным APK, но всё равно не является
наблюдением телефона. Поле `accepted=true`, произвольный executable/command или
кнопка установки из manifest отсутствуют.

Локальная проверка kit возвращает ошибку при отсутствующем/повреждённом APK,
несовпадении digest/size/certificate/metadata/production diff, symlink/выходе за kit,
несовместимом rollback version или незакреплённой модели. Она не имеет права
подключаться к устройствам, вызывать adb, сеть или устанавливать пакет.
При ошибке не выдаётся готовый kit; частичный результат отдельно обозначен.
Приватные ключи и секреты никогда не попадают в вывод, manifest или Git.

## Инструкция для пользователя

Документ кратко показывает фактический размер обоих APK и отдельной модели,
поддерживаемую версию Android, подпись, путь к kit и команду проверки digest.
Самостоятельно ничего не устанавливает. Ручная установка основного APK после
сверки подписи: `adb install -r samantha-0.5.0.apk`. Не использовать `-d`, uninstall,
clear data, Orchestrator или instrumentation на основном телефоне.

До установки пользователь сохраняет важные заметки доступным способом, сверяет
текущий versionCode и сертификат. При неизвестной совместимости или отказе установки
операция прекращается; не обходить проверку очисткой. Запуск — обычная иконка
Саманты. Права выдаются в UI; их выдача не начинает запись. Показаны ручной голосовой
вопрос, проверка текста, отдельное «Ответить», установка GGUF и отмена.

Инструкция прямо говорит: ответы Qwen пока текстом, полного озвучивания заметок,
websearch и wakeword нет. Проверки гарнитуры/звонка/отмены/нагрева/памяти выполняются
вручную отдельным аппаратным чек-листом. Реальные фразы/заметки не отправляются в Git.

Откат после версии5: отдельный rollback APKcode6 и тот же сертификат, установка
поверх без очистки. Сохранность приватной модели и заметок при update/rollback требует отдельной
ручной проверки; комплект не подтверждает её. Рабочий экран модели0.4.0
предусмотрен исходным кодом. Возврат с rollback6 к обычному APKcode5 заблокирован Android: потребуется
отдельная проверенная forward-сборкаcode>6 с тем же сертификатом. Это ограничение
написано до действий пользователя; `-d`/uninstall не предлагаются как выход.

## Критерии приёмки

- AC-01. Оба реальных APK собраны/получены из указанных исходников, проверены metadata,
  digests/размеры/подписи/ABI и сохранены вне Git. Проверка: SDK tools, Git diff,
  manifest и исходные логи. Ни один APK не является instrumentation/test artifact.
- AC-02. Закрытый manifest соответствует готовым файлам; повреждение одного байта,
  неверная подпись/версия/путь или metadata приводит к отказу локальной проверки.
  Проверка: положительный экземпляр и независимые отрицательные фикстуры.
- AC-03. Qwen pin и проверка размера/digest точны; веса отсутствуют в обоих APK/kit/Git.
  Проверка: ZIP inventories, Git diff, сверка с production allowlist и cached model
  при её наличии; отсутствие download честно reflected, не пропускает APK-проверки.
- AC-04. Rollback меняет только версию от0.4.0, code6>5, сертификат общий; инструкции
  показывают ограничение возвращения кcode5. Проверка: patch/diff, builds+core/lint
  и документированный сценарий без операций на реальном телефоне.
- AC-05. Инструкция содержит ручную установку, сохранность данных, проверку до
  установки, запуск/права/модель и аппаратный чек-лист; не обещает готовые TTS/search/
  wakeword. Проверка: независимое чтение и локальная проверка артефактов. Runtime-install/
  rollback rehearsal и сохранность заметок/модели не входят в приёмку комплекта,
  явно остаются pending в ручном чек-листе. Настоящий ASUS не используется.
- AC-06. Отдельный tester проверил kit; reviewer принял точный K/source/manifest/artifact
  digest с успешным обязательным CI K. До кода приняты exact D40/v2/план/metadata/риск,
  соблюдён новый dependency gate T, история39 и журнал40 сохранены. PR28 draft,
  issue27/hardware pending, #39 OPEN/BLOCKED8 и #44 OPEN/UNKNOWN сохранены.
  Проверка: исходные доказательства, Git/журналы и API; подпись установленной версии
  не выдумана. Будущий U не является circular условием candidate accepted K.

### Постусловие полной задачи

- AC-07. После candidate accepted K фактический промежуточный merge U имеет
  родителей [T,K], tree(U)=tree(K); один отдельный exact-U postmerge CI успешен.
  Tester составляет самостоятельный postreport, reviewer принимает его отдельно;
  main/PR28/issue27/#39/#44/аппаратные статусы и исторические доказательства не
  изменены. Проверка: Git/API, реальные run/jobs/XML/снимки и postreview.
  Pending/fail/unknown оставляет whole #40 открытой; не повторять CI вслепую.

Candidate Bundle v2 содержит только AC-01..AC-06. AC-07 обязателен для всей задачи
и полного отдельного плана, но не включается в предусловия принятия K. Во время
подготовки документов и до фактической проверки все AC v2 остаются НЕ ПРОВЕРЕНО.

## Отмена, откат подготовки и пределы

При отмене подготовки сохраняются логи и уже подтверждённые digests; неполный kit
не объявляется готовым и не публикуется. Каталог артефактов можно пересоздать после
сверки существующего результата, без изменений пользовательского checkout/телефона.
Отсутствие общего ключа или успешной сборки — открытый AC с конкретным следующим
действием, а не повод снять проверку или использовать новый сертификат.

Серверная защита private-ветки на текущем тарифе не объявляется включённой. Процесс
проверяет формальные доказательства; содержательное ревью и ручная аппаратная
приёмка остаются отдельными. Последующий merge в main зависит от аппаратных AC.

## Исполняемый интерфейс подготовки и проверки

Вход реализации: `tools/prepare_install_kit.py`. Разрешён небольшой внутренний
пакет `tools/install_kit/` с Python helpers: разбиение одного checker по модулям
не меняет CLI, схемы, features или границы доверия. Авторские тесты —
`test_process_install_kit.py`; отдельные независимые тесты —
`test_process_install_kit_independent.py`. Эти пути входят в закрытые области
Python #39; новый Make-профиль, workflow gate или дополнительная операция
`tools.process` не вводятся. Make уже запускает оба test_process*.py и проверяет
весь tools; прежний global coverage source не включает новый checker.

Поэтому отдельно обязателен реальный локальный targeted run с branch coverage
не менее70% для `tools.prepare_install_kit` и ВСЕГО `tools.install_kit`, отдельным
COVERAGE_FILE и явным source. Он выполняется до прежних полных make check и
make android-check; отдельный tester сверяет команды/exit/полное покрытие новых
модулей и сохранённый отчёт. Старые global88% и успешный CI fixture suite не
выдаются за эту метрику. CI исполняет новые тесты прежним профилем, но отдельного
нового серверного coverage gate без изменения workflow не заявляется.

Принятая инструкция — `docs/install-kit.md`; схема и документированный пример —
`docs/install-kit-manifest.schema.json`, `docs/install-kit-manifest.example.json`.
В примере будущие kit_commit/artifact facts явно помечены placeholders, а не
реальными принятыми значениями. Такой пример не фактический manifest и не
положительная фикстура validate; в готовый payload не копируется. Настоящий
manifest генерируется вне Git после получения K, содержит реальные SHA/digests
без placeholders и связывает build.kit_commit=K. INSTALL.md из K должен содержать
проверенные сведения об артефактах без самоссылочного SHA K в собственном Git blob.
Сборка APK отделена от упаковщика: тот получает готовые файлы и реальные Git SHA,
не меняет Gradle/source, не делает checkout, build, adb, сеть или загрузку модели.

CLI имеет два подрежима:

```text
python tools/prepare_install_kit.py prepare --source-repo REPO --sdk-root SDK --current-apk FILE --rollback-apk FILE --current-commit SHA --rollback-commit SHA --kit-commit SHA --output NEW_DIRECTORY [--prior-apk FILE] [--model-cache FILE]
python tools/prepare_install_kit.py validate --source-repo REPO --sdk-root SDK --kit DIRECTORY [--prior-apk FILE]
```

Все пути — явные доверенные аргументы запуска, не команды из manifest. Неизвестные,
повторные именованные параметры или лишние positional arguments отклоняются.
`--model-cache` — путь ровно одного обычного GGUF файла, не каталог загрузки.
Он только читается и сверяется с pin; не копируется и не изменяется. Если аргумент
отсутствует, prepare пишет downloaded=false. Если предоставлен, но неверен, prepare
отказывает, не подменяет факт на false. downloaded=true — только историческое
наблюдение generation-time, не обещание текущего наличия или установки модели.
Validate проверяет тип этого поля и pin, не ищет cache и не выводит новое наблюдение.

Prepare читает source-repo с фиксированными argv Git без shell и env overrides,
проверяет существование обоих build commits, current SHA строго T, software base
строго757187e, реальную ancestry757187e→T и source guard
`app/core/gradle/gradlew/gradlew.bat/gradle.properties/settings.gradle.kts/build.gradle.kts`
с ровно четырьмя test-only исключениями и точными T blobs, перечисленными выше.
Validate повторяет эту проверку; иной current commit/произвольный descendant или
дополнительный diff даёт E_SOURCE. Rollback commit — потомок e92350d с diff ровно
полей versionCode/versionName в app/build.gradle.kts. Другие изменения rollback
блокируют подготовку. Проверяется реальный commit, а не только digest patch-текста.
Поле build.rollback_version_patch_sha256 — digest фактического Git diff rollback
от e92350d; validate повторно сверяет commit ancestry/diff/digest и metadata APK.
Проверка Git не доказывает, что произвольный APK был собран из этого кода: нужны
сохранённые логи сборки/CI и независимое ревью происхождения по AC-01/06.

Уточнение среды v2 до кода: JAVA_HOME — обязательный доверенный ввод среды
интегратора, не поле manifest и не новая CLI option. Checker выполняет строго
`JAVA_HOME/bin/java -version`, проверяет успешный exit и major17; отсутствие/
неверный JAVA_HOME/JDK даёт E_ENV. Полная фактическая версия JDK сохраняется в
отдельных доказательствах. SDK apksigner наследует этот проверенный JAVA_HOME
и доверенный PATH; поиск другого JDK или PATH fallback не допускается.
SDK root — прежний явный trusted CLI input. Проверяется файл
`SDK/build-tools/35.0.0/source.properties`: Pkg.Revision строго35.0.0, чтение
ограничено1MiB. Отсутствие/неоднозначность/неверная версия — E_ENV. Фактические
версии SDK-инструментов отдельно сохраняются интегратором в исходных proofs;
два дополнительных version subprocess внутри checker не являются обязательными.
Проверка Java учитывается в прежнем общем лимите16 subprocess/300сек; SDK/Git
не получают новый бюджет.

Фиксированные SDK-инструменты: `SDK/build-tools/35.0.0/apksigner verify --print-certs`
и `SDK/build-tools/35.0.0/aapt2 dump badging`, а также
`SDK/build-tools/35.0.0/aapt2 dump xmltree APK --file AndroidManifest.xml`. Они вызываются фиксированными argv
без shell, без произвольного executable из manifest. SDK root — доверенный явный
CLI input интегратора; его нельзя задавать из manifest. Сохраняются фактические
версии SDK tools и JDK17, отсутствие нужной версии — ошибка среды. Metadata
получается из проверяемого APK: package/versionCode/versionName/minSdk/native ABI,
SHA256 сертификата; неполный/неоднозначный вывод либо failed signature — отказ.
Недопустимы instrumentation APK, атрибут android:testOnly в manifest даже со
значением false, несколько подписантов или несовпадение общего сертификата.
Проверка instrumentation/testOnly выполняется по xmltree, не по badging.
Для xmltree допускаются непустые строки с ведущими пробелами и токенами:

- `N: PREFIX=URI` с optional ` (line=DECIMAL)` в конце; suffix отделяется от URI.
  PREFIX — `[A-Za-z_][A-Za-z0-9_.-]*`; URI — непустой токен без пробелов и
  управляющих символов. N объявляет namespace mapping. Неоднозначное/повторное
  объявление того же prefix отклоняется; line suffix не становится частью URI.
- `E: NAME` с optional ` (line=DECIMAL)` в конце.
- `A: ATTRIBUTE` с optional `(0xHEX)` resource-id, затем `=VALUE`.
  ATTRIBUTE — либо прежний ASCII NAME, либо строго
  `http://schemas.android.com/apk/res/android:LOCALNAME`.
  LOCALNAME — `[A-Za-z_][A-Za-z0-9_.-]*`. Другая URI-qualified форма не принимается.

NAME использует прежний ASCII алфавит XML-name, но v2 задаёт однозначную
структуру QName: либо LOCALNAME, либо PREFIX:LOCALNAME, ровно ноль/одно двоеточие.
PREFIX/LOCALNAME соответствуют `[A-Za-z_][A-Za-z0-9_.-]*`; пустые компоненты,
несколько двоеточий и неизвестный prefix отклоняются. Для QName с prefix требуется
однозначное объявление N. Android URI-qualified A — отдельная форма выше, не
QName; она разрешает URI непосредственно. VALUE — непустой текст без управляющих
символов. Пустые строки игнорируются. Единственный корневой E — unqualified
`manifest`; единственный unqualified `application` должен быть его непосредственным
дочерним E. Нет namespace-qualified manifest/application вместо этой пары,
второго корня/application или application под иным parent. Другие токены/неполные
строки, неверное вложение E/A и неуспешный process exit отклоняются. Вложение
проверяется стеком фактических отступов E; размер шага не обязан быть постоянным
(реальный SDK допускает E: manifest на2 пробелах и дочерний E на6). Для дочернего
E отступ больше текущего E; sibling/возврат допустим только на существующий
уровень E stack. A имеет отступ строго больше текущего открытого E и относится
к нему; атрибут до E или с отступом уровня parent — отказ. Игнорирование отступов
либо принятие неизвестного возвратного уровня вместо проверки запрещено.
Attribute local-name
testOnly с явно указанным URI Android, с prefix mapped на URI Android либо с
prefix android отклоняется независимо от VALUE. E с local-name instrumentation
отклоняется при любом namespace. VALUE не исполняется и не интерпретируется
как команда. Это закрытый oracle v2 для подтверждённого SDK35 output; новые
формы требуют уточнения до зависимого кода, не permissive fallback parser.
При `--prior-apk` проверяется его подпись и сравнивается сертификат с обоими APK;
несовпадение — отказ. Без него installed_certificate_status=unverified.
Validate с prior повторяет сравнение. Manifest matches_prior_artifact требует
явного prior и в validate; без него факт нельзя считать независимо проверенным.

Лимиты одной операции: manifest≤1MiB, каждый APK/prior≤512MiB, два kit APK,
model-cache ровно1282439264 bytes; hashing потоками≤1MiB; ≤16 subprocess calls,
каждый≤60сек и stdout+stderr≤1MiB; общий deadline300сек. Превышение — отказ.
Симлинки в kit/входных APK/manifest/model-cache и родителях конечных kit-путей
отклоняются; пути не выходят за соответствующий явно выбранный каталог. Чтение
APK inventories не извлекает ZIP на диск и ограничено50000 entries; веса Qwen,
androidTest/test fixtures, keystore не входят в payload комплекта. Validate не
меняет kit, source/cache или телефон. Если Android metadata tools недоступны,
проверка не засчитывается по одному digest.

Публикация v2 обязана быть атомарной без замены чужого результата, в том числе
при гонке: проверки exists перед обычным overwriting rename недостаточно.
Допустим фиксированный OS API Linux renameat2 с RENAME_NOREPLACE либо macOS
renamex_np с RENAME_EXCL, без shell и произвольных команд. Подготовка/проверка
поддерживается на этих host OS, не запускается на пользовательском телефоне.
Неподдерживаемая среда/невозможность гарантировать no-replace — E_ENV, без fallback
на заменяющий rename. Если другой output появился до публикации, операция
отказывает, сохраняет его bytes и удаляет лишь собственный staging.

Prepare пишет только новый output-каталог, отказывает при существующем output,
включая symlink, и не перезаписывает готовый kit. В своём временном staging
публикует оба APK с фиксированными именами `samantha-0.5.0.apk`,
`samantha-0.4.0-rollback.6.apk`, manifest.json, `INSTALL.md` и восемь файлов лицензий ниже. Проверяет
полный staging до публикации. При ошибке удаляет только собственные временные
файлы, сохраняет источник и прежние kit. Validate использует фиксированные имена,
сверяет manifest и запрещает неизвестные payload-файлы. Ровно12 обычных файлов:
два именованных APK, manifest.json, INSTALL.md и восемь лицензий. Каталоги разрешены
только как родители этих файлов, без symlink и дополнительных пустых каталогов.
INSTALL.md побайтно равен Git blob `docs/install-kit.md` из build.kit_commit,
заданного prepare --kit-commit; этот реальный commit может отличаться от build
commit APK и должен иметь отдельное принятое происхождение по AC-06. Инструкция
не берётся из изменяемого working tree и не претендует на присутствие в исходном
build commit T. В v2 build.kit_commit — точный финальный candidate K с отдельно
принятым происхождением; он потомок D40 и содержит принятую инструкцию.
Нельзя подменять им current.build_commit T или наоборот. Лицензии побайтно копируются из current.build_commit с такими же
относительными именами:

- licenses/ASR-NOTICES.md;
- licenses/OpenBLAS-v0.3.20-LICENSE.txt;
- licenses/JNA-5.18.1-LICENSE.txt;
- licenses/Apache-2.0.txt;
- licenses/llm/NOTICE.md;
- licenses/llm/fixture_license.txt;
- licenses/llm/llama_license.txt;
- licenses/llm/qwen_license.txt.

Validate повторяет Git blob сравнение всех девяти docs/license файлов с указанными
real commits. Symlink Git entries и blobs больше1MiB отклоняются. В kit нет
исполняемых scripts, ключей и test APK. Инструкция содержит отдельную команду
внешнего checker; сам kit не может вызывать установку.

stdout — один JSON `{ok,errors}` с LF. При успехе ok=true/errors=[]/exit0;
ошибки — список `{code,message}` без stack trace/секретов. Коды:
`E_SCHEMA` (неверный CLI/закрытый JSON/тип/поле), exit2;
`E_INTEGRITY` (digest/size/signature/metadata/kit payload mismatch), exit1;
`E_SOURCE` (commit ancestry/diff/provenance mismatch), exit1;
`E_LIMIT` (ресурсный лимит), exit1; `E_ENV` (SDK/JDK/Git/IO среда), exit3.
При Ctrl-C exit130; частичный kit не объявляется готовым, source/phone неизменны.
Unknown outcome публикации сверяется чтением output до следующего prepare;
не запускать повтор с очисткой существующего результата вслепую.

Критерии AC-02/03 дополнительно проверяют эти интерфейсы: позитивный prepare→validate,
ошибки схемы/лимитов/Git/tools/cache/prior, отказ для symlink/overwrite и отсутствие
adb/network/build subprocess. Синтетические unit fixtures не заменяют реальный
SDK verify обоих итоговых APK. Runtime data retention не входит в эти доказательства.


## Единственный граф подготовки, реализации и промежуточного слияния

1. До подготовки сохранить actual read-only baseline: E40, main, target T,
   PR28 draft/head/base, issue27, #39/#44 и журнал39 BLOCKED revision8;
   exact-T run/два postreview и действительную историю task40 checks_ready revision2.
   Исходные040 v1 spec/plan/Bundle/journal/evidence bytes и hashes архивируются,
   не перепривязываются к v2. До J40 нужен отдельный preliminary reviewer decision
   по готовности graph/risk. Это не final D40 acceptance и не разрешение кода.
2. J40 — один обычный локальный merge T в существующую chore/40-install-kit:
   родители строго [E40,T]. Tree(J40) равен T плюс два неизменных040 v1 docs blobs
   E40. Никакого кода #40, rollback patch, нового runtime/source fix, squash,
   rebase/cherry-pick/reset/force или выбора иного графа. Эта подготовительная
   интеграция принятого software source не объявляется реализацией упаковщика.
   При другом diff/конфликте не выбирать разрешение автоматически: остановка.
3. D40 — один отдельный docs-коммит, sole parent J40. Diff строго два пути:
   docs/specs/040-install-kit.md и docs/process/040/test-plan.md. Затем отдельный
   reviewer принимает exact D40/spec/plan/metadata и смысл нового риска/зависимости.
   До этого разрешена только подготовка документов, не dependent kit code/patch.
4. После D40 acceptance в SAME task40 journal выполняется поддерживаемый v2 путь
   ниже до authorize. Лишь затем создаётся первый кодовый commit B40, потомок D40,
   и отдельный rollback versionpatch R6, потомок e92350d. First implementation
   task40 — B40, не J40/D40/T и не R6, который не потомок D40. R6 — отдельный
   разрешённый artifact source с реальным version-only diff, не обход ancestry.
   Итоговый candidate K — потомок B40/D40. Он содержит только код упаковщика,
   независимые/авторские tests, принятую инструкцию, schema/example manifest и
   связанные040 docs в пределах этой задачи; production и исходные runtime tests,
   model pins/deps, Make/workflow/process API/лимиты не меняются.
5. На финальном K последовательно проходят отдельный targeted branch coverage
   нового checker≥70% по source/границам выше, полные локальные make check и
   make android-check; отдельный candidate CI K должен завершить check/android/ui
   SUCCESS. Сохраняются125 исходных Android IDs/assertions,25PNG и два полноценных
   safe runtime snapshots по042 plan, реальный Vosk→review→Qwen; skips/missing/
   cancelled не PASS. Новые Python tests не подменяют133 core/прежний runtime.
   Rollback отдельно проходит build/core/lint своего version-only source. Реальные
   APK из T/R6 и итоговый kit проверяются настоящими pinned SDK tools, independent
   tester и reviewer по exact source/manifest/двум APK digests; fixture CI не
   подменяет локальные artifact proofs. Повторная сборка после принятия требует
   новой привязки digest и независимого решения. Старый T CI не принимает K.
6. После accepted K открытый PR #40-task имеет base integration/android-process
   c ожидаемым targetref строго T и head K. Номер PR фиксируется по реальному
   созданию, не предполагается равным issue40. Проверяются live права/refs/CI,
   отдельное принятие K и прежнее пользовательское разрешение. U — один обычный
   GitHub merge, реальные родители [T,K], tree(U)=tree(K), targetref=U. U заранее
   неизвестен и фиксируется по факту API/Git. При изменении head/base — STOP для
   сверки, ожидаемый T/K не обновляется автоматически.
7. Один workflow_dispatch на exact U/промежуточной target branch проходит полный
   check/android/ui с сохранением исходных gates, runtime/diagnostic/PNG inventories.
   Отдельный tester postreport и независимый postreview выполняют AC-07. Только
   после этого whole #40 может быть закрыта выполненной. Journal40 остаётся accepted
   K: core integrate/main_ci не используются для промежуточной ветки. U и kit не
   называются выпуском в main, приёмкой hardware или исправлением исторического M.

Один candidate CI K и один postmerge CI U обоснованы новым принятым software/
artifact предметом, а не повтором M/T ради GREEN. Каждый первый исход сохраняется.
При failed/unknown/missing зависимая часть останавливается для причинного разбора;
новый SHA сам по себе не разрешает бесконечные попытки. Unknown outcome API или
публикации сверяется read-only до повтора. Ни один этап не вызывает телефон.
Runtime install/update/rollback rehearsal не добавляется в эту artifact-only
задачу: сохранность заметок/модели на эмуляторе и ASUS остаётся отдельной будущей
приёмкой. Этот предел не отменяет обязательные software/SDK проверки комплекта.

## Append-only переход task40 на revision v2

Действующее место — существующий worktree
`/Users/trofimchukden/Desktop/projects/samantha-install-kit-worktree`, его SAME
worktree-private journal task40. Путь получается штатным Git metadata resolver,
не угадывается и не заменяется пустым журналом другого worktree. Перед мутацией
сверяются actual task/state/revision/head/immutable entries и сохранённый v1 архив.
Ожидаемое исходное состояние — checks_ready revision2; расхождение требует сверки,
а не принудительной подстановки этого числа.

После exact D40 acceptance создаётся NEW D40-bound Bundle v2 с новой spec/plan
привязкой, first_implementation_sha=null, candidate_sha=null, evidence=[].
В append-only invalidate_documents передаются ЭТОТ новый Bundle, фактическое
прежнее состояние и актуальные expected revision/head. Старый v1 Bundle при
неизменной binding даёт E_BINDING и не является поддерживаемым способом revision.
Полный новый plan допустим на invalidation; затем prepare_spec использует plan=null,
prepare_checks — полный plan, authorize — новое независимое exact-D40 решение и
доверенные actual provider observations. После каждого шага результат сверяется.
Никаких copy/reset/удаления журнала, очистки registry, API/schema/provider изменений.

Для всех новых evidence v2 используются новые уникальные IDs issue40-v2-*;
прежние040 IDs/receipts не переиспользуются с изменённым содержимым. Старые
v1/039/T факты сохраняются как исходные доказательства, не становятся test/code
review receipts candidate K. После разрешения B40 задаёт first_implementation_sha,
текущий реальный code candidate — candidate_sha; каждый финальный SHA получает
собственные проверки. update_candidate не меняет document binding и не обходится
подменой first implementation. При E_ANCESTRY/E_STALE/E_BINDING/E_EVIDENCE_CONFLICT
зависимая операция останавливается для разбора без ослабления контрактов.
