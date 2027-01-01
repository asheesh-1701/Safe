package com.safe.app

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.provider.Settings
import android.view.autofill.AutofillManager
import android.Manifest
import android.content.pm.PackageManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.ActivityCompat
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.safe.app.data.Capture
import com.safe.app.data.Encryption
import com.safe.app.data.SafeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : FragmentActivity() {
    private var initialCaptureState by mutableStateOf<Capture?>(null)

    private fun captureFromIntent(intent: Intent): Capture? =
        if (
            intent.hasExtra("safe_autofill_name") &&
            intent.hasExtra("safe_autofill_username") &&
            intent.hasExtra("safe_autofill_password")
        ) {
            Capture(
                id = "",
                category = intent.getStringExtra("safe_autofill_category").orEmpty(),
                name = intent.getStringExtra("safe_autofill_name").orEmpty(),
                username = intent.getStringExtra("safe_autofill_username").orEmpty(),
                password = intent.getStringExtra("safe_autofill_password").orEmpty(),
                notes = "Captured from Android Autofill",
                updatedAt = 0
            )
        } else null

    private fun consumePendingCapture(): Capture? {
        val prefs = getSharedPreferences("safe_pending_autofill", MODE_PRIVATE)
        val capture = Capture(
            id = "",
            category = prefs.getString("category", "").orEmpty(),
            name = prefs.getString("name", "").orEmpty(),
            username = prefs.getString("username", "").orEmpty(),
            password = prefs.getString("password", "").orEmpty(),
            notes = "Captured from Android Autofill",
            updatedAt = 0
        )
        prefs.edit().clear().apply()
        return if (capture.name.isNotBlank() || capture.username.isNotBlank()) capture else null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        initialCaptureState = captureFromIntent(intent) ?: consumePendingCapture()
        setContent {
            SafeTheme {
                SafeApp(repository = SafeRepository(this), initialCapture = initialCaptureState)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        initialCaptureState = captureFromIntent(intent)
    }
}

private val Navy = Color(0xFF31443D)
private val Sky = Color(0xFFA8C3B6)
private val Soft = Color(0xFFF5F3ED)
private val Amber = Color(0xFFC9A96E)
private val Ocean = Color(0xFF6F9A8B)
private val Indigo = Color(0xFF839A90)
private val Slate = Color(0xFF6B756F)
private val Cream = Color(0xFFFAF8F2)

fun Modifier.sageTexture(): Modifier = this.drawBehind {
    drawRect(Cream)
    val dotColor = Ocean.copy(alpha = 0.055f)
    val spacing = 18.dp.toPx()
    var y = spacing
    while (y < size.height) {
        var x = spacing
        while (x < size.width) {
            drawCircle(dotColor, radius = 1.15f, center = Offset(x, y))
            x += spacing
        }
        y += spacing
    }
    val lineColor = Indigo.copy(alpha = 0.028f)
    for (i in 1..6) {
        val yLine = size.height * i / 7f
        drawLine(lineColor, Offset(0f, yLine), Offset(size.width, yLine - 12f), 1f)
    }
}

@Composable
fun SafeTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = Ocean,
        secondary = Indigo,
        tertiary = Amber,
        surface = Color.White,
        background = Soft,
        primaryContainer = Sky.copy(alpha = 0.18f),
        tertiaryContainer = Amber.copy(alpha = 0.12f),
        onSurface = Navy,
        onBackground = Navy
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun SafeApp(repository: SafeRepository, initialCapture: Capture? = null) {
    var unlocked by remember { mutableStateOf(!repository.hasPin()) }
    var setupNeeded by remember { mutableStateOf(!repository.hasPin()) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, repository) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && repository.hasPin()) {
                unlocked = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (setupNeeded) {
        SetupScreen(repository) {
            setupNeeded = false
            unlocked = true
        }
    } else if (!unlocked) {
        UnlockScreen(repository) { unlocked = true }
    } else {
        MainScreen(repository, initialCapture)
    }
}

@Composable
fun SetupScreen(repository: SafeRepository, onComplete: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var biometric by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFE7EEE8), Sky, Ocean))).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(shape = CircleShape, color = Sky.copy(alpha = 0.15f), modifier = Modifier.size(88.dp)) {
            Icon(Icons.Default.Lock, null, tint = Sky, modifier = Modifier.padding(24.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("Welcome to Safe", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold)
        Text("Create a 4–6 digit PIN", color = Color.White.copy(alpha = 0.75f))
        Spacer(Modifier.height(32.dp))
        PinField(pin, "PIN") { pin = it; error = "" }
        Spacer(Modifier.height(12.dp))
        PinField(confirm, "Confirm PIN") { confirm = it; error = "" }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Enable fingerprint unlock", color = Color.White, modifier = Modifier.weight(1f))
            Switch(checked = biometric, onCheckedChange = { biometric = it })
        }
        if (error.isNotEmpty()) Text(error, color = Color(0xFFFFB4AB))
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                if (pin.length !in 4..6) error = "PIN must contain 4–6 digits"
                else if (pin != confirm) error = "PINs do not match"
                else {
                    repository.setPin(pin)
                    repository.setBiometricEnabled(biometric)
                    onComplete()
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp)
        ) { Text("Create Safe") }
    }
}

