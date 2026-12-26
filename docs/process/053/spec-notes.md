# Основания спецификации #53

Версия notes1.0. Роль: отдельный технический писатель `main_transfer_writer`. Эти заметки описывают входы спецификации; они не являются независимым принятием или отчётом PASS. Автор меняет только `docs/specs/053-main-transfer.md` и этот файл. Отдельный tester пишет план, root после принятия документов пишет readiness и исполняет разрешённый перенос.

## Прочитанные инструкции и источники

Точные байты инструкций прочитаны в worktree от S `f6e6d8a86ed583f6059e8b631df6e13f670d4adc`:

| Путь | SHA-256 |
| --- | --- |
| `AGENTS.md` | `c0f2ccc4856cc88692da59dbf2d0ab8cf0a7391e2ef4fb6a14d7b948fc72a403` |
| `agents/README.md` | `3cdeb44d26e0858dd5a40e4a029c7c874a9f80499b9cd89be602269f34fac04c` |
| `agents/technical-writer/INSTRUCTIONS.md` | `c2810dbc639803a5d8803c9908e6eec8a99bb46f69ddbdda8022d9701988a0b7` |
| `agents/technical-writer/TOOLS.md` | `33d02e439a76917336a46f92afe56767105cac9386deb00e6aabcd16c96556af` |
| `docs/spec-template.md` | `5b256cac023eb9b86cff4cc5905a36cd428936320df012796182730ea5dd308a` |

Прочитаны соответствующие будущему main ограничения `docs/specs/040-install-kit.md` и `docs/specs/045-corrective-integration.md`. Новый контракт заменяет только явно перечисленные future gates после полного программного завершения49. Исторические AC/результаты/причины и сами файлы не переписываются.

Planning v3 использован как источник проверяемых границ, а не как прежнее разрешение реального переноса:

| Сохранённый внешний источник в common Git metadata | SHA-256 |
| --- | --- |
| `process-49-artifacts/main-transfer-spec-draft-v3.md` | `3e60a11614f45b50e3c626186674d3261e52946ed6549b809aa96e777ca67bb5` |
| `process-49-artifacts/main-transfer-spec-draft-v3-notes.json` | `a4fc3ce5668596c29c588bc20c3dce2c47302be2508786418a54ca859c6292e1` |
| `process-49-artifacts/main-transfer-v3-planning-review.md` | `524f09da02fc97d1140110537ab534bd50688836f5f28e82bbcc4b65c875bbce` |

## Фактический вход после завершения49

Root сохранил закрытие issue49 программно с actual API closed_at `2026-12-26T23:12:08Z`. Прочитаны closure/preservation и отдельный final review U49. Это подтверждает допустимость входа S, не новый C/H execution.

| Внешнее доказательство | SHA-256 |
| --- | --- |
| `process-49-artifacts/samantha49-U49-final-independent-postmerge-review.md` | `549824f3fa9b3a6f0796e5d7d18f35120904c0851fb00df4cf0e2e6ec5af0cc4` |
| `process-49-artifacts/U49-source-inventory.json` | `babe91a154c5fe58811ea8393df85ca190bcf313ae0d2ed45adb090c98b0c1d4` |
| `process-49-artifacts/transfer53-baseline-preservation.safe.json` | `ce8b833e48c08308bcc300089452df96c510c4c3aa0cd48f13198db909bf542f` |
| `process-53-artifacts/baseline-local.json` | `a373c7abd49964f25fb170aefb9a24b4ac93eebda796e03f543c8ad9117e8747` |
| `process-53-artifacts/baseline-permissions.safe.json` | `4b069c21e9fe1d9c3a5676799950d14b04e5d15b91fca5eb327f08084fe77c06` |
| `process-53-artifacts/samantha53-main-closing-baseline-final.safe.json` | `ccdac433c0270e896df38f72881ae03ffd96b6f8c0c9f9c6987be0e0f25c1ace` |
| `process-53-artifacts/samantha53-main-closing-baseline-final.md` | `af0ae4060b3297882080c75399a38d5d68a18a8ba561af4b0e62503bfd6ee435` |

Baseline-local observed_at `2026-12-26T23:15:51.549196+00:00`: B ancestor S, source tree `baef620351508a7677772eba5388b5698b768f33`, primary HEAD `8150b644ffc7e47911ea6de493620ff12ac66a56` на `feat/5-audio-prototype`, clean status и index tree `895b1caa49404068169bb8e36bcd54a85a3af0b5`,48 local refs и49 worktrees. Это snapshot входа. Допустимые новые task refs/metadata явно отделяются от сохранения прежних; мутации main, accepted C и H требуют новых фактических привязок.

