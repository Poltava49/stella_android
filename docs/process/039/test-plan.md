# Независимый план миграции process tools в Android-ветку

Задача: #39. Версия: v1 final draft до независимого принятия. Все будущие проверки — НЕ ПРОВЕРЕНО.
Автор: process_tester, не автор production. Прочитаны agents/tester/INSTRUCTIONS.md
и TOOLS.md из принятого process-каталога. Запись только этого плана в /tmp.
Исходный Android SHA:757187eac6b4dda2e450b1627c80d19e5ded8ef9.
Принятый process candidate:d20d628bf915eb8c7caba7d2084c467eca4d1fca;
main merge:b111f7a42b141f832b80dbee7903b87de3d11d12, то же tree.
Спецификация: docs/specs/039-android-process.md, AC-01..08 согласованы с migration_writer.
Целевая линия: integration/android-process от Android757187e; рабочая ветка
chore/39-android-process получает merge mainb111. PR направляется только в эту
промежуточную линию. Main и PR28 не являются целью слияния этой задачи.
Наличие плана/файла теста не является результатом исполнения. Только независимое
ревью точных spec+testplan разрешает зависимый код. Новые версии требуют нового ревью.

## Метод и границы

Сначала сохранить read-only Git/PR/issue baseline и согласовать closed policy.
Далее независимые blackbox fixtures в отдельных временных репозиториях, фактические
локальные команды и completed CI точного candidate. Production исправляет другой
разработчик после сохранённого causal RED. Итоговый tester report и receipt вне
subject-коммита, без самоссылки и без переноса CI старого SHA на новый.

Миграция переносит инструменты разработки, не устанавливает APK на основной телефон.
Установочный комплект с подписью, совместимостью данных и rollbackversionCode —
отдельный контракт. Отсутствие такой приёмки не скрывается здесь словом «установлено».
Orchestrator очищает данные: ui-check допустим только на одноразовом эмуляторе.
Ни adb install/uninstall/clear, ни ui-check на ASUS/личном устройстве в этом этапе.

## AC → сценарии → доказательства

| AC | Независимые проверки | Доказательства | Статус |
| --- | --- | --- | --- |
| AC-01 | MIG01–03: Git ancestry/base/merge, app diff, primarycheckout/PR28 | SHA/parents/tree diff, baseline API, список разрешённых файлов | НЕ ПРОВЕРЕНО |
| AC-02 | PY01–04: полная Pythonunion, assettests/process178,coverage | fullmake log/discovery inventory/branch report,negativefixtures | НЕ ПРОВЕРЕНО |
| AC-03 | MAKE01–07: два closedprofiles,необходной выбор,Make execution semantics | positive/negative policy tests, actualfailedrecipepropagation | НЕ ПРОВЕРЕНО |
| AC-04 | WF01–06: check/android/ui strictpolicy,history/pins/read/failure | workflowfixtures/exactactualCIjobs/artifact list | НЕ ПРОВЕРЕНО |
| AC-05 | AND01–04: Androidbuild/core/lint/JNI/Vosk/Qwen/UI | Gradle/JUnit/lint/XML/PNG/APK metadata | НЕ ПРОВЕРЕНО |
| AC-06 | DOC01–03: роли/tools/старыеguards/документация | scanner+registry tests, protectedAPI diff,receipt checks | НЕ ПРОВЕРЕНО |
| AC-07 | SAFE01–04: hardware/privacy/migrationrollback/no datawipe | Git/APIbeforeafter,disposable recovery rehearsal,open hardware AC | НЕ ПРОВЕРЕНО |
| AC-08 | FINAL01–02: candidate/premerge; FINAL03–04: обязательный postintegration | exact candidate CI/review/provider; отдельно targetmerge/dispatch/issue/report | НЕ ПРОВЕРЕНО; whole AC-08 открыт до postintegration |

## Фазы проверки AC-08: без самозависимости

| Фаза | Проверяемый scope | Что не засчитывается заранее | Допустимый результат |
| --- | --- | --- | --- |
| Candidate/premerge | FINAL01–02: independent review/test report и completed CI jobs check/android/ui точного candidate; текущие bindings/provider | FINAL03–04: actual targetmerge, новый dispatch CI и итоговое состояние issue | Только candidate accepted; whole AC-08 и задача остаются открытыми |
| Postintegration после targetmerge | FINAL03–04: actual expected head/base/merge parents/tree, targetref и completed workflow_dispatch jobs на новом merge SHA, итоговый отчёт/issue | Main release и аппаратная приёмка | Whole AC-08 может быть принят только по фактическим результатам; журнал остаётся accepted |

