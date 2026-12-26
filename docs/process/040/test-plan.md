# Независимый план проверок установочного комплекта Саманты

Задача: #40. Версия плана: v2 BEFORE CODE, НЕ ПРИНЯТ.
Тестировщик: `process_tester`. Проверяемую реализацию не пишет.
Инструкции `agents/tester/INSTRUCTIONS.md` и `TOOLS.md` из принятого процесса прочитаны.
Спецификация: `docs/specs/040-install-kit.md`, v2 draft; исходный writer-файл
имеет SHA-256 `84da0cc61ec548780876002c5b9082bf522f8e396121a7d8098bff8af193a63e`.
Путь плана: `docs/process/040/test-plan.md`. После размещения нужен точный doccommit
и пересчёт document hashes. Подготовленный план не
подтверждает выполнение ни одного критерия. Независимый reviewer принимает точные
spec+plan до зависимого кода. Уточнения контракта принимаются заново до реализации.

## Исходные версии и область

Исходный docs-checkout E40: eee6b23f9608d21fc9780073601ccb031add00ad.
Рабочее дерево: /Users/trofimchukden/Desktop/projects/samantha-install-kit-worktree,
chore/40-install-kit. Инструкции AGENTS.md и agents/tester/{INSTRUCTIONS,TOOLS}.md
прочитаны; проверяемую реализацию tester не пишет. Запись только draft плана и нормализованных candidate cases вне проекта.
Все будущие сценарии, проверки кода, сборки и AC — НЕ ПРОВЕРЕНО.

Точный software subject T=0aedae66fe1d7550e5e7ea0ea14d672d3a052284,
software base=757187eac6b4dda2e450b1627c80d19e5ded8ef9, 0.5.0/code5,
com.samantha.assistant/minSdk33. Acceptance pin:
https://github.com/Poltava49/stella_android/actions/runs/51802572541.
Отдельные принятые post-T reviews 042v2/C45 прочитаны как исходные документы;
они не принимают новый kit/checker K. Ни G APK, ни равенство деревьев G/T не
доказывают сборку APK из T: обязательны реальные T build logs и привязка digest.

Прежняя зависимость accepted39 НЕ выполнена: #39 OPEN/BLOCKED rev8, historical
M/run51779763334 failed; #44 OPEN/UNKNOWN. V2 явно меняет dependency до кода,
а не исправляет историю. Старые39 receipts, один закрытый issue или строка
accepted не заменяют exact-T proof и новое risk decision D40. Reviewer должен
отдельно принять допустимость artifact-only подготовки при UNKNOWN.

J40=d7fe34cd31451784fe81cb189df069f6386fa3fe дан фактическим handoff root:
parents[E40,T], treeT плюс два старых040 docs E40, без checker/runtime-кода.
Его read-only verification сохранена в private process-40-v2-artifacts/J40-verified.json;
она не разрешает dependent code. D40 — будущий один docs-коммит поверх J40;
B40 — первый code-коммит после accepted D40/authorize; K — итоговый descendant B40.
R6 — отдельный реальный version-only patch от e92350dd06a1a0c5fd72697b58f7135bb523f4e1,
code6/name0.4.0-rollback.6, только после authorize; не first implementation task40.
Target PR — integration/android-process с expected base T, не main/PR28.
U — будущий ordinary merge[T,K], treeU=K; ни один будущий SHA не выдумывается.

Actual journal40 до revision прочитан как файлы HEAD/immutable entries:
checks_ready/rev2/head408a22eb4ef9d28e8a55ed4310d59db43635195518a26b53d3d7416cd00be82f,
first/candidate null, evidence[] в двух исторических requests. Это SAME Git-resolved
worktree-private journal; до каждой будущей mutation нужна новая фактическая сверка,
не принудительная подстановка rev2. Журнал/архивы не копировать в fresh store.

Runtime-install/rollback rehearsal НЕ входит в эту revision. Phone/adb/emulator,
SDK execution, tests, network/API/CI и Git mutations tester при подготовке плана
не запускал. Прочитанный precode SDK output — свидетельство формы grammar,
а не выполненный packager test или code RED/GREEN.

## Матрица candidate AC-01..06

