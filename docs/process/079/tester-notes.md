# Передача тестировщика #79 — draft5.1

Роль asr_process_v5_test_planner, отдельный от writer/developers/reviewer.
База34d4f6ee94234b6cdea6e8954c72d86a210dd694. Только plan/notes, без code/runtime.
Exact S79v5.1 writer commit09c4f204dbdb7725d2bfa035e428ac70873aaabe;
spec SHA f77055fc8535ba8f1de37bc05e9ae72719b83f836388604732c4ce063776d0b5;
notes SHA cc24a1f5579339d6cee9373182d364ad3165da09d12ae3e1f1f70a71f4b4414c.
Fast checks.py и git diff --check PASS; native/build/CI не запускались. AC-79-01…07 OPEN/NOT_EXECUTED.
ГруппыG01…G12 ограничены связанными проверками без cross-product.
Actual ownedPCMzero/normalreturn, source-only chunk/close и original Binderdeath разделены.
Writer/reviewer согласованы actual SamanthaApplication, classification priority (любая разница fresh firsts P1/Q1/R1 refutes reset sufficiency),
no extra native getter, safe whole log-line cap и EXIT→ACK→unbind→onUnbind self-kill.
Dependent code не разрешён до exact independent precode.
AC ids и command freeze согласованы с S79; stage caps проверяются source/pures, actual
elapsedRealtime duration отдельным uncapped summary.elapsedMs, не выводится из cap.
