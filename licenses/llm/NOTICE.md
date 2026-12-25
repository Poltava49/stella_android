# Local LLM third-party notices

Runtime: llama.cpp, MIT, commit
`6db905fd7330a1684474c418282effaf8f418a6a`.
License: `llama_license.txt`.
Source archive: <https://codeload.github.com/ggml-org/llama.cpp/tar.gz/6db905fd7330a1684474c418282effaf8f418a6a>.
SHA-256: `35a48bd37d0612954c71e2dec295b902eb9b56d5d8424df8aa2607323501aa16`.
Only CPU code is enabled. GPU, network, KleidiAI, OpenMP, tools and examples are disabled.

User model: Qwen3-1.7B Q4_K_M, Apache-2.0.
License: `qwen_license.txt`, copied from the original Qwen model revision
`70d244cc86ccca08cf5af4e1e306ecf908b1ad5e`:
<https://huggingface.co/Qwen/Qwen3-1.7B/blob/70d244cc86ccca08cf5af4e1e306ecf908b1ad5e/LICENSE>.
GGUF revision: `daeb8e2d528a760970442092f6bf1e55c3b659eb`.
SHA-256: `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`.
The model is not bundled in the product. Users import the verified public file.

Test fixture only: stories260K.gguf from ggml-org/models revision
`499bc8821c6b12b4e53c5bffcb21ec206f212d81`.
SHA-256: `270cba1bd5109f42d03350f60406024560464db173c0e387d91f0426d3bd256d`.
The upstream karpathy/tinyllamas model card declares MIT:
<https://huggingface.co/karpathy/tinyllamas/blob/0bd21da7698eaf29a0d7de3992de8a46ef624add/README.md>.
License: `fixture_license.txt`, from the training/runtime project llama2.c:
<https://github.com/karpathy/llama2.c/blob/350e04fe35433e6d2941dce5a1f53308f87058eb/LICENSE>.
This synthetic small model is used only by instrumentation tests. It is not a user model.