| AC | Положительная проверка | Отказ и границы | Доказательства |
| --- | --- | --- | --- |
| AC-01 | Два настоящих обычных APK, точные metadata/digests/bytes/ABI/source, одинаковый сертификат | Не тот APK/source/version/test artifact, повреждение, другая подпись | Git diff+source SHA, Android SDK metadata/apksigner, независимые digest/size, inventories |
| AC-02 | Закрытый manifest фактически совпадает с двумя файлами, offline checker завершает успех | JSON/type/field/path/symlink/size/digest/metadata/certificate/version нарушения; checker не запускает adb/сеть | Независимые fixtures, исходный RED и GREEN, exact manifest digest+команды+exit |
| AC-03 | Точный Qwen pin и отдельная локальная проверка модели; веса не включены в APK/kit/Git | Иная revision/URL/size/digest, переименованные веса, ложное downloaded, модель отсутствует | Production allowlist comparison, ZIP/file/Git inventories, cached model proof либо честный false |
| AC-04 | Rollback versionpatch только от e92350d, code6>5, samecert; обратный code5 запрещён | Изменение production/data/signing, неверный code/patch, обещание простого возврата с6на5 | Versionpatch+commit, builds/core/lint, документированный сценарий без телефона |
| AC-05 | Инструкция достаточна для ручной установки, запуска, прав, модели и аппаратного чек-листа | Ошибочная подпись/SDK/version, автоматический adb, datawipe, обещания отсутствующих функций | Независимое чтение и локальная проверка kit; runtime-install/retention отдельно pending |
| AC-06 | Отдельные tester/reviewer принимают exact D40/K/manifest/APK digests, новый dependency gate T, module coverage и CI K | Старый SHA/manifest/CI, недостающий job, ложная установленная подпись/hardware, преждевременное закрытие | Live CI/PR/issue proof, actual receipts/journal, отчёт с открытыми аппаратными пунктами |

## Воспроизводимые сценарии

### Источники и реальные артефакты: ART01–ART09

ART01. Зафиксировать `git status --porcelain`, HEAD и ancestry в выделенном worktree.
Сверить main/PR28/issue27 с baseline, пользовательский checkout только читать.
Чужие изменения не переключать, не очищать и не включать в build provenance.

ART02. Current build_commit строго T, software_base_commit строго757187e.
Сравнить ancestry и весь source guard app/core/gradle/gradlew/gradlew.bat/
gradle.properties/settings.gradle.kts/build.gradle.kts. Единственное исключение —
ровно четыре принятых androidTest пути с ТОЧНЫМИ blobs закреплённого T:
VoiceQuestionRuntimeTest.kt, VoiceRuntimeDiagnostics.kt,
VoiceRuntimeDiagnosticsIndependentTest.kt, VoiceRuntimeDiagnosticsTest.kt в
app/src/androidTest/java/com/samantha/assistant/. Ни wildcard исключения tests,
ни дополнительный путь, ни изменённый blob, ни production/build/model/permission
change не допускаются. 757/15f/F/G/K/произвольный descendant вместо T отказывает
E_SOURCE, даже при сходных версиях, принятом CI или равном production tree.
Равенство versionName и Gitdiff не доказывают происхождение произвольного APK:
независимая финальная приёмка требует реальных T build logs→exact APK digest.
Старый G/current-15f APK не переименовывается в T build.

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

MAN08. Acceptance software_candidate_commit строгоT, software_ci_url строго
https://github.com/Poltava49/stella_android/actions/runs/51802572541.
По одному подставить old39/M/F/G/другой CI/K/U/URL и сохранить правильными все
прочие поля: checker отказывает согласно закрытым кодам без сети. Статус и
независимые решения T/root проверяет отдельно; строка URL сама не proof.
Новые CI K и post-U относятся к checker/kit приёмке, не подменяют software pin T.
hardware_status=pending; matches_prior_artifact не означает installed ASUS.
accepted=true, commands/install button/новые поля всегда schema refusal.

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
Target integration/android-process с expected baseT; отдельный post-U dispatch/report
закрывает AC-07 после candidate AC01..06. Future U не входит в candidate metadata.
Ни main_ci, ни coreintegrated не применяются; journal40 остаётся accepted K.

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
не существует/непредок, current не exactT или diff выходит за accepted4testblobs
и неизменный production guard — E_SOURCE. SDK executable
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

