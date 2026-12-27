# Уведомления зависимостей ASR

- Vosk Android 0.3.75, Alpha Cephei Inc., Apache License 2.0.
  Источник — https://github.com/alphacep/vosk-api.
- JNA 5.18.1, Timothy Wall и участники JNA. Для проекта выбран Apache License 2.0
  из двойной лицензии. Текст лицензии из опубликованного JNA JAR сохранён рядом.
  Источник — https://github.com/java-native-access/jna.
- vosk-model-small-ru-0.22, Alpha Cephei Inc., Apache License 2.0 по таблице издателя.
  Источник — https://alphacephei.com/vosk/models.
- Тестовый WAV из alphacep/vosk-model-small-ru, commit
  4d68c4017bcfa44e2a79581f7933339e916a35da. Издатель указывает Apache License 2.0.
  Запись поставляется только в тестовом APK, не в основном приложении.
  Источник — https://huggingface.co/alphacep/vosk-model-small-ru.

## Известные ограничения инвентаризации

Vosk AAR не содержит NOTICE/LICENSE. Его текущий Android build recipe включает
Kaldi, OpenFst, OpenBLAS v0.3.20 и CLAPACK v3.2.1. OpenBLAS использует BSD License;
его текст сохранён рядом. Kaldi и OpenFst указывают Apache License 2.0.

Полный source/build manifest опубликованного Vosk AAR не предоставлен. В рецепте
не закреплены точные ревизии Kaldi/OpenFst. Полнота транзитивных native notices
не подтверждена. Эти тексты и ссылки не являются заявлением о полном аудите
или точном воспроизведении всей native-сборки.

Источники — https://github.com/alphacep/vosk-api/blob/master/android/lib/build-vosk.sh
и https://github.com/alphacep/vosk-api/issues/2072.
