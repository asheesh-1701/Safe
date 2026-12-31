package com.safe.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "captures")
data class CaptureEntity(
    @PrimaryKey val id: String,
    val encryptedPayload: String,
    val updatedAt: Long
)
