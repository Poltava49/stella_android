# Accepted #33 plan → independent execution evidence

Frozen baseline:71fd892713eebb1bbc70f40bb145757166625846.
131-test full make:PASS239,026s,82% branch-aware coverage; no skipped tests.
Ruff format/check,mypy,docs,projectCLI,diff,audit PASS. Clean source before/after.
Log:/tmp/samantha-process-33-131-final-check.log. This is intermediate, not final:
DOC04 mandatory negative regression FAIL and C2 candidate is not committed yet.

Test aliases: I=test_process_ci_independent; A=test_process_integration_author;
P=test_process_project_author; B=/tmp/test_process_ci_boundaries.py;
Q=test_process_independent; R=test_process_read_budget.
35 existing #33 tests run inside131; B18 expanded first run17PASS/1DOC04FAIL7,680s; finalB21 PASS8,489s after ownerDOC04fix and all remaining subcases.
B logs:/tmp/samantha-process-33-boundaries-expanded-first.log (causalRED), /tmp/samantha-process-33-boundaries-complete-frozen.log (PASS21).

| Plan case | Actual test/manual evidence | Status / remaining dependency |
| --- | --- | --- |
| MAKE-01 | exact fullmake71fd log; Makefile required recipe and Python scope P.test_make_requires_static_python_scope_and_accepts_higher_threshold | PASS local |
| MAKE-02 | test_checks.DocumentationTests all5 in131; original assertions retained, fixture agents copied | PASS |
| MAKE-03 | makecheck invokes process-check once,131 discovered once,coverage once; sameSHA | PASS local |
| MAKE-04 | I.test_actual_make_recipe_cannot_be_replaced_by_comment_or_other_target; P.test_make_comment_does_not_connect_and_no_dynamic_make | PASS |
| MAKE-05 | B.test_real_make_process_failure_propagates; causal actual IGNORE/PHONY bypass scripts in common.git/process-33-artifacts/causal, fixed guards I specialtarget/phony tests | PASS synthetic propagation; newDOC04 unrelated |
| DOC-01 | B.test_all_twelve_role_files_are_required; I registry unknownoperation; P registry invalid run_shell | PASS |
| DOC-02 | P.test_markdown_missing_link_normalization_and_symlink; I.test_role_markdown_broken_links_and_spaces_are_checked | PASS |
| DOC-03 | I.test_valid_project_is_nonmutating and registryclosed tests; source review no command executor | PASS within scope, not shell authentication |
| DOC-04 | B.test_tools_document_operation_mismatch_is_rejected,record_evidence→run_shell | CausalFAIL validate_project[] preserved; ownerfix nowPASS inB21, C2commit/fullCI pending |
| GH-01 | I.test_exact_projection_digest_and_extra_external_fields; B.test_collector_rechecks_exact_ci_digest_and_changed_job | PASS synthetic; actual finalrun dependency below |
| GH-02 | I wrongsubject/repo/path; B missingfields/idwrong/bool/string | PASS |
| GH-03 | B.test_proof_all_statuses_fields_jobs_and_hundred_boundary; I jobs partial/missing/skipped | PASS |
| GH-04 | B 100jobs valid/sorted,duplicatecheck/duplicateid/no check; I101/countmismatch/empty/no pagination | PASS |
| GH-05 | B HTTP403/404/429/500/503/timeout/privatepayload; I malformedJSON/duplicate/nonfinite/UTF8; B missingrunfields | PASS |
| GH-06 | B CIhost/query/fragment/run0/shelltext; HTTP301/302/307/308 only fixedhost close/no body; I no redirect/tokenleak | PASS |
| GH-07 | Q defaultprovider deny/forgedstate/unknownfields; I receipt extra verified; B closed bundle | PASS |
| GH-08 | Q realGit/missingobject tests; added coreboundary agent shallow/unavailable/adapters tests | Core agent exactC2 results pending |
| REVIEW-01 | I.test_explicit_pin_is_required_and_lookup_is_cached; B receiptbindings; actual original spec_review receipt independentlyread and SHA256 matches source+pin (tester-review-pin-and-journal-check.json) | PASS synthetic and originalspec_review receipt hash; final code-review receipt pendingC2 |
| REVIEW-02 | I changedbytes/pin/subject; B every receiptbinding | PASS |
| REVIEW-03 | I unknownpin/fields; B missingreceipt/missingfields/types; Q reviewer conflicts | PASS |
| REVIEW-04 | I finalsymlink; B parent symlink/absolute/../nested../ | PASS |
| REVIEW-05 | I.test_receipt_shell_text_is_data_and_symlink_escape_is_refused | PASS marker absent |
| REVIEW-06 | Actual separate assignments writer/architect/tester/developer/reviewer; parent original review messages; exact final reviewer receipt required afterC2 | Organizational audit available, final receipt pending |
| FLOW-01 | I/P/B workflow policy counterexamples; checkout/pins/read/history sourcepolicy | PASS policy; actual completed C2 run/head pending |
| FLOW-02 | Frozen check.yml/Makefile run validators/tests, no live ownrun acceptance; actual machine journal authorize is external after accepted docs | PASS no selfcycle; finalverify afterCI pending |
| FLOW-03 | Q.test_update_candidate_invalidates_accepted_result and document invalidation/history evidence tests | PASS |
| MIG-01 | common.git/process-33-artifacts/pr28-baseline.json vs pr28-tester-recheck.json matches_baseline=true; migrationdocument | PASS |
| MIG-02 | PR28 stillopen/drafttrue/unmerged/head757187e/basefeat25/e92350d; issue27open; hardwarecriteria explicitlyopen | PASS read-only |
| MIG-03 | recovery.md read independently; Q read_journal/orphan/unknown/durablecleanup/CAS/historyfault tests; independentlyread actual journal33 authorizedrevision3/lockfalse | PASS synthetic recovery and actual externaljournal snapshot; no blind externalreplay |
| FINAL-01 | exact131 run includes independent#32 all58+physicalbudgetregression; required missingcases found and additionalB/coreagent tests requested | CausalDOC04fixed and B21PASS; pendingcoreagent+fullC2expandedrun |
| FINAL-02 | candidateCI/review/PR onC2, later actualmerge/main/issue required | PENDING appropriate phases |
| API-33-01 | I explicitpin/cache no-pinunverified | PASS |
| API-33-02 | B.test_pin_map_and_bundle_closed_types_and_limits (>64/mapwrongtype/key/value/unknownhash/bundleextra/type); I unknownhash | PASS |
| API-33-03 | B.test_receipt_strict_json_and_each_binding and receipt_size_and_decision_boundaries; I changedbytes/pin/unknownfields | PASS listedmissing/extra/duplicate/float/NaN/UTF8/decisionempty8192/8193/everybinding/sourcepin |
| API-33-04 | B nonpass transportassertnevercalled; I valid CIreference no token | PASS |
| API-33-05 | I strictIDs/bool/zero/21digits/frozenproof; B invalidsubject/kind | PASS |
| API-33-06 | I exactprojection/extraexternal; A sortedjobs; B100jobsreverse sorted independentexpected | PASS |
| API-33-07 | I/A mainpush exact; I ordinaryfeature proof | PASS |
| API-33-08 | B.test_collector_rechecks_exact_ci_digest_and_changed_job:initialverifiedjob1→job2reject→wrongsourcehashreject | PASS |
| API-33-09 | B host/repo/run/query/fragment/zero/payload; defaultHTTPS redirects | PASS |
| API-33-10 | B receipt1MiB−1/n/n+1,HTTPexact4MiB; I HTTP4MiB+1; B16/17requests; I sharedinjecteddeadline regression | PASS |
| API-33-11 | I receiptlookup afterunlink +unknownhash; provider cachednoIO; Observation frozen implementation reviewed | PASS B.test_collected_observations_are_immutable_and_lookup_never_performs_io (transportdisabled lookup/unknownhash/eachattribute mutation refused) |
| API-33-12 | I OSErrorsecret/redirecttoken; B timeout/payloadmarker; Q defaultCLI no provider | PASS |
| PROJECT-01 | I validnonmutating; P canonicalCLI0 sorteduniqueerrors | PASS |
| PROJECT-02 | I role/op/path/extrafield; P unknownroleop; B requiredfiles/duplicateops/wrongroleopmap/registrysymlink | PASS |
| PROJECT-03 | P operationorder/duplicateJSON; B schemaBool/float/version/NaN/>1MiB | PASS B.test_valid_registry_exact_one_mib_and_invalid_cli_canonical_exit_one n−1/n/n+1 |
| PROJECT-04 | I/P actualrecipe disconnected/comment/outtarget | PASS |
| PROJECT-05 | I/P include/continuation/MAKEoverride; B condition/eval/define | PASS |
| PROJECT-06 | P CLI valid0 and usage2; checker errorssorted; independent CLI1 invalidproject not explicitly executed | PASS B invalidproject actualsubprocessCLI1/canonicalstdout/nonmutating |
| PROJECT-07 | Fullmake71fd single discovery131; B actualsyntheticfailure propagation | PASS local; C2 repeatrequired |
| WF-01 | I runtrue; B commentrun | PASS |
| WF-02 | I jobif/stepcontinue; B jobneeds/defaults/shell | PASS |
| WF-03 | P ||true; B multiline/semicolon | PASS |
| WF-04 | I refmain; exactexpression in policy | PASS |
| WF-05 | I depth1; P false; B persistcredentials true | PASS B.test_remaining_workflow_depth_credentials_extra_jobs_and_step_count includesmissingdepth |
| WF-06 | I rootwrite; P additionaljobpinnedpositive but extra jobwrite not separatelyrun | PASS B additionaljobwrite rejected |
| WF-07 | I floatingcheckout; P additionaljobfloating | PASS |
| WF-08 | I missingtimeout; B wrongtimeout/runs-on/uv/steporder | PASS B extra/missingstep count rejected |
| WF-09 | I/P duplicateYAML; B malformed/unknownroot/triggers | PASS |
| WF-10 | P.test_additional_android_job_pinned positive | PASS |
| PHASE-01 | Q candidate formal vs externalverification and completecycle; parentcandidate scoped externalreport | PASS synthetic semantics; finalactualcandidateproof pendingC2 |
| PHASE-02 | Q forbiddenintegrate/missingproof; reports CI08wholepending notintegrated | PASS synthetic/manualscope |
| PHASE-03 | Q completecycle missing/main/merge binding failures; actual futurepostmergestatus cannotbeclaimed | PENDING actualpostmerge |
| PHASE-04 | Requires actualmerge/mainCI/issue/finalreport aftermerge | PENDING postmerge, notpremergeblocker |
| ACTUAL-01 | Earlierreal-ci-51767230431.json onlyadapterrealaccess; mustfetch/runproof newcompletedC2 subject | PENDING actualnewCI |

All identified script-only33 gaps above are now executed. B21 testmethods frozen; Ruffformat/Ruff/mypy strict PASS. Portable ROOT defaults to fileparent with optional SAMANTHA_QA_ROOT. No production/source/expectation changed by tester during131 run. Retain all causalRED before author fixes. Core31agent results and exactC2fullmake/completedCI/finalreview remain prerequisites; postmerge remains future.


Independent actual review artifact: spec_review subject0c827fc29f922294e81f2e2766681c15f4ca4db2, SHA256ed33720186e297af78c9a39e9be1bbe86bdf70f129b2a3094e2504245cd8aa1d matches explicittrustedpin and actualbytes. Actual task33 journal read authorized/revision3/lock_present=false. Artifact common.git/process-33-artifacts/tester-review-pin-and-journal-check.json. This confirms savedbytes/state, not revieweridentity.