Нормализованный candidate Bundle/TestPlan metadata описывает AC-08/CASE-008
только в premerge scope FINAL01–02. Такой CASE не требует ещё не существующего
merge/dispatch, но ссылается на обязательные FINAL03–04 полного плана. Passing
candidate не закрывает whole AC-08, задачу #39 или postintegration. Подмена scope
в receipt/отчёте блокирует принятие. FINAL03 не является candidate test case.

PHASE01. На candidate без merge/dispatch проверить candidate scope: допустим accepted
при всех premerge доказательствах; whole AC-08/task должны остаться открытыми.
PHASE02. Те же данные предъявить как whole AC-08/completed task: отказ/открытый AC;
нельзя приписывать candidate CI будущему targetmerge SHA.
PHASE03. После targetmerge dispatch missing/pending/failed/skipped/wrongSHA: whole
AC-08/task остаются открытыми независимо от прежнего candidate accepted.
PHASE04. Только actual targetmerge + successful exact dispatch + final state/report
допускают завершение whole AC-08. Не требуется и не заявляется main_ci/integrated;
принятый #31 integrate main/push не изменяется.

## Воспроизводимые сценарии и ожидаемые результаты

MIG01. До мутаций в назначенном worktree выполнить `git status --porcelain`,
`git rev-parse HEAD`, `git rev-parse --show-toplevel`, `git log -1 --format=%P`.
В основном пользовательском checkout только повторное чтение. Ожидается исходная
ветка/точный SHA, чужие изменения сохранены; primarycheckout не переключён.
MIG02. После переноса: `git diff --name-status 757187eac6b4dda2e450b1627c80d19e5ded8ef9 HEAD`
и отдельно `git diff --exit-code 757187eac6b4dda2e450b1627c80d19e5ded8ef9 HEAD -- app core gradle gradlew gradlew.bat gradle.properties settings.gradle.kts build.gradle.kts`.
Ожидается отсутствие непредусмотренных изменений app/core/build/runtime/modelpins.
Разрешённый точный scope закрепляется спецификацией до кода; случайный app/assetdiff
блокирует миграцию. Предки обеих исходных линий проверяются `git merge-base --is-ancestor SHA HEAD`.
MIG03. Read-only GitHub: PR28 head/base/baseSHA/draft/merged/issue27 сравнить baseline;
миграция не переводит старый AndroidPR в ready и не выдаёт исторические шаги за новый процесс.

PY01. `make check` из Android candidate: 178 исходных process/docs тестов
(включая 5 DocumentationTests) плюс 25 asset-тестов дают 203 исходных теста.
Они обнаруживаются один раз, без пропусков; новые migration-тесты добавляются сверх203.
Инвентаризация сравнивает имена старых testmethods/assertions, а не только общийcount:
пять новых tests не компенсируют пять удалённых. Полные checks+tools.prepare_asr_assets+
tools.prepare_llm_assets+tools.process включены в branchcoverage с порогом≥70%.
PY02. `make process-check`: projectchecker и единый полный discovery с нужной union;
внутри одного makecheck suite не выполняется второй раз. Coverage не перезаписывается
узким вторым запуском перед report. Python3.11/uv0.11.13/locked deps сохранены.
PY03. В копии убрать один assetmodule/test из Ruff/mypy/coverage/discovery; дать
false-success recipe или только docs tests. Checker/independentintegrationtests
отказывают. Известные assettests hash/download/path/archive/atomicpublish остаются
по смыслу неизменными. В unitfixtures сеть заменена synthetictransport.
PY04. Pureprocess профиль остаётся положительным на отдельной baselinefixture.
Androidunion profile положительный на Androidfixture. Неизвестный/дублированный
profile, extraJSONfields и bool вместо schema version отказывают до исполнения.

