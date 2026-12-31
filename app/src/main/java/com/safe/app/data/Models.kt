package com.safe.app.data

data class Capture(
    val id: String,
    val category: String,
    val name: String,
    val username: String,
    val password: String,
    val notes: String,
    val updatedAt: Long
)

data class ExportPayload(
    val version: Int = 1,
    val captures: List<Capture>
)
