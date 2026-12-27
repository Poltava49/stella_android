# Публичная граница Vosk — #59, спецификация 4.0

## Назначение и версии

База `619f0d462cd4cc0de98621d03ac9b6f354b2ef49`, [#59](https://github.com/Poltava49/stella_android/issues/59). Writer: `asr_repeatability_spec`; архитектор/интегратор: основной агент; tester/reviewer отдельные. AGENTS/role instructions прочитаны. Автор не принимает себя. Проект до независимого принятия точных commits/SHA-256 обоих документов внешним решением. [План v4](public-boundary-test-plan-v4.md), [шаблон](../../spec-template.md).

Входы: `/tmp/samantha59-v4-boundary-research.json` SHA `881d49db4f9ecede152d4bf15058f22e28a49c44935b9668a66f1ddb27392e2c`; `/tmp/samantha59-v4-boundary-test-design.json` SHA `d3e97f43042043caf5f19b4b49986ffb529ded6818e20b64f86e2c3bc8423819`. Root-контракт ниже заменяет research stock/4-pair предложение.

## Цель и границы

Test-only public API mirror production loop наблюдает публичную границу расхождения. Это не исполнение original private decode и не внутренняя причина. Production/original exact first==second oracle/пины/старые RED и результаты v1–v3 неизменны. Нет product fix/PASS/merge/закрытия #59. Аппаратные проверки отложены.

Только DERIVED dither0: максимум 8 пар / 16 последовательных fresh Model+Recognizer; stop после первой завершённой EXACT assembled unequal пары. Все 8 равны — INCONCLUSIVE. RawJSON-only difference при assembled equality не останавливает опыт. Hash-only equality запрещено.

## Входы и цикл

- Runtime `com.alphacephei:vosk-android:0.3.75@aar`; AAR SHA `ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad`; native SHA `139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f`; SDK33/onlyx86_64, CI resources прежние.
- Archive SHA `961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4`; source conf SHA `1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4`; derived conf SHA `0fae68884a6bd62a86d0be65a7fd6e266de9262ea2ffb395e8a4561d8bf33ec0`. Только owned public copy:14hashes, остальные13files/weights/licenses неизменны; no cachepatch.
- WAV SHA `d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8`; PCM226560bytes mono16kHz/16bit. Проверить WAV hash/format/size до decode, pcmSha вычислить из exact PCM до wipe.
- Sample16000f, chunk3200:70полных+2560=71 accept. Index0..70, offset=chunk*3200, count=min(3200,226560-offset), consumed=offset+count. Final marker chunk71/consumed226560.
- Exact copy/count, acceptWaveForm один раз/chunk; result getter iff accept=true, один раз; finalResult ровно один раз после loop/cancel. No partialResult/reset/options/grammar/getterextras/rawJNA/offsets/modelmemory. Штатный loglevel(-1) сохранить.
- Capture existing returned String once; parse тот же snapshot JSONObject text:String. Реальный TranscriptAssembler appendFinal/finish в production порядке, finish один раз. Text hash до trim; trim только внутри assembler. MemoryResourceProbe.asrBegin доModel и asrClosed после успешного Model.use как в production.
- Сохранить production cancel checks: доModel, послеModel/передRecognizer, передchunk, передfinal, послеfinish. Owner-thread Recognizer close передModel; wholePCM/chunk wipe finally на всех путях; close до owned-copy cleanup. Это не приёмка production recognize privacy/ownership.

Bounded trace вRAM; hash/emit после close каждого pass где возможно. Allocation/timing observer effect явный: нет заявления traced/untraced эквивалентности.

## Закрытая схема

Каждая строка: `SAMANTHA_PUBLIC_BOUNDARY ` + одинJSON. Поля строго следующие:

```text
header{kind,runtime,aarSha,nativeSha,modelArchiveSha,sourceConfigSha,derivedConfigSha,fixtureSha,pcmSha,sdk,abis,chunkBytes,maxPairs,maxDecodes,timeoutMs,maxRecords,maxBytes,jsonLimit,textLimit}
accept{kind,pair,side,chunk,offset,count,accepted}
result/final{kind,pair,side,chunk,consumed,raw,rawSha,text,textSha}
assembled{kind,pair,side,text,sha}
pair{kind,pair,equal,firstObservable,firstText}
error{kind,stage,category}
summary{kind,status,pairsCompleted,decodesCompleted,limits}
cleanup{kind,pcmWiped,chunkWiped,ownedDirsRemoved}
```

Strings exact; SHA256 UTF8/64lowerhex; integer numeric fields бездробей; flags boolean; side first/second; pair1..8; abis=["x86_64"]. kind соответствует record. Header constants:3200/8/16/300000/2400/8388608/1024/1024 в порядке chunkBytes…textLimit. limits — точная строка "Public API only; observer effect; cause UNKNOWN". Не добавлять поля/kinds.

firstObservable/firstText: null либо {phase,chunk,consumed}; observable phase accept/result/final, text phase result/final. Accept consumed=offset+count. Compare aligned chunk/offset, НЕzip eventlists. firstObservable chronological perchunk: bool и alignedrawJSON; не global accept-priority над более ранним result. firstText независимо — только aligned returns. Отсутствующий return при branch mismatch не matched text difference.

Validate71 accepts/order/offsets, result iff true samechunk, finalonce после71, assembledonce. Recompute hashes/text изraw; replay captured texts отдельным НОВЫМ реальным TranscriptAssembler безnativecalls; не вызыватьfinish дополнительно на активномassembler. Replay EXACT сравнить сcapturedassembled. Identicalfragments+differentassembled, mismatchreplay/forgedhash/JSONinvalid/nonString/missing/duplicate/reorder/wrongoffset =>INVALID.

Каждый raw/text/assembled ≤1024UTF8bytes; line включаяprefix<3500UTF8bytes; total≤2400records/8MiB, включаяreserve4records/16384bytes дляerror+summary+cleanup. УчитыватьJSONescaping играницы послеencoding. Exceed=>INVALID/stop, nevertruncate/equality. Толькоpublicfixturetext, no addresses/maps/privateaudio.

Stage whitelist: gates/assets/model/recognizer/accept/result/final/assemble/trace/compare/emit/cleanup. Category whitelist specific-before-parent: UnsatisfiedLinkError/ExceptionInInitializerError/NumberFormatException/SecurityException/CancellationException/TranscriptLimitException/IllegalStateException/IllegalArgumentException/IOException/JSONException/Other. Безrawexception/cause/messages. Firsterror сохраняется; cleanupfailure неPASS.

Status DIVERGENCE_OBSERVED iff completedassembledunequalpair сconsistenttrace;8equal=>INCONCLUSIVE. Error/cancel/timeout/hash/schema/lifecycle/bounds/cleanupfailure=>INVALID. Counters толькоcompleteddecode/pair, partialtrace сохраняется. Stopunequal/INVALID/budget; no retries/adaptive extension.

## Критерии приёмки

| AC | Контракт и проверка | Доказательство |
| --- | --- | --- |
| AC-01 | Pins/derived-only/publicloop безextraAPI. | Independent source dataflow review chunk/cancel/JSONObject/realassembler/MemoryResourceProbe/close; fakeAPI71callspy; no privateexecutionclaim. |
| AC-02 | Closedtrace/bounds/privacy/lifecycle. | Synthetic schema/UTF8/escaping/record+byte reserve/overlimit, wipe/close/cleanup/error/cancel spies; no truncation. |
| AC-03 | Offsetcomparator/independentboundaries/replay. | Boolbranchshift, rawonlycontinue, matchedtextdiff, schedule/JSON/hash/offsetinvalid, realassembler empty/trim/innerwhitespace/limits; inconsistentreplayINVALID. |
| AC-04 | Compile/preflight затем ONE NEW changedSHArun≤8pairs16decodes300000ms. | Stop pair1/pair8/all8equal/invalid, fakeAPInoextras, rootcompile, tester/reviewerpreflight; exact run/attempt/resources; class com.samantha.assistant.VoskPublicBoundaryProbeTest, artifact samantha-public-boundary-v4; no old CI retry. |
| AC-05 | Independentraw outcome/limits. | Tester/reviewer recompute hashes/exactcomparisons/replay/counters/stop/rawXML/ZIP наexactSHA; DIVERGENCE_OBSERVED/INCONCLUSIVE/INVALID,59BLOCKED,nointernalcause/fix/merge. |

## Независимая проверка и откат

Tester согласует5AC, reviewer принимает exactdocbytes доdependentcode. Existing tools.process/роли. Это новыйobserver: не выдумыватьRED изотсутствиякласса; originalASRfailure/v3RED исторически сохранены. Изменениеscope/caps/schema требует повторногопринятия; непроверенныйAC открыт.

Риски: observereffect, publicboundary неinternalcause,8пар могутневоспроизвести. Одинновыйrun послеcompile/preflight, безblindretries. Откат: прекратитьtemporarydiagnostics, close/wipe/ownedcopycleanup; productionнеизменён. Безreset/forcepush/удаленияevidence; unknownexternalwrite сначалаreadonlyсверка.