MAKE01. ClosedMakepolicy принимает только точные два профиля из спецификации.
Androidcommands зафиксированы от757187e, Pythonunion включает asset+process.
Ровно Android PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_prepare_asr_assets.py test_prepare_llm_assets.py;
process строка := checks.py test_checks.py tools test_process*.py.
Android coverage source ровно checks,tools.process,tools.prepare_asr_assets,tools.prepare_llm_assets;
pure source checks,tools.process. Любое неизвестное присваивание/добавление/пропуск отказывает.
Никаких произвольных команд/URL/plugin paths из registry/manifest; тестовая команда
из свободного текстового поля не исполняется и не блокируется blacklistподстрокой.
MAKE02. Любой app/build.gradle.kts/settings.gradle.kts/gradlew либо Android-target
в Make требует Android-профиля; все три файла обязательны, regular и без symlink.
В отдельных fixtures оставить каждый единственный marker/target, удалить прочие,
дать process-only Make/workflow: отказ без fallback. Symlink вместо любого marker
отказывает. Pureprofile положителен только без всех признаков. Полное удаление
app-признаков выявляет MIG02diffreview, а не обещание checker против его автора.
MAKE03. Для каждого setup/check/process-check/android-check/ui-check: отрицательные
fixtures без обязательного .PHONY, с существующим одноимённым regularfile/newmtime,
с `.IGNORE:`/`.ONESHELL:` либо специальным target через prerequisites/.PHONY.
Ожидается отказ checker, а не «make target up to date» илиignoredfailure.
MAKE04. Удалить фактический process-check из check, оставить комментарий/другойtarget;
добавить conditions/include/eval/define/continuation/MAKEoverride/unknown recipefield.
Ожидается failclosed без интерпретации недоверенного Make.
MAKE05. В disposableкопии принудительно вернуть ненулевой exit из processchecker,
unit/assettests/coverage, Gradle и instrumentation. Не запускать настоящийheavytool
в negativefixture: подставить фиксированный локальный testfake на границе процесса.
Ожидается ненулевой make/CI exit; `||true`,ignoredprefix,jobif/continueerrors не скрывают отказ.
Для ui-check проверяются отдельные failure instrumented command и screenshotpull;
исходный status не теряется. Данные не читаются из JSON для выбора executable.
MAKE06. `make format` охватывает union и не удаляет Androidtargets. Ruffformatcheck,
RuffS rules,mypystrict,docs,diff,auditlocked сохранены в makecheck.
MAKE07. Guard baselineprocess178 остаётся без ослабления ожидаемых errorcodes,
ролей/provider/digest/history/atomiclimits. Новые tests проверяют migrationpolicy,
а не заменяют старые фикстуры зеркалированием productionалгоритма.

WF01. Positiveworkflow Androidcandidate содержит три реальныеjobs check/android/ui;
triggers/pins/contentsread/headSHA/persistcredentialsfalse/historyfetchdepth0/timeouts
точно согласованы. Нужная история не скачивается по произвольному requestURL.
WF02. Независимо удалить/переименовать android/ui, заменить runtrue/comment/conditional,
continueerrors/needs/defaults/shell, ослабить permissions, actionpin, headref/checkoutdepth,
timeout/uv, число/порядок обязательныхsteps. Ожидается отказ strictpolicy.
WF03. Точные AndroidGradle taskset и emulatorconfig/scripts от757187e сохранены;
реальный Qwenprepare+push+makeui-check, uploadartifactsнеподменены пустымиsteps.
Особые разрешённые recovery/status shell конструкции фиксируются allowlistконтрактом;
не дают genericaccept произвольного `run` и не маскируют failure.
WF04. Uploadartifacts ifalways не скрывает failedbuild/test. MissingrequiredAPK/report
ошибка по исходнойpolicy; UIempty/missingPNG/JUnit не выдаются за успешный runtime.
WF05. ActualcompletedcandidateCI: jobscheck/android/ui принадлежат одному headSHA
и workflow; всеобязательныеjobs completedSUCCESS,нетskipped/cancelled/hiddenmissing.
Proofbinds actualrun/jobs projection; root/provider не объявляетстарыйCI новым.
WF06. Старыеpureprocessallowedextrajobs не дают Androidпрофилю удалить своиgates.
Header unknownkeys/duplicateYAML/malformed/float/booltypes и specialMakeguards
по-прежнему failclosed. Роль/APIJSON не может выбрать weakpolicy.

AND01. `make android-check`: coretests/JaCoCo threshold,lintDebug,debugAPK,
AndroidTestAPK,releaseAPK реально PASS на согласованнойSDK/JDKсреде. Сохранить
JUnitcounts/coverage/lint, ARM64+x86_64 metadata и отсутствиеmodelpinsdiff.
AND02. На disposable CIemulator только `make ui-check` в принятом job окружении:
реальные XML0failures/0errors/0skipped, PNGкритических экранов просмотрены tester;
permissions/screens/recreate/voice-question/Vosk→review→Qwen/cleanup regressions
сохраняются. Сравнить baseline103 Androidtests/25PNG поименованно: countпадает
безобъяснения→block, новыеtestsне компенсируютудалённыйcase.
AND03. Assets/JNI/Qwenпроверяются существующими pinnedконтрактами; новаязагрузка
провайдера/modeldownloadURL/signing/version/applicationId/permission не входитвмиграцию.
AND04. ОшибкиSDK/emulator/KVM/network/serviceне становятсяskip/PASS: environmental
blocker с исходнымлогом, следующийвоспроизводимый запуск на тойжеверсии послеисправления.

