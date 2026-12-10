package com.example.browser

data class DetectedMediaItem(
    val url: String,
    val animeTitle: String,
    val episodeName: String,
    val format: String,
    val mimeType: String,
    val contentDisposition: String? = null,
    val refererUrl: String? = null,
    val userAgent: String? = null,
    val estimatedSizeBytes: Long = -1L
)
