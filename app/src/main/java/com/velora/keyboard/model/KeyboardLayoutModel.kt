package com.velora.keyboard.model

import android.content.Context
import android.graphics.RectF
import org.json.JSONObject

data class KeySpec(
    val label: String,
    val commit: String?,
    val shift: String?,
    val popup: List<String>,
    val code: Int,
    val weight: Float,
    val isSpecial: Boolean,
    val rect: RectF = RectF(),
    val hideWhenShifted: Boolean = false,
    val shiftWeight: Float? = null
)

data class KeyboardLayoutSpec(
    val id: String,
    val locale: String,
    val rows: List<List<KeySpec>>
)

object LayoutJsonLoader {
    // U+1000..U+1020 contains the 33 Myanmar consonants.
    val MYANMAR_33_CONSONANTS: Set<String> = (0x1000..0x1020)
        .map { it.toChar().toString() }
        .toSet()

    fun loadFromAssets(context: Context, assetPath: String): KeyboardLayoutSpec {
        val rawJson = context.assets.open(assetPath).bufferedReader().use { it.readText() }
        return parseAndValidate(rawJson)
    }

    fun parseAndValidate(rawJson: String): KeyboardLayoutSpec {
        val root = JSONObject(rawJson)
        val id = root.optString("id").takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Layout 'id' must not be blank")
        val locale = root.optString("locale").takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Layout 'locale' must not be blank")

        val rowsArray = root.getJSONArray("rows")
        require(rowsArray.length() > 0) { "Layout must contain at least one row" }

        val rows = mutableListOf<List<KeySpec>>()
        for (r in 0 until rowsArray.length()) {
            val rowJson = rowsArray.getJSONArray(r)
            require(rowJson.length() > 0) { "Row $r must not be empty" }
            val keys = mutableListOf<KeySpec>()
            for (k in 0 until rowJson.length()) {
                val keyObj = rowJson.getJSONObject(k)
                val label = keyObj.getString("label")
                val commit = keyObj.optString("commit").takeIf { keyObj.has("commit") && !keyObj.isNull("commit") }
                val shift = when {
                    keyObj.has("shift") && !keyObj.isNull("shift") -> keyObj.optString("shift")
                    keyObj.has("shiftLabel") && !keyObj.isNull("shiftLabel") -> keyObj.optString("shiftLabel")
                    else -> null
                }

                val popupList = mutableListOf<String>()
                if (keyObj.has("popup") && !keyObj.isNull("popup")) {
                    val popupArr = keyObj.getJSONArray("popup")
                    for (p in 0 until popupArr.length()) popupList.add(popupArr.getString(p))
                }

                val code = keyObj.optInt("code", 0)
                val weight = keyObj.optDouble("weight", keyObj.optDouble("widthWeight", 1.0)).toFloat()
                require(weight > 0f) { "Key weight must be positive" }
                val isSpecial = keyObj.optBoolean("isSpecial", false)

                val shiftWeight = if (keyObj.has("shiftWeight") && !keyObj.isNull("shiftWeight")) {
                    keyObj.optDouble("shiftWeight").toFloat()
                } else null
                require(shiftWeight == null || shiftWeight > 0f) { "Shift key weight must be positive" }
                keys.add(KeySpec(label, commit, shift, popupList, code, weight, isSpecial,
                    hideWhenShifted = keyObj.optBoolean("hideWhenShifted", false),
                    shiftWeight = shiftWeight))
            }
            rows.add(keys)
        }

        val spec = KeyboardLayoutSpec(id, locale, rows)
        if (locale == "my_MM") validateMyanmar33NoDuplicates(spec)
        return spec
    }

    fun validateMyanmar33NoDuplicates(spec: KeyboardLayoutSpec) {
        val committedConsonants = spec.rows.flatten()
            .mapNotNull { it.commit }
            .filter { it in MYANMAR_33_CONSONANTS }
        val duplicates = committedConsonants.groupingBy { it }.eachCount().filter { it.value > 1 }
        require(duplicates.isEmpty()) { "Duplicate Myanmar consonants found: ${duplicates.keys}" }

        // Shift-layer consonants and long-press popup consonants count too:
        // some consonants are intentionally available only through a key popup.
        // Keep this rule aligned with MyanmarLayoutValidationTest.
        val keys = spec.rows.flatten()
        val availableConsonants = (
            committedConsonants +
                keys.mapNotNull { it.shift }.filter { it in MYANMAR_33_CONSONANTS } +
                keys.flatMap { key -> key.popup.filter { it in MYANMAR_33_CONSONANTS } }
            ).toSet()
        val missing = MYANMAR_33_CONSONANTS - availableConsonants
        require(missing.isEmpty()) { "Missing Myanmar consonants across layers: $missing" }
    }
}