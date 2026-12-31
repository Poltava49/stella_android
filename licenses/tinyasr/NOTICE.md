# TinyASR: атрибуция компонентов

Движок: [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84),
revision `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`, Apache-2.0.
Точный текст: [ENGINE-Apache-2.0.txt](ENGINE-Apache-2.0.txt).

ASR-веса en-ru-uk: распространитель
[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239),
revision `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239`,
`models/en-ru-uk.tzf.gz`. Apache-2.0 заявлена в LICENSE этой revision.
Точный текст: [MODEL-Apache-2.0.txt](MODEL-Apache-2.0.txt).
Имена распространителей не подменяют сведения об авторских правах.

VAD: Silero VAD, Copyright (c) 2020-present Silero Team, MIT.
Точный upstream-текст: [Silero-MIT.txt](Silero-MIT.txt).
Поставщик пары TelegramMessenger/TinyASR отдельно указывает Silero как MIT;
общая Apache-лицензия не заменяет атрибуцию VAD.
У поставляемого `models/silero_vad.onnx.gz` пока не установлены точная
upstream revision Silero и соответствие этому upstream payload.
Revision текста MIT не выдаётся за revision модели. Этот пробел остаётся OPEN.

Тексты трёх лицензий скопированы без изменений. Этот файл — индекс атрибуции
Саманты, не upstream NOTICE и не подтверждение права на весь будущий APK.
Manifest фиксирует проверенную пару; веса в Git не включены.
Source-only фиксация не закрывает проверку распространения VAD,
транзитивных notices, Android packaging, native runtime или качества ASR.

## Rust runtime 1.99.1

Native TinyASR static archives include Rust std/core/alloc and compiler support
objects from Rust 1.99.1, compiler commit
`58cf8f9c35b355199727627d07ae34a4e2846d67`.
The Rust Project Contributors retain their copyrights. Rust is dual-licensed
under Apache-2.0 or MIT, with component-specific notices preserved in the
[official runtime notice collection](rust-1.99.1/COPYRIGHT-library.html).
Exact unmodified release texts: [COPYRIGHT](rust-1.99.1/COPYRIGHT),
[LICENSE-MIT](rust-1.99.1/LICENSE-MIT),
[LICENSE-APACHE](rust-1.99.1/LICENSE-APACHE).
Their byte counts, SHA-256 and source release components are in provenance.json.
This release-level collection does not identify a new per-object upstream
revision for compiler_builtins. It does not imply that Rust/Cargo compiler
executables are shipped or that every license in the collection applies to the
application as a whole. Final native link and APK inclusion remain separate
checks; the existing VAD provenance/distribution gate stays OPEN.
