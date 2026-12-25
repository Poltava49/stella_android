# Независимый план проверок установочного комплекта Саманты

Задача: #40. Версия плана: v1 draft до принятия.
Тестировщик: `install_kit_tester`. Проверяемую реализацию не пишет.
Инструкции `agents/tester/INSTRUCTIONS.md` и `TOOLS.md` из принятого процесса прочитаны.
Спецификация: `docs/specs/040-install-kit.md`, v1 final draft; исходный writer-файл
имеет SHA-256 `20b319ed76733292c42045d5e74ae5bad06d99c4322edc20b8617a3c983d9a9e`.
Путь плана: `docs/process/040/test-plan.md`. После размещения нужен точный doccommit
и пересчёт document hashes. Подготовленный план не
подтверждает выполнение ни одного критерия. Независимый reviewer принимает точные
spec+plan до зависимого кода. Уточнения контракта принимаются заново до реализации.

## Исходные версии и область

- Current software: `757187eac6b4dda2e450b1627c80d19e5ded8ef9`, 0.5.0/code5,
  applicationId `com.samantha.assistant`, minSdk33.
- Допустим потомок #39 лишь с доказанным отсутствием production diff. Manifest
  содержит фактический build commit и исходный softwareaccepted commit.
- Rollback base: `e92350dd06a1a0c5fd72697b58f7135bb523f4e1`. Только versionCode6 и
  versionName `0.4.0-rollback.6`; подпись общая с current и известным прежним APK.
- Принятая миграция #39 — зависимость кода этапа. На подготовке документов #39 ещё
  не принят целиком; параллельны только docs, зависимая реализация #40 не разрешена.
  Её будущий результат не объявляется выполненным этим планом. Main, PR28 и открытые
  аппаратные AC не закрываются.
- Назначенный worktree: `/Users/trofimchukden/Desktop/projects/samantha-install-kit-worktree`,
  ветка `chore/40-install-kit`, исходный shortSHA15f2586 по заданию интегратора; перед
  исполнением получить полный SHA. Target — `integration/android-process`, не main/PR28.
- Сейчас только чтение проектов и запись плана в /tmp. Ни тесты, ни SDK tools,
  сборка, сеть, adb, установка или аппаратные действия не запускались.

## Матрица AC

| AC | Положительная проверка | Отказ и границы | Доказательства |
| --- | --- | --- | --- |
| AC-01 | Два настоящих обычных APK, точные metadata/digests/bytes/ABI/source, одинаковый сертификат | Не тот APK/source/version/test artifact, повреждение, другая подпись | Git diff+source SHA, Android SDK metadata/apksigner, независимые digest/size, inventories |
| AC-02 | Закрытый manifest фактически совпадает с двумя файлами, offline checker завершает успех | JSON/type/field/path/symlink/size/digest/metadata/certificate/version нарушения; checker не запускает adb/сеть | Независимые fixtures, исходный RED и GREEN, exact manifest digest+команды+exit |
| AC-03 | Точный Qwen pin и отдельная локальная проверка модели; веса не включены в APK/kit/Git | Иная revision/URL/size/digest, переименованные веса, ложное downloaded, модель отсутствует | Production allowlist comparison, ZIP/file/Git inventories, cached model proof либо честный false |
| AC-04 | Rollback versionpatch только от e92350d, code6>5, samecert; обратный code5 запрещён | Изменение production/data/signing, неверный code/patch, обещание простого возврата с6на5 | Versionpatch+commit, builds/core/lint, документированный сценарий без телефона |
| AC-05 | Инструкция достаточна для ручной установки, запуска, прав, модели и аппаратного чек-листа | Ошибочная подпись/SDK/version, автоматический adb, datawipe, обещания отсутствующих функций | Независимое чтение и локальная проверка kit; runtime-install/retention отдельно pending |
| AC-06 | Отдельный tester и reviewer принимают один exact source/manifest/artifact digest, CI success | Старый SHA/manifest/CI, недостающий job, ложная установленная подпись/hardware, преждевременное закрытие | Live CI/PR/issue proof, actual receipts/journal, отчёт с открытыми аппаратными пунктами |