## XMLtree oracle v2: XML01–XML07

Это ЯВНАЯ before-code корректировка v1 grammar, а не скрытое расширение parser.
Реальный SDK35 precode capture private process-40-v2-artifacts/xmltree-real-precode.txt
содержит N: android=http://schemas.android.com/apk/res/android (line=2) и
A: http://schemas.android.com/apk/res/android:versionCode(0x0101021b)=5.
Старая ASCII-only форма не описывает этот вывод. Новый oracle принимает только
точно согласованные ниже формы; факт несовместимости — contract finding, не
actual implementation RED. Ни checker, ни synthetic tests ещё не запускались.

XML01. Проверить real raw capture целиком и synthetic positive с прежней ASCII QName
формой, а также A expanded name exact Android URI + ':' + ASCII LOCALNAME.
N optional (line=DECIMAL) разобрать отдельно от URI. E grammar остаётся прежней,
единственный unqualified root manifest и ровно один unqualified application
непосредственно под ним. E stack допускает переменный шаг, в том числе2→6;
sibling/возврат только на существующий уровень E, A строго глубже текущего E;
пустые строки игнорируются. Real capture с namespace на indentation0 и manifest
на2 должен проходить без упрощения/подмены fixture. VALUE — только данные,
включая обычный SDK (Raw: ...) текст, без control и выполнения.

XML02. TestOnly запрещён при любом VALUE (true/false/rawnumeric/string), если
expanded URI — exact Android URI, либо QName prefix привязан к нему, либо сам
prefix android даже при другом URI. Остальную grammar/namespace сделать валидной,
чтобы отказ не объяснялся посторонним malformed input. Instrumentation localname
запрещён при любом namespace. Не считать testOnly=false допустимым обычным APK.

XML03. Missing manifest/application, второй root, повторный application,
неполная строка, unknown token/NAME/line/resource-id/value/control и неверный
indentation — refusal. Добавить E/A orphan/выход на недопустимый уровень,
A без текущего E или на уровне parent, возврат на несуществующий уровень E,
application под activity/другим parent, qualified manifest/application,
QName с несколькими colon/пустой частью/unbound prefix, неверный namespace suffix
и failed SDK exit. Не hardcode шаг2 и не игнорировать indentation. Не принимать
неизвестную форму как generic XML и не игнорировать непонятные строки.

XML04. N mapping однозначна: duplicate declaration и unbound QName prefix — refusal.
Alias prefix, связанный с Android URI, всё равно запрещает testOnly. Prefix android
с иным URI не обходит ban. Обычный разрешённый attribute VALUE, похожий на shell,
не исполняется и не создаёт subprocess/network/file side effect. Никакого blacklist
слов команд вместо закрытой grammar. Unknown expanded URI не становится допустимым
только потому, что localname не testOnly.

XML05. Реальные итоговые APK T/R6 и pinned SDK35 обязательно подтверждают positive
совместимость до финальной приёмки parser; precode capture не подменяет это.
Новая неподдержанная SDK форма сохраняется как первый отказ, возвращается
writer/reviewer до dependent parser change; не упрощать input и не расширять
oracle молча ради GREEN. Synthetic positive не заменяет настоящий SDK verify.

XML06. XMLtree входит в единый16calls/300s/1MiB-per-output budget операции.
Shared budget не сбрасывается между source/copy/staging. Успех XML parse не
заменяет signature, badging, digest, provenance или payload. Prepare проверяет
copied/staging APK bytes+metadata один раз до публикации; external последующий
validate — новая явная операция, но internal validate не создаёт новый budget.

XML07. Независимая матрица новых URI/namespace границ: точный raw SDK positive;
exact Android URI:versionCode positive; exact Android URI:testOnly=false refusal;
alias:testOnly с bound Android URI refusal; unknown expanded URI, https вместо
http, похожий host/path/trailing slash, malformed/empty LOCALNAME, лишний colon,
недопустимые resource-id/line suffix, duplicate N, unbound QName, ambiguous mapping
и malformed indentation — refusal согласно точной v2 grammar. Отдельно
nested application, qualified root/application, multiple-colon QName,
unbound prefix и invalid return indent — refusal; valid variable-step nesting
с непосредственным unqualified application — positive. Для каждого negative
остальное валидно; не объявлять произвольный XML output поддержанным.