DOC01. Новыеagents/readme/toolsAPIлибоclosedregistry нетеряются при Androidmerge;
missingrole/toolfile/unknownoperation/wrongpath/duplicate/schema/symlinkbrokenlink
/trailingspace/TOOLSoperationrun_shell отказывают.
DOC02. Документы команды/coverage/profile/CI совпадают с фактическимworkflow иMake.
Старая ui-testing.md25min уточняется до фактического UI35min по принятойspec;
android job25min, check5min сохраняются. Неперенесённый инструмент
не объявляетсядоступным; чтениероли подтверждено исполнителем.
DOC03. Новыеcontract/schemaAPI/role separation/receipttrust не меняютсяподмиграцию
безотдельногоacceptedcontract. Spec+plan hashes иbeforecodeapproval фиксируются.

SAFE01. Никаких телефонов/adbреальныхserial. Перед ui-check подтвердитьdisposable
emulatorserial. Не запускать Orchestrator если виден пользовательскийтелефон.
SAFE02. Gitrollbackrehearsal только временныйclone/worktree: сохранитьSHA+evidence,
создатьrevertcandidate отдельнымcommit, проверитьожидаемуюtree/сохранениеAndroidgates,
makecheck наrollbackcandidate, оставитьжурнал/receipts/первичныйRED. Никакихforcepush,
resetнаusercheckout,удаленияstore,APKdowngrade/uninstall илиclearappdata.
SAFE03. Отменённая/неудачнаямиграция не удаляет baseline/cache/userfiles и не
переписываетисторию. Приконфликте review точныхresolvedfiles,новыйSHA→новоеCI.
SAFE04. ASUS8ГБ/Bluetooth/микрофон/звонок/disconnect/PSS/нагрев/battery/ARMdevice
остаютсяНЕПРОВЕРЕНОдо отдельногосогласованногоустройства. Эмулятор/скриншотне замена.

FINAL01 (candidate/premerge). Независимыйreview exactspec+plan ДОкода; затем независимоfullmake иAndroid/UI
candidateCI/testreport/code_review receipts наодномSHA. СтарыйSHA approvalнепереносится.
FINAL02 (candidate/premerge). До переноса применять принятые инструменты из process worktree с явно
указанным repo Android и document_commit новых принятых документов. Наличие
неперенесённого пакета в Android не выдумывается. Defaultprovider blockedE_UNVERIFIED; trustedactualproviderпроверяетrealrun,
receiptbytes/source/pin/subject; actualjournal допускаеттолькоактуальныйcandidate.
Receiptнеаутентифицируетагента, passingCIне доказываеткачестворевью.
FINAL03 (postintegration; не входит в candidate CASE-008). После разрешённого merge только в integration/android-process проверить
actual PR head/base, родителей/tree и фактический targetref SHA. Сохранить read-only
main/PR28baseline: main не изменён этой задачей. При неизменных push main triggers
интегратор запускает workflow_dispatch на integration/android-process и сверяет
actual completed jobscheck/android/ui на новом targetmergeSHA. Пока dispatch/run
pending/failed/missing → postintegration открыт, задача не завершена.
Существующий #31 integrate/main_ci требует main/push: это правило не ослабляется.
Dispatch CI промежуточной ветки НЕ маркируется main_ci. Процессный журнал этого
этапа остаётся accepted; результат переноса хранится отдельным postintegrationreport.
Запрещено объявлять phase integrated/release/mainhardwareaccepted после такого merge.
FINAL04 (postintegration). FinalreportAC→command→exit→evidence→limitations хранитсявнеsubject;
PR28/hardwareне закрываютсяврамкахэтойзадачи; serverrequiredchecks только
еслифактическидоступны,иначеcapabilityBLOCKED403,а неPASS. Billing/visibilityне менять.

## Передача на независимое ревью

Marker/detection, две exact Make формы, три baseline workflow jobs и промежуточная
целевая ветка согласованы. AC-01..08 используют строгий шаблон ID #31. Установочный
комплект/подпись/APKrollback вынесены из этапа. Before-code review принимает точные
spec+testplan; начало реализации без принятия запрещено.
Сегодня не запускались tests/CI/API/Android/adb; выполнено только чтение базовых
файлов и запись плана. Все будущие сценарии остаются НЕ ПРОВЕРЕНО.
