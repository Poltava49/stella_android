# План alpha-среза #51 — 1.0

Tester `/root/asr_repeatability_reviewer` не пишет реализацию и не принимает этот план.
Вход: [A51 0.1](alpha-slice.md), commit `3af4e5b744e60b5fd8775165d8a8befa58c759d9`; main база `9b153ba84e3866496f8857dd0050b9a6685c63eb`.
Дополняет [исторический P51](test-plan.md) и [S51 1.1](../../specs/051-web-search.md), не заменяет их AC.
AGENTS/tester INSTRUCTIONS/TOOLS и шаблон прочитаны. NOT EXECUTED / NOT ACCEPTED. Exact hashes/commit документов фиксирует отдельный reviewer до кода.

## Матрица

| AC | Нормальный результат | Граница/ошибка | Проверка и evidence |
| --- | --- | --- | --- |
| AC-01 Query | Только whitespace trim, exact value | Пустое/257 UTF16/76слов/Cc/surrogate → null | WebSearchQueryTest, literal tables, JVM XML |
| AC-02 URI | HTTPS ASCII DNS, exact toASCIIString | Unsafe scheme/host/port/userinfo/control → null | WebSearchUriTest, таблицы ниже, no DNS/I/O audit |
| AC-03 Result | Поля сохранены без trim/HTML decode | Нарушение каждого field cap → null | WebSearchResultTest, normal/boundary tables |
| AC-04 Изоляция | Только фабрики/immutable значения, no payload dump | Invalid input не исключение с payload и не действие | API/source audit, synthetic sentinel |
| AC-05 Поставка | Fresh exact-SHA авторские и независимые проверки | Skip/failure/инойSHA не PASS | Baseline IDs/XML/log/exit/SHA, отдельные reviewer/CI root |

## Query

- Exact: `"  Саманта  поиск  "` → `"Саманта  поиск"`; `"\tпоиск\r\n"` → `"поиск"`; `"\u00A0a\u00A0"` → `"a"`. Внутренние двойные пробелы не схлопывать.
- `""`, `" \t\n"` → null; `"a"` и `"a".repeat(256)` valid; repeat257 null.
- `List(n){"a"}.joinToString(" ")`: n74/75 valid, n76 null; повторные пробелы не создают слов.
- Внутренние `"a\tb"`, `"a\nb"`, `"a\u0000b"`, `"a\u007Fb"` null; крайние Cc-whitespace удаляются trim до проверок.
- `"\uD800"`, `"a\uDC00b"`, reversed surrogate pair null; `"😀".repeat(128)` valid (256 UTF16/512 UTF8), repeat129 null.
- Surrogates проверяются до UTF8 count. Cap1024 source-checked; невозможную valid1025byte строку при<=256UTF16 не выдумывать. Rejections дают null без raw exception.

## Exact URI oracle

| Вход | Exact ascii либо отказ |
| --- | --- |
| `https://example.com` | Та же строка |
| `HTTPS://Example.COM:443/A%2fb?q=X#Part` | Та же строка, включая case и `%2f` |
| `https://xn--e1afmkfd.xn--p1ai/a` | Та же строка |
| `https://example.com/путь?q=да#я` | `https://example.com/%D0%BF%D1%83%D1%82%D1%8C?q=%D0%B4%D0%B0#%D1%8F` |
| `https://a.b/a/../B?Q=x#F` | Та же строка, без normalize/resolve |

Reject: `http://example.com`, `javascript:alert(1)`, `//example.com/a`, `https://u:p@example.com/`, `https://example.com:444/`, `https://127.0.0.1/`, `https://[::1]/`, `https://localhost/`, `https://a.localhost/`, `https://a.local/`, `https://a.internal/`, `https://пример.рф/`, `https://a..b/`, `https://example.com./`, `https://-a.b/`, `https://a-.b/`, `https://a_b.com/`, `https://example.com/%ZZ` и URI с literal LF/NUL.
Label63 valid/64 null: host `"a".repeat(n)+".com"`; total DNS253 valid/254 null: labels63/63/63/61 либо62. DNS lookup не выполнять. URI не даёт разрешения браузера.

## Result/privacy

- Title lengths0/1/300/301 → null/valid/valid/null; `" "` непустая и сохраняется; `<b>Заголовок</b>` остаётся текстом.
- URL `"https://example.com/"+"a".repeat(n)`: n2028 даёт2048 UTF16 valid; n2029 null. Пустая/unsafe URL null независимо от остальных полей.
- Description null/empty/length1/1000/1001 → valid/null/valid/valid/null. `" "`, внутренние пробелы, `<script>x</script>` сохраняются как данные.
- Несколько invalid fields не создают частичный result. Нет обхода фабрик/setters. Sentinel `PRIVATE_QUERY_SENTINEL_51` отсутствует в toString/errors. Immutable Strings не обещать стереть из heap.
- Только шесть разрешённых новых core main/test файлов; no I/O/DNS/Android/network/persistence/deps/app wiring/INTERNET. Прежний CommandParser/SearchWeb не исполняет поиск.

## Выполнение и пределы

После принятия docs снять актуальные tracked core IDs базы до изменений. Нет фиктивного RED из отсутствия нового класса.
Target: `./gradlew --no-daemon :core:test --tests 'com.samantha.core.WebSearch*Test'`; затем root последовательно выполняет `./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification` и обязательные checks/own CI.
Tester сохраняет exact SHA/команду/exit/log/XML IDs и первый отказ отдельно от исправления; до создания классов target не запускать. Здесь никаких запусков продукта нет.
Синхронные валидаторы без callbacks/таймеров: cancel/late callback/timeouts тут отсутствуют; поздние сетевые ответы относятся к будущему controller/P51.
Нет HTTP/Brave/key/consent/controller/UI/adapter/ASR/TTS/hardware PASS. Полная #51 остаётся открытой. Reviewer принимает точные A51+delta-plan до кода; runtime AC НЕ ПРОВЕРЕНЫ.