## Передача на независимое ревью до кода

Spec draft hash указан в header и должен быть пересверен после writer final.
Reviewer принимает точный D40/spec/полный plan/нормализованные metadata/новый риск
ДО B40 и R6. Исходные60 CASE IDs сохраняются; source/dependency и XML oracle
обновлены явно этой revision, остальные payload/schema/CLI/limits не ослаблены.
Никакая фактическая совместимость parser/SDK/артефактов здесь не объявлена PASS.
Все будущие проверки — НЕ ПРОВЕРЕНО. Source/manifest/APK digests будут фактическими.

## Полный фазовый порядок v2 и отдельное постусловие

| Фаза | Условие | Что не засчитывается заранее |
| --- | --- | --- |
| Preliminary/J40 | Exact T reviews/risk + один J40[E40,T], treeT+2old040docs | Не authorize и не kit code |
| D40 | Sole parentJ40, ровно spec040/plan040, independent exact acceptance | Не APK/source/fixture PASS |
| Journal authorize | SAME40 archive→NEWv2 invalidate→spec/checks→authorize | First/candidate null; нет code/R6 раньше |
| B40/R6→K | Первый реальный checker code B40 послеD40; отдельный version-only R6; KdescendantB40 | R6/J40/T не first; K не APKsoftwareT |
| Candidate | AC01..06: newK tests/CI/modulecoverage/realT+R6APKs/frozenkit/independentreview | U не candidate prerequisite; TCI не CI K |
| Merge/post | AcceptedK, expectedbaseT/headK→U[T,K]/treeK→один CI U→ownpostreport/review | Pending/fail/unknown держит whole40 OPEN |

AC-07 — обязательный отдельный postscope, НЕ в candidate Bundle/Plan.cases.
Он проверяется только после действительного U и не создаёт candidate selfcycle.
Journal40 acceptedK, не integrated/main_ci; main/PR28/issue27/#39/#44/hardware
остаются прежними. Изменение spec/plan bindings требует новой independent revision
до следующего dependent кода, не скрытого редактирования контракта внутри K.

## Дополнительные candidate cases v2 — НЕ ПРОВЕРЕНО

DEP01 / CASE-061 / AC-06. До authorize проверить exact T/run51802572541,
отдельные accepted042v2/C45 postreviews и архивы39/BLOCKED8/44OPENUNKNOWN.
Old39receipt/closedissue/строкаaccepted/GCI/KCI вместо этих входов не проходят gate.
Риск UNKNOWN принят новым D40 review отдельно; без этого код/R6 заблокированы.

SRC01 / CASE-062 / AC-01. Exact currentT/base757/fourTtestblobs — positive;
old757/15f/F/G/K/U/новый descendant вместоT, extra testpath/изменённый acceptedblob,
production/core/Gradle/model/permission diff — E_SOURCE. APK bytes при этом
принимаются только с реальными T buildlogs/digest; relabel G какT не допускается.
Acceptance software pinsT/run строго; kit_commitK и rollbackR6 — другие subjects.

FLOW01 / CASE-063 / AC-06. Actual graphJ40[E40,T]→D40soleparent/2docs→B40→K;
R6descendante923/version-only послеauthorize. Ни cherry-pick/rebase/squash, ни
extra source change, ни first=R6/J40/T, ни stalehead/base автоматом не принимаются.
Новый K требует своих CI/review/digests; U пока не нужен для candidate acceptance.

JOUR01 / CASE-064 / AC-06. Архивировать actual SAME40 rev/head/entries/v1metadata,
сверить live checks_ready2 (или STOP при drift). NEWD40Bundle с fullplan,
first/candidate null/evidence[]→invalidate; затем planNone prepare_spec,
fullplan prepare_checks, freshverifiedD40decision authorize. Oldsamebundle
invalidation до revision даёт E_BINDING; не replay после смены binding.
Не применять update_candidate вместоdocinvalidation, не copy/reset/freshstore,
не подставлять stale state/revision/head. После B40 first=B40,candidate=currentK.
Fresh issue40-v2-* IDs; changed historicalID reuse отказывает E_EVIDENCE_CONFLICT,
если такой ID реально был в registry (нынешние дваrequests evidence[]).
Negative probes readonly/isolated; record refusal может сохранить audit, его
не стирать. Default provider отказывает privileged переходам; rolefield не auth.