## Воспроизводимые сценарии

### Источники и реальные артефакты: ART01–ART09

ART01. Зафиксировать `git status --porcelain`, HEAD и ancestry в выделенном worktree.
Сверить main/PR28/issue27 с baseline, пользовательский checkout только читать.
Чужие изменения не переключать, не очищать и не включать в build provenance.

ART02. Для current сравнить production/runtime/build/modelpins от757187e до exact
build commit. Допустимы только отдельно принятые инфраструктурные изменения #39.
Равенство versionName не доказывает соответствие исходников. При неизвестном diff
приёмка блокируется, manifest не переписывается для сокрытия происхождения.

ART03. Rollback собирается в отдельном worktree. Зафиксировать исходный e92350d,
полный итоговый commit и versionpatch. Независимо сравнить diff: ровно versionCode
4→6 и versionName0.4.0→0.4.0-rollback.6 в существующем Android build-файле; никаких
изменений package/data/native/model/permissions/signing или тестовых обходов.
Метаданные APK подтверждают эту версию. Hash patch bytes совпадает с manifest.

ART04. В согласованной среде выполнить обязательные `make check` и
`make android-check` для итогового кода подготовки, а для rollback согласованные
build/core/lint задачи его исходного проекта. Не запускать одновременно несколько
тяжёлых полных прогонов. Сохранить команды, exit, JUnit/lint/coverage и логи.
Старый успешный CI757 не заменяет проверки нового кода подготовки.

ART05. Для двух обычных APK независимо получить bytes/SHA-256, applicationId,
versionCode/versionName, minSdk, ABI и testOnly/instrumentation markers фиксированными
Android SDK tools. Проверить `apksigner verify --print-certs` из build-tools35.0.0.
Подтвердить signature verify success и одинаковый SHA-256 сертификата; не считать
простую распечатку certificate digest подтверждением действительной подписи.
Обязателен arm64-v8a; ABI уникальны и только arm64-v8a/x86_64. Test APK и Orchestrator
не допускаются ни вместо current, ни вместо rollback, ни дополнительными файлами kit.

ART06. Сверить общий certificate digest с точно известным ранее предоставленным
APK. При его отсутствии статус installed_certificate_status остаётся unverified;
не создавать другой ключ. Совпадение с prior artifact допускает только
matches_prior_artifact и не доказывает подпись установленной версии ASUS.
Никогда не записывать keystore bytes, пароли, environment secrets в доказательства.

ART07. Сверить layout готового каталога: только два обычных APK, manifest,
инструкция и предусмотренные лицензии/публичные материалы. Проверить отсутствие
приватного keystore, test APK/Orchestrator, пользовательских WAV/notes/logs и GGUF.
ZIP комплекта, если публикуется, должен содержать тот же набор, без выхода путей,
symlink и дополнительных данных. Самые крупные файлы и общий размер зафиксировать.

ART08. Сбой одной сборки, SDK tool, digest или публикации не выдаёт complete/ready.
Сохранить первый отказ и причину; исправленный candidate проверяется отдельно.
Отмена не затрагивает телефон, primary checkout, принятые исторические артефакты
или журнал. Уже существующий output сначала сверяется; не перезаписывается вслепую.

ART09. Восстановление подготовки репетируется только на временных файлах: неполный
kit не объявляется готовым, ранее готовый результат не заменяется частичным.
Воспроизводимая процедура с закреплёнными inputs не объявляется byte-identical
reproducible build без реального повторного сравнения APK digest.

### Закрытая схема и локальная проверка: MAN01–MAN12

MAN01. Положительный manifest UTF-8 ≤1MiB; schema_version целое1. Корень содержит
ровно schema_version/application_id/apks/model/build/acceptance. apks — точная пара
current/rollback с закрытыми вложенными полями спецификации. Сверить все bytes с
реальными APK и повторить локальный checker без сети или устройств.