@Composable
fun PinField(value: String, label: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) onValueChange(it) },
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Navy,
            unfocusedTextColor = Navy,
            focusedLabelColor = Ocean,
            unfocusedLabelColor = Slate,
            focusedBorderColor = Ocean,
            unfocusedBorderColor = Slate.copy(alpha = 0.55f)
        )
    )
}

@Composable
fun UnlockScreen(repository: SafeRepository, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var biometricAttempted by remember { mutableStateOf(false) }

    fun launchBiometric() {
        if (!repository.biometricEnabled()) return
        if (BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            ) != BiometricManager.BIOMETRIC_SUCCESS
        ) {
            error = "Biometric unlock is unavailable"
            return
        }
        val activity = context as? FragmentActivity
        if (activity != null) {
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        onUnlocked()
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        error = "Use PIN"
                    }
                }
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock Safe")
                    .setSubtitle("Use your fingerprint or face")
                    .setNegativeButtonText("Use PIN")
                    .build()
            )
        }
    }

    LaunchedEffect(Unit) {
        if (!biometricAttempted) {
            biometricAttempted = true
            launchBiometric()
        }
    }

    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFE7EEE8), Sky, Ocean))).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Lock, null, tint = Sky, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(20.dp))
        Text("Unlock Safe", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        Spacer(Modifier.height(24.dp))
        PinField(pin, "PIN") { pin = it }
        if (error.isNotEmpty()) Text(error, color = Color(0xFFFFB4AB))
        Spacer(Modifier.height(20.dp))
        if (repository.biometricEnabled()) {
            OutlinedButton(
                onClick = { launchBiometric() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
            ) {
                Icon(Icons.Default.Fingerprint, null)
                Spacer(Modifier.width(8.dp))
                Text("Use biometrics")
            }
            Spacer(Modifier.height(10.dp))
        }
        Button(
            onClick = {
                if (repository.verifyPin(pin)) onUnlocked() else error = "Incorrect PIN"
            },
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) { Text("Unlock") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(repository: SafeRepository, initialCapture: Capture? = null) {
    val captures by repository.captures().collectAsStateWithLifecycle(initialValue = emptyList())
    var editing by remember(initialCapture) { mutableStateOf(initialCapture) }
    var showEditor by remember(initialCapture) { mutableStateOf(initialCapture != null) }
    var showSettings by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var viewMode by remember { mutableStateOf("Categories") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var categoryAction by remember { mutableStateOf<String?>(null) }
    var captureDelete by remember { mutableStateOf<Capture?>(null) }
    var expandedCategories by remember { mutableStateOf(setOf<String>()) }
    var categoryDialogMode by remember { mutableStateOf("Rename") }
    var categoryName by remember { mutableStateOf("") }
    val categories = captures
        .filter {
            search.isBlank() ||
                it.name.contains(search, true) ||
                it.username.contains(search, true) ||
                it.category.contains(search, true)
        }
        .groupBy { it.category.ifBlank { "Uncategorized" } }
        .let { grouped ->
            buildMap {
                grouped["Uncategorized"]?.let { put("Uncategorized", it) }
                grouped.entries
                    .filter { it.key != "Uncategorized" }
                    .sortedBy { it.key.lowercase() }
                    .forEach { put(it.key, it.value) }
            }
        }
    val categoryNames = categories.keys.toList()

    BackHandler(enabled = selectedCategory != null || showEditor || showSettings || categoryAction != null) {
        when {
            categoryAction != null -> categoryAction = null
            showEditor -> showEditor = false
            showSettings -> showSettings = false
            selectedCategory != null -> selectedCategory = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        selectedCategory ?: "Safe",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold
                    )
                },
                navigationIcon = {
                    if (selectedCategory != null) {
                        IconButton(onClick = { selectedCategory = null }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Soft)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { editing = null; showEditor = true },
                containerColor = Amber,
                contentColor = Navy,
                shape = RoundedCornerShape(18.dp)
            ) { Icon(Icons.Default.Add, contentDescription = "Add capture") }
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().sageTexture().padding(padding).padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    placeholder = { Text("Search your vault") },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Ocean,
                        unfocusedBorderColor = Color(0xFFDADFD8),
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White
                    )
                )
            }
            if (selectedCategory == null) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Categories", "All records").forEach { mode ->
                            FilterChip(
                                selected = viewMode == mode,
                                onClick = { viewMode = mode },
                                label = { Text(mode) },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Ocean,
                                    selectedLabelColor = Color.White
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = viewMode == mode,
                                    borderColor = Color(0xFFDADFD8),
                                    selectedBorderColor = Ocean
                                )
                            )
                        }
                    }
                }
            }

            if (selectedCategory != null) {
                val selectedItems = categories[selectedCategory].orEmpty()
                if (selectedItems.isEmpty()) {
                    item {
                        Text("No records in this category", color = Color.Gray, modifier = Modifier.padding(top = 40.dp))
                    }
                } else {
                    items(selectedItems, key = { it.id }) { capture ->
                        CaptureCard(capture, repository) {
                            editing = capture
                            showEditor = true
                        }
                    }
                }
            } else if (viewMode == "Categories") {
                if (categories.isEmpty()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 120.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.Folder, null, tint = Sky, modifier = Modifier.size(72.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("No categories yet", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                } else {
                    categories.forEach { (category, items) ->
                        item {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .clickable { selectedCategory = category },
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = RoundedCornerShape(12.dp), color = Indigo.copy(alpha = 0.10f), modifier = Modifier.size(44.dp)) {
                                        Icon(Icons.Default.Folder, null, tint = Indigo, modifier = Modifier.padding(12.dp))
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(category, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text("${items.size} ${if (items.size == 1) "record" else "records"}", color = Color.Gray)
                                    }
                                    IconButton(onClick = {
                                        categoryAction = category
                                        categoryDialogMode = "Rename"
                                        categoryName = category
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Rename category")
                                    }
                                    IconButton(onClick = {
                                        categoryAction = category
                                        categoryDialogMode = "Delete"
                                        categoryName = category
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete category", tint = Color(0xFFB42318))
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (categories.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 120.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.Shield, null, tint = Sky, modifier = Modifier.size(72.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("No captures yet", style = MaterialTheme.typography.titleMedium)
                        Text("Add your first password", color = Color.Gray)
                    }
                }
            } else {
                categories.forEach { (category, items) ->
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    expandedCategories = if (category in expandedCategories) {
                                        expandedCategories - category
                                    } else {
                                        expandedCategories + category
                                    }
                                }
                                .padding(top = 18.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                category,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                if (category in expandedCategories) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (category in expandedCategories) "Collapse" else "Expand"
                            )
                        }
                    }
                    if (category in expandedCategories) {
                        items(items, key = { it.id }) { capture ->
                            CaptureCard(capture, repository) {
                                editing = capture
                                showEditor = true
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        CaptureEditor(
            capture = editing,
            repository = repository,
            categories = categoryNames,
            onDismiss = { showEditor = false }
        )
    }
    if (categoryAction != null) {
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { categoryAction = null },
            title = { Text(if (categoryDialogMode == "Rename") "Rename category" else "Delete category") },
            text = {
                if (categoryDialogMode == "Rename") {
                    OutlinedTextField(
                        value = categoryName,
                        onValueChange = { categoryName = it },
                        label = { Text("Category name") },
                        singleLine = true
                    )
                } else {
                    Text("Records will be kept and moved to Uncategorized.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val oldCategory = categoryAction ?: return@TextButton
                    scope.launch {
                        if (categoryDialogMode == "Rename" && categoryName.trim().isNotEmpty()) {
                            repository.renameCategory(oldCategory, categoryName.trim())
                        } else if (categoryDialogMode == "Delete") {
                            repository.deleteCategory(oldCategory)
                        }
                        if (selectedCategory == oldCategory) selectedCategory = null
                        categoryAction = null
                    }
                }) {
                    Text(if (categoryDialogMode == "Rename") "Save" else "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { categoryAction = null }) { Text("Cancel") }
            }
        )
    }
    if (showSettings) {
        SettingsSheet(repository) { showSettings = false }
    }
}

@Composable
fun CaptureCard(capture: Capture, repository: SafeRepository, onClick: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    var deleteRequested by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(12.dp), color = Ocean.copy(alpha = 0.10f), modifier = Modifier.size(44.dp)) {
                Icon(Icons.Default.Key, null, tint = Ocean, modifier = Modifier.padding(12.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(capture.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(capture.username, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                if (visible) Text(capture.password, style = MaterialTheme.typography.bodyMedium)
            }
            Row {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = "Show password"
                    )
                }
                IconButton(onClick = { deleteRequested = true }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete record", tint = Color(0xFFB42318))
                }
            }
        }
    }

    if (deleteRequested) {
        AlertDialog(
            onDismissRequest = { deleteRequested = false },
            title = { Text("Delete record") },
            text = { Text("Are you sure you want to delete \"${capture.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.delete(capture)
                        deleteRequested = false
                    }
                }) { Text("Delete", color = Color(0xFFB42318)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteRequested = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureEditor(
    capture: Capture?,
    repository: SafeRepository,
    categories: List<String>,
    onDismiss: () -> Unit
) {
    var category by remember { mutableStateOf(capture?.category.orEmpty()) }
    var name by remember { mutableStateOf(capture?.name.orEmpty()) }
    var username by remember { mutableStateOf(capture?.username.orEmpty()) }
    var password by remember { mutableStateOf(capture?.password.orEmpty()) }
    var notes by remember { mutableStateOf(capture?.notes.orEmpty()) }
    var passwordVisible by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf("") }
    var categoryExpanded by remember { mutableStateOf(false) }
    var creatingCategory by remember { mutableStateOf(false) }
    var newCategory by remember { mutableStateOf("") }
    var deleteRequested by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val categoryOptions = categories
        .filter { it != "Uncategorized" }
        .distinct()
        .sortedBy { it.lowercase() }
    fun copyToClipboard(label: String, value: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    BackHandler { onDismiss() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text(if (capture == null) "New capture" else "Edit capture", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            ExposedDropdownMenuBox(
                expanded = categoryExpanded,
                onExpandedChange = { categoryExpanded = it }
            ) {
                OutlinedTextField(
                    value = if (creatingCategory) "Create new category" else category.ifBlank { "Uncategorized" },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Category") },
                    leadingIcon = { Icon(Icons.Default.Category, null) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = categoryExpanded,
                    onDismissRequest = { categoryExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Create new category") },
                        onClick = {
                            creatingCategory = true
                            categoryExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Uncategorized") },
                        onClick = {
                            category = ""
                            creatingCategory = false
                            newCategory = ""
                            categoryExpanded = false
                        }
                    )
                    categoryOptions.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option) },
                            onClick = {
                                category = option
                                creatingCategory = false
                                newCategory = ""
                                categoryExpanded = false
                            }
                        )
                    }
                }
            }
            if (creatingCategory) {
                Spacer(Modifier.height(10.dp))
                SafeTextField(newCategory, "New category name", Icons.Default.Category) {
                    newCategory = it
                }
            }
            Spacer(Modifier.height(10.dp))
            SafeTextField(name, "Name", Icons.Default.Label) { name = it }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                leadingIcon = { Icon(Icons.Default.Person, null) },
                trailingIcon = {
                    IconButton(onClick = { copyToClipboard("Username", username) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy username")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                leadingIcon = { Icon(Icons.Default.Lock, null) },
                trailingIcon = {
                    Row {
                        IconButton(onClick = { copyToClipboard("Password", password) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy password")
                        }
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                        }
                    }
                },
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes") },
                leadingIcon = { Icon(Icons.Default.Notes, null) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    if (name.isBlank()) {
                        saveError = "Name is required"
                        return@Button
                    }
                    scope.launch {
                        try {
                            val finalCategory = if (creatingCategory) {
                                newCategory.trim()
                            } else {
                                category.trim()
                            }
                            repository.save(
                                Capture(
                                    id = capture?.id.orEmpty(),
                                    category = finalCategory,
                                    name = name.trim(),
                                    username = username.trim(),
                                    password = password,
                                    notes = notes,
                                    updatedAt = capture?.updatedAt ?: 0
                                )
                            )
                            onDismiss()
                        } catch (e: Exception) {
                            saveError = "Could not save capture"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text("Save") }
            if (saveError.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(saveError, color = Color(0xFFB42318))
            }
            if (capture != null) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { deleteRequested = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFB42318))
                ) { Icon(Icons.Default.Delete, null, tint = Color(0xFFB42318)); Spacer(Modifier.width(8.dp)); Text("Delete") }
            }
        }
    }

    if (deleteRequested && capture != null) {
        AlertDialog(
            onDismissRequest = { deleteRequested = false },
            title = { Text("Delete record") },
            text = { Text("Are you sure you want to delete \"${capture.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.delete(capture)
                        deleteRequested = false
                        onDismiss()
                    }
                }) { Text("Delete", color = Color(0xFFB42318)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteRequested = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun SafeTextField(value: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(repository: SafeRepository, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportPassword by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var biometric by remember { mutableStateOf(repository.biometricEnabled()) }
    var autofillEnabled by remember {
        mutableStateOf(
            try {
                val service = context.getSystemService(AutofillManager::class.java).getAutofillServiceComponentName()
                service?.packageName == context.packageName
            } catch (_: Exception) {
                false
            }
        )
    }

    BackHandler { onDismiss() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException("Could not read file")
                    repository.importEncrypted(bytes, exportPassword)
                    message = "Vault imported"
                } catch (e: Exception) {
                    message = "Import failed: invalid file or password"
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Amber.copy(alpha = 0.12f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Android Autofill", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Fill and save login credentials in supported Android apps.",
                        color = Color.Gray
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (autofillEnabled) "Safe is the active Autofill provider"
                        else "Safe is not the active Autofill provider",
                        color = if (autofillEnabled) Ocean else Color(0xFFB42318),
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            autofillEnabled = false
                            val intent = Intent(
                                Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (autofillEnabled) "Change or verify Autofill provider" else "Set Safe as default Autofill provider")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            val notificationsEnabled = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Amber.copy(alpha = 0.10f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Save notifications", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (notificationsEnabled) "Enabled: Safe can offer to save entered credentials"
                        else "Disabled: enable notifications for the Save login fallback",
                        color = if (notificationsEnabled) Ocean else Color(0xFFB42318)
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                val activity = context as? FragmentActivity
                                if (activity != null) {
                                    ActivityCompat.requestPermissions(
                                        activity,
                                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                        1002
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Allow save notifications") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            val channelId = "safe-save-login"
                            val notificationManager = context.getSystemService(NotificationManager::class.java)
                            notificationManager.createNotificationChannel(
                                NotificationChannel(
                                    channelId,
                                    "Save login with Safe",
                                    NotificationManager.IMPORTANCE_HIGH
                                )
                            )
                            val pendingIntent = PendingIntent.getActivity(
                                context,
                                9001,
                                Intent(context, MainActivity::class.java).apply {
                                    putExtra("safe_autofill_category", "Example")
                                    putExtra("safe_autofill_name", "Example Login")
                                    putExtra("safe_autofill_username", "demo@example.com")
                                    putExtra("safe_autofill_password", "ExamplePassword123")
                                },
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                            val notification = android.app.Notification.Builder(context, channelId)
                                .setSmallIcon(R.mipmap.ic_launcher)
                                .setContentTitle("Save login in Safe")
                                .setContentText("Test notification")
                                .setContentIntent(pendingIntent)
                                .setAutoCancel(true)
                                .build()
                            notificationManager.notify(9001, notification)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Test save notification") }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Fingerprint / face unlock", Modifier.weight(1f))
                Switch(checked = biometric, onCheckedChange = { biometric = it; repository.setBiometricEnabled(it) })
            }
            Spacer(Modifier.height(18.dp))
            Text("Portable encrypted backup", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = exportPassword,
                onValueChange = { exportPassword = it },
                label = { Text("Backup password") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        if (exportPassword.length < 8) {
                            message = "Use a backup password of at least 8 characters"
                            return@OutlinedButton
                        }
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) { repository.exportEncrypted(exportPassword) }
                                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                val file = File(dir, "safe-backup.safe")
                                file.writeBytes(bytes)
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/octet-stream"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Export encrypted Safe backup"))
                                message = "Encrypted backup ready"
                            } catch (e: Exception) {
                                message = "Export failed"
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Export") }
                Button(
                    onClick = {
                        if (exportPassword.length < 8) message = "Enter the backup password first"
                        else importLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Import") }
            }
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(message, color = Color.Gray)
            }
        }
    }
}
