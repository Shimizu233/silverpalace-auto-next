# Third-Party Notices

Original code written for **silverpalace-auto-next** is distributed under the **MIT + NO CLAUDE License (MITNC-1.0)** (`LicenseRef-MITNC-1.0`, see [LICENSE](LICENSE)). Note that MITNC-1.0 is a **source-available** license and is not an OSI-approved open-source license.

Third-party source code, model weights, dictionaries, and build dependencies included in or referenced by this repository remain under their own respective licenses as listed below.

---

## 1. Upstream Algorithms & Reference Data (MIT)

### Gloaming02/silverpalace-auto
- **Repository**: https://github.com/Gloaming02/silverpalace-auto
- **Copyright**: Copyright (c) 2026 Gloaming02
- **License**: MIT License
- **Scope**: Ported Scarlet Gambit (`红藤秘弈`) game rules, hand evaluation, `E_s` rollout/shop strategy, campaign/pilot state machines, card-tray recognition algorithm, and `ref_desc.json` (`:core`, `:vision-core`).

### CikeSeven/phase
- **Repository**: https://github.com/CikeSeven/phase
- **Copyright**: Copyright (c) 2026 CikeSeven
- **License**: MIT License
- **Scope**: Design inspiration for Android `AccessibilityService` gesture/screenshot handling, floating emergency-stop pill overlay, and Shizuku `UserService` binding (`:driver`).

> Keep-alive helpers (`AccessibilityAutoHealer.kt`, `ThermalThrottleGuard.kt`, `DeviceSettingsNavigator.kt`) are clean-room implementations written solely against public Android SDK APIs; no AGPL-3.0 code is included in this repository.

#### MIT License Text (applies to the MIT works above)

```text
Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 2. Bundled Models & Dictionaries (Apache-2.0)

### PaddleOCR / PP-OCRv6 Small ONNX Models
- **Location**: `app/src/main/assets/models/ppocrv6/` (`det.onnx`, `rec.onnx`, `ppocrv6_dict.txt`)
- **Upstream**: https://github.com/PaddlePaddle/PaddleOCR (ONNX export / preprocessing matching `onnxocr-ppocrv6`)
- **License**: Apache License 2.0 (http://www.apache.org/licenses/LICENSE-2.0)
- **Notice**: Model weights and character dictionary remain licensed under Apache-2.0 and are NOT relicensed under MITNC-1.0.

### OpenCC (`TSCharacters.txt`)
- **Location**: `core/src/main/resources/silverpalace/t2s_chars.txt`
- **Upstream**: https://github.com/BYVoid/OpenCC
- **Copyright**: Copyright (c) Carbo Kuo and OpenCC contributors
- **License**: Apache License 2.0 (http://www.apache.org/licenses/LICENSE-2.0)
- **Notice**: Used solely for Traditional-Chinese to Simplified-Chinese OCR text normalization. Remains licensed under Apache-2.0 and is NOT relicensed under MITNC-1.0.

---

## 3. External Maven / Gradle Dependencies (not vendored)

| Dependency | License | Purpose |
|---|---|---|
| Kotlin stdlib / kotlinx-coroutines / kotlinx-serialization | Apache-2.0 | Language & runtime |
| AndroidX / Jetpack Compose / Material 3 | Apache-2.0 | Android UI & lifecycle |
| `dev.rikka.shizuku:api` & `provider` (`13.1.5`) | Apache-2.0 | Optional Shizuku/Sui input channel |
| `com.microsoft.onnxruntime:onnxruntime-android` (`1.27.0`) | MIT | On-device ONNX inference |
| JUnit Jupiter (`5.12.2`, test only) | EPL-2.0 | Unit testing |