XML07 / CASE-065 / AC-02. Вся матрица XML07 выше, positive rawSDK35 и valid
URI/namespace negatives. Это новая явная before-code grammar, не исключение
из сигнатуры, payload или malformed-output guards.

RES01 / CASE-066 / AC-02. Positive prepare с prior должен реально уложиться
в≤16calls, включая обязательный JAVA_HOME/bin/java -version major17,
обаAPKs signature/badging/xmltree,
prior signature и ВСЕGit observations. Девять docs/licenseblobs читать batch
Git cat-file, не девятью независимыми subprocess. SDK metadata/signature проверяются
на COPIED staging bytes один раз; не выполнить6/7SDKcalls наinput, затем ещё6/7
с новым budget наstaging. Тrace с call16 ещё допустим при прочемвалидномinput;
17→E_LIMIT, stdout+stderr1MiB/+1, общий300s/+1 и каждый60s/+1 проверяются fakeclock.
Copy/hash/IO/Git/SDK совместно расходуют deadline. Изменение input при copy не
разрешает проверить одну версию, а опубликовать другую. Publicationunknown требует
read-only reconcile, существующий output не удалять для повторного prepare.
JAVA_HOME отсутствует/неверен, Java не17/failedexit — E_ENV, без PATH/JDK fallback.
SDK build-tools/35.0.0/source.properties: Pkg.Revision ровно35.0.0,≤1MiB;
missing/ambiguous/wrong revision — E_ENV, excess — bounded refusal. Реальные
SDK versions сохраняются отдельно; дополнительные version calls необязательны,
но при наличии расходуют те же16calls. apksigner наследует проверенный JAVA_HOME/PATH.
Atomic publish реально использует Linux renameat2 NOREPLACE или macOS renamex_np
EXCL; unsupported/no guarantee — E_ENV, без overwriting rename fallback.
После precheck создать чужой output directory/file/symlink до publish: отказ,
чужие bytes неизменны, удаляется лишь свой staging. Это воспроизводимый race
через контролируемый seam, не предположение по одному exists().

COV01 / CASE-067 / AC-06. Author tests test_process_install_kit.py и независимые
 test_process_install_kit_independent.py входят в существующий test_process*.py
scope; не создавать невключённый test_prepare_install_kit.py и не менять Make/workflow.
До полного makecheck выполнить отдельный actual branch/module coverage нового
production tools.prepare_install_kit и ВСЕГО tools.install_kit. Команды:
`env COVERAGE_FILE=/tmp/samantha-kit-K.coverage .venv/bin/python -m coverage run --branch --source=tools.prepare_install_kit,tools.install_kit -m unittest -v test_process_install_kit test_process_install_kit_independent`,
затем `env COVERAGE_FILE=/tmp/samantha-kit-K.coverage .venv/bin/python -m coverage report --fail-under=70`.
Весь разрешённый tools/install_kit/ включён явно; реальный frozen K сверяется
с полным module inventory, без exclusions/dropguard или произвольного выбора helpers.
Отдельный результат≥70 обязателен и SHA-bound; старые global88%/CIcoverage,
исключающие packager, НЕ покрытие нового модуля. Затем неизменный fullmakecheck,
makeandroidcheck и полный exactKCI. Новые tests действительно видныinventoryCI;
ни старые225Python/133core/125Android IDs/assertions, ни25PNG/2records не теряются.
Не засчитывать skips. Local modulemetric и CI scope описываются отдельно.

