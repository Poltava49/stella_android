# Дополнительная независимая проверка обязательных сценариев #31

Проверяющий: `process_core_boundaries`. Реализация им не написана и не изменена.
Прочитаны `agents/tester/INSTRUCTIONS.md`, спецификация #31 и независимый план v2.
Проверяемая база: `71fd892713eebb1bbc70f40bb145757166625846`.
Для последнего прогона исходники извлечены из этого Git-коммита в отдельный временный
каталог. Это исключает влияние параллельной работы над следующим candidate.

Дополнительный переносимый пакет: `test_process_core_boundaries.py`, 26 методов.
Ни абсолютных импортов, ни выбора исполняемых команд через JSON в нём нет.
Запуск требует обычного корня проекта в `PYTHONPATH`. Все Git-репозитории, journal,
редактируемые bytes, lock и sparse-файлы принадлежат временным fixtures.

## Как читать матрицу

`I` — существующий `test_process_independent.py`.
`A` — существующий `test_process_author.py`.
`B` — новый `test_process_core_boundaries.py`.
`R` — `test_process_read_budget.py`.
Имена после обозначения — точные методы или семейства методов. Статическое
сопоставление существующих тестов не заменяет их итоговый полный запуск на новом SHA.
Внешний completed CI, итоговое независимое ревью и результаты интеграции остаются
обязанностью интегратора и основного тестировщика.

