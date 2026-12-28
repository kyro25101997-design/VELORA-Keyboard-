package com.velora.keyboard.model

data class KeyboardLayoutModel(
    val id: String,
    val language: String,
    val displayName: String,
    val style: String,
    val rows: List<List<String>>
) {
    init {
        require(id.isNotBlank()) { "Layout id must not be blank" }
        require(language.isNotBlank()) { "Layout language must not be blank" }
        require(rows.isNotEmpty()) { "Layout must contain at least one row" }
        require(rows.all { row -> row.isNotEmpty() }) { "Layout rows cannot be empty" }
        require(rows.flatten().all { it.isNotBlank() }) { "Key labels cannot be blank" }
    }
}