SCOPE01 / CASE-068 / AC-05. В документах/manifest нет claims installedASUS,
retentiondone или runtime-rehearsaldone; checker не вызывает adb/emulator/network.
Без prior unverified, с prior только matches_prior_artifact; hardware pending.
Эмуляторные действия не появляются как обязательная часть artifact-only v2.
Tracked docs/install-kit-manifest.schema.json и
docs/install-kit-manifest.example.json имеют отдельные назначения: example содержит
явные placeholders, не считается реальным manifest/positive validate и не входит
в payload. INSTALL.md из docs/install-kit.md K не содержит самоссылочный K SHA;
фактический manifest с kit_commit K создаётся вне Git. Область реализации — один
wrapper tools/prepare_install_kit.py и внутренний tools/install_kit/, без нового
process API/Make/workflow или дополнительных features.

## Строгие metadata и карта исходных60 cases

Полный plan v2 содержит все ART01..09, MAN01..12, MOD01..06, DOC01..09,
FIN01..06, CLI01..12, XML01..06 и новый XML07. Нормализованные CASE-001..060
сохраняют прежние ID/AC/method=manual/command_id=manual; scenario/expected обновляются
только где явно изменены source/dependency/phase/XML clauses этого v2.
Новые CASE-061..068 также manual/manual. Command/scenario text не исполняется tools31.
Root связывает exact D40 spec/plan blob hashes/canonical hashes вне selfsubject;
first/candidate null/evidence[] до actual stages. Нет дополнительных JSON fields,
нового process API, auth-by-role или callerverified true. Изменение metadata/hash
требует нового exact independent review, не ручной подстановки успешного verdict.

| CASE диапазон | Полные нормативные сценарии выше |
| --- | --- |
| 001..009 | ART01..09 |
| 010..021 | MAN01..12 |
| 022..027 | MOD01..06 |
| 028..036 | DOC01..09 |
| 037..042 | FIN01..06 |
| 043..054 | CLI01..12 |
| 055..060 | XML01..06 |
| 061..068 | DEP01/SRC01/FLOW01/JOUR01/XML07/RES01/COV01/SCOPE01 |


### Поимённая карта candidate metadata

| CASE | Сценарий | AC |
| --- | --- | --- |
| CASE-001 | ART01 | AC-01 |
| CASE-002 | ART02 | AC-01 |
| CASE-003 | ART03 | AC-04 |
| CASE-004 | ART04 | AC-01 |
| CASE-005 | ART05 | AC-01 |
| CASE-006 | ART06 | AC-01 |
| CASE-007 | ART07 | AC-01 |
| CASE-008 | ART08 | AC-01 |
| CASE-009 | ART09 | AC-01 |
| CASE-010 | MAN01 | AC-02 |
| CASE-011 | MAN02 | AC-02 |
| CASE-012 | MAN03 | AC-02 |
| CASE-013 | MAN04 | AC-02 |
| CASE-014 | MAN05 | AC-02 |
| CASE-015 | MAN06 | AC-02 |
| CASE-016 | MAN07 | AC-02 |
| CASE-017 | MAN08 | AC-02 |
| CASE-018 | MAN09 | AC-02 |
| CASE-019 | MAN10 | AC-02 |
| CASE-020 | MAN11 | AC-02 |
| CASE-021 | MAN12 | AC-02 |
| CASE-022 | MOD01 | AC-03 |
| CASE-023 | MOD02 | AC-03 |
| CASE-024 | MOD03 | AC-03 |
| CASE-025 | MOD04 | AC-03 |
| CASE-026 | MOD05 | AC-03 |
| CASE-027 | MOD06 | AC-03 |
| CASE-028 | DOC01 | AC-05 |
| CASE-029 | DOC02 | AC-05 |
| CASE-030 | DOC03 | AC-05 |
| CASE-031 | DOC04 | AC-05 |
| CASE-032 | DOC05 | AC-04 |
| CASE-033 | DOC06 | AC-05 |
| CASE-034 | DOC07 | AC-05 |
| CASE-035 | DOC08 | AC-05 |
| CASE-036 | DOC09 | AC-05 |
| CASE-037 | FIN01 | AC-06 |
| CASE-038 | FIN02 | AC-06 |
| CASE-039 | FIN03 | AC-06 |
| CASE-040 | FIN04 | AC-06 |
| CASE-041 | FIN05 | AC-06 |
| CASE-042 | FIN06 | AC-06 |
| CASE-043 | CLI01 | AC-02 |
| CASE-044 | CLI02 | AC-02 |
| CASE-045 | CLI03 | AC-02 |
| CASE-046 | CLI04 | AC-02 |
| CASE-047 | CLI05 | AC-02 |
| CASE-048 | CLI06 | AC-02 |
| CASE-049 | CLI07 | AC-02 |
| CASE-050 | CLI08 | AC-02 |
| CASE-051 | CLI09 | AC-02 |
| CASE-052 | CLI10 | AC-02 |
| CASE-053 | CLI11 | AC-02 |
| CASE-054 | CLI12 | AC-02 |
| CASE-055 | XML01 | AC-02 |
| CASE-056 | XML02 | AC-02 |
| CASE-057 | XML03 | AC-02 |
| CASE-058 | XML04 | AC-02 |
| CASE-059 | XML05 | AC-02 |
| CASE-060 | XML06 | AC-02 |
| CASE-061 | DEP01 | AC-06 |
| CASE-062 | SRC01 | AC-01 |
| CASE-063 | FLOW01 | AC-06 |
| CASE-064 | JOUR01 | AC-06 |
| CASE-065 | XML07 | AC-02 |
| CASE-066 | RES01 | AC-02 |
| CASE-067 | COV01 | AC-06 |
| CASE-068 | SCOPE01 | AC-05 |

