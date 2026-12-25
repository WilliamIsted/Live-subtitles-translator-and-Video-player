package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "translation_records")
data class TranslationRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val originalText: String,
    val translatedText: String,
    val sourceLanguageCode: String,
    val targetLanguageCode: String,
    val sourceLabel: String,
    val fromFrameVision: Boolean,
    val latencyMs: Long,
    val isFavorite: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
)
