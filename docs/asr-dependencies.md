# Зависимости офлайн распознавания

Для первого ручного голосового ввода используется Vosk. Он получает только PCM
из нашего владельца AudioRecord. Vosk SpeechService не используется, поскольку
он сам открывает микрофон. Сеть и передача аудио внешней службе отсутствуют.

## Артефакты сборки

| Артефакт | SHA256 |
| --- | --- |
| com.alphacephei:vosk-android:0.3.75@aar | ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad |
| net.java.dev.jna:jna:5.18.1@aar | 7f053e3ec99e14dd71259c82c1c8a02738d64a13c31226b2acc170f3060951e0 |
| vosk-model-small-ru-0.22.zip | 961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4 |
| test.wav | d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8 |

Версии закреплены в Gradle. Проверенные AAR взяты из Maven Central.
Vosk AAR содержит libvosk.so для arm64-v8a, armeabi-v7a, x86 и x86_64.
Приложение включает arm64-v8a и x86_64 для ASUS и эмулятора.
Проверка ELF PT_LOAD опубликованных arm64/x86_64 Vosk и JNA показала p_align=16384.
Нужны только системные Android libc/libdl/libm, для Vosk также liblog.
Отдельный libc++_shared.so не требуется. Это не заменяет тест на устройстве.

[Официальный demo](https://github.com/alphacep/vosk-android-demo/blob/master/app/build.gradle)
подтверждает версии. [Vosk POM](https://repo.maven.apache.org/maven2/com/alphacephei/vosk-android/0.3.75/vosk-android-0.3.75.pom)
указывает JNA 5.18.1 AAR как зависимость. Лицензии и ограничения native provenance
сохранены в файле `licenses/ASR-NOTICES.md`. Полного аудита native-кода нет.

## Модель и подготовка

[Официальный ZIP](https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip)
содержит 46 236 750 байт. После распаковки — 14 файлов, 91 289 240 байт.
Лицензия модели Apache 2.0 указана в [таблице издателя](https://alphacephei.com/vosk/models).

Gradle task prepareAsrAssets вызывает tools/prepare_asr_assets.py. Скрипт проверяет
SHA256 перед распаковкой, ограничивает ZIP 64 МиБ, распаковку 160 МиБ и число записей
100. Абсолютные пути, выход за каталог, symlink, специальные файлы и дубликаты запрещены.
Непроверенные и частичные загрузки не становятся готовым кэшем. Повреждённый кэш
останавливает сборку и требует явной проверки, автоматической замены нет.

Готовые assets создаются под app/build/generated и не коммитятся. Публичный модельный
кэш .asr-cache также исключён из Git. В APK включены модель, манифест файлов и notices.
Runtime проверяет манифест и хеши, копирует только публичную модель в noBackupFilesDir
через временный каталог. Маркер готовности содержит закреплённый SHA ZIP.
Пользовательские PCM и распознанный текст не пишутся в эти файлы.

## Независимый baseline

Тестовый WAV опубликован в
[официальном репозитории](https://huggingface.co/alphacep/vosk-model-small-ru/blob/4d68c4017bcfa44e2a79581f7933339e916a35da/test.wav).
PCM16 LE, mono, 16000 Гц, 113280 samples, 7,08 секунды, файл 226604 байта.
Название этого HF-репозитория относится к другой ONNX-модели; используется только
его лицензированный WAV, а не ONNX-веса.

До Android-реализации официальный Python Vosk 0.3.42 на macOS дважды дал одинаковый
результат при чанках 4000 frames. Ожидаемый текст baseline:

> родион потапыч высчитывал каждый новый вершок углублении и давно определил про себя

Это oracle независимого движка, не человеческая разметка и не оценка качества ASUS.
У текущего Python 0.3.45 нет официального macOS wheel; использован официальный
[macOS universal2 0.3.42](https://github.com/alphacep/vosk-api/releases/tag/v0.3.42).
Android backend 0.3.75 проверяется отдельно. Smoke требует непустой ограниченный русский
текст, корректный intent и очистку PCM. Совпадение с прежним baseline выводится только
для этого фиксированного публичного fixture и не меняет критерии по результату backend.

Аппаратные критерии и точный контракт указаны в [спецификации](specs/013-offline-asr.md).
