# Доставка двух TinyASR build inputs

Явный pre-build helper вызывается один раз:

```sh
python3 -m tools.acquire_tinyasr_build_inputs --manifest config/tinyasr/model-manifest.json --cache-root /absolute/owned/cache
```

stdout при успехе содержит только проверенный каталог с asr.gz/vad.gz. Ошибка
даёт ненулевой exit code без повторной попытки и без запуска Gradle.
Родитель cache-root должен существовать; сам новый root создаётся с mode0700.
Существующий root требует marker, того же владельца, mode0700 и закрытый inventory.
Файлы проверяются полностью до первого HTTP. Два cache hits означают ноль HTTP.
Повреждённые или незавершённые данные не ремонтируются и не удаляются.

В CI отдельный шаг перед Android/UI build передаёт verified path через
ORG_GRADLE_PROJECT_tinyAsrInputDir. Это стандартный Gradle project property,
эквивалентный `-PtinyAsrInputDir=/verified/path`; существующие build-команды
сохранены. Gradle и приложение не вызывают downloader. Existing offline producer
повторно проверяет compressed/raw pins при упаковке. CI helper не вызывает его сам.

Cache key связан с literal manifest4adb и двумя compressed pins. В кэше нет raw
моделей, JNI или результатов runtime. Exclusive lock не ждёт другого владельца.
Новые bytes идут в exclusive stage, затем fsync и non-overwriting publication.
Неоднозначный stage сохраняется; старые final files не заменяются.

HTTPS работает напрямую, без environment proxy, credentials или cookies. Один
original deadline охватывает DNS, TLS, headers и body. DNS выполняется в daemon
resolver с ограниченным ожиданием; resolver не имеет доступа к connect/GET, поэтому
после timeout он не может отправить поздний HTTP. Socket timeouts всегда используют
остаток original deadline. Redirect bodies не читаются. Signed URLs не выводятся.
Content-Length задаёт точную HTTP body frame; следующий response/pipelined bytes
не потребляются. Helper не заявляет подсчёт TCP retransmissions.

Статус этого изменения: source-only. Реальные GET и загрузка моделей не выполнялись.
Положительные/отрицательные synthetic проверки выполняет независимый tester.
Linux native inputs, JNI link, package и whole clean CI остаются отдельными OPEN
проверками. Повторный реальный download требует отдельного ROOT execution grant.
