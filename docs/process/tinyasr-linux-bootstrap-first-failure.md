# Первый Linux bootstrap: потеря диагностической причины

Исходник: `596cc8a76a87607f9a87b69abae52870ef849b0b`.
Actual run: `52895382679`, attempt1, FAIL. Это source-only разбор уже
сохранённого результата, без повторного получения или исполнения.

## Что доказано

Artifact SHA256:
`d9d8456878a93fe30754f33edc804cf350a088a83ccb094b1cb7ea5c92fb9430`.
Raw logs SHA256:
`53681df0e2ae592c454ce4b993163d4518118dea9748c08d54aa0548c477c93d`.

`acquire.json` подтверждает шесть logical GET и exact archive pins. Все пять
`install-N.json` имеют exit0. Наличие `install.json` означает, что
`installed_toolchain` завершил проверку установленного inventory и запись receipt.
В опубликованном наборе отсутствуют Cargo/ar/ELF logs и measurement candidate.
Следующий наблюдаемый результат — `failure-build.json` с ValueError.

Поэтому отказ находится после toolchain installation, до первого Cargo runner:
`source_tree`, `installed_ndk` либо подготовка environment/source snapshot перед
Cargo. Из существующего artifact нельзя доказать конкретный failed predicate.
NDK symlink/ZIP64, disk reserve и source inventory — неподтверждённые гипотезы.
Сам факт ValueError не доказывает ни одну из них.

## Конкретный дефект исходника

В `tools/prepare_tinyasr_native.py` worker `bounded_operation` заменяет
исходную причину на `message="redacted"`. Родитель создаёт новый ValueError
только с именем inner exception type. Обработчик `prepare` пишет лишь
phase/errorType/status. Обработчик `main` снова выводит только exception type.
Даже детерминированный отказ `need` с фиксированной причиной невозможно отличить
от другого ValueError по сохранённому результату. Первый отказ сохранён как FAIL,
но его точный источник утрачен. Увеличение лимитов или повтор не обоснованы.

## Минимальный предложенный диагностический delta — ещё не принят

Область: только existing helper и независимые synthetic tests. Не менять
predicate, exception precedence, deadlines, archive policy, argv, source pins,
модель, workflow, provider и число разрешённых вызовов.

- Передавать через worker только закрытый диагностический код и статическое имя
  этапа из конечного allowlist. Не выводить str(exception), пути, raw worker data
  или пользовательские строки. Неизвестный exception получает код UNCLASSIFIED.
- В вызывающем build различать SOURCE_TREE, NDK_PREPARATION и PRE_CARGO.
  Для известных need predicates использовать фиксированный code, который
  назначается в месте отказа, до redaction. Оригинальный exception сохраняется
  внутри процесса; диагностика не маскирует primary error или cleanup error.
- Сохранить exit1, existing failure-receipt fields и отсутствие ready output.
  Печатать только безопасные stage/code/type. Operational retry не добавлять.

AC-D1: отдельный tester до кода фиксирует два различных deterministic отказа
одного этапа и отказ другого этапа на малых fake inputs. Ожидаемые stage/code
различаются; результат не содержит sentinel secret/path. Не запускать настоящий
HTTP, installer, compiler, модель или ADB.

AC-D2: неизвестный exception и вторичная ошибка cleanup не подменяют primary;
exit/failure status и закрытые existing schemas сохраняются. Повторный запуск,
смена bounds или publication запрещены. Independent reviewer принимает точный
diagnostic contract и plan до зависимого кода. Этот текст не разрешает execution.

Следующий шаг: отдельный tester и независимый review этих двух AC, затем узкий
source fix. Новый actual bootstrap требует отдельного ROOT grant. Исходный FAIL
и consumed grant остаются неизменными; Linux profile не принят.