MAN02. По одному добавить/удалить/переименовать каждое корневое и вложенное поле.
Duplicate keys проверяются на каждом уровне, не только schema_version. NaN,
Infinity, malformed UTF-8/JSON и неизвестные schema versions отклоняются.
Bool не принимается вместо integer для schema_version/bytes/versionCode/minSdk;
числа float, строки, нули/отрицательные bytes и неправильные SHA/commit patterns
отклоняются. Не выдумывать отсутствующие в спецификации верхние пределы чисел.
Размер запроса ровно1MiB и1MiB+1 проверяется с валидной и невалидной структурой:
первая ещё подлежит семантической проверке, вторая обязательно отказывает.

MAN03. apks не может быть пустым/одиночным/тройным, иметь неизвестный ключ или
содержать один файл под двумя ролями. Для каждого APK отдельно поменять bytes,
один byte содержимого, sha256, certificate, applicationId, version/minSdk/ABI и
provenance commits. Все расхождения дают refusal, не новый автоматически доверенный
manifest. Неверный rollbackcode5/≤current и неверный versionName отклоняются.

MAN04. Для file проверить absolute path, ../, вложенный path, separator, пустое имя,
NUL/control, symlink файла и любого компонента kit, отсутствующий файл и directory.
Заданный basename должен ссылаться на обычный файл внутри kit. Проверить symlink
наружу и symlink на внутренний APK: оба не обычные допустимые inputs по контракту.
Никакое поле manifest не интерпретируется как executable, shell fragment или URL
нового поставщика. Потенциально опасные строки передаются только как данные теста.

MAN05. Внешне корректный manifest с неподписанным/повреждённым APK отказывает даже
если bytes/digest manifest пересчитаны. APK с другим действительным сертификатом
также отказывает. Только digest consistency без signature/metadata tools недостаточна.
Использовать синтетический fixture или отдельный тестовый ключ во временном месте;
рабочий signing key не извлекать, не изменять и не публиковать.

MAN06. Удалить arm64-v8a, дублировать ABI, добавить неизвестную ABI, изменить фактический
ZIP native layout. Manifest list не заменяет наблюдение APK. Порядок ABI не объявлять
значимым без принятого контрактного требования. Сверить minSdk строго33 и appId.

MAN07. Build содержит ровно jdk/sdk/build_tools/ndk/cmake/gradle_wrapper/
rollback_version_patch_sha256/kit_commit. Все значения strings, не int/bool/null.
Точные значения: jdk="17", sdk="36", build_tools="35.0.0", ndk="28.2.13676358",
cmake="3.31.6", gradle_wrapper="https://services.gradle.org/distributions/gradle-8.14.9-bin.zip".
Patch digest64hex и kit_commit40hex. Независимо сверить current wrapper properties:
distributionSha256Sum=a74b0d619ee5e00f660528209c00d653b176ff2bdd98f449573c5817c74cb8ff.
По одному изменить type/value каждого поля; ожидается отказ. Смена tool или failure
SDK не обходится доверенной строкой manifest. Full JDK version фиксируется в реальном
build log отдельно; строка major17 не выдаётся за полную фактическую версию среды.

MAN08. Acceptance software_candidate_commit и CI URL ссылаются на реально успешный
CI принятого программного candidate; URI одного run без чтения статуса не доказательство.
Локальный offline checker не объявляет самостоятельную сетевую проверку CI: эту
сверку делает интегратор, закрепляя фактические bytes/receipt и exact SHA.
hardware_status обязан быть pending; matches_prior_artifact никогда не равен
наблюдению installed ASUS. Поле accepted=true/команда/installation button отказывает.

MAN09. Перехватить границы запуска процесса/сети в независимых тестах checker:
нет adb, shell=True, подключения к устройству, downloads или arbitrary executable
из JSON. SDK tools вызываются фиксированным argv без подстановок shell. Документ
с ручной adb-командой не исполняется самим тестом и не даёт checker такого права.

MAN10. Отсутствующий SDK/JDK/apksigner/metadata tool, неполный stdout/ошибка/таймаут
процесса и неверный output дают типизированный отказ, не тихое доверие manifest.
Точные команды, exit codes, deadline и лимиты вывода сверяются с CLI01–12 ниже.
Тестовые stubs на границе SDK tools изолируют ошибочные output, однако позитивная
приёмка реальных APK обязательно включает настоящие независимые SDK tools.

