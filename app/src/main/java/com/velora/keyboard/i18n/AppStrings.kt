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

    fun appSubtitle(context: Context) = if (isMyanmarUi(context)) "မြန်မာ + English iOS ပုံစံ ကီးဘုတ်" else "iOS-style Myanmar & English Keyboard"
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
}