| Принятый сценарий | Существующее доказательство | Дополнительное доказательство / граница |
| --- | --- | --- |
| JSON-01, API и CLI всех пяти операций | I `test_api_cli_same_context_and_deterministic_canonical_output`, `test_record_api_cli_equivalence_on_identical_copied_git_context`, `test_default_cli_cannot_authorize_and_recorded_refusal_is_audited` | B `test_api_cli_same_context_for_transition_and_candidate`: check_transition и verify_candidate сравниваются при одинаковом provider=None; privileged API не приписан default CLI |
| JSON-02, закрытые формы | I `test_each_closed_spec_object_rejects_missing_and_unknown_fields`, `test_each_closed_plan_object_rejects_extra_fields`, `test_closed_transition_state_event_evidence_and_source_forms`, `test_record_rejects_ready_made_state_or_verdict` | B `test_wrong_types_on_every_closed_form_and_nullable_field` проходит все вложенные значения двух действительных поздних запросов check/record, включая State, Event, Source и expected revision/hash |
| JSON-03, строгие типы | I `test_strict_python_types_and_cycles`, `test_bool_is_not_int_and_int_is_not_bool` | B `test_wrong_types_on_every_closed_form_and_nullable_field`: отдельная неверная форма каждого container/scalar/nullable; все отказы до семантического продвижения |
| JSON-04 | I `test_cli_malformed_json_duplicate_keys_and_nonfinite` | Существующие duplicate/NaN/Infinity/float/BOM/UTF-8/trailing-value assertions сохраняются |
| JSON-05 | I `test_cli_usage_rejects_duplicates_and_unknown_operation`, `test_closed_transition_state_event_evidence_and_source_forms` | B `test_id_path_hash_and_plan_version_exact_bounds`: SHA 39/41/uppercase, SHA256 63/65, actor ID 63/64/65 |
| JSON-06, пределы | I `test_input_byte_limit_includes_whitespace`, `test_api_canonical_request_byte_limit_is_not_only_a_cli_check`, `test_text_limits_controls_and_command_looking_text`, `test_versions_scope_and_developer_bounds`, `test_128_acceptance_criteria_and_512_cases_are_supported` | B `test_json_depth_and_node_boundary_classification_before_git`, `test_schema_string_collection_integer_and_evidence_boundaries`, `test_128_required_ac_report_and_127_128_129_ac_limits`, `test_id_path_hash_and_plan_version_exact_bounds`; новые n−1/n/n+1 перечислены ниже |
| JSON-07 | I `test_cli_usage_rejects_duplicates_and_unknown_operation`; A `test_cli_and_parser`, `test_cli_usage` | CLI usage/environment error остаётся структурированным и не становится успешной операцией |
| JSON-08 | I `test_api_cli_same_context_and_deterministic_canonical_output` | Повторный input, другой порядок ключей, bytes canonical output и отсутствие мутации сравниваются явно |
| SPEC-01–03 | I `test_valid_spec_and_plan_have_independent_hashes`, `test_every_prohibited_role_conflict`, `test_text_limits_controls_and_command_looking_text`; A `test_spec_text_never_executes` | B типы и ID max дополняют эти проверки, не подменяют независимость аутентификацией |
| ROLE-V2-01 | I `test_v2_writer_must_be_separate_from_integrator`; исходный RED и причинный фикс сохранены интегратором | Writer=integrator запрещён; совместимость architect/integrator не удалена |
| PLAN-01–03 | I `test_plan_rejects_wrong_hash_unknown_missing_and_duplicate_cases`; A `test_plan_bindings_coverage_and_method` | B `test_128_required_ac_report_and_127_128_129_ac_limits` проверяет 511/512/513 CASE при полном покрытии 128 AC; B отдельная граница Plan.version 998/999/1000 |
| TRANS-01–02 | I `test_complete_real_journal_cycle_and_candidate_verification`, `test_every_forbidden_stage_event_pair`, `test_wrong_actor_and_missing_reason_never_authorize` | Существующий полный oracle stage/event и поправленный порядок guards не заменяются новой таблицей из production |
| TRANS-03–04 | I `test_forged_state_and_snapshot_flags_are_not_trusted`, `test_start_rejects_non_strict_ancestry_and_dirty_head`, `test_unrelated_first_commit_and_missing_object_fail_closed` | B `test_shallow_history_cannot_confirm_missing_document_ancestor`, `test_unavailable_git_returns_environment_error_without_launch` |
| TRANS-05 | I `test_document_invalidation_from_every_allowed_source`, `test_invalidating_documents_clears_all_approvals_and_bindings` | Хеши документов, plan и реальные предыдущие разрешения сверяются с journal |
| TRANS-06 | I `test_candidate_update_from_each_allowed_source_including_blocked`, `test_update_candidate_invalidates_accepted_result` | Прежний candidate не переносится автоматически |
| TRANS-07 | I `test_block_recover_every_nonterminal_stage`, `test_blocked_original_stage_controls_invalidation_and_candidate_events` | Причина и actor остаются обязательными |
| TRANS-08 | I исторический fail и неверный provider; A `test_default_provider_denies_authorization` | B `test_every_nonpass_report_status_blocks_tested_transition`: pending/skipped/fail/unknown независимо блокируют mark_tested, реальный journal не продвигается |
| CAND-01 | I `test_complete_real_journal_cycle_and_candidate_verification`; A `test_complete_cycle_and_candidate` | B `test_candidate_each_subject_and_required_result_and_accepted_scope` подтверждает eligible отдельно в tested и accepted |
| CAND-02 | I `test_candidate_check_distinguishes_formal_and_external_verification`, `test_update_candidate_invalidates_accepted_result` | B отдельная подмена subject и удаление каждого spec_review/test_report/code_review/ci; свежий Evidence.id не позволяет замаскировать предмет проверкой immutable ID |
| CAND-03 | I `test_provider_hash_origin_verdict_and_failure_are_checked`, `test_provider_exception_does_not_expose_untrusted_message` | Отдельный unavailable Git/источник не превращён в verified; trusted provider не извлекается из JSON |
| CAND-04 | I полный цикл, integrated terminal, отсутствие proof, история conflicts; R причинная регрессия | B positive tested/accepted и negative каждого proof дополняют formal_ready/external verification assertions |
| GIT-01 | I реальный DAG/unrelated/missing objects | B настоящая shallow clone через file:// --depth=1; отсутствующий ancestor не подтверждается и fetch не выполняется; отдельно unavailable Git |
| GIT-02 | I `test_ambient_git_repository_and_command_config_are_not_trusted`, `test_invalid_paths_are_rejected_before_use` | Значения не передаются shell; ни маркер, ни подмена ambient repo не приняты |
| GIT-03 | I `test_documents_are_read_from_commit_not_dirty_worktree`, `test_missing_blob_and_symlink_blob_are_not_documents`, `test_start_rejects_non_strict_ancestry_and_dirty_head` | B `test_submodule_blob_is_rejected_and_executable_blob_is_supported`, `test_document_exact_one_mebibyte_boundary`, `test_valid_single_component_document_paths_239_and_240` |
| GIT-04 | I unrelated и missing objects | B отдельные stdout 2MiB, 63/64/65 calls, timeout5s, remaining global30s, already-expired deadline, exit0/1/2, отсутствующий Git. Controlled stream/selector/process подтверждают timeout и kill без sleep |
| FS-01 | I `test_symlink_store_task_entry_and_lock_fail_closed`, `test_store_directory_swap_cannot_write_into_external_target`, path tests | B local artifact1MiB и подмодуль не расширяют область разрешённого чтения |
| FS-02 | I `test_readonly_bootstrap_and_first_write_permissions`, `test_unknown_files_and_unowned_temporary_files_are_corruption` | B `test_inaccessible_and_non_directory_store_are_environment_errors`: EACCES и regular file вместо process-tools не становятся пустым journal |
| FS-03 | I `test_first_entry_orphan_never_becomes_accepted_by_reading`, `test_corrupted_entry_and_missing_head_history_are_not_reset`; A `test_first_orphan_is_not_accepted` | Отсутствие HEAD не выдаёт orphan за принятую историю |
| WRITE-01 | I `test_readonly_bootstrap_and_first_write_permissions`, `test_hash_chain_and_recorded_refusal_are_independently_readable` | Права, revision, accepted/denied publication и реальная цепь остаются проверяемыми |
| WRITE-02 | I `test_stale_compare_and_swap_preserves_exact_head_and_entries`, `test_concurrent_writer_cannot_remove_or_overwrite_owner_lock` | История не теряется и loser не удаляет winner lock |
| WRITE-03 | I `test_every_pre_replace_checkpoint_preserves_head`, `test_actual_replace_and_link_failures_preserve_previous_head`, `test_actual_open_and_fsync_failures_do_not_publish_first_head`; A `test_partial_write_failure_cleans_own_temp` | Наблюдаются фактические bytes HEAD/entries, не только флаг failure |
| WRITE-04 | I `test_unknown_post_replace_preserves_lock_and_requires_readonly_reconciliation` | E_OUTCOME_UNKNOWN, attempt и actual HEAD не интерпретируются как rollback |
| WRITE-05–07 | I chain/refusal, ready-made verdict, concurrency, unknown temporary state и reconciliation tests | Чужие lock/temp не очищаются автоматически |
| WRITE-08 | I pre-replace checkpoint orphan reuse; A first orphan and conflict tests | Одинаковые bytes могут переиспользоваться; переписывание orphan запрещено |
| WRITE-09 | I corruption, lost HEAD, oversized entry, 256-entry boundary; R stat/read race | B entry4MiB n−1/n/n+1, immutable64MiB n−1/n/n+1, history IDs511/512/513 на writer и reader, повторный physical read и исключение HEAD |
| WRITE-10 | I `test_historical_failure_cannot_be_hidden_by_new_id_or_omission`, `test_evidence_id_cannot_be_overwritten_in_later_refusal`; A `test_changed_evidence_id_is_audited` | Исторические status/ID не вычисляются из одного текущего Bundle |
| WRITE-11 | I `test_before_unlock_failure_is_known_durable_commit_not_unknown` | B `test_actual_lock_unlink_failure_preserves_durable_outcome`: фактический os.unlink lock failure после fsync, cleanup_required, новый durable HEAD и read-only сверка |

