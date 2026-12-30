# #85: отдельный выбор входа и выхода

Предложение 1.0. Статус DRAFT: нужен полный S/P и независимое принятие до кода.
База `8617a728233bef504a0ade72e7be539563e7f59e`, роль — архитектор.
Это программный срез MVP, не приёмка физической пары и не закрытие S83/B1.

## Установленный пробел

На базе выше `VoiceInputActivity.kt:59–62,292–300,370–375` выбирает только
communication OUTPUT; в запуск передаётся только `DEVICE_ID`. Отдельного выбора
INPUT и привязки к его enumeration epoch нет.
`AudioDiagnosticService.kt:123–129` принимает совпадение типа и проверяет address
лишь при непустом address выхода. Контрпример: выбран sink10 с пустым address,
фактический source21 того же типа. Предикат допускает source21, хотя пользователь
не выбирал этот вход. Это source-контрпример предикату, не воспроизведённый отказ ASUS.
`AudioSession.kt:40–54` получает boolean `recordingMatchesHeadset`, поэтому не может
сам отличить проверку точного INPUT от такой эвристики.

Исследование `docs/research/085-headset-route-evidence.md` в коммите
`52522f2800fdc143e86dcdd01cd98a9d193ad451`, SHA-256
`9640f40436922bd885ed2832d0cc82b212c3198d0e313d360dc8470bca86999c`
принято только как архив исследования. Его verifier/UX прямо не приняты.
Это не готовая S/P для оставшегося app wiring.

Связанный S83 DRAFT в `5036b394003bfc87016f7f81c60db5e9e74a0655`,
`docs/specs/083-wake-service-android.md`, SHA-256
`61c995fb3870e2f7b7fa56c3847924da4e4bece873f143e8bfd8562399d70a1a`,
раздел «Маршрут, decoder и очистка», требует mapping table и оставляет B1 открытым.
Нельзя заменить этот сильный контракт результатом ограниченного verifier.

## Предлагаемая граница контракта

Один новый pure verifier проверяет **два независимо выбранных порта** и собственную
активную запись. Положительный результат — только `REPORTED_ROUTE_CONSISTENT`.
Отдельное поле `physicalPairing` всегда `UNKNOWN` в этом срезе. Одинаковые type,
address, имя, единственный input и request/focus success не меняют это поле.

Предлагаемая поверхность для полного S85:

- `Selection(owner, generation, enumerationEpoch, inputPortId, outputPortId)` —
  неизменяемая app-owned identity; только явный выбор двух текущих списков UI.
- `Observation` — identity выбранной сессии, начало/конец наблюдения и текущая epoch,
  bounded input/output descriptors из свежего enumeration, текущий communication
  output, routed input, own active recording configuration input, recording/silenced
  status. Null, ошибки чтения и неподдержанные данные допустимы как вход verifier.
- `verify(selection, observation, now)` — pure результат `UNKNOWN(reason)`,
  `MISMATCH(reason)` либо `REPORTED_ROUTE_CONSISTENT`; никакого `paired=true` извне.
  Reason — закрытый enum без имён, адресов, текста исключений и device ids.

Полный S/P должен закрепить literal types, размеры, reason priority и fixture bytes
до реализации. Предложенная freshness наследует исследование: checked arithmetic,
`0 <= begin <= end <= now`, `now - begin <= 1000ms`; повторная проверка непосредственно
перед выдачей каждого PCM блока. Это не атомарный getter и не гарантия отсутствия
неуведомлённой платформенной гонки. Id сравниваются только внутри одного направления
и одного enumeration epoch. Reconnect/изменение списка отзывает старый выбор даже
при повторном использовании числового id; автоматического выбора первого порта нет.

UI показывает отдельные списки «Микрофон» и «Наушники», без автоподстановки INPUT по
OUTPUT. Выбор действует только в текущем owner/session; после lifecycle/access loss
или смены выбора старая попытка теряет право выдачи PCM. Новый выбор не сохраняется
в Intent/Bundle как authority: на внутренней границе запуска проверяется живая
app-owned identity и актуальность обоих выбранных портов. Существующий output-only
запуск не получает положительный результат нового verifier по умолчанию.

