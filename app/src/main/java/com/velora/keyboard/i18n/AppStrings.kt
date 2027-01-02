package com.velora.keyboard.i18n

import android.content.Context
import java.util.Locale
import com.velora.keyboard.prefs.KeyboardPrefs

enum class UiLang(val code: String, val label: String) {
    AUTO("auto", "Auto (System)"),
    MYANMAR("my", "မြန်မာ"),
    ENGLISH("en", "English");

    fun next(): UiLang = entries[(ordinal + 1) % entries.size]
}

object AppStrings {
    fun isMyanmarUi(context: Context): Boolean = when (KeyboardPrefs.getUiLang(context)) {
        UiLang.MYANMAR -> true
        UiLang.ENGLISH -> false
        UiLang.AUTO -> Locale.getDefault().language.equals("my", ignoreCase = true)
    }

    fun appSubtitle(context: Context) = if (isMyanmarUi(context)) "မြန်မာနှင့် အင်္ဂလိပ်စာအတွက် iOS ပုံစံ ကီးဘုတ်" else "iOS-style Myanmar & English Keyboard"
    fun secSetup(context: Context) = if (isMyanmarUi(context)) "စတင်အသုံးပြုရန်" else "Setup"
    fun btnEnableIme(context: Context) = if (isMyanmarUi(context)) "၁။ VELORA Keyboard ကို ဖွင့်ရန်" else "1. Enable VELORA Keyboard"
    fun btnSelectIme(context: Context) = if (isMyanmarUi(context)) "၂။ Keyboard ကို ရွေးချယ်ရန်" else "2. Select Input Method"
    fun badgeEnabled(context: Context) = if (isMyanmarUi(context)) "✓ Keyboard ဖွင့်ထားသည်" else "✓ Keyboard Enabled"
    fun badgeActive(context: Context) = if (isMyanmarUi(context)) "✓ လက်ရှိအသုံးပြုနေသည်" else "✓ Active"
    fun secAppearance(context: Context) = if (isMyanmarUi(context)) "အသွင်အပြင်နှင့် အသုံးပြုမှု" else "Appearance & Preferences"
    fun lblUiLanguage(context: Context) = if (isMyanmarUi(context)) "အက်ပ်ဘာသာစကား" else "App Language"
    fun lblTheme(context: Context) = if (isMyanmarUi(context)) "အပြင်အဆင်" else "Theme"
    fun lblKeyHeight(context: Context) = if (isMyanmarUi(context)) "ခလုတ်အမြင့်" else "Key Height"
    fun lblHaptic(context: Context) = if (isMyanmarUi(context)) "ခလုတ်နှိပ်ချိန် တုန်ခါမှု" else "Haptic Feedback"
    fun lblSound(context: Context) = if (isMyanmarUi(context)) "ခလုတ်နှိပ်သံ" else "Key Sound"
    fun lblHints(context: Context) = if (isMyanmarUi(context)) "ခလုတ်အရိပ်အမြွက်များ ပြရန်" else "Show Key Hints"
    fun hintTestBox(context: Context) = if (isMyanmarUi(context)) "ဒီနေရာကို နှိပ်ပြီး စမ်းရိုက်ကြည့်ပါ..." else "Tap here and try typing..."

    fun voiceIdle(context: Context) = if (isMyanmarUi(context)) "အသံဖြင့် စာရိုက်ရန် မိုက်ခလုတ်ကို နှိပ်ပါ" else "Tap the microphone to start voice typing"
    fun voiceListening(context: Context) = if (isMyanmarUi(context)) "နားထောင်နေသည်..." else "Listening..."
    fun voiceTranscribing(context: Context) = if (isMyanmarUi(context)) "စာသားပြောင်းနေသည်..." else "Transcribing..."
    fun voiceNoPermission(context: Context) = if (isMyanmarUi(context)) "မိုက်ခွင့်ပြုချက် လိုအပ်သည်" else "Microphone permission required"
    fun voiceNoModel(context: Context) = if (isMyanmarUi(context)) "အသံမော်ဒယ် မရှိသေးပါ" else "Voice model is not installed"

    fun hwChecking(context: Context) = if (isMyanmarUi(context)) "စစ်ဆေးနေသည်..." else "Checking..."
    fun hwDownloading(context: Context) = if (isMyanmarUi(context)) "ဒေါင်းလုဒ်လုပ်နေသည်..." else "Downloading..."
    fun hwNoInternet(context: Context) = if (isMyanmarUi(context)) "အင်တာနက် ချိတ်ဆက်မှု မရှိပါ" else "No internet connection"
    fun hwReadyMy(context: Context) = if (isMyanmarUi(context)) "မြန်မာ လက်ရေးစနစ် အသင့်ဖြစ်ပါပြီ" else "Myanmar handwriting is ready"
    fun hwReadyEn(context: Context) = if (isMyanmarUi(context)) "English လက်ရေးစနစ် အသင့်ဖြစ်ပါပြီ" else "English handwriting is ready"
    fun hwRetry(context: Context) = if (isMyanmarUi(context)) "ထပ်ကြိုးစားရန်" else "Retry"