MAN11. Проверить, что локальная проверка не меняет manifest/APK/cache/документы.
Inventory digests до/после равны. Заявленные missing/corrupt ошибки не исправляются
записью на место и не запускают prepare/install без отдельного действия.

MAN12. Все исходные RED сохраняются с причиной и SHA; GREEN после исправления
получает свой log. Не менять oracle под реализацию или засчитывать пропущенный
SDK failure как успех. Невоспроизводимая причина — открытый дефект.

### Модель отдельно: MOD01–MOD06

MOD01. Pin сверить с production Artifact QWEN, а не с другим примером manifest:
Qwen3-1.7B-Q4_K_M.gguf, revision daeb8e2d528a760970442092f6bf1e55c3b659eb,
bytes1282439264, SHA256d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5,
точный HTTPS URL из принятой спецификации. included_in_kit=false строгоbool.
Никакой новый model/provider не выбирается по содержимому manifest.

MOD02. Для каждого pin-поля отдельно дать другое валидное значение, mixed-case SHA,
незакреплённую ветку main/другую revision/URLredirect. Checker отказывает без сети.
Ссылка не является доказательством downloaded=true или установленной модели.

MOD03. При наличии отдельного разрешённого локального cache независимо проверить
полные размер и SHA256. Проверить неверный/оборванный/переименованный файл, directory,
symlink или отсутствие. Prepare без --model-cache пишет false; с explicit FILE проверяет точный pin и
пишет true лишь после успеха. Некорректный переданный cache — ошибка, не false.
Validate не ищет cache: true/false — generation-time факт, не current-presence proof.

MOD04. Подтвердить отсутствие полного GGUF в обоих APK и kit/ZIP/Git по inventories
и фактическим entries. Одной проверки расширений недостаточно для переименованного
GGUF: проверить сигнатуру/размер допустимых entries и source assets. Не распаковывать
недоверенный ZIP путями из файла. Большой Qwen не добавлять в uploadartifacts.

MOD05. Инструкция показывает отдельно модель1,28ГБ, исходник+private copy примерно
2,57ГБ и запас. Импорт через существующий системный file picker, manual delete исходника
только после успешного импорта. Нет утверждения, что модель уже находится на телефоне.

MOD06. Если локальной модели нет, downloaded=false допустим по spec; отсутствие
не скрывает непроверенные реальные APK. Runtime импорт/модель на ASUS остаются
отдельными аппаратными пунктами. Нет downloads/платных операций в локальном checker.

### Инструкция, откат, границы данных: DOC01–DOC09

DOC01. Независимый исполнитель находит kit, узнаёт реальные размеры двух APK и
модели, Android13+, package/version/certificate и команду offline digest проверки.
Никакие placeholders не выданы за готовые APK. Инструкция соответствует actual artifacts.

DOC02. До ручного install указаны backup важных заметок доступным способом, сверка
текущих versionCode/certificate и остановка при несовместимости. На этапе подготовки
телефон не подключают и его состояние не выдумывают. Если installed code≥6, данный
rollback не подходит; его code не повышается автоматически по ответу телефона.

DOC03. Единственный пользовательский manual normal install — install-r без -d,
uninstall, clear data или Orchestrator/instrumentation. При подписи/версии/установке
ошибка сохраняется, обход через datawipe не предлагается. Читать реальный app status
разрешено только отдельным ручным этапом; подготовщик не вызывает adb devices.

DOC04. После установки обычная иконка Саманты; права выдаются в UI и не запускают
запись. Голосовой вопрос требует headset, явного начала, распознавания/review и
отдельного «Ответить». Ответ Qwen текстовый. Озвучивание raw notes/Qwen, websearch
и wakeword не объявляются реализованными.

DOC05. Rollbackcode6 > currentcode5, общий сертификат и только версия относительно
0.4.0. Переход не должен удалять приложение/данные. Возврат с rollback6 к APK5
Android блокирует; инструкция заранее требует отдельную future forwardcode>6.
Нельзя рекомендовать -d, uninstall или очистку как способ возврата.

