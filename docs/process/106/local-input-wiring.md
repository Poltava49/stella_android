# Локальные входы TinyASR

Gradle использует только заранее подготовленные локальные данные. Подготовка Rust,
исходников, Cargo.lock, NDK и двух статических библиотек выполняется отдельно.
Скачивание, установка и Cargo из Gradle или CMake не запускаются.

`-PtinyAsrNativeRoot=/absolute/local/root` задаёт подготовленный native-каталог.
По умолчанию используется `.native/tinyasr`. Каталог содержит только:

- `.samantha-tinyasr-native-v1` с текстом `samantha-tinyasr-native-v1` и LF;
- `manifest.json`;
- `source/` с 24 исходными файлами и Cargo.lock из versioned inventory;
- `include/tinyasr/tinyasr.h`;
- `arm64-v8a/libtinyasr.a` и `x86_64/libtinyasr.a`.

Точная схема manifest.json возвращается чистой функцией
`expected_native_manifest` в tools/verify_tinyasr_inputs.py для versioned
config/tinyasr/native-inputs.json, его SHA256 и выбранного host profile.
Внешний подготовщик создаёт этот manifest только после отдельной проверенной сборки.
Он не заменяет проверку байтов. Входы нельзя изменять во время сборки.
Symlink, посторонние файлы и каталоги запрещены. Проверка всегда повторяет полные
размеры и SHA256 исходников, header, двух архивов и компонентов NDK.
CMake повторяет проверку выбранного архива, обоих headers и NDK перед линковкой.

Зафиксированы API10, Android API33, NDK28.2.13676358, Rust1.99.1 и profile flags.
Сейчас проверен только aarch64-apple-darwin. Linux без отдельного проверенного
профиля завершается ошибкой. Входной manifest сохраняет provenance фактической
сборки; наличие установленного Rust для потребления архивов не требуется.
Архивы, payload, toolchain и локальные абсолютные пути в Git не хранятся.

`-PtinyAsrInputDir=/absolute/local/pair-inputs` задаёт каталог asr.gz и vad.gz.
По умолчанию используется `.tinyasr-cache/pair`. Полные compressed pins проверяются
по config/tinyasr/model-manifest.json при каждом запуске. Существующий offline
producer создаёт generated/tinyasrAssets/tinyasr/pair с пятью точными файлами.
Повреждённая или чужая существующая пара вызывает отказ без автоматического ремонта.
Четыре notice-файла и tinyasr-package.json размещены вне закрытой пары.
AAPT ignore list задан явно без общего dot-glob, чтобы сохранить marker.
Generated-tree whitelist запрещает добавление других скрытых файлов.

preBuild выполняет local verification и assets packaging. configureCMake зависит
от проверки native-входов. Обычная сборка без подготовленных входов завершается
ошибкой. Старые Vosk, LLM и generated/asrTestAssets сохранены. Production backend
не переключён. Три фиксированных test clips поставляются отдельным изменением в
androidTest/assets/tinyasr-functional; новый generated sourceDir для них не нужен.

Статус этого изменения: только исходный код. Независимые проверки helper,
Gradle configuration, JNI link, APK inventory/marker, ABI и 16KiB alignment ещё
открыты. Проверка устройства и соответствие upstream revision VAD остаются открыты.
