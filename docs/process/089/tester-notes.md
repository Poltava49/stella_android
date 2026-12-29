# Tester notes единого голосового экрана #89 — корректирующий план 1.1

Tester `/root/unified89_tester`, отдельный worktree `test/89-compatibility-plan`
от `ca81f5a6daca6960ffd7a4076625b29677cd24ad`. Role INSTRUCTIONS/TOOLS и AGENTS
перечитаны. Вход S89v1.2 writer361b6fe7c4b07f4c5fb7a3db991d8255a9e5546b:
specSHA e4ed46c396ac8e05440499afcfc10c378947bcd84424a0fe3f7a7f40e5ce8026,
notesSHA b9b2051a625ee1c2246f9ea9ea81b7db67aee3c5f49e7ca7379aaf6d4a37fe2f.
Документы требуют отдельного независимого precode review. Это NOT EXECUTED.

## Причина корректировки и согласованность

Лично проверены original RED ZIP/XML ca81:253unique/9failure/0error/0skip,16newPASS.
Предыдущий source audit пропустил legacy screenshot setup и полную pressure guard
матрицу. Ошибка признана в runtime failure report; старые отчёты/FAIL не переписываются.
P1.1 меняет явно принятый план до зависимого кода, не угадывает flake.

P1.1 сохраняет CASE001–017 и добавляет CASE018–020 для исправления, 20cases всего.
CASE013 уточнён по legacy current-route pressure matrix; остальные admission/Stop/
privacy/ownership ожидания сохраняются. Новая instrumentation подготовка ровно четырёх
existing screenshot helpers не меняет старые9 failing assertions/oracles. Production
всегда secure. New unified secure assertions не редактируются; только новый ошибочный
P1.0 both-route pressure oracle приводится к S1.2 с прямым current-mode regression.

Source whitelist:2assist (1settings),2speech,2voice,4memory=10имён;9voicehost.
Raw RED имел8emptyvoicePNG; latent voice-note-saved не был достигнут после раннего
отказа voice-review-note. План требует все9voicePNG плюс unchanged Settings branch.
Exact private field expectations берутся из принятой таблицы S1.2, не prefix/wildcard.
Question fields отсутствуют; перед clear исходный secure asserted, finally restore
и assert на том же target Activity, даже при failure. Release/debug production bypass
и настоящие данные запрещены. Source exception-path review обязателен.

Прочие existing seams и boundaries из P1.0 сохраняются. Runtime/source guard matrix
трёх недоступных predicates не заменяется новыми hooks/reflection/native.
Старый trace matrix и новый переход QUESTION→MEMORY вместе доказывают currentmode,
а не initial extra/ever-question. Все AC пока OPEN для нового corrective candidate.
Никакого кода/tests/build/native/CI/API/credentials в этой docs-only работе нет.