## Postscope AC-07 — НЕ ПРОВЕРЕНО, не candidate metadata

P40-01. Только после acceptedK и liveexpectedT/headK подтвердить actual ordinaryU
parents[T,K]/treeK/targetU и один exact-U workflow_dispatch. Main/PR28 не менять.
Unknown merge/dispatch сначала сверяется API/read-only, не новая слепая операция.

P40-02. Новый UI/XML/runtime/PNG и check/android jobs U действительно проверены:
all3SUCCESS, исходные125 IDs/0fail/error/skip,25PNGnames,две полные safe41-keyrecords
beforecleanup/realVosk→explicit edit→realQwen по042контракту. TCI/KCI/tree-equality
не заменяют actualUrun. Kit/manifest/APKsT+R6 после acceptedK побайтно неизменны;
не пересобирать/не заменять их APK из K/U и не перепривязывать kit_commitK кU.
Postvalidate точного kit с pinned SDK — read-only операция с собственными limits,
не repackaging. Новый digest требует нового proof/review, а не rename.

P40-03. Own testerpostreport AC07 и отдельный reviewerpostdecision с U/run/digests/
limits; actualmain/PR28/27/hardwarepending/39OPENBLOCKED8/44OPENUNKNOWN/архивы неизменны,
journal40acceptedK/lockfalse, без coreintegrate/main_ci. Whole40 OPEN до этого.
После reviews root отдельно закрывает40 и сверяет API; tester не объявляет
административное закрытие заранее. Artifact-only PASS не равен phone-ready.

## Отдельная будущая software rehearsal — не часть v2

Disposable emulator может проверить package update/rollback и синтетические notes/
private-model retention в изолированной Android13+ среде с совместимой ABI обоих
реальных APK и достаточными disk/RAM. Такой результат не докажет ASUS/Bluetooth/ARM/
скорость/нагрев/звонки или установленный на ASUS сертификат. Сейчас это НЕ ПРОВЕРЕНО
и не предлагается как незаметное расширение AC05.

Нужен отдельный согласованный контракт до соответствующего кода/действий: владелец
одноразового emulator/serial и isolated data, реальные подписанные T/R6 APK/digests,
способ создания non-sensitive notes через существующий UI и pinned realGGUF через
filepicker без новых production hooks; fixed lifecycle/permissions/privacy/timeouts;
backup/проверка retention до/после install-r5→rollback6 и ожидаемый refusal6→5.
Forward>6 — другой отдельно проверенный artifact, не -d/uninstall/clear-data workaround.
Если совместимая ABI/реальнаямодель/retentionoracle недоступны, результат blocked,
не tinyfixture PASS. Удалять можно лишь явно принадлежащий этой будущей задаче
одноразовый emulator после сохранения non-sensitive proof, не userphone/чужие данные.
Текущий checker/kit остаётся offline, не запускает эту процедуру.
