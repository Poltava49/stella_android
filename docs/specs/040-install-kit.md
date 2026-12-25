# Установочный комплект Саманты 0.5.0

Задача: #40, отдельная от миграции #39.
Версия: v1, проект до принятия. Технический писатель: `migration_writer`.
Архитектор и интегратор: `root`. Зависимости: принятая миграция #39 и сохранённые
доказательства программной приёмки Android757187e. До зависимой реализации
отдельный tester готовит план; отдельный reviewer принимает точный doccommit.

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

Основной APK соответствует коду `757187eac6b4dda2e450b1627c80d19e5ded8ef9` либо его
проверенному потомку #39 с неизменными production-файлами. applicationId строго
`com.samantha.assistant`, versionName0.5.0, versionCode5, minSdk33, ARM64 поддержан.
Если используется потомок, manifest фиксирует и точный build commit, и исходный
softwareaccepted SHA, а сохранность production подтверждается Git diff.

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
`hardware_status`, `installed_certificate_status`. Первые два ссылаются на реально
успешный CI принятого программного candidate; `hardware_status="pending"`.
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
- AC-06. Отдельный tester проверил kit; reviewer принял точный source/manifest/artifact
  digest с успешным обязательным CI. PR28 draft/issue27/hardware pending сохранены.
  Проверка: исходные доказательства и API; подпись установленной версии не выдумана.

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

Реализация: `tools/prepare_install_kit.py`; независимые тесты —
`test_process_install_kit.py`. Эти пути уже входят в закрытые области Python #39;
новый Make-профиль или дополнительная операция `tools.process` не вводятся.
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
проверяет существование обоих build commits, current SHA757187e либо его потомка
с неизменными production `app/core/gradle/gradlew/gradlew.bat/gradle.properties/
settings.gradle.kts/build.gradle.kts`, rollback commit потомка e92350d с diff ровно
полей versionCode/versionName в app/build.gradle.kts. Другие изменения rollback
блокируют подготовку. Проверяется реальный commit, а не только digest patch-текста.
Поле build.rollback_version_patch_sha256 — digest фактического Git diff rollback
от e92350d; validate повторно сверяет commit ancestry/diff/digest и metadata APK.
Проверка Git не доказывает, что произвольный APK был собран из этого кода: нужны
сохранённые логи сборки/CI и независимое ревью происхождения по AC-01/06.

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
`N: PREFIX=URI`, `E: NAME (line=DECIMAL)` (line suffix может отсутствовать),
`A: NAME` с необязательным `(0xHEX)` resource-id, затем `=VALUE`.
NAME — ASCII XML-name `[A-Za-z_][A-Za-z0-9_.:-]*`; значения N/A — непустой текст
без управляющих символов. Пустые строки игнорируются. Другие токены/неполные
строки, отсутствие единственного корневого manifest или application, нарушенное
вложение E/A по отступам и неуспешный process exit отклоняются. N объявляет
namespace prefix; attribute local-name testOnly с URI Android либо prefix android
отклоняется независимо от VALUE. E с local-name instrumentation отклоняется
при любом namespace. VALUE не исполняется и не интерпретируется как команда.
Эта намеренно закрытая форма поддерживает только фактически подтверждённый вывод
aapt2 из закреплённого SDK; новые формы требуют уточнения до зависимого кода.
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
не берётся из изменяемого working tree и не претендует на присутствие в старом
build commit39. Лицензии побайтно копируются из current.build_commit с такими же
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
