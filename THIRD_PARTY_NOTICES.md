# Third-party notices

## Manga translation editor

The code under `app/src/main/kotlin/org/koitharu/kotatsu/mtl` is a port of
[Lemon MTL for Android](https://github.com/finnuen/LemonMTL), Copyright 2026 finnuen,
licensed under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
Lemon MTL is a fork of [Koharu](https://github.com/mayocream/koharu). The packages were
renamed, the self-updater and the Koharu layout model were removed,
and a detector for the Apache-2.0 comic text and bubble model was added. The Apache-2.0 files keep their notices and combine with this project's GPL-3.0.

## Models

No model ships in the APK. Each one downloads the first time a run needs it and is checked
against the SHA-256 in `app/src/main/assets/models_remote.json`. Only models with a permissive
licence (or GPL-3.0, which matches this project) are offered, apart from the optional CharSpot reader,
whose licence does not allow commercial use.

| Model | Source | Licence |
|---|---|---|
| AnimeText YOLO12 n, s, m, l, x | `deepghs/AnimeText_yolo` | GPL-3.0 |
| Comic text and bubble detector, int8 ONNX | `ogkalu/comic-text-and-bubble-detector`; int8 export by `Sundowner123` | Apache-2.0 |
| Speech bubble YOLO11n | `huyvux3005/manga109-segmentation-bubble`; ONNX export by `NeuronCState` | Apache-2.0 |
| Comic text mask, 384 px | `TareHimself/comic-text-mask` | MIT |
| PaddleOCR PP-OCRv6 small and medium | `PaddlePaddle/PP-OCRv6` | Apache-2.0 |
| Hayai OCR v2.7 Supernova | `JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx` | Apache-2.0 |
| Manga OCR CharSpot nano | `muscgab/manga-ocr-charspot-nano` | CC BY-NC-SA 4.0 |
| LaMa Manga, 512 px int8 | `mayocream/lama-manga` weights; ONNX export from `g-ronimo/lama` | MIT weights, Apache-2.0 export |
| Hayai Inpaint Nano, 512 px | `JustANormalTinkerer/hayai-inpaint-nano` | Apache-2.0 |

The files are fetched from the mirror Lemon MTL publishes (`finnuen/lemon-mtl-models` on
Hugging Face). Models in that mirror under AGPL terms (Koharu Layout) are not used.

## Runtime

Google ML Kit (Translate and Language ID) is a proprietary SDK under Google's ML Kit terms. It is
used only when the on-device provider is chosen; its language models download from Google's servers
on first use.

ONNX Runtime (Microsoft) is MIT licensed.

The Discord Social SDK (Rich Presence) is a proprietary SDK under Discord's developer terms. It is not part of this
repository: the build downloads it from a private location, and a local build needs the AAR from the Discord
Developer Portal in `app/libs/discord_partner_sdk.aar`.
