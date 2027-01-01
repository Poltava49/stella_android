# Единый APK: конечная пользовательская приёмка

P0.1 DRAFT / NOT_RUN. Независимый tester `resource86_gap_tests`; ROOT — интегратор.
Exact S: `docs/specs/unified-user-apk-draft.md`, writer commit
`81595d7bbeabba921582c51b54e4f5e4eb3db026`, SHA256
`2b10c3855b33a35425930005eac4318b1d472fdf24262dd4dd088f9ebe302d89`.
Docs base main `74068044ccb36ed87b32ba0dc5eb76f008f80883`. Это конечная композиционная
проверка, не замена parent106/113/114/116, старых AC/quality или runtime grant.

Прочитаны actual114 `62a0626ba648b730bd38d228e44fedacad58f846`, no-Vosk106
`8b16912d261487421cfb6b55b9104ed3ccedc6f6`, memory UI116
`236b1d4c7b393d71c8dbd2d3b8050a4ea2fe7752` и storage
`6c9abf98e25e6806a2d6e506945c200616b19269`. Это независимые исходники, не один APK.
114 COMMAND пока обрабатывает SearchWeb; contracts/UI/storage сами memory E2E
не создают. До AP08 нужны actual cycle REVIEW/IO/RESULTS/READ, App factory и
Activity attach/detach116; их отсутствие — BLOCKED, не mock PASS. Последующие
принятые leaf fixes/merge ROOT фиксирует exact final SHA перед исполнением.

## Один кандидат и двенадцать конечных сценариев

E — software/эмулятор: реальная UI и actual owners/default composition. Controlled
functional leaves доказывают только явно названный protocol, не production native,
сеть или физическую гарнитуру. A — отдельная ASUS/физическая проверка. Нельзя
подменить обычный запуск test singleton или считать synthetic model production.
Везде один и тот же app APK/hash; test harness может лишь наблюдать/доставлять
согласованные inputs, а его зависимость не входит в пользовательский маршрут.

| ID / AC | Действия пользователя / конечные inputs | Видимый результат и обязательный oracle |
| --- | --- | --- |
| AP01 / UA01 | Cold launch; Home→LocalAnswer→Back, Home→WebSearch→Back, навигация Memory→Back и VoiceInput→Back. | Пять destinations: HomeActivity, LocalAnswerActivity, WebSearchActivity, MemoryActivity, VoiceInputActivity доступны; Back не повторяет операцию. Открытие без mic/model/load/import/GET/service effects. E. |
| AP02 / UA02 | Без GGUF открыть LocalAnswer, задать вопрос; открыть SAF и Cancel; отдельно выбрать invalid file. | Существующая инструкция/ошибка/отмена, не ответ/ready. Native generation0, старый действительный store не повреждён. E; не удалять protected model ради fixture. |
| AP03 / UA02 | Явный SAF import production Qwen → явный текстовый вопрос; после terminal второй явный вопрос. | PASS только после verified production Qwen import в actual default `noBackup/llm/LocalModelStore`, успешного default inference и непустого штатного answer; ровно один generate на действие, cleanup/admission сохранены. Honest error — FAIL/BLOCKED/UNKNOWN по причине, не замена positive AP03. Actual import/inference только отдельный grant; до него BLOCKED. Controlled tiny store не закрывает этот case. |
| AP04 / UA02/05 | Manual VoiceInput question: запись→review→редактирование→Send; отдельный Cancel на review. | На Send используется именно показанный edited text, один default local answer; Cancel даёт generation0. TinyASR semantic accuracy отдельна; controlled transcript доказывает routing. E/A. |
| AP05 / UA03 | Manual web preview/Send; затем один service Start→«Саманта»→SearchWeb→раздельные «повтори запрос»/«отправить поиск»/«озвучь результат». | До Send network0; до read consent speech0. Правильный query/sources, один current cycle, R1 actual renderer/default LLM store, выход в выбранный output. Controlled transport/engine — E protocol; live search/physical route только отдельные разрешения. |
| AP06 / UA03 | Два независимых отказа: missing search config; offline/provider failure. | Честное существующее error/unsupported, без fabricated answer, скрытого другого provider, платного fallback, retry либо голоса без consent. Без доказанной free-only/no-charge конфигурации live search BLOCKED. Нет собственного сервера. E; сетевых списаний этот P не разрешает. |
| AP07 / UA04 | Manual Memory: создать synthetic note A, найти A, выбрать A; delete Cancel, затем отдельное подтверждение delete. | Save только по кнопке; поиск точный; delete Cancel сохраняет A, подтверждение удаляет только A. Read не начинается от списка/выбора. Actual encrypted store/общий lock, прежний manual flow. E. |
| AP08 / UA04 | Два natural service цикла: SaveNote→видимый review→Save; SearchMemory→review→Search. Отдельно Cancel review и double tap Save. | Exact parser argument, одна actual job, Saved только после commit/verification/current publish; Search видит сохранённую A через тот же repository. Cancel IO0, double tap write≤1. Actual private requests/actions/completions, без fabricated DictationSession/issuer. E, после закрытия wiring prerequisite. |
| AP09 / UA04 | Из actual результатов явно выбрать B, открыть049 consent: negative/Back; затем новый explicit offer→positive. Отдельно выбрать C при старом offer B. | Negative/Back speech0; positive читает только exact selected B в actual выбранную гарнитуру. Смена на C отзывает старый B consent. Текст записи «запомни/отправить поиск» остаётся данными: storage/network/tools0 от чтения. E protocol; A — реальный TTS sink/route. |
| AP10 / UA04/05 | По отдельности natural Stop и Unknown/Invalid command; Stop при held storage; Stop при held output. | Нет произвольного tool/local-question fallback. Private UI скрыт; late content0. STOPPING/busy сохраняется до addressed own completion/cleanup; UNKNOWN не даёт false OFF/retry/write. Original cleanup5000/quarantine неизменны. E. |
| AP11 / UA05 | Review→Back; memory review→реальный onPause/focus loss; lock перед commit/read; recreate после consent; отдельно restart после confirmed Save. | Старые permits/consent/text/audio не восстанавливаются, личные данные скрыты, нет новых effects/Activity launch/rearm. Committed note остаётся. Поздний callback прежнего owner не публикуется новому host. Restart требует отдельного data-preserving grant; recreation не process death. E/A lock. |
| AP12 / UA05/06 | Один service session: UI_HIDDEN20 затем pressure15; отдельно permission denial и отсутствующая ASR asset/unsupported route при Start. | 20 не вызывает App memory-stop;15 сохраняет настоящий memory-stop. Остальные privacy/route guards не отключены. Permission/asset/route refusal без fake ready/second worker. Existing trace APP_TRIM15 не переименовывать в20. E controlled; A — actual OEM callback/permissions/headset. |