    fun clipTitle(context: Context) = if (isMyanmarUi(context)) "ကူးယူထားသော စာသားများ" else "Clipboard"
    fun clipClearAll(context: Context) = if (isMyanmarUi(context)) "အားလုံးရှင်းရန်" else "Clear All"
    fun clipEmpty(context: Context) = if (isMyanmarUi(context)) "ကူးယူထားသော စာသား မရှိသေးပါ" else "Clipboard is empty"

    fun text(context: Context, key: String): String {
        val my = isMyanmarUi(context)
        return when (key) {
            "quick_control" -> if (my) "အမြန်ထိန်းချုပ်ရန်" else "QUICK CONTROL"
            "voice_hint" -> if (my) "Nara SAR အော့ဖ်လိုင်းအသံစနစ် · မော်ဒယ်ဒေါင်းလုဒ်နှင့် အခြေအနေ" else "Offline Nara SAR · Model download and status"
            "live_test" -> if (my) "စာရိုက်စမ်းသပ်ရန်" else "LIVE TEST INPUT"
            "footer" -> if (my) "VELORA Keyboard · မြန်မာနှင့် အင်္ဂလိပ်အတွက်" else "VELORA Keyboard · Built for Myanmar & English"
            "open_picker" -> if (my) "ကီးဘုတ်ရွေးချယ်ရန် ဖွင့်ပါ" else "Open keyboard picker"
            "switch_language" -> if (my) "အက်ပ်ဘာသာစကား ပြောင်းရန်" else "Switch app language"
            "card_ENABLE" -> if (my) "ကီးဘုတ်ဖွင့်ရန်" else "ENABLE"
            "card_SELECT" -> if (my) "ကီးဘုတ်ရွေးရန်" else "SELECT"
            "card_THEME" -> if (my) "အပြင်အဆင်" else "THEME"
            "card_LANGUAGE" -> if (my) "ဘာသာစကား" else "LANGUAGE"
            "card_OPTIONS" -> if (my) "ရွေးချယ်စရာများ" else "OPTIONS"
            "card_VOICE MODEL" -> if (my) "အသံမော်ဒယ်" else "VOICE MODEL"
            "card_USER GUIDE" -> if (my) "အသုံးပြုနည်း" else "USER GUIDE"
            "card_CUSTOM WORDS" -> if (my) "ကိုယ်ပိုင်စကားလုံး" else "CUSTOM WORDS"
            "card_APP INFO" -> if (my) "အက်ပ်အချက်အလက်" else "APP INFO"
            "custom_words_title" -> if (my) "ကိုယ်ပိုင်စကားလုံးများ" else "Custom Words & Shortcuts"
            "custom_words_language_label" -> if (my) "ဘာသာစကား" else "Language"
            "custom_words_language_my" -> if (my) "မြန်မာ" else "Myanmar"
            "custom_words_language_pali" -> if (my) "ပါဠိ" else "Pali"
            "custom_words_language_en" -> if (my) "အင်္ဂလိပ်" else "English"
            "custom_words_type_label" -> if (my) "အမျိုးအစား" else "Entry type"
            "custom_words_direct" -> if (my) "ကိုယ်ပိုင်စကားလုံး" else "Custom word"
            "custom_words_shortcut" -> if (my) "စာသားအတိုကောက်" else "Text shortcut"
            "custom_words_key_label" -> if (my) "စကားလုံး / အတိုကောက်" else "Word / Shortcut"
            "custom_words_word_hint" -> if (my) "ကိုယ်ပိုင်စကားလုံး ရိုက်ထည့်ပါ" else "Enter a custom word"
            "custom_words_shortcut_hint" -> if (my) "အတိုကောက် ရိုက်ထည့်ပါ (ဥပမာ gm)" else "Enter a shortcut (e.g. gm)"
            "custom_words_phrase_label" -> if (my) "အစားထိုးစာသား" else "Expanded phrase"
            "custom_words_phrase_hint" -> if (my) "အစားထိုးပေါ်လာစေလိုသော စာသား" else "Text to insert for this shortcut"
            "custom_words_add" -> if (my) "ထည့်ရန်" else "ADD"
            "custom_words_import" -> if (my) "JSON ပြန်သွင်းရန်" else "IMPORT JSON"
            "custom_words_export" -> if (my) "JSON ထုတ်ရန်" else "EXPORT JSON"
            "custom_words_delete" -> if (my) "ဖျက်ရန်" else "DELETE"
            "custom_words_empty" -> if (my) "ကိုယ်ပိုင်စကားလုံး မထည့်ရသေးပါ။" else "No custom words yet."
            "custom_words_added" -> if (my) "သိမ်းဆည်းပြီးပါပြီ။" else "Custom entry saved."
            "custom_words_exported" -> if (my) "JSON ကို Clipboard ထဲ ကူးယူပြီးပါပြီ။" else "Custom words JSON copied to clipboard."
            "custom_words_imported" -> if (my) "%COUNT% ခု ပြန်သွင်းပြီးပါပြီ။" else "Imported %COUNT% entries."
            "custom_words_clipboard_empty" -> if (my) "Clipboard ထဲတွင် JSON မရှိပါ။" else "No JSON found in clipboard."
            "custom_words_invalid" -> if (my) "စာသား သို့မဟုတ် JSON ပုံစံ မမှန်ပါ။" else "Invalid word or JSON data."
            "enabled" -> if (my) "ဖွင့်ထားသည် ✓" else "ENABLED ✓"
            "not_enabled" -> if (my) "မဖွင့်ရသေးပါ" else "NOT ENABLED"
            "active" -> if (my) "အသုံးပြုနေသည် ✓" else "ACTIVE ✓"
            "not_active" -> if (my) "အသုံးမပြုသေးပါ" else "NOT ACTIVE"
            "home_not_enabled" -> if (my) "⚠ ကီးဘုတ်ကို ဖွင့်မထားသေးပါ · ဖွင့်ရန် နှိပ်ပါ" else "⚠ Keyboard is not enabled · Tap to open Input Method Settings"
            "home_selected" -> if (my) "● VELORA ကို လက်ရှိအသုံးပြုနေသည် · အသင့်ဖြစ်ပါပြီ" else "● Your phone is using VELORA UNICODE · Ready"
            "home_enabled" -> if (my) "✓ VELORA ဖွင့်ထားပါပြီ · လက်ရှိကီးဘုတ်အဖြစ် ရွေးပါ" else "✓ VELORA is enabled · Select it as your active keyboard"
            "otp_enabled" -> if (my) "✓ OTP အလိုအလျောက်ဖမ်းယူခွင့် ပြုထားသည်" else "✓ OTP Auto-Catcher access enabled"
            "otp_enable" -> if (my) "＋ OTP အလိုအလျောက်ဖမ်းယူရန် အသိပေးချက်ခွင့်ပြုပါ" else "＋ Enable OTP Auto-Catcher notification access"
            "theme_title" -> if (my) "ကီးဘုတ်အပြင်အဆင် ရွေးချယ်ရန်" else "Choose Keyboard Theme"
            "language_title" -> if (my) "အက်ပ်ဘာသာစကား" else "App Language"
            "cancel" -> if (my) "မလုပ်တော့ပါ" else "CANCEL"
            "done" -> if (my) "ပြီးပါပြီ" else "DONE"
            "key_height" -> if (my) "ခလုတ်အမြင့်" else "Key height"
            "haptic" -> if (my) "ခလုတ်နှိပ်ချိန် တုန်ခါမှု" else "Haptic feedback"
            "sound" -> if (my) "ခလုတ်နှိပ်သံ" else "iOS touch sound"
            "hints" -> if (my) "ခလုတ်အရိပ်အမြွက် ပြရန်" else "Show key hints"
            "options_title" -> if (my) "ကီးဘုတ်ရွေးချယ်စရာများ" else "Keyboard Options"
            "guide_title" -> if (my) "VELORA အသုံးပြုနည်း" else "VELORA User Guide"
            "guide_ok" -> if (my) "နားလည်ပါပြီ" else "OK"
            "copy_all" -> if (my) "အားလုံးကူးယူရန်" else "COPY ALL"
            "clear" -> if (my) "ရှင်းလင်းရန်" else "CLEAR"
            "close" -> if (my) "ပိတ်ရန်" else "CLOSE"
            "space" -> if (my) "နေရာလွတ်" else "space"
            "handwriting_clear" -> if (my) "ရှင်းရန်" else "Clear"
            "handwriting_retry" -> if (my) "ထပ်စစ်ရန်" else "Tap to retry"
            "powered_nara" -> if (my) "Nara SAR ဖြင့် အသုံးပြုထားသည် (အော့ဖ်လိုင်းအသံစနစ်)" else "Powered by Nara SAR (Offline ASR)"
            "mic_start_error" -> if (my) "မိုက်ခရိုဖုန်းကို ဖွင့်မရပါ" else "Could not start microphone"
            "mic_read_error" -> if (my) "မိုက်ခရိုဖုန်းမှ အသံဖတ်မရပါ" else "Could not read microphone audio"
            "voice_processing" -> if (my) "အသံမှ စာသားပြောင်းနေသည်..." else "Transcribing..."
            "handwriting_checking" -> if (my) "⏳ လက်ရေးမော်ဒယ်ကို စစ်ဆေးနေသည်..." else "⏳ Checking handwriting model..."
            "handwriting_downloading" -> if (my) "⬇️ လက်ရေးမော်ဒယ်ကို ဒေါင်းလုဒ်လုပ်နေသည်...\nအင်တာနက်လိုအပ်သည်" else "⬇️ Downloading handwriting model...\nInternet connection required"
            "handwriting_error" -> if (my) "⚠️ ဒေါင်းလုဒ်မအောင်မြင်ပါ — အင်တာနက်စစ်ဆေးပါ" else "⚠️ Download failed — check your internet connection"
            "handwriting_ready_my" -> if (my) "မြန်မာလက်ရေးစနစ် အသင့်ဖြစ်ပါပြီ" else "Myanmar handwriting is ready"
            "handwriting_ready_en" -> if (my) "အင်္ဂလိပ်လက်ရေးစနစ် အသင့်ဖြစ်ပါပြီ" else "English handwriting is ready"
            "language_auto" -> if (my) "ဖုန်းဘာသာစကားအတိုင်း" else "System Default"
            "language_my" -> "မြန်မာ"
            "language_en" -> "English"
            "voice_silence" -> if (my) "စကားပြောပါ။ ၈ စက္ကန့်အတွင်း အသံမရှိလျှင် ရပ်မည်။ စကားပြောပြီး ၂.၅ စက္ကန့် တိတ်လျှင် စာသားပြောင်းမည်။" else "Speak now. Stops if no speech is detected within 8 seconds, or after 2.5 seconds of silence once you start speaking."
            "voice_no_speech" -> if (my) "အသံမကြားရပါ။ အသံဖမ်းယူမှုကို ရပ်လိုက်ပါပြီ။ ထပ်ကြိုးစားပါ။" else "No speech detected. Recording stopped. Please try again."
            "voice_no_speech_recognized" -> if (my) "စကားသံကို စာသားအဖြစ် မသိရှိနိုင်ပါ။ ထပ်ပြောကြည့်ပါ။" else "No speech was recognized. Please try speaking again."
            "voice_mic_permission" -> if (my) "VELORA အက်ပ်တွင် မိုက်ခရိုဖုန်းခွင့်ပြုချက်ကို အရင်ဖွင့်ပါ" else "Enable microphone permission in the VELORA app first"
            "voice_storage_permission" -> if (my) "VELORA အက်ပ်တွင် သိုလှောင်ခွင့်ပြုချက်ကို ဖွင့်ပါ" else "Grant storage permission in the VELORA app"
            "voice_wait" -> if (my) "အသံမှ စာသားပြောင်းနေသည် — ခဏစောင့်ပါ" else "Transcribing — please wait"
            "voice_model_loading" -> if (my) "Nara SAR အသံမော်ဒယ်ကို ပြင်ဆင်နေသည်..." else "Preparing Nara SAR voice model..."
            "voice_model_checking" -> if (my) "Nara SAR အသံမော်ဒယ်ကို စစ်ဆေးနေသည်..." else "Checking Nara SAR voice model..."
            "voice_ready_speak" -> if (my) "အသင့်ဖြစ်ပါပြီ — စကားပြောနိုင်ပါပြီ" else "Ready — you can speak now"
            "voice_downloading_badge" -> if (my) "ဒေါင်းလုဒ်လုပ်နေသည်…" else "DOWNLOADING…"
            "voice_storage_badge" -> if (my) "သိုလှောင်ခွင့်လိုအပ်သည်" else "STORAGE NEEDED"
            "voice_ready_badge" -> if (my) "အသင့် ✓" else "READY ✓"
            "voice_mic_badge" -> if (my) "မိုက်ခွင့်လိုအပ်သည်" else "MIC NEEDED"
            "voice_cancel" -> if (my) "ပယ်ဖျက်" else "Cancel"
            "voice_pause" -> if (my) "ခဏရပ်" else "Pause"
            "voice_resume" -> if (my) "ဆက်ပြော" else "Resume"
            "voice_finish" -> if (my) "ပြီးပြီ" else "Finish"
            "voice_paused_hint" -> if (my) "ခဏရပ်ထားသည်။ ဆက်ပြောရန် Resume ကိုနှိပ်ပါ။" else "Recording paused. Tap Resume to continue."
            "voice_capture_wait_finish" -> if (my) "မိုက်ဖမ်းယူမှု မရပ်သေးပါ။ ခဏစောင့်ပြီး Finish ထပ်နှိပ်ပါ။" else "Microphone capture is still stopping. Wait briefly, then tap Finish again."
            "voice_capture_wait_resume" -> if (my) "မိုက်ဖမ်းယူမှု ပိတ်နေဆဲပါ။ ခဏစောင့်ပြီး Resume ပြန်နှိပ်ပါ။" else "Microphone capture is still stopping. Wait briefly, then tap Resume again."
            "voice_capture_wait_cancel" -> if (my) "မိုက်ဖမ်းယူမှု ပိတ်နေဆဲပါ။ ခဏစောင့်ပြီး Cancel ထပ်နှိပ်ပါ။" else "Microphone capture is still stopping. Wait briefly, then tap Cancel again."
            "voice_capture_previous" -> if (my) "ယခင်အသံဖမ်းယူမှု မပြီးသေးပါ။ ခဏစောင့်ပါ။" else "The previous microphone capture has not finished. Please wait."
            "voice_audio_unsupported" -> if (my) "ဤဖုန်းတွင် 16 kHz အသံဖမ်းယူမှု မရနိုင်ပါ။" else "16 kHz audio recording is not supported on this device."
            "voice_transcription_failed" -> if (my) "အသံကို စာသားပြောင်းမရပါ။ ထပ်ကြိုးစားပါ။" else "Could not transcribe audio. Please try again."
            "voice_idle_prompt" -> if (my) "စကားပြောရန် မိုက်ခလုတ်ကို နှိပ်ပါ" else "Tap the microphone to speak"
            "voice_processing_wait" -> if (my) "စာသားပြောင်းလဲနေပါသည်..." else "Transcription is in progress..."
            "voice_mic_restart_error" -> if (my) "မိုက်ခရိုဖုန်းကို ပြန်ဖွင့်မရပါ။" else "Could not restart the microphone."
            "app_title" -> if (my) "VELORA ကီးဘုတ်" else "VELORA Keyboard"
            "language_toggle" -> if (my) "အင်္ဂလိပ်" else "မြန်မာ"
            "otp_access_enabled" -> if (my) "✓ တစ်ကြိမ်သုံးစကားဝှက် အသိပေးချက်ဝင်ရောက်ခွင့် ဖွင့်ထားသည်" else "✓ OTP notification access enabled"
            "otp_access_enable" -> if (my) "၄။ တစ်ကြိမ်သုံးစကားဝှက် အသိပေးချက်ဝင်ရောက်ခွင့် ဖွင့်ရန်" else "4. Enable OTP notification access"
            "voice_status_downloading" -> if (my) "အသံမော်ဒယ် ဒေါင်းလုဒ်လုပ်နေသည်…" else "Downloading voice model…"
            "voice_status_storage_required" -> if (my) "ဖိုင်သိုလှောင်ခွင့် လိုအပ်သည်" else "File access permission required"
            "voice_status_ready" -> if (my) "✓ အော့ဖ်လိုင်းအသံစနစ် အသင့်ဖြစ်ပါပြီ" else "✓ Offline voice is ready"
            "voice_status_model_ready" -> if (my) "✓ အသံမော်ဒယ် အသင့်ဖြစ်ပါပြီ" else "✓ Voice model is ready"
            "voice_status_mic_required" -> if (my) "မော်ဒယ်ရှိပြီး — မိုက်ခွင့်ပြုချက် လိုအပ်သည်" else "Model installed — microphone permission required"
            "voice_setup_storage" -> if (my) "၃။ အသံစနစ်အတွက် ဖိုင်သိုလှောင်ခွင့်ပြုပါ" else "3. Allow file access for voice typing"
            "voice_setup_ready" -> if (my) "✓ အသံမော်ဒယ် အသင့်ဖြစ်ပါပြီ" else "✓ Voice model is ready"
            "voice_setup_mic" -> if (my) "✓ မော်ဒယ်ရှိပါပြီ — မိုက်ခွင့်ပြုချက် ဖွင့်ပါ" else "✓ Model found — enable microphone permission"
            "voice_setup_download" -> if (my) "၃။ အော့ဖ်လိုင်းအသံမော်ဒယ် ဒေါင်းလုဒ်လုပ်ရန်" else "3. Download offline voice model"
            "voice_download_start_status" -> if (my) "အသံမော်ဒယ် ဒေါင်းလုဒ်စတင်နေသည်…" else "Starting voice model download…"
            "voice_model_size_badge" -> if (my) "ခန့်မှန်း ၄၅၀ မီဂါဘိုက်" else "≈450 MB"
            "theme_auto" -> if (my) "အလိုအလျောက် (ဖုန်းစနစ်)" else "Auto (System)"
            "theme_light" -> if (my) "iOS အလင်းပုံစံ" else "iOS Light"
            "theme_dark" -> if (my) "iOS အမှောင်ပုံစံ" else "iOS Dark"
            "theme_liquid" -> if (my) "ဖန်သားရည်ပုံစံ" else "Liquid Glass"
            "handwriting_title" -> if (my) "VELORA လက်ရေးစနစ်" else "VELORA HANDWRITING"
            "voice_download_title" -> if (my) "VELORA အော့ဖ်လိုင်းအသံမော်ဒယ်" else "VELORA Voice Model"
            "voice_download_description" -> if (my) "အသံဖြင့် အော့ဖ်လိုင်းစာရိုက်ရန် မော်ဒယ်ကို တစ်ကြိမ် ဒေါင်းလုဒ်လုပ်ပါ။" else "Download the offline voice model once to use voice typing without internet."
            "voice_download_downloading_button" -> if (my) "ဒေါင်းလုဒ်လုပ်နေသည်…" else "Downloading…"
            "clipboard_title" -> if (my) "ကူးယူထားသော စာသားများ" else "Clipboard"
            "clipboard_clear_all" -> if (my) "အားလုံးရှင်းရန်" else "Clear All"
            "clipboard_empty" -> if (my) "ကူးယူထားသော စာသား မရှိသေးပါ" else "Clipboard is empty"
            "language_en_native" -> if (my) "အင်္ဂလိပ်" else "English"
            "voice_model_required" -> if (my) "အော့ဖ်လိုင်းအသံမော်ဒယ် လိုအပ်ပါသည်။" else "The offline voice model is required."
            "voice_paused_hint" -> if (my) "ခဏရပ်ထားသည်။ ဆက်ပြောရန် ဆက်လုပ်ခလုတ်ကို နှိပ်ပါ။" else "Recording paused. Tap Resume to continue."
            "voice_capture_wait_finish" -> if (my) "မိုက်ဖမ်းယူမှု မရပ်သေးပါ။ ခဏစောင့်ပြီး ပြီးဆုံးခလုတ်ကို ထပ်နှိပ်ပါ။" else "Microphone capture is still stopping. Wait briefly, then tap Finish again."
            "voice_capture_wait_resume" -> if (my) "မိုက်ဖမ်းယူမှု ပိတ်နေဆဲပါ။ ခဏစောင့်ပြီး ဆက်လုပ်ခလုတ်ကို ပြန်နှိပ်ပါ။" else "Microphone capture is still stopping. Wait briefly, then tap Resume again."
            "voice_capture_wait_cancel" -> if (my) "မိုက်ဖမ်းယူမှု ပိတ်နေဆဲပါ။ ခဏစောင့်ပြီး ပယ်ဖျက်ခလုတ်ကို ထပ်နှိပ်ပါ။" else "Microphone capture is still stopping. Wait briefly, then tap Cancel again."
            "voice_model_download_size" -> if (my) "ခန့်မှန်း ဒေါင်းလုဒ်ပမာဏ — 450 MB" else "Estimated download size — 450 MB"
            "voice_model_keep" -> if (my) "ဒေါင်းလုဒ်ပြီးလျှင် ဖုန်းထဲတွင် သိမ်းထားမည်ဖြစ်ပြီး နောက်တစ်ကြိမ် ထပ်ဒေါင်းလုဒ်လုပ်ရန် မလိုပါ။" else "The model is saved on your device, so you will not need to download it again."
            "voice_model_downloading" -> if (my) "Nara SAR မော်ဒယ်ကို ဒေါင်းလုဒ်လုပ်နေသည်။ အက်ပ်ပိတ်ထားလည်း ဆက်လုပ်ပါမည်။" else "Downloading the Nara SAR model. The download continues if the app is closed."
            "voice_download_not_started" -> if (my) "ဒေါင်းလုဒ် မစတင်ရသေးပါ။" else "Download has not started."
            "voice_download_background" -> if (my) "ဒေါင်းလုဒ်ကို နောက်ခံတွင် ဆက်လုပ်နိုင်ပါသည်။ Notification Bar တွင် တကယ့်တိုးတက်မှုကို ကြည့်နိုင်ပါသည်။" else "The download can continue in the background. Check the actual progress in the notification bar."
            "voice_download_starting" -> if (my) "ဒေါင်းလုဒ် စတင်နေသည်..." else "Starting download..."
            "voice_later" -> if (my) "နောက်မှ" else "Later"
            "voice_dismiss" -> if (my) "ပိတ်ရန်" else "Close"
            "voice_download" -> if (my) "ဒေါင်းလုဒ်လုပ်ရန်" else "Download"
            "voice_continue_background" -> if (my) "နောက်ခံတွင် ဆက်လုပ်ရန်" else "Continue in background"
            "voice_download_incomplete" -> if (my) "ဒေါင်းလုဒ် မပြီးသေးပါ။ ထပ်ကြိုးစားနိုင်ပါသည်။" else "Download is not complete. You can try again."
            "handwriting_draw_hint" -> if (my) "လက်ချောင်းဖြင့် စာရေးဆွဲပါ" else "Write with your finger"
            "handwriting_need_model_my" -> if (my) "မြန်မာ လက်ရေးမော်ဒယ် မရှိသေးပါ။ တစ်ကြိမ် ဒေါင်းလုဒ်ဆွဲပြီးလျှင် အော့ဖ်လိုင်း သုံးနိုင်ပါမည်။" else "Myanmar handwriting model required. Download once for offline use."
            "handwriting_need_model_en" -> if (my) "အင်္ဂလိပ် လက်ရေးမော်ဒယ် မရှိသေးပါ။ တစ်ကြိမ် ဒေါင်းလုဒ်ဆွဲပြီးလျှင် အော့ဖ်လိုင်း သုံးနိုင်ပါမည်။" else "English handwriting model required. Download once for offline use."
            "handwriting_downloading_status" -> if (my) "လက်ရေးမော်ဒယ် ဒေါင်းလုဒ်လုပ်နေသည်...\nပြီးဆုံးသည်အထိ ခဏစောင့်ပါ။" else "Downloading handwriting model...\nPlease wait until it completes."
            "handwriting_download_button" -> if (my) "မော်ဒယ် ဒေါင်းလုဒ်လုပ်ရန်" else "Download model"
            "handwriting_downloading_button" -> if (my) "ဒေါင်းလုဒ်လုပ်နေသည်…" else "Downloading…"
            "handwriting_checking_button" -> if (my) "မော်ဒယ် စစ်ဆေးနေသည်…" else "Checking model…"
            "handwriting_try_again" -> if (my) "ထပ်ကြိုးစားရန်" else "TRY AGAIN"
            "handwriting_offline_note" -> if (my) "ဒေါင်းလုဒ်ပြီးလျှင် အင်တာနက်မလိုဘဲ အသုံးပြုနိုင်ပါသည်။" else "Works offline after the model is downloaded."
            "handwriting_model_missing" -> if (my) "ဘာသာစကားအတွက် လက်ရေးမော်ဒယ် မတွေ့ပါ။" else "No handwriting model was found for this language."
            "handwriting_check_failed" -> if (my) "လက်ရေးမော်ဒယ်ကို စစ်ဆေး၍မရပါ။ ထပ်ကြိုးစားပါ။" else "Could not check the handwriting model. Please try again."
            "handwriting_download_failed" -> if (my) "လက်ရေးမော်ဒယ် ဒေါင်းလုဒ်မအောင်မြင်ပါ။ အင်တာနက်စစ်ဆေးပြီး ထပ်ကြိုးစားပါ။" else "Handwriting model download failed. Check your internet connection and try again."
            "handwriting_model_not_found" -> if (my) "လက်ရေးမော်ဒယ် မတွေ့ပါ။ ပြန်စစ်ဆေးပါ။" else "Handwriting model not found. Please check again."
            "handwriting_ready_my_status" -> if (my) "မြန်မာ လက်ရေးစနစ် အသင့်ဖြစ်ပါပြီ" else "Myanmar handwriting is ready"
            "handwriting_ready_en_status" -> if (my) "အင်္ဂလိပ် လက်ရေးစနစ် အသင့်ဖြစ်ပါပြီ" else "English handwriting is ready"
            "handwriting_start_failed" -> if (my) "လက်ရေးစနစ် ဖွင့်မရပါ။ ထပ်ကြိုးစားပါ။" else "Could not start handwriting recognition. Please try again."
            "voice_service_start" -> if (my) "Nara SAR မော်ဒယ် ဒေါင်းလုဒ် စတင်နေသည်…" else "Starting Nara SAR model download…"
            "voice_service_complete" -> if (my) "✓ Nara SAR မော်ဒယ် ဒေါင်းလုဒ်ပြီးပါပြီ" else "✓ Nara SAR model download complete"
            "voice_service_paused" -> if (my) "ဒေါင်းလုဒ် ခဏရပ်နေသည် — ပြန်ဖွင့်လျှင် ဆက်လုပ်ပါမည်" else "Download paused — it will resume when restarted"
            "voice_service_incomplete" -> if (my) "Nara SAR မော်ဒယ်ဖိုင်များ မပြည့်စုံပါ" else "Nara SAR model files are incomplete"
            "voice_service_existing" -> if (my) "ရှိပြီးသား ✓" else "Already downloaded ✓"
            "voice_service_downloading_mb" -> if (my) "ဒေါင်းလုဒ်လုပ်နေသည်" else "downloading"
            "voice_file_acoustic" -> if (my) "အသံမော်ဒယ်" else "Acoustic model"
            "voice_file_language" -> if (my) "ဘာသာစကားမော်ဒယ်" else "Language model"
            "voice_file_config" -> if (my) "Nara SAR ပြင်ဆင်မှုဖိုင်" else "Nara SAR config"
            "voice_file_license" -> if (my) "လိုင်စင်ဖိုင်" else "License"
            "voice_file_notice" -> if (my) "အသိပေးချက်ဖိုင်" else "Notice"
            "voice_model_prepared" -> if (my) "Nara SAR မော်ဒယ် အသင့်ဖြစ်ပါပြီ..." else "Nara SAR model is ready..."
            "voice_model_storage_required" -> if (my) "Downloads ဖိုလ်ဒါ အသုံးပြုရန် သိုလှောင်ခွင့်ပြုချက် ဖွင့်ပါ။" else "Enable storage permission to access the Downloads folder."
            "voice_model_missing_download" -> if (my) "Nara SAR မော်ဒယ် မရှိသေးပါ။ ဒေါင်းလုဒ်လုပ်ပါ။" else "Nara SAR model is not installed. Please download it."
            "voice_model_opening" -> if (my) "Nara SAR မော်ဒယ်ကို ဖွင့်နေသည်..." else "Loading Nara SAR model..."
            "voice_model_open_failed" -> if (my) "Nara SAR မော်ဒယ် ဖွင့်မရပါ။" else "Could not load the Nara SAR model."
            "voice_audio_too_short" -> if (my) "အသံကြာချိန် တိုလွန်းပါသည်။ စကားကို အနည်းငယ်ကြာအောင် ပြောပြီး ထပ်ကြိုးစားပါ။" else "The recording is too short. Please speak a little longer and try again."
            "diagnostics" -> if (my) "အမှားမှတ်တမ်းများ" else "Diagnostics"
            "diagnostic_log_viewer" -> if (my) "စနစ်အမှားမှတ်တမ်း" else "Diagnostic Log Viewer"
            "copy_all_logs" -> if (my) "မှတ်တမ်းအားလုံး ကူးရန်" else "Copy All Logs"
            "clear_logs" -> if (my) "မှတ်တမ်းရှင်းရန်" else "Clear Logs"
            "clear_logs_confirm" -> if (my) "မှတ်တမ်းအားလုံးကို ရှင်းပစ်မလား။" else "Clear all diagnostic logs?"
            "logs_copied" -> if (my) "မှတ်တမ်းများ ကူးပြီးပါပြီ" else "Logs copied"
            "cancel" -> if (my) "မလုပ်တော့ပါ" else "Cancel"
            "close" -> if (my) "ပိတ်ရန်" else "Close"
            "emoji_search_hint" -> if (my) "အီမိုဂျီ ရှာရန်" else "Search emoji"
            "emoji_category_recent" -> if (my) "မကြာသေးမီက" else "Recents"
            "emoji_category_smileys_emotion" -> if (my) "မျက်နှာနှင့် ခံစားချက်" else "Smileys & Emotion"
            "emoji_category_people_body" -> if (my) "လူနှင့် ကိုယ်ခန္ဓာ" else "People & Body"
            "emoji_category_animals_nature" -> if (my) "တိရစ္ဆာန်နှင့် သဘာဝ" else "Animals & Nature"
            "emoji_category_food_drink" -> if (my) "အစားအစာနှင့် သောက်စရာ" else "Food & Drink"
            "emoji_category_travel_places" -> if (my) "ခရီးသွားနှင့် နေရာများ" else "Travel & Places"
            "emoji_category_activities" -> if (my) "လှုပ်ရှားမှုများ" else "Activities"
            "emoji_category_objects" -> if (my) "အသုံးအဆောင်များ" else "Objects"
            "emoji_category_symbols" -> if (my) "သင်္ကေတများ" else "Symbols"
            "emoji_category_flags" -> if (my) "အလံများ" else "Flags"
            else -> key
        }
    }

