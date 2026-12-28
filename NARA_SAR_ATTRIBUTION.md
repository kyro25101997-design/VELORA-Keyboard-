# Nara SAR third-party notices

VELORA Keyboard integrates the Nara SAR Burmese/English speech-recognition model.

- Upstream project: https://huggingface.co/YeeNyunn/nara-sar
- Upstream author: Nara contributors
- Upstream copyright: Copyright 2026 Nara contributors
- License: Apache License 2.0. The unmodified upstream LICENSE and NOTICE files are downloaded from the official model repository to the model directory on first setup and SHA-256 verified before use.
- Upstream acoustic base: Meta omniASR-CTC-300M, Copyright 2025 Meta Platforms, Inc. and affiliates. See the upstream NOTICE and Meta license supplied with the upstream release.
- The VELORA Kotlin decoder is a port/adaptation of the upstream sar_decoder.py and sar_syllables.py. It is modified and is not the original Python implementation.
- Model assets are fetched directly from the official Hugging Face repository at runtime. Large binary model assets are intentionally not committed to this GitHub repository.

The Nara SAR model is provided under the Apache License, Version 2.0. A copy of the license and upstream NOTICE are retained beside the downloaded model. The ONNX Runtime Android dependency is distributed by Microsoft under its MIT license; see https://github.com/microsoft/onnxruntime.

VELORA Keyboard is an independent integration and is not an official Nara product. “Nara SAR” is used only to identify the upstream model.

Changes made in VELORA:
- Ported the final CTC beam decoder and Burmese syllable constraints to Kotlin.
- Added app-scoped model downloads and SHA-256 checks for the acoustic ONNX, language model, configuration, LICENSE and NOTICE.
- Added Android AudioRecord capture, chunking and normalization.

No upstream model weights or language-model binary files are stored in this GitHub repository.
