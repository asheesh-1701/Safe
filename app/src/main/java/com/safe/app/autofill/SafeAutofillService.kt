package com.safe.app.autofill

import android.app.assist.AssistStructure
import android.content.Context
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.service.autofill.SaveInfo
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.safe.app.R
import com.safe.app.data.Capture
import com.safe.app.data.SafeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SafeAutofillService : AutofillService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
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

        val packageName = structure.activityComponent?.packageName
            ?: packageName
        scope.launch {
            val captures = SafeRepository(applicationContext).getCaptures()
                .filter { capture ->
                    capture.category.equals(packageName, ignoreCase = true) ||
                        capture.name.contains(packageName, ignoreCase = true)
                }
                .ifEmpty { SafeRepository(applicationContext).getCaptures() }

            val responseBuilder = FillResponse.Builder()
            captures.take(20).forEach { capture ->
                val presentation = RemoteViews(packageName, R.layout.autofill_dataset)
                presentation.setTextViewText(R.id.autofill_name, capture.name)
                presentation.setTextViewText(R.id.autofill_username, capture.username)
                val dataset = Dataset.Builder(presentation)
                usernameFields.forEach { dataset.setValue(it, AutofillValue.forText(capture.username)) }
                passwordFields.forEach { dataset.setValue(it, AutofillValue.forText(capture.password)) }
                responseBuilder.addDataset(dataset.build())
            }

            if (cancellationSignal.isCanceled) return@launch
            if (usernameFields.isNotEmpty() && passwordFields.isNotEmpty()) {
                val saveInfo = SaveInfo.Builder(
                    SaveInfo.SAVE_DATA_TYPE_USERNAME or SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                    (usernameFields + passwordFields).toTypedArray()
                ).setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE).build()
                responseBuilder.setSaveInfo(saveInfo)
            }
            callback.onSuccess(responseBuilder.build())
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess()
            return
        }

        val usernameFields = mutableListOf<AutofillId>()
        val passwordFields = mutableListOf<AutofillId>()
        collectFields(structure, usernameFields, passwordFields)
        var username = ""
        var password = ""
        collectValues(structure, usernameFields, passwordFields).also {
            username = it.first
            password = it.second
        }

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
        scope.launch {
            SafeRepository(applicationContext).save(
                Capture(
                    id = "",
                    category = appName,
                    name = appName,
                    username = username,
                    password = password,
                    notes = "Captured by Android Autofill",
                    updatedAt = 0
                )
            )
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
        val hintText = (hints + listOfNotNull(node.idEntry, node.hint, node.text?.toString())).joinToString(" ").lowercase()
        val isUsername = hints.any { it.contains("username", true) || it.contains("email", true) } ||
            hintText.contains("username") || hintText.contains("email")
        val isPassword = hints.any { it.contains("password", true) } ||
            hintText.contains("password")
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