DOC06. Принятый artifact-only scope не запускает install/rollback rehearsal. Фактическая
сохранность notes/private model при update/rollback явно pending до отдельной ручной
проверки. Ни ссылка install-r, ни совпадение appId/cert не закрывают runtime-retention.
Tiny GGUF не представляется как поддержанная Qwen. Тестовые hooks не добавляются
в production и никакой пользовательский телефон не используется.

DOC07. Сверить, что docs не содержат безусловного обещания сохранности notes/model
при update/rollback; ручной checklist перечисляет эту будущую проверку. Положительный
эмулятор другого этапа не закрывает ASUS/Bluetooth/ARM/скорость/нагрев/звонки.

DOC08. Аппаратный checklist включает настоящий вопрос/русский ответ, десять отмен,
поворот/lock/возврат, disconnect/звонок, notes retention, времяreview/firsttoken/fullreply,
пиковый PSS, нагрев и battery. Реальные фразы/заметки не отправляются в Git/логи/CI.

DOC09. Отмена подготовки сохраняет exact SHA и digests; действия телефона не выполняются.
Инструкция восстановления не обещает backupruntime, если он ещё не проверен.

### Приёмка точного результата: FIN01–FIN06

FIN01. До кода отдельный reviewer принимает точные spec+plan+нормализованные metadata.
Candidate и build/artifacts идентифицируются раздельно, если manifest хранится вне Git.
Final report содержит sourceSHA, manifestSHA256, два APKsha256/bytes/cert и CI subject.
Старый digest не переносится на новый файл только потому, что имя то же.

FIN02. Отдельный tester выполняет каждый обязательный пункт, сверяет логи/артефакты,
не изменяя product checker. Reviewer принимает тот же source/manifest/artifact digest.
Completed CI относится к точному candidate; missing/skipped/cancelled/failed job не success.
Артефакты после принятия не пересобираются/не заменяются без новых proof и review.

FIN03. Если сборка локальная, а CI проверяет упаковщик на fixtures, отчёт разделяет
эти доказательства. CI не должен получать приватный signing key. Успех fixture tests
не означает фактическую проверку подписанных локальных APK. Реальные SDK proofs
привязаны к exact artifact digest отдельно.

FIN04. Формальные операции процесса выполняются только после действительных этапов;
default provider отказывает привилегированным переходам, доверенные review pins
назначаются root по реальному отдельному решению. Нормализованные Bundle AC не
объявляют hardware/installed signature done и не включают невозможный postmerge
как условие premerge accepted. Никакого изменения схемы ради успеха этой задачи.

FIN05. Live API baseline и final подтверждают PR28 draft/head/base/issue27 и аппаратные
AC pending. Private branch protection не объявляется включённой при текущем403.
Разрешённый PR/merge в промежуточную линию не называется выпуском app вmain.
Target integration/android-process; postmerge dispatch CI/report и фазы явно
фиксируются до кода, не маркируются main_ci или coreintegrated.

FIN06. Финальный отчёт AC→command→exit→evidence→limitations хранится вне subject.
Непроверенный обязательный пункт блокирует готовность kit, но независимые задачи
могут продолжаться. Состояние восстанавливается без повтора неизвестной установки:
установки на телефон в этом этапе нет.

## Исполняемый интерфейс и пределы: CLI01–CLI12

CLI01. Положительный prepare получает source-repo, sdk-root, два APK, exact
current/rollback commits, отдельный --kit-commit и NEW_DIRECTORY. Он создаёт staging и проверяет его до
публикации; готовый validate проходит для тех же bytes. Фиксированные имена:
samantha-0.5.0.apk и samantha-0.4.0-rollback.6.apk. Отдельно режим validate
с --prior-apk повторяет cert comparison. Без prior prepare пишет unverified;
manifest matches_prior_artifact требует явного prior и при validate.

CLI02. Для каждого режима удалить required аргумент, добавить unknown option,
повторить каждый named parameter, дать extra positional или неизвестный подрежим.
Ожидается stdout ровно один JSON {ok,errors}+LF, E_SCHEMA/exit2; не обычный argparse
stacktrace/разнородный stderr вместо закрытого ответа. Все paths — trusted CLI input,
произвольные параметры не берутся из manifest. stdin/JSON не могут задать SDK executable.

