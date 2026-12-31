# Attribution: three Russian FLEURS speech fixtures

These three public read-speech recordings are from **Google FLEURS**,
Alexis Conneau et al. (2022), *FLEURS: Few-shot Learning Evaluation of Universal
Representations of Speech* ([paper](https://arxiv.org/abs/2205.12446)).
They are distributed under [Creative Commons Attribution 4.0 International
(CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/).
No endorsement by the original authors or mirror is implied.

Original dataset: [google/fleurs, immutable revision
70bb2e84b976b7e960aa89f1c648e09c59f894dd](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd).
[Original license declaration](https://huggingface.co/datasets/google/fleurs/raw/70bb2e84b976b7e960aa89f1c648e09c59f894dd/README.md).

PCM16 mirror: [istupakov/onnx-asr-benchmarks, immutable revision
c55056fcda6be97a423335f084203aedd8915a6c](https://huggingface.co/datasets/istupakov/onnx-asr-benchmarks/tree/c55056fcda6be97a423335f084203aedd8915a6c).
[Mirror description and license](https://huggingface.co/datasets/istupakov/onnx-asr-benchmarks/raw/c55056fcda6be97a423335f084203aedd8915a6c/README.md).
[Human-reference manifest](https://huggingface.co/datasets/istupakov/onnx-asr-benchmarks/blob/c55056fcda6be97a423335f084203aedd8915a6c/datasets/fleurs/ru/manifest.jsonl).
[Source archive](https://huggingface.co/datasets/istupakov/onnx-asr-benchmarks/resolve/c55056fcda6be97a423335f084203aedd8915a6c/datasets/fleurs/ru/audio.zip).

The mirror scales, rounds and clips the original 16 kHz mono float WAV to
signed PCM16. It preserves length and sample rate and applies no gain
normalization. These mirrored WAV bytes are copied unchanged here: no local
transcoding, trimming, resampling or text changes. References remain the
original human references as preserved by the pinned mirror manifest.

| Recording ID | WAV bytes | SHA-256 |
| --- | ---: | --- |
| 2748271454336404184 | 253484 | 5ebf38df8fbe318e63a2aec0c0444aaadf55752ccd342310a8ac000e2fe7475c |
| 14610734559188726108 | 234284 | c9088ff53e36246953f333decf954a30ce334916045ad7e1c7301decb71463a0 |
| 17803055845019276075 | 272684 | ceff1a32e15dbacb3070554870438ccce5e075f88737cc5f1398762f7b95a280 |

Only these three licensed public fixtures are included in androidTest assets.
They are not user recordings and must not be included in the main/release APK.