Fresh closing baseline завершён `2026-12-26T23:20:13.430796+00:00`: actual17 PR,51 прямо прочитанная connection (all/manual/automatic), complete/count0;165 полных B..S commit messages без issue closing directives;12 protected OPEN с дочитанными events endpoints, count0. Это current observation, не обещание будущих событий или exact-C clearance. Root и исследователь выполнили fresh GitHub чтение и классификацию closing channels. Писатель прочитал переданную безопасную проекцию и закрепил архитектурное решение root. Писатель не выполнял собственный GitHub API/browser/CI запуск. Знакомые URL используются как ссылки на issue/репозиторий; исторический planning probe не выдан за свежий API audit. Final exact-C/consolidated body/merge message и pre-H mutable recheck возникают позднее и не принимаются данным baseline заранее.

Protected OPEN: аппаратные/исторические5,9,13,17,23,25,27,39,44; текущие отдельные работы51,52 и transfer53. Допустимые автоматические software closures ограничены7,11,15,19,21. У21 реальный TalkBack остаётся отдельной ручной NOT_CHECKED проверкой; closure21 не объявляет hardware PASS или принятие аппаратных AC предков. #53 не закрывается через PR keyword, а завершается root после обязательных postconditions и actual readback.

Affected closing/readback set — legacy12 PR6/8/10/12/14/16/18/20/22/24/26/28 плюс уже merged41/43/46/48/50 и будущий consolidated PR. Ручная administrative cleanup область — только legacy12. Изменение set по фактическому составу требует полного fresh audit, не игнорирования неизвестного PR.

## Закреплённая проверяемость S

U49 принят по своему run51986642650 attempt2:199 exact UI IDs,34 PNG и два literal41-key runtime record до первого PAUSED того же Activity/PID. Свежий local core167/16 XML с556covered/22missed отделён от uploaded CI XML. Первый attempt35m timeout остаётся отрицательным историческим результатом; причина замедления UNKNOWN. Разовый разрешённый повтор49 не становится retry-разрешением53.

Inventory source annotation закрепляет167 core и199 UI, D12 `8c6d493ef7b23ecca7b73c76ce0c7ece499a77ba`, contract1.2, восемь Back-атрибутов и protected build/tools/workflow/native pins. Он не является исполнением. Все test bodies/IDs и остальные runtime blobs C должны совпасть с S вне четырёх разрешённых документов. Exact source/XML equality, actual assertions и новые run C/H требуются вновь.

Девять critical raw PNG для каждого нового принимаемого UI run:

- `full-speech-memory-consent.png`
- `full-speech-local-answer-consent.png`
- `full-speech-voice-answer-consent.png`
- `full-speech-memory-playing.png`
- `full-speech-local-answer-playing.png`
- `full-speech-voice-answer-playing.png`
- `full-speech-stopped.png`
- `full-speech-cleanup-error.png`
- `full-speech-large-font-consent.png`

Root, tester и reviewer просматривают их лично; не подменяют новым названием старого изображения, коллажем или одной геометрией. Остальные25 PNG также сохраняются как полный inventory34. Native/fake TTS UI не доказывает physical routing. У large-font warning прокручивается, обе кнопки доступны, верх warning не обязан одновременно помещаться на экране.

## Разделение этапов и пределы

D фиксирует отдельно принятые spec+notes+plan. Только после этого root пишет readiness как настоящий guide и первый I с parentD. C=I или разрешённый docs-only потомок. Никаких предсказанных selfSHA, future CI или обещаний H внутри принимаемого коммита. Exact hashes/receipts/first-I/C/H/PR/run сохраняются во внешнем bundle/evidence. Пять candidate AC не зависят от ещё не созданного H; три POST проверяются после него.

Readiness ограничен источником S, версией/сборкой приложения, действующей main policy и явными ограничениями. Он не заменяет свежие C/H проверки, аппаратную приёмку или kit-публикацию. Текущий старый kit12/его manifest неизменны. Пользовательский телефон, данные, installed certificate/version и реальные notes не исследуются. Новый kit0.6/процент завершения вне обязательного scope53.

После неизвестного write требуется readonly reconcile. Первый отказ сохраняется, dependent gate остаётся открытым, тесты/пороги/таймауты не ослабляются. Отдельные independent tester и reviewer принимают exact C, затем отдельный post-main результат H. Сам этот документ не вызывает authorize, accept, integrate, main_ci, merge, issue/PR closure или phone операцию.
