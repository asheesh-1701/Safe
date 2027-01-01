package com.safe.app.autofill

import android.app.assist.AssistStructure
import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.CancellationSignal
import android.text.InputType
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.service.autofill.SaveInfo
import android.service.autofill.CustomDescription
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.safe.app.R
import com.safe.app.MainActivity
import com.safe.app.data.Capture
import com.safe.app.data.SafeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.security.MessageDigest

class SafeAutofillService : AutofillService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        try {
            val structure = request.fillContexts.lastOrNull()?.structure
            if (structure == null) {
                callback.onSuccess(null)
                return
            }

            val usernameFields = mutableListOf<AutofillId>()
            val passwordFields = mutableListOf<AutofillId>()
            collectFields(structure, usernameFields, passwordFields)
            if (usernameFields.isEmpty() && passwordFields.isEmpty()) {
                callback.onSuccess(null)
                return
            }

            val targetPackage = structure.activityComponent?.packageName ?: ""
            scope.launch {
                try {
                    val repository = SafeRepository(applicationContext)
                    val allCaptures = repository.getCaptures()
                    val captures = allCaptures
                        .filter { capture ->
                            capture.category.contains(targetPackage, ignoreCase = true) ||
                                capture.name.contains(targetPackage, ignoreCase = true)
                        }
                        .ifEmpty { allCaptures }

                    val responseBuilder = FillResponse.Builder()
                    captures.take(20).forEach { capture ->
                        val presentation = RemoteViews(applicationContext.packageName, R.layout.autofill_dataset)
                        presentation.setTextViewText(R.id.autofill_name, capture.name)
                        presentation.setTextViewText(R.id.autofill_username, capture.username)
                        val dataset = Dataset.Builder(presentation)
                        usernameFields.forEach { dataset.setValue(it, AutofillValue.forText(capture.username)) }
                        passwordFields.forEach { dataset.setValue(it, AutofillValue.forText(capture.password)) }
                        responseBuilder.addDataset(dataset.build())
                    }

                    if (cancellationSignal.isCanceled) return@launch
                    if (passwordFields.isNotEmpty()) {
                        val saveDataType = if (usernameFields.isNotEmpty()) {
                            SaveInfo.SAVE_DATA_TYPE_USERNAME or
                                SaveInfo.SAVE_DATA_TYPE_PASSWORD or
                                SaveInfo.SAVE_DATA_TYPE_GENERIC
                        } else {
                            SaveInfo.SAVE_DATA_TYPE_PASSWORD or
                                SaveInfo.SAVE_DATA_TYPE_GENERIC
                        }
                        val saveFields = (usernameFields + passwordFields).distinct().toTypedArray()
                        val saveDescription = RemoteViews(applicationContext.packageName, R.layout.autofill_dataset)
                        saveDescription.setTextViewText(R.id.autofill_name, "Save login in Safe")
                        saveDescription.setTextViewText(R.id.autofill_username, "Encrypted password manager")
                        val saveInfo = SaveInfo.Builder(saveDataType, saveFields)
                            .setCustomDescription(
                                CustomDescription.Builder(saveDescription).build()
                            )
                            .build()
                        responseBuilder.setSaveInfo(saveInfo)
                    }
                    callback.onSuccess(responseBuilder.build())
                } catch (_: Exception) {
                    callback.onSuccess(null)
                }
            }
        } catch (_: Exception) {
            callback.onSuccess(null)
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        try {
            val structure = request.fillContexts.lastOrNull()?.structure
            if (structure == null) {
                callback.onSuccess()
                return
            }

            val usernameFields = mutableListOf<AutofillId>()
            val passwordFields = mutableListOf<AutofillId>()
            collectFields(structure, usernameFields, passwordFields)
            val values = collectValues(structure, usernameFields, passwordFields)
            val username = values.first
            val password = values.second

            if (username.isBlank() && password.isBlank()) {
                callback.onSuccess()
                return
            }

            val appPackage = structure.activityComponent?.packageName ?: packageName
            val appName = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(appPackage, 0)).toString()
            } catch (_: Exception) {
                appPackage
            }
            showSaveFallback(appPackage, username, password)
            scope.launch {
                try {
                    val repository = SafeRepository(applicationContext)
                    val existing = repository.getCaptures().firstOrNull {
                        it.category == appName &&
                            it.username.equals(username, ignoreCase = true)
                    }
                    repository.save(
                        Capture(
                            id = existing?.id.orEmpty(),
                            category = appName,
                            name = appName,
                            username = username,
                            password = password,
                            notes = "Captured by Android Autofill",
                            updatedAt = 0
                        )
                    )
                } catch (_: Exception) {
                }
                callback.onSuccess()
            }
        } catch (_: Exception) {
            callback.onSuccess()
        }
    }

    private fun collectFields(
        structure: AssistStructure,
        usernameFields: MutableList<AutofillId>,
        passwordFields: MutableList<AutofillId>
    ) {
        for (windowIndex in 0 until structure.windowNodeCount) {
            collectNode(structure.getWindowNodeAt(windowIndex).rootViewNode, usernameFields, passwordFields)
        }
    }

    private fun collectNode(
        node: AssistStructure.ViewNode,
        usernameFields: MutableList<AutofillId>,
        passwordFields: MutableList<AutofillId>
    ) {
        val hints = node.autofillHints?.toList().orEmpty()
        val hintText = (
            hints +
                listOfNotNull(
                    node.idEntry,
                    node.hint,
                    node.text?.toString(),
                    node.className
                )
            ).joinToString(" ").lowercase()
        val usernameInput = node.inputType and
            (
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or
                    InputType.TYPE_TEXT_VARIATION_PERSON_NAME or
                    InputType.TYPE_TEXT_VARIATION_URI
            ) != 0
        val isUsername = usernameInput ||
            hints.any {
            it.contains("username", true) ||
                it.contains("email", true) ||
                it.contains("login", true)
        } ||
            hintText.contains("username") ||
            hintText.contains("email") ||
            hintText.contains("login") ||
            hintText.contains("account")
        val passwordInput = node.inputType and
            (
                InputType.TYPE_TEXT_VARIATION_PASSWORD or
                    InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                    InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) != 0
        val isPassword = passwordInput ||
            hints.any { it.contains("password", true) } ||
            hintText.contains("password") ||
            hintText.contains("passwd")
        node.autofillId?.let {
            if (isPassword) passwordFields.add(it)
            else if (isUsername) usernameFields.add(it)
        }
        for (childIndex in 0 until node.childCount) {
            collectNode(node.getChildAt(childIndex), usernameFields, passwordFields)
        }
    }

    private fun collectValues(
        structure: AssistStructure,
        usernameFields: List<AutofillId>,
        passwordFields: List<AutofillId>
    ): Pair<String, String> {
        val textById = mutableMapOf<AutofillId, String>()
        collectText(structure, textById)
        val username = usernameFields.firstNotNullOfOrNull { textById[it] }.orEmpty()
        val password = passwordFields.firstNotNullOfOrNull { textById[it] }.orEmpty()
        return username to password
    }

    private fun collectText(structure: AssistStructure, textById: MutableMap<AutofillId, String>) {
        for (windowIndex in 0 until structure.windowNodeCount) {
            collectTextNode(structure.getWindowNodeAt(windowIndex).rootViewNode, textById)
        }
    }

    private fun showSaveFallback(packageName: String, username: String, password: String) {
        val keySource = "$packageName|$username|$password"
        val key = MessageDigest.getInstance("SHA-256").digest(keySource.toByteArray()).joinToString("") {
            "%02x".format(it)
        }
        val prefs = getSharedPreferences("safe_autofill_fallback", Context.MODE_PRIVATE)
        if (prefs.getString("last_credential", null) == key) return
        prefs.edit().putString("last_credential", key).apply()

        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: Exception) {
            packageName
        }
        getSharedPreferences("safe_pending_autofill", Context.MODE_PRIVATE).edit()
            .putString("category", appName)
            .putString("name", appName)
            .putString("username", username)
            .putString("password", password)
            .apply()

        val channelId = "safe-save-login"
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(
                channelId,
                "Save login with Safe",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Suggestions to save credentials in Safe" }
        )

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("safe_autofill_category", appName)
            putExtra("safe_autofill_name", appName)
            putExtra("safe_autofill_username", username)
            putExtra("safe_autofill_password", password)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            key.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = android.app.Notification.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Save login in Safe")
            .setContentText(appName)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(key.hashCode(), notification)
    }

    private fun collectTextNode(node: AssistStructure.ViewNode, textById: MutableMap<AutofillId, String>) {
        node.autofillId?.let { id ->
            node.text?.toString()?.let { textById[id] = it }
            node.autofillValue?.textValue?.toString()?.let { textById[id] = it }
        }
        for (childIndex in 0 until node.childCount) {
            collectTextNode(node.getChildAt(childIndex), textById)
        }
    }
}
