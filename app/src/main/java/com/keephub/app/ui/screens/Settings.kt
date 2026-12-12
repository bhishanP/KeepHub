package com.keephub.app.ui.screens

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.keephub.app.BuildConfig
import com.keephub.core.data.net.GeminiTestResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit = {},
    vm: SettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lang by vm.translationLang.collectAsState(initial = "en")
    val goal by vm.dailyGoal.collectAsState(initial = 20)
    val modes by vm.quizModes.collectAsState(initial = setOf("MCQ", "TYPE", "CLOZE", "AUDIO"))
    val hour by vm.notifyHour.collectAsState(initial = 19)
    val isReminderActive by vm.isReminderActive.collectAsState()
    val geminiApiKey by vm.geminiApiKey.collectAsState(initial = "")
    val dailyLevel by vm.dailyWordsLevel.collectAsState(initial = "INTERMEDIATE")
    val dailyAutoAdd by vm.dailyWordsAutoAdd.collectAsState(initial = true)
    val themeMode by vm.themeMode.collectAsState(initial = "system")
    val dynamicColor by vm.dynamicColor.collectAsState(initial = true)
    val totalWordsCount by vm.totalWordsCount.collectAsState()
    val difficultWordsCount by vm.difficultWordsCount.collectAsState()
    var showResetConfirm by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    val areNotificationsEnabled = remember(context) {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                // --- Study ---
                SettingsCategoryHeader("Study")
                SettingsGroupSurface {
                    // Daily Review Goal
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Daily review goal",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Words to practice each day",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            CompactStepper(
                                valueLabel = "$goal",
                                onDecrement = { vm.setGoal(maxOf(1, goal - 5)) },
                                onIncrement = { vm.setGoal(minOf(100, goal + 5)) },
                                decrementEnabled = goal > 1,
                                incrementEnabled = goal < 100,
                                decrementDesc = "Decrease goal by 5",
                                incrementDesc = "Increase goal by 5"
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(5, 10, 20, 30, 50).forEach { presetGoal ->
                                FilterChip(
                                    selected = goal == presetGoal,
                                    onClick = {
                                        vm.setGoal(presetGoal)
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Daily goal set to $presetGoal words")
                                        }
                                    },
                                    label = { Text("$presetGoal words") }
                                )
                            }
                        }
                    }

                    SettingsGroupDivider()

                    // Quiz Modes
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "Quiz modes",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Question types included in reviews",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val chipItems = listOf(
                                Triple("MCQ", "MCQ", Icons.AutoMirrored.Outlined.FormatListBulleted),
                                Triple("TYPE", "Typing", Icons.Outlined.Keyboard),
                                Triple("CLOZE", "Fill blank", Icons.Outlined.TextFields),
                                Triple("AUDIO", "Audio", Icons.Outlined.Headphones)
                            )
                            chipItems.forEach { (key, label, icon) ->
                                val selected = modes.contains(key)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        val next = !selected
                                        scope.launch {
                                            vm.toggleMode(key, next)
                                            snackbarHostState.showSnackbar(
                                                if (next) "Enabled $label" else "Disabled $label"
                                            )
                                        }
                                    },
                                    label = { Text(label) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                // --- Daily 5 Words ---
                SettingsCategoryHeader("Daily 5 words")
                SettingsGroupSurface {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "Vocabulary level",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "CEFR difficulty for daily suggested words",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val levels = listOf(
                                Triple("BEGINNER", "Beginner", "A1-A2"),
                                Triple("INTERMEDIATE", "Intermediate", "B1-B2"),
                                Triple("ADVANCED", "Advanced", "C1-C2 / GRE")
                            )
                            levels.forEach { (code, title, cefr) ->
                                FilterChip(
                                    selected = dailyLevel.equals(code, ignoreCase = true),
                                    onClick = {
                                        vm.setDailyWordsLevel(code)
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Vocabulary level set to $title ($cefr)")
                                        }
                                    },
                                    label = { Text("$title ($cefr)") }
                                )
                            }
                        }
                    }

                    SettingsGroupDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-add to vocabulary",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Enroll today's 5 words automatically unless skipped",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Switch(
                            checked = dailyAutoAdd,
                            onCheckedChange = { vm.setDailyWordsAutoAdd(it) },
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                }

                // --- Appearance ---
                SettingsCategoryHeader("Appearance")
                SettingsGroupSurface {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "Theme",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(10.dp))

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            val themeOptions = listOf(
                                Triple("system", "System", Icons.Outlined.BrightnessAuto),
                                Triple("light", "Light", Icons.Outlined.LightMode),
                                Triple("dark", "Dark", Icons.Outlined.DarkMode)
                            )
                            themeOptions.forEachIndexed { index, (modeKey, label, icon) ->
                                SegmentedButton(
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = themeOptions.size),
                                    onClick = { vm.setThemeMode(modeKey) },
                                    selected = themeMode == modeKey,
                                    icon = {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }

                    SettingsGroupDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Dynamic Color",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Match wallpaper palette on Android 12+",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Switch(
                            checked = dynamicColor,
                            onCheckedChange = { vm.setDynamicColor(it) },
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                }

                // --- Reminders ---
                SettingsCategoryHeader("Reminders")
                SettingsGroupSurface {
                    Column(Modifier.padding(16.dp)) {
                        if (!areNotificationsEnabled) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp)
                                    .clickable {
                                        val intent = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                        context.startActivity(intent)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.NotificationsOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Notifications are disabled",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = "Tap to allow notifications in Android settings",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Daily reminder time",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when (hour) {
                                        in 5..11 -> "Morning reminder"
                                        in 12..16 -> "Afternoon reminder"
                                        in 17..20 -> "Evening reminder"
                                        else -> "Night reminder"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            CompactStepper(
                                valueLabel = "${hour.toString().padStart(2, '0')}:00",
                                onDecrement = {
                                    val newH = if (hour == 0) 23 else hour - 1
                                    vm.setHour(newH)
                                },
                                onIncrement = {
                                    val newH = if (hour == 23) 0 else hour + 1
                                    vm.setHour(newH)
                                },
                                decrementDesc = "Step 1 hour earlier",
                                incrementDesc = "Step 1 hour later"
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val timePresets = listOf(
                                Triple(8, "Morning", "08:00"),
                                Triple(12, "Noon", "12:00"),
                                Triple(18, "Evening", "18:00"),
                                Triple(21, "Night", "21:00")
                            )
                            timePresets.forEach { (presetH, label, timeStr) ->
                                FilterChip(
                                    selected = hour == presetH,
                                    onClick = {
                                        vm.setHour(presetH)
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Reminder scheduled for $timeStr")
                                        }
                                    },
                                    label = { Text("$label $timeStr") }
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        SettingsGroupDivider()
                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isReminderActive) Icons.Outlined.Check else Icons.Outlined.AccessTime,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isReminderActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                )
                                Text(
                                    text = if (isReminderActive) "Reminder active" else "Scheduling...",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isReminderActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    val sent = vm.sendTestNotification()
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (sent) "Test notification sent! Check your notification bar."
                                            else "Notifications are disabled in Android Settings."
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Notifications,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Send Test", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                // --- AI & Integrations ---
                val geminiRequester = remember { BringIntoViewRequester() }
                val imeVisible = WindowInsets.isImeVisible
                LaunchedEffect(imeVisible) {
                    if (imeVisible) {
                        geminiRequester.bringIntoView()
                    }
                }

                SettingsCategoryHeader("Gemini AI")
                SettingsGroupSurface {
                    var keyInput by remember(geminiApiKey) { mutableStateOf(geminiApiKey) }
                    var showKey by remember { mutableStateOf(false) }
                    var isTesting by remember { mutableStateOf(false) }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .bringIntoViewRequester(geminiRequester)
                    ) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            singleLine = true,
                            label = { Text("Google Gemini API Key") },
                            placeholder = { Text("AIzaSy...") },
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done
                            ),
                            trailingIcon = {
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(
                                        imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (showKey) "Hide API key" else "Show API key"
                                    )
                                }
                            },
                            supportingText = {
                                Text("Free at aistudio.google.com. Blank uses offline dictionary.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { focusState ->
                                    if (focusState.isFocused) {
                                        scope.launch {
                                            delay(200)
                                            geminiRequester.bringIntoView()
                                        }
                                    }
                                }
                        )

                        Spacer(Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (geminiApiKey.isNotBlank()) Icons.Outlined.Check else Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (geminiApiKey.isNotBlank())
                                        MaterialTheme.colorScheme.primary
                                    else
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (geminiApiKey.isNotBlank()) "AI Active" else "Offline Mode",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (geminiApiKey.isNotBlank())
                                        MaterialTheme.colorScheme.primary
                                    else
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (keyInput.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                isTesting = true
                                                when (val result = vm.testGeminiConnectionDetailed(keyInput)) {
                                                    is GeminiTestResult.Success -> {
                                                        snackbarHostState.showSnackbar(
                                                            "Gemini connected successfully (${result.modelUsed})!"
                                                        )
                                                    }
                                                    is GeminiTestResult.Failure -> {
                                                        snackbarHostState.showSnackbar(
                                                            result.message,
                                                            duration = SnackbarDuration.Long
                                                        )
                                                    }
                                                }
                                                isTesting = false
                                            }
                                        },
                                        enabled = !isTesting,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        if (isTesting) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text("Test Key", style = MaterialTheme.typography.labelMedium)
                                    }
                                }

                                FilledTonalButton(
                                    onClick = {
                                        scope.launch {
                                            val cleaned = vm.sanitizeApiKey(keyInput)
                                            vm.setGeminiApiKey(cleaned)
                                            snackbarHostState.showSnackbar(
                                                if (cleaned.isNotBlank()) "Gemini API key saved!" else "Gemini API key removed. Using offline fallback."
                                            )
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("Save", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }

                // --- Progress & Data ---
                SettingsCategoryHeader("Progress & Data")
                SettingsGroupSurface {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "Vocabulary overview",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "$totalWordsCount ${if (totalWordsCount == 1) "word" else "words"} saved • $difficultWordsCount need extra practice",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(Modifier.height(12.dp))
                        SettingsGroupDivider()
                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Reset review progress",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Clears SRS intervals, streak, and review history; keeps saved words",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            OutlinedButton(
                                onClick = { showResetConfirm = true },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.padding(start = 12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Reset", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                // --- Translation (hidden if feature off) ---
                AnimatedVisibility(visible = com.keephub.core.data.BuildConfig.ENABLE_TRANSLATION) {
                    val translationRequester = remember { BringIntoViewRequester() }
                    Column {
                        SettingsCategoryHeader("Translation")
                        SettingsGroupSurface {
                            var edit by remember(lang) { mutableStateOf(lang) }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                                    .bringIntoViewRequester(translationRequester)
                            ) {
                                OutlinedTextField(
                                    value = edit,
                                    onValueChange = { edit = it },
                                    singleLine = true,
                                    label = { Text("Target language code") },
                                    leadingIcon = { Icon(Icons.Outlined.Translate, contentDescription = null) },
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.None,
                                        autoCorrectEnabled = false,
                                        imeAction = ImeAction.Done
                                    ),
                                    supportingText = { Text("Use ISO code like “hi”, “es”, “fr”.") },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { focusState ->
                                            if (focusState.isFocused) {
                                                scope.launch {
                                                    delay(200)
                                                    translationRequester.bringIntoView()
                                                }
                                            }
                                        }
                                )
                                Spacer(Modifier.height(8.dp))
                                FilledTonalButton(
                                    onClick = {
                                        scope.launch {
                                            vm.setLang(edit.trim().lowercase())
                                            snackbarHostState.showSnackbar("Saved translation language: ${edit.trim().lowercase()}")
                                        }
                                    }
                                ) { Text("Save language") }
                            }
                        }
                    }
                }

                // --- About & Privacy ---
                SettingsCategoryHeader("About & Privacy")
                SettingsGroupSurface {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPrivacyDialog = true }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Data & privacy",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Local-first storage; optional dictionary & BYOK AI lookups",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "View data and privacy details",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }

                    SettingsGroupDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Version",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.navigationBarsPadding())
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Data & Privacy") },
            text = {
                Text(
                    "• Local storage: Your saved words, review progress, and study history stay on your device.\n\n" +
                        "• Dictionary lookups: When enriching words, KeepHub fetches definitions from Free Dictionary API (api.dictionaryapi.dev).\n\n" +
                        "• Optional AI features: If you add a Gemini API key, requests are sent directly from your device to Google's Gemini API using your key. Your key is stored locally and excluded from cloud backups.\n\n" +
                        "• No ads, analytics, or third-party tracking SDKs."
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset review progress?") },
            text = {
                Text("This clears spaced-repetition intervals, quiz history, and your study streak. Your saved words will remain intact.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        vm.resetReviewProgress {
                            scope.launch {
                                snackbarHostState.showSnackbar("Review progress has been reset.")
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsCategoryHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingsGroupSurface(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsGroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        thickness = 0.5.dp
    )
}

@Composable
private fun CompactStepper(
    valueLabel: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    decrementEnabled: Boolean = true,
    incrementEnabled: Boolean = true,
    decrementDesc: String,
    incrementDesc: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        FilledTonalIconButton(
            onClick = onDecrement,
            enabled = decrementEnabled
        ) {
            Icon(Icons.Outlined.Remove, contentDescription = decrementDesc, modifier = Modifier.size(18.dp))
        }

        Text(
            text = valueLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 6.dp)
        )

        FilledTonalIconButton(
            onClick = onIncrement,
            enabled = incrementEnabled
        ) {
            Icon(Icons.Outlined.Add, contentDescription = incrementDesc, modifier = Modifier.size(18.dp))
        }
    }
}
