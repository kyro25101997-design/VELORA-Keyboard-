# VELORA Keyboard

An iOS-inspired Android Input Method Editor (IME), engineered in Kotlin for Myanmar Unicode, Pali, and English. VELORA Keyboard combines adaptive iOS-style themes with offline voice recognition, handwriting input, OTP assistance, and smart dictionary learning.

## Key Features

### 1. iOS-Inspired Design & Adaptive Themes

- **Four theme modes:** Automatic system Dark/Light switching, iOS Light, iOS Dark, and translucent Liquid Glass styling.
- **Custom vector iconography:** Monochrome, SF Symbols-inspired vector icons rendered on canvas across the keyboard and utility panels.
- **Key previews & long-press popups:** Floating iOS-style key previews, plus long-press popups for stacked Pali consonants (ပါဠိဆင့်) and additional characters.
- **Customizable key height:** Adjustable key-height scale (80%–140%), haptic feedback, and differentiated keypress sounds.

### 2. Myanmar Unicode & Smart Typing Engine

- **Myanmar consonant layout:** A deduplicated Myanmar Unicode consonant layout, covered by automated unit tests.
- **Myanmar vowel reordering:** The Myanmar composition engine reorders pre-base vowels (for example, typing ေ before က), medial combinations such as ကျေ and ကြေ, and tone/asat sequences.
- **Smart backspace:** Deletes stacked consonants, kinzi (င်္), and Unicode clusters while preserving syllable structure.
- **Spacebar trackpad & auto-repeat delete:** Slide left or right on the spacebar to move the cursor; hold Backspace for repeated deletion.

### 3. Smart Toolbar & Multi-Modal Panels