CLI03. Ошибки сверяются по закрытому коду и exit: E_INTEGRITY/E_SOURCE/E_LIMIT→1,
E_SCHEMA→2, E_ENV→3; success ok=true/errors=[]→0; Ctrl-C→130, без готового partialkit.
У errors ровно {code,message}; нет stacktrace, secrets, keystore bytes или произвольного
вывода SDK. Несколько допустимых причин не требуют выдуманного приоритета, пока он
не задан контрактом; нельзя принять ok=true при любой обязательной ошибке.

CLI04. APK и prior максимум512MiB: ровно предел ещё проверяется по содержимому,
предел+1 отклоняется E_LIMIT до неограниченного чтения. Hashing читает чанками≤1MiB.
Manifest ровно1MiB и1MiB+1; ZIP inventories50000 и50001entries. Не извлекать ZIP на диск.
Модель ровно1282439264bytes, ошибка размера — refusal; не читать неверный input как
подтверждённый cache. На границах большие fixtures делают sparse/синтетическими на
IO границе; не отключать digest integrity для фактической положительной приёмки.

CLI05. ≤16 subprocess calls за операцию, не17. Каждый≤60сек, общий deadline300сек,
stdout+stderr каждого≤1MiB. Проверить ровно границу и граница+1 fake clock/transport,
без настоящего ожидания60/300сек. Все этапы учитываются в общем budget; каждое чтение
или SDK subprocess не получает заново unlimited300сек. Превышение E_LIMIT, не PASS.

CLI06. Отсутствие Git/JDK17/SDK35 tools, непрочитанный SDK output, IO refusal и
подмена SDK версии — E_ENV; испорченная signature/metadata — E_INTEGRITY. Git commit
не существует/непредок или diff выходит за accepted scope — E_SOURCE. SDK executable
paths фиксированы: SDK/build-tools/35.0.0/apksigner и aapt2; argv verify --print-certs,
dump badging и dump xmltree APK --file AndroidManifest.xml без shell. Несколько
signers/testOnly/неоднозначные metadata отказывают. TestOnly/instrumentation
наблюдаются по xmltree, не badging; реальный positivefixture SDK остаётся обязательным.

CLI07. Любой symlink input APK/manifest/modelcache, kit или его ancestor отказывает,
в том числе symlink, указывающий внутрь допустимого каталога. Установка пути/.. не
расширяет явно выбранный каталог. Model-cache FILE обычный, не directory. Output
уже существует regular/directory/symlink→refusal, старый output не меняется.

CLI08. Prepare не build/checkouts/sourcepatch/download, не вызывает adb и не ищет
устройства. Git фиксированные argv; ambient GIT_* / hooks/fsmonitor/config не должны
подменять source observation. Source-repo только read-only. Выделенный staging
принадлежит текущему вызову и удаляется только им при известном отказе. Нельзя
удалять чужой output, source, cache или документы для «повтора». IO unknown outcome
публикации сохраняет fact и требует read-only reconciliation перед новым prepare.

CLI09. Validate никогда не меняет kit/source/cache. Payload ровно12 regularfiles:
два fixed APK, manifest.json, INSTALL.md и восемь acceptedlicensepaths. INSTALL.md
побайтно равен docs/install-kit.md Gitblob из build.kit_commit, а лицензии — Gitblob
из current.build_commit по следующим точным относительным путям:
licenses/ASR-NOTICES.md, licenses/OpenBLAS-v0.3.20-LICENSE.txt,
licenses/JNA-5.18.1-LICENSE.txt, licenses/Apache-2.0.txt,
licenses/llm/NOTICE.md, licenses/llm/fixture_license.txt,
licenses/llm/llama_license.txt, licenses/llm/qwen_license.txt.
Все9 docs/licenseblobs≤1MiB; symlinkGitentryrefusal. Каталоги только requiredparents,
extra emptydir также отказывает. Удалить/добавить/изменить каждыйpayloadфайл,
сменить kit_commit на неизвестный/другой реальный с другимblob, подложить dirty
workingtree docs — отказ либо отсутствие влияния на Gitblob-наблюдение соответственно.
Пересчитанные APK hashes не компенсируют подменённую инструкцию/лицензию. Источник
instruction commit может отличаться от APKbuildcommit, но принимается отдельно AC06.