Allowlist берётся из существующего headset scope: SCO, BLE_HEADSET, WIRED_HEADSET,
USB_HEADSET. Built-in microphone/speaker, earpiece и A2DP-only не становятся парой.
Расширение USB_DEVICE и новых семейств не входит в этот срез. Если разрешённого
входа нет, действие недоступно с понятной причиной; запрос новых permissions не нужен.

В свежем полном наблюдении несовпадение выбранного и фактического INPUT либо OUTPUT,
расхождение routed/config input или запрещённый фактический порт дают `MISMATCH`.
Отсутствующее/неоднозначное/просроченное наблюдение, silenced либо неактивная собственная
запись не дают положительного результата. Полный S/P закрепляет их `UNKNOWN` reasons;
конфликтные неизвестные поля нельзя обходить положительным частичным совпадением.

## Владение и вывод пользователю

Route probe начинается только под существующим audio owner/lease, permission/focus
и cleanup guard. До подтверждения reported route PCM не передаётся ASR, модели или
памяти; каждый прочитанный probe buffer очищается. После потери подтверждения выдача
немедленно прекращается, собственный захват завершается; нет fallback на телефон,
автоматического повторного старта или преждевременного release общего ресурса.
Cleanup unknown остаётся отдельной sticky ошибкой существующего контракта.

В UI положительный результат описывается как «Android сообщает выбранные вход и
выход». `UNKNOWN`: «Не удалось подтвердить выбранный маршрут». Не показывать
«Физическая пара подтверждена» или вывод о качестве микрофона. Реальные names/ids/
addresses и PCM не добавляются в production logs, retained evidence и ошибки.

Этот результат сам по себе **не разрешает S83 LISTENING/Started81**. Сильный selected
physical-headset/no-phone-PCM AC остаётся OPEN до отдельного решения B1 и аппаратного
протокола. Разрешение программного сценария с явным выбором портов должно быть
принято как отдельный claim, без переименования прежнего аппаратного AC.

## AC и независимый план до кода

| AC | Ожидаемое поведение | Проверка для будущего P85 |
| --- | --- | --- |
| AC-85-P01 | INPUT и OUTPUT выбираются независимо; старый output-only запуск не получает consent/authority нового выбора. | Controlled UI: два списка, изменение каждого отзывает текущую попытку; lifecycle/recreate не восстанавливает authority. |
| AC-85-P02 | source20/routed20/config20 и selected/current sink10 дают только reported consistency, pairing UNKNOWN. | Pure literal fixture; пустой и одинаковый непустой address не меняют claim. |
| AC-85-P03 | source21 вместо selected20, routed/config disagreement, output11 вместо10 и запрещённый фактический порт не дают success. | Независимые mismatch fixtures; контрпример старому wildcard не заменять type equality. |
| AC-85-P04 | Null/duplicate/stale/future/overflow/epoch change не дают success. | Таблица reason priority; freshness 999/1000/1001ms, reconnect с повторным id, неполное наблюдение. |
| AC-85-P05 | Нет PCM выдачи до подтверждения и после его потери; late callback не оживляет owner. | Controlled recording adapter/barriers: probe buffer wipe, повторная проверка перед каждым блоком, cancel/Stop/route loss, unknown cleanup. |
| AC-85-P06 | UI сообщает software outcome, не physical success; privacy и старые audio guards сохранены. | Actual host UI, существующие permission/modal/lease/lifecycle tests и source review. |
| AC-85-P07 | Эмулятор не закрывает ASUS/акустический/physical-pair AC и не включает S83 сам по себе. | Отдельная матрица software/hardware evidence; аппаратные поля OPEN без реального протокола. |

## Следующий ограниченный шаг

Архитектор принимает или уточняет claim и поверхность выше. Затем отдельный писатель
фиксирует полный S85, тестировщик — точный P85 по этим AC, ревьюер принимает их версии.
Первый implementation worktree: pure verifier + literal author fixtures, без Android
ресурсов. После него отдельный зависимый app worktree: два выбора, живая identity,
recording observations и gating выдачи PCM; не копировать #89 glue. Independent tests
должны проверять реальные host entrypoints, а не только fake verifier success.

Сейчас код, тесты, permissions и старые S/P не менялись; запусков не было. Риски:
устройство может не предоставить достаточного наблюдения и остаться UNKNOWN; точная
физическая связь портов и гонка платформенных getters не решены этим предложением.
Откат — удалить только этот DRAFT; ресурсные и аппаратные контракты не меняются.