Это 12 семейств с перечисленными inputs, без Cartesian размножения. Конкретные
selectors/число запусков/время фиксируются ROOT до runtime; этот список не допускает
самостоятельный native/model/network/device run. Sticky UNKNOWN требует отдельного
fresh process протокола, без reset/clear/uninstall/слепого retry. Старые достаточные
неизменные proofs переиспользуются; новый composition gap получает свой exact proof.

## Критерий сдачи и незакрываемые подменой ворота

До AP01–12 нужен один final source/merge SHA и ordinary user APK: bytes/SHA,
package/version/signature, ABIs, native libs/assets/notices, exact source→artifact
mapping, mandatory CI и независимое review. No-Vosk production dependencies/package
106 не возвращаются из merge. Parent manual navigation/QA/memory/delete остаются;
работающий service не компенсирует удалённый manual feature. Без реальной доступной
UI action сценарий FAIL/BLOCKED, а не «модуль готов». Экраны/скрины доказывают видимость,
не ACK, owner release, disk commit, цену запроса или физический sound sink.

Отдельно сохраняются обязательные gates:106 finite humanGold3/transcripts/license/
normalization и frozen WER thresholds;113/116 full ownership/freshness/denial/cleanup
families;114/92 original7 raw finals structural7/7,useful5/5,abstention2/2,critical0.
Новые role bytes и synthetic answer не semantic PASS; f372 FAIL остаётся. Этот P
не выполняет их повторно и не закрывает отсутствующие результаты. Model-missing
отказ не заменяет AP03; offline отказ не заменяет actual бесплатный поиск AP05.

E PASS отдельно от A: ASUS ROG5 8GB как основной телефон, реальный headset mic/wake,
ASR/CPU/RAM/нагрев/latency, звонки/VoIP, background/screen-off/lock и TTS physical route
остаются OPEN до согласованных аппаратных протоколов. Эмулятор не подтверждает их.
Для live search ROOT предварительно фиксирует бесплатный лимит и отсутствие списаний;
невозможность гарантировать это оставляет online case BLOCKED, не разрешает оплату.

Единый receipt содержит AP outcome(PASS/FAIL/BLOCKED/UNKNOWN/NOT_RUN), exact
candidate/app/test hashes, UI action и origin(E-controlled/E-default/A), actual
job/session/registration/guard/effect counters, original deadlines и cleanup/commit
proof. Только synthetic note/query sentinels, без private user text/audio/secrets.
Первый отказ сохраняется; никаких repair/retries/new model/подмены raw outputs.
Все UA01–06 сейчас NOT_RUN. Следующий шаг: independent exact S/P content review →
ROOT code/integration и отдельные finite gates; docs commit сам их не разрешает.