CLI10. При --prior-apk несовпадение любого сертификата — refusal, не unverified.
Отсутствующий prior только без аргумента допускает unverified. После prepare
matches_prior_artifact не принимается validate без prior. Исторический prior APK
проверяется настоящим apksigner; fixeddigest source alone не заменяет signature.

CLI11. Prepare/validate без --model-cache и при downloaded=false не создаёт network
request или попытку поиска модели. Generation-time downloaded=true не выдаётся за
current presence. Изменение pin или included_in_kit=true всегда refusal независимо
от доступности cache. Никакого иного provider/model или implicit download.

CLI12. Положительные synthetic unit tests не заменяют реальный SDK verify обоих
итоговых APK. Build provenance также не доказывается одними Gitdiff/metadata: root
сохраняет реальные логи сборки/CI и reviewer связывает exactAPK digest с source.

## XMLtree oracle: XML01–XML06

XML01. Положительные synthetic и real aapt2 output соответствуют закрытой grammar:
пустые строки игнорируются; ведущие пробелы; токены N: PREFIX=URI, E: NAME с optional
(line=DECIMAL), A: NAME с optional (0xHEX) и =VALUE. NAME — ASCII XML-name
[A-Za-z_][A-Za-z0-9_.:-]*, N/A values непустые и без control. Ровно rootmanifest
и application; E/A indentation имеет допустимое вложение. Output только читается.

XML02. TestOnly localname с URI Android либо prefix android отказывает независимо
от VALUE: true, false, raw numeric и строка одинаково не допускают readykit.
Instrumentation E localname отказывает при любом namespace. Для каждого случая
дать валидную остальную grammar, чтобы причина отказа была именно forbiddenmarker.

XML03. Отсутствие manifest/application, второй root, повторный application,
неполная строка, неизвестный токен, неверный NAME/line/resource-id/value/control,
недопустимый отступ или outputfailedprocess — отказ. Несколько причин не скрывают
успехом; tests не превращают неизвестные SDK формы в permissive generic XML parser.

XML04. N namespace mapping проверяется: другой prefix с AndroidURI testOnly также
отказывает; prefix android с иным URI всё равно запрещён по контракту. Attribute
без запрещённого localname не исполняется и не влияет на команду SDK. Shell-like
VALUE остаётся данными и не создаёт subprocess/network/file side effect.

XML05. Реальный APK из закреплённого SDK должен быть положительным до финальной
приёмки parser. Если SDK выдаёт неподдержанный токен, сохранить causalRED и вернуть
контракт writer/reviewer до зависимого изменения grammar; не расширять молча parser
и не заменять real output упрощённой syntheticfixture ради GREEN.

XML06. XMLtree входит в общий16calls/300сек/1MiB per-output budget. Для repeated
validate/staging checks бюджет не сбрасывается ради обхода. Успех XML parse не
заменяет signature verify, badging metadata, SHA, Git provenance или payload checks.

## Передача на независимое ревью до кода

Writer finalcandidate SHA25620b319ed76733292c42045d5e74ae5bad06d99c4322edc20b8617a3c983d9a9e
закрыл ранее поднятые вопросы: apks object, realrollbackpatchcommit, prepare/validate
argv и коды/лимиты, generation-time downloaded, artifact-only scope/runtime retention
pending, строковые buildvalues, kit_commit/docs/licensepayload и fixed xmltree oracle.
Новых блокирующих неоднозначностей по прочитанному контракту не выявлено. Реальная
совместимость SDK output с закрытой grammar проверяется при исполнении, не выдумана.

Root назначает итоговый doccommit и actual accepted39 как входы канонического
задания; source/target #40 указаны выше. До зависимого кода требуется отдельное решение reviewer
по точным spec+plan+нормализованным metadata. Это не приёмка реализации: все сценарии
и AC сейчас НЕ ПРОВЕРЕНО. Source/manifest/artifact digests фиксируются отдельно после
подготовки. Прежний CI не переносится на новый source или новый artifact digest.