    fun guide(context: Context): String = if (isMyanmarUi(context)) """
        ၁။ ကီးဘုတ် စတင်ဖွင့်နည်း
        • ကီးဘုတ်ဖွင့်ရန်ကို နှိပ်ပြီး VELORA Keyboard ကို ဖွင့်ပါ။
        • ကီးဘုတ်ရွေးရန်ကို နှိပ်ပြီး VELORA Keyboard ကို ရွေးပါ။
        • HyperOS / Android တွင် ကန့်သတ်ခွင့်ပြုချက် ပိတ်နေပါက App Info ထဲမှ Allow restricted settings ကို ဖွင့်ပါ။

        ၂။ မြန်မာစာ ရိုက်နည်း
        • မြန်မာဗျည်း ၃၃ လုံး ပါဝင်သည်။
        • သဝေထိုး (ေ) ကို ရှေ့မှရိုက်ပါ။ စာလုံးပေါင်းစနစ်က နေရာမှန်သို့ အလိုအလျောက်စီပေးသည်။
        • ပါဠ်ဆင့်စာလုံးများအတွက် Shift ကို အသုံးပြုပါ။

        ၃။ Spacebar နှင့် Backspace
        • Spacebar ကို ဖိပြီး ဘယ်/ညာ ဆွဲကာ Cursor ရွှေ့နိုင်သည်။
        • Backspace ကို ဖိထားလျှင် ဆက်တိုက်ဖျက်နိုင်သည်။

        ၄။ အပေါ်ဘား လုပ်ဆောင်ချက်များ
        • Clipboard — ကူးယူထားသောစာသားများကို ပြန်ထည့်နိုင်သည်။
        • လက်ရေး — မြန်မာနှင့် အင်္ဂလိပ်စာကို လက်ရေးဖြင့် ရေးနိုင်သည်။
        • အသံ — Nara SAR ဖြင့် အင်တာနက်မလိုဘဲ အသံမှ စာရိုက်နိုင်သည်။
        • အပြင်အဆင် — Auto၊ iOS Light၊ iOS Dark နှင့် Liquid Glass ကို ရွေးနိုင်သည်။

        ၅။ OTP အလိုအလျောက်ဖမ်းယူခြင်း
        • ခွင့်ပြုချက်ပေးထားပါက SMS နှင့် Notification မှ OTP ကို အပေါ်ဘားတွင် ပြသပေးသည်။
    """.trimIndent() else """
        1. Enable the keyboard
        • Tap ENABLE and turn on VELORA Keyboard.
        • Tap SELECT and choose VELORA Keyboard.
        • If Android blocks restricted settings, open App Info and allow restricted settings.

        2. Type Myanmar
        • All 33 Myanmar consonants are included.
        • Type the E vowel (ေ) first; the composer places it in the correct visual order.
        • Use Shift for stacked consonants.

        3. Spacebar and Backspace
        • Hold and drag the Spacebar left or right to move the cursor.
        • Hold Backspace to delete continuously.

        4. Toolbar features
        • Clipboard — reinsert copied text.
        • Handwriting — write Myanmar or English by hand.
        • Voice — dictate offline with Nara SAR.
        • Theme — choose Auto, iOS Light, iOS Dark, or Liquid Glass.

        5. Automatic OTP capture
        • With notification access enabled, OTP codes from SMS and notifications appear in the top bar.
    """.trimIndent()
}
