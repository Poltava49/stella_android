# Использование инструментов процесса

## Подготовка и локальный запуск

Выполняйте команды из корня назначенного worktree. Прочитайте [роль](../../../agents/README.md), её INSTRUCTIONS.md и TOOLS.md; проверьте исходный SHA и область задания. Установите фиксированные зависимости через `make setup` при доступном разрешённом индексе пакетов.

```sh
.venv/bin/python -m tools.process validate_spec --input request.json --repo .
make process-check
```

CLI принимает только `validate_spec`, `validate_test_plan`, `check_transition`, `record_evidence`, `verify_candidate`. Файл запроса должен соответствовать [закрытому контракту #31](../../specs/031-process-tools.md): validate_spec/test_plan требуют schema_version и bundle; verify_candidate — также state; check_transition — state и event; record_evidence — event, expected_revision и expected_head_hash вместо caller-supplied state. Документы читаются из document_commit, а не из редактируемых файлов. Для поздних этапов нужны чистый worktree и candidate, совпадающий с HEAD.

stdout — один JSON с LF. CLI-коды: 0 — успех, 1 — формальный отказ, 2 — неверный ввод, 3 — ошибка среды, конфликта записи либо неизвестный исход. Изучайте errors и result. Проверка структуры не доказывает принятие независимым ревьюером. Отказ не скрывается повтором команды или изменением ожиданий.

`make process-check` проверяет роли, ссылки и реестр [agents/tools.json](../../../agents/tools.json), затем выполняет тесты. `make check` сохраняет старые проверки и включает этот target. Проходящий preflight CI не выполняет положительный final verify, зависящий от завершения того же run. Финальное принятие выполняется после completed CI и независимого ревью.

## Доверенный Python API интегратора

Default CLI не принимает provider из JSON и отказывает authorize/mark_tested/accept/integrate без доверенных observations. `collect_provider` — явная Python-зависимость интегратора по [контракту #33](../../specs/033-process-ci.md), а не флаг доверия задаче.

Сначала подготовьте CI Source по реальному завершённому run. Пример функции вызывается интегратором с уже проверенными run_id и subject_sha; сам текст ниже не выполняет сетевой запрос:

```python
import os
from tools.process.integration import fetch_ci_proof


def ci_source(run_id: int, subject_sha: str) -> dict[str, str]:
    proof = fetch_ci_proof(
        run_id,
        subject_sha=subject_sha,
        kind="ci",
        github_token=os.environ["GITHUB_TOKEN"],
    )
    return {
        "kind": "external",
        "reference": proof.reference,
        "sha256": proof.sha256,
    }
```

Поместите полученный Source в Evidence с правильными actor, subject, hashes и AC по #31. Хеш относится к canonical CI projection без LF, не ко всему изменяемому HTTP-ответу. Для main_ci используется kind="main_ci"; проверяются main/push. Не выводите токен и не сохраняйте его в request или Git.

Следующий пример читает готовый запрос verify_candidate по #31. `trusted_review_pins` формирует интегратор после проверки исходного решения отдельного агента, а не посредством копирования полей task JSON. Ключ — canonical hash соответствующего Evidence, значение — ожидаемый SHA-256 точных bytes Receipt. Receipt хранится внутри выделенного process-artifacts Git path и соответствует закрытой форме #33. Отсутствие pins не даёт local evidence доверенный статус.

```python
import os
from collections.abc import Mapping
from pathlib import Path

from tools.process import verify_candidate
from tools.process.common import parse_json
from tools.process.integration import collect_provider


def verify_after_ci(
    request_path: Path,
    *,
    repo: Path,
    trusted_review_pins: Mapping[str, str],
) -> dict[str, object]:
    with request_path.open("rb") as stream:
        raw = stream.read(1_048_577)
    if len(raw) > 1_048_576:
        raise ValueError("request exceeds contract limit")
    # parse_json сохраняет строгую проверку UTF-8/duplicate keys/JSON.
    request = parse_json(raw)
    if type(request) is not dict:
        raise ValueError("request must be an object")
    provider = collect_provider(
        request["bundle"],
        repo=repo,
        review_receipts=trusted_review_pins,
        github_token=os.environ["GITHUB_TOKEN"],
    )
    return verify_candidate(request, repo=repo, provider=provider)
```

Пример предполагает подготовленный файл запроса из доверенной рабочей области и ограничивает объём чтения по #31. `parse_json` — внутренняя утилита пакета, пять публичных операций перечислены выше. `collect_provider` повторно получает актуальные CI-факты и проверяет Source digest; несовпадение блокирует сбор provider. Кешированный lookup не делает I/O. Подлинность личности агента Receipt не доказывает; это доверенное назначение интегратора. Не извлекайте pins автоматически из status=pass или URL.

Финальная проверка использует state, совпадающий с реальным журналом. Нельзя создать произвольный state=accepted в JSON и получить допуск. Вердикт eligible не выполняет merge и не делает защиту ветки доступной. Результат и доказательства сохраняются вне subject-коммита, без самоссылочного SHA. Эти примеры не являются отчётом о прохождении текущих AC или CI.

## Ограничения

- Python 3.11; запрос/документ/локальный артефакт до 1 048 576 bytes; JSON глубина до16, узлы до20 000; строгие типы и неизвестные поля отклоняются.
- До64 evidence и review pins; до128 AC и512 cases. Точные остальные поля и пределы — в #31.
- Provider: до16 HTTPS-запросов, до4MiB на ответ, общий бюджет30 секунд, timeout одного запроса≤10 секунд. Только api.github.com и фиксированные пути репозитория; redirects запрещены, auth чужому host не передаётся.
- Jobs: до100, без скрытой пагинации; неполный либо неподходящий набор не подтверждает успех. Обязателен job check; run/jobs должны completed/success и относиться к правильным SHA/repository/workflow.
- Ошибки адаптера I_SCHEMA/I_LIMIT/I_SOURCE/I_UNVERIFIED/I_ENV не включают токен или bytes отчёта. Нет доверенного токена/источника — нет verified success.

Инструменты не регистрируют MCP provider, не ограничивают прямой Git/shell и не создают sandbox. CI и хеши не доказывают содержательное качество работы. Защита приватной main остаётся blocked_capability при текущем тарифе; workflow не объявляется серверным запретом обхода.

## Журнал, восстановление и миграция

`tools.process.store.read_journal(repo, task_id)` читает журнал с проверкой цепи и без исправления повреждений. Это внутренний read-only helper, не шестая команда CLI. `record_evidence` сверяет expected revision/hash под lock и не доверяет готовому verdict из входа.

При E_OUTCOME_UNKNOWN сначала сохраните snapshot и сопоставьте attempt_hash/revision. Не повторяйте запись вслепую. Ошибка очистки lock после durable commit также требует проверки фактического состояния. Подробные действия — [восстановление и откат](recovery.md).

[Миграция PR28](migration-pr28.md) сохраняет реальную историю и открытые аппаратные AC. Новый процесс не применяется задним числом как фиктивное принятие; Android PR остаётся draft до обязательных проверок ASUS.