- **Hybrid candidate bar:** Shows quick utility tools such as Clipboard, Handwriting, Voice, and Theme when idle, and switches to word predictions while typing.
- **Self-learning dictionary:** Myanmar, Pali, and English lexicons, combined with frequency-based local dictionary learning.
- **Offline voice typing:** Integrates the Nara SAR ONNX speech-recognition model ([YeeNyunn/nara-sar](https://huggingface.co/YeeNyunn/nara-sar)) for offline Burmese/English speech-to-text. The model can be downloaded in the background, with HTTP range-resume support.
- **Handwriting recognition:** Burmese and English digital-ink recognition powered by Google ML Kit Digital Ink Recognition.
- **Emoji & clipboard history:** Categorized iOS-style emoji picker and persistent clipboard manager.

### 4. OTP Auto-Catcher

- Detects verification-code candidates from supported notification and clipboard sources using pattern filtering.
- Surfaces detected codes for convenient one-tap insertion from the candidate bar.
- Notification access and other required permissions must be enabled by the user in Android Settings. Availability depends on the source app's notification/privacy settings and Android restrictions; VELORA cannot read every message in every app.

## Project Structure

```text
VELORA-Keyboard-/
├── app/
│   └── src/
│       └── main/
│           ├── java/com/velora/keyboard/
│           │   ├── MainActivity.kt
│           │   ├── VeloraImeService.kt
│           │   ├── feedback/
│           │   └── ui/
│           ├── res/
│           └── AndroidManifest.xml
├── .github/
│   └── workflows/
└── README.md
```

## Installation & Setup (အသုံးပြုနည်း)

1. Open the repository's **Actions** tab.
2. Open the latest successful **VELORA Keyboard** workflow run and download the `VELORA-Keyboard-debug-apk` artifact.
3. Extract the ZIP archive and install `app-debug.apk` on your Android device.
4. Open **VELORA Keyboard** from the home screen and follow the setup steps:

   - **Step 1 — Enable VELORA Keyboard:** Tap **1. Enable VELORA Keyboard**, then enable it in Android system settings.
   - **Step 2 — Select Active Keyboard:** Tap **2. Select Active Keyboard**, then choose **VELORA Keyboard**.
   - **Step 3 — OTP Auto-Catcher (optional):** Follow the in-app **Step A** instructions to open App Info and allow restricted settings if Android requires it. Then use **Step B** to enable VELORA OTP Auto-Catcher under Notification Access.
   - **Step 4 — Offline Voice (optional):** Open the Nara SAR Burmese/English model setup, grant the requested microphone and storage access, and download the model. The app stores voice model files under `Download/VELORA/models/`.

> **Note:** Android permission screens and labels can differ by device manufacturer and Android version. Grant only the permissions needed for the features you choose to use.

## Build & CI

Every push to the `main` branch automatically starts the GitHub Actions workflow. The workflow runs:

- `gradle testDebugUnitTest` — unit tests for Myanmar consonant layout and Unicode composition.
- `gradle lintDebug` — Android lint checks.
- `gradle assembleDebug` — builds the installable debug APK.
- Uploads the APK as the `VELORA-Keyboard-debug-apk` workflow artifact when the build succeeds.

To build locally with the Gradle wrapper:

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

The generated debug APK is typically located at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Credits & Licenses

- **Nara SAR Speech Recognition:** [YeeNyunn/nara-sar](https://huggingface.co/YeeNyunn/nara-sar), licensed under Apache-2.0. The model is based on Meta's omniASR-CTC-300M.
- **Digital Ink Recognition:** [Google ML Kit Digital Ink Recognition](https://developers.google.com/ml-kit/vision/digital-ink-recognition).

Third-party models and libraries remain subject to their respective licenses and terms. Please review those terms before redistribution.


### English Dictionary

- The bundled English lexicon is based on the SCOWL size-60 word list distributed by [devoxel/octo_wordlist](https://github.com/devoxel/octo_wordlist), including common English spelling variants.
- Copyright 2000–2014 Kevin Atkinson. Permission is granted to use, copy, modify, distribute, and sell the word lists and derived output without fee, provided the copyright notice and permission notice are included in supporting documentation.
- The source package also includes the MIT-licensed packaging work by Aaron Delaney (2015).
- The dictionary is bundled for offline prefix suggestions. It is not a guarantee that every proper noun, technical term, inflection, or regional spelling in existence is included.

### Offline Myanmar, Pali & English–Pali Dictionaries

- **Myanmar lexicon:** Expanded offline word list merged from the eight parts of speech in myanmartools/myanmar-words (pinned source commit 1e76a0d548dfbfdb45bb1f91896dc68467bfe5e5). The bundled normalized list currently contains 26,178 unique Myanmar entries. The upstream dataset is MIT-licensed; its notice is included in app/src/main/assets/dict/MYANMAR-WORDS-LICENSE.txt.
- **Myanmar prediction:** Prefix lookup uses a sorted Unicode index. User-learned words and word-pair frequencies are stored locally and ranked ahead of general dictionary candidates.
- **Myanmar-script Pali lexicon:** Uses the bundled Pali terms and Pali phrase lists, with a separate prefix index so Pali candidates can be suggested while typing Myanmar-script Pali.
- **Pali phrase prediction:** Predicts the next Pali token from bundled canonical phrases and local user-learned word pairs.
- **English–Pali glossary:** The bundled english_pali.tsv contains 117 curated English-to-Myanmar-script Pali equivalents. Typing a matching English prefix can offer the Pali equivalent as a selectable candidate.
- **Spelling assistance:** English, Myanmar, and Pali indexes provide conservative one-edit correction candidates when a prefix has no normal match. Suggestions never silently alter typed text; the user must select a correction.
- Large dictionaries are initialized lazily, and prefix lookup runs in the background suggestion worker to avoid adding work to the per-keypress commit path.

**Coverage note:** These are offline lexicons and prediction resources, not a claim that every Myanmar or Pali word, inflection, proper noun, or English–Pali translation in existence is included. The English–Pali glossary and Myanmar-script Pali terms are curated starter datasets and can be expanded with additional redistributable sources.