## Дополнительные точные границы

- Git stdout: 2 097 151 / 2 097 152 / 2 097 153 bytes; реальный лимит checked до
  успешного результата, oversized process убит.
- Git calls: 63 / 64 проходят; 65 не запускает subprocess.
- Git call timeout: selector получает ровно5s; fake monotonic после5s приводит к
  kill и E_ENV. При остатке общего deadline0,25s передаётся0,25s, не свежие5s.
- Документ и local artifact: 1 048 575 / 1 048 576 / 1 048 577 bytes.
- Entry: 4 194 303 / 4 194 304 / 4 194 305 bytes; malformed bytes ниже/на лимите
  дают E_CORRUPT, превышение даёт E_STORAGE_LIMIT до parsing/hash.
- Immutable physical total: 67 108 863 / 67 108 864 / 67 108 865 bytes. Sparse
  regular files делают размер реальным без выделения64MiB данных. Ниже/на лимите
  преднамеренно невалидная цепь даёт E_CORRUPT; превышение даёт E_STORAGE_LIMIT.
- Historical IDs: 511 и512 сохранены реальными record_evidence; 513 не публикуется,
  HEAD/entries побайтно прежние. Независимо сформированная корректная canonical/hash
  цепь с513 ID также отвергается reader.
- Physical read: два чтения тех же3bytes начисляют6bytes; HEAD-style read без
  count_entry не начисляется; точное достижение64MiB допускается, следующий read
  отклоняется. Более ранний stat/read race остаётся отдельной R-регрессией.
- JSON depth15/16/17 и nodes19999/20000/20001: schema-invalid, но ресурсно допустимые
  формы доходят до E_SCHEMA; превышение даёт E_LIMIT до запуска Git. Schema-valid
  произвольная глубина16 недостижима из закрытой фиксированной формы #31, что явно
  отличено от неподтверждённого positive validation.
- Обычная строка511/512/513 Unicode characters; actor ID63/64/65; ASCII path239/240;
  scope/exclusions/risks31/32/33; task999998/999999/1000000; evidence63/64/65;
  AC127/128/129, cases511/512/513, report127/128/129 AC ID.
- Provider observations ограничиваются текущим Bundle до64 Evidence. Protocol lookup
  не раскрывает размер произвольного внутреннего cache, поэтому размер чужого private
  cache не выдаётся за наблюдаемое ограничение; JSON не выбирает provider.

## Первый дефект и неизменный oracle

Путь из239 или240 ASCII-символов — допустимый Artifact.path. Файл действительно
существует в Git, ls-tree возвращает regular blob. Доступный Apple Git2.39.3 при
`show SHA:PATH` пытается stat составной аргумент и возвращает128 «File name too long».
API отвечает E_ENV, хотя valid boundary должен приниматься. Оба подслучая сохранены
с ожиданием успеха. Для обхода дефекта не вводились вложенные каталоги или меньший лимит.

Отдельный исходный репро подтвердил: тот же `show SHA:PATH --` возвращает исходные
blob bytes и exit0 на обоих путях. Это проверка предложенного argv, не изменение
production тестировщиком. Исправление и окончательное принятие делает другой агент.

Первые исполнения:13 PASS; затем19/22 с одним known longpath method failure;
после разделения двух subcases и покрытия оставшихся обязательных семей — пакет26.
Первичные логи сохраняются вне принимаемого коммита. Итоговый полный набор, exact CI,
последующее слияние и hardware AC этим документом не объявляются завершёнными.
