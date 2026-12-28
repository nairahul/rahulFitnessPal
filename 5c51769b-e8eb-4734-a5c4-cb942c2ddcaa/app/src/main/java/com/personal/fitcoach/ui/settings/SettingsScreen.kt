package com.personal.fitcoach.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.personal.fitcoach.data.coach.CoachKeyStore
import com.personal.fitcoach.data.settings.UserSettings
import com.personal.fitcoach.data.settings.UserSettingsStore
import com.personal.fitcoach.domain.coach.CoachErrors
import com.personal.fitcoach.domain.coach.GeminiApi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/** State of the Coach API key card. */
data class CoachKeyUiState(
    val hasKey: Boolean = false,
    val testing: Boolean = false,
    val message: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val store: UserSettingsStore,
    private val keyStore: CoachKeyStore,
    private val api: GeminiApi
) : ViewModel() {
    val settings: StateFlow<UserSettings> = store.settings

    private val _keyState = MutableStateFlow(CoachKeyUiState(hasKey = keyStore.loadKey() != null))
    val keyState: StateFlow<CoachKeyUiState> = _keyState.asStateFlow()

    fun save(age: Int, maxHrOverride: Int?, weeklyGoalKm: Double) {
        store.setAge(age)
        store.setMaxHrOverride(maxHrOverride)
        store.setWeeklyGoalKm(weeklyGoalKm)
    }

    fun saveModels(primary: String, fallback: String) {
        store.setCoachModels(primary, fallback)
    }

    /** Encrypts the key with the Keystore key and stores it. */
    fun saveKey(raw: String) {
        val key = raw.trim()
        if (key.isEmpty()) {
            _keyState.update { it.copy(message = "Enter an API key first.") }
            return
        }
        try {
            keyStore.saveKey(key)
            val readBack = keyStore.loadKey()
            _keyState.update {
                it.copy(
                    hasKey = readBack != null,
                    message = if (readBack == key) {
                        "Key saved. It is encrypted with an Android Keystore key."
                    } else {
                        "The key was saved but could not be read back."
                    }
                )
            }
        } catch (t: Throwable) {
            _keyState.update { it.copy(message = "Could not save the key: ${t.message ?: "unknown error"}") }
        }
    }

    fun deleteKey() {
        keyStore.deleteKey()
        _keyState.value = CoachKeyUiState(hasKey = false, message = "Key deleted.")
    }

    /** Checks the key and both model IDs with GET models/{id}. */
    fun testKey() {
        if (_keyState.value.testing) return
        val key = keyStore.loadKey()
        if (key == null) {
            _keyState.update { it.copy(hasKey = false, message = "No key saved. Type a key and press Save key first.") }
            return
        }
        viewModelScope.launch {
            _keyState.update { it.copy(testing = true, message = "Testing key and model IDs...") }
            val current = store.settings.value
            val results = listOf(current.coachModelPrimary, current.coachModelFallback).distinct().map { model ->
                try {
                    api.getModel(model, key)
                    "$model: OK"
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    "$model: ${CoachErrors.shortMessage(t)}"
                }
            }
            val allOk = results.all { it.endsWith(": OK") }
            _keyState.update {
                it.copy(
                    hasKey = keyStore.loadKey() != null,
                    testing = false,
                    message = (if (allOk) "Key works. " else "Test failed. ") + results.joinToString(". ")
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val keyState by viewModel.keyState.collectAsStateWithLifecycle()
    var ageText by rememberSaveable(settings.age) { mutableStateOf(settings.age.toString()) }
    var maxHrText by rememberSaveable(settings.maxHrOverride) {
        mutableStateOf(settings.maxHrOverride?.toString().orEmpty())
    }
    var goalText by rememberSaveable(settings.weeklyGoalKm) {
        mutableStateOf(formatGoalKm(settings.weeklyGoalKm))
    }
    var apiKeyInput by rememberSaveable { mutableStateOf("") }
    var primaryModelText by rememberSaveable(settings.coachModelPrimary) {
        mutableStateOf(settings.coachModelPrimary)
    }
    var fallbackModelText by rememberSaveable(settings.coachModelFallback) {
        mutableStateOf(settings.coachModelFallback)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val age = ageText.trim().toIntOrNull()
    val ageValid = age != null && age in UserSettings.MIN_AGE..UserSettings.MAX_AGE
    val maxHrTrimmed = maxHrText.trim()
    val maxHrValue = maxHrTrimmed.toIntOrNull()
    val maxHrValid = maxHrTrimmed.isEmpty() ||
        (maxHrValue != null && maxHrValue in UserSettings.MIN_MAX_HR..UserSettings.MAX_MAX_HR)
    val goalTrimmed = goalText.trim()
    val goalValue = goalTrimmed.toDoubleOrNull()
    val goalValid = goalValue != null &&
        goalValue in UserSettings.MIN_WEEKLY_GOAL_KM..UserSettings.MAX_WEEKLY_GOAL_KM
    val dirty = (ageValid && age != settings.age) ||
        (maxHrTrimmed.isEmpty() && settings.maxHrOverride != null) ||
        (maxHrTrimmed.isNotEmpty() && maxHrValid && maxHrValue != settings.maxHrOverride) ||
        (goalValid && goalValue != settings.weeklyGoalKm)

    val primaryTrimmed = primaryModelText.trim()
    val fallbackTrimmed = fallbackModelText.trim()
    val primaryValid = UserSettings.isValidModelId(primaryTrimmed)
    val fallbackValid = UserSettings.isValidModelId(fallbackTrimmed)
    val modelsDirty = primaryTrimmed != settings.coachModelPrimary ||
        fallbackTrimmed != settings.coachModelFallback

    val previewMaxHr = when {
        maxHrTrimmed.isNotEmpty() && maxHrValid && maxHrValue != null -> maxHrValue
        maxHrTrimmed.isEmpty() && ageValid && age != null -> 220 - age
        else -> settings.maxHr
    }
    val previewIsOverride = maxHrTrimmed.isNotEmpty() && maxHrValid

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("Settings") }) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Heart rate", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = ageText,
                        onValueChange = { ageText = it.filter { ch -> ch.isDigit() }.take(3) },
                        label = { Text("Age") },
                        supportingText = {
                            Text(
                                if (ageValid) "Used for the 220 − age estimate."
                                else "Enter an age from ${UserSettings.MIN_AGE} to ${UserSettings.MAX_AGE}."
                            )
                        },
                        isError = !ageValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = maxHrText,
                        onValueChange = { maxHrText = it.filter { ch -> ch.isDigit() }.take(3) },
                        label = { Text("Max heart rate (optional)") },
                        placeholder = { Text(settings.estimatedMaxHr.toString()) },
                        supportingText = {
                            Text(
                                if (maxHrValid) "Leave empty to use the estimate (220 − age)."
                                else "Enter a value from ${UserSettings.MIN_MAX_HR} to ${UserSettings.MAX_MAX_HR}."
                            )
                        },
                        isError = !maxHrValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = goalText,
                        onValueChange = { text ->
                            goalText = text.filter { ch -> ch.isDigit() || ch == '.' }.take(6)
                        },
                        label = { Text("Weekly run goal (km)") },
                        supportingText = {
                            Text(
                                if (goalValid) {
                                    "Running distance target for each week (Monday to Sunday)."
                                } else {
                                    "Enter a value from ${UserSettings.MIN_WEEKLY_GOAL_KM.toInt()} " +
                                        "to ${UserSettings.MAX_WEEKLY_GOAL_KM.toInt()} km."
                                }
                            )
                        },
                        isError = !goalValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Max HR for zones: $previewMaxHr bpm",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = if (previewIsOverride) {
                                    "Value set by you."
                                } else {
                                    "Estimate: 220 − age. This is not a medical measurement."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val a = age
                            val goal = goalValue
                            if (a == null || goal == null || !ageValid || !maxHrValid || !goalValid) {
                                return@Button
                            }
                            viewModel.save(
                                age = a,
                                maxHrOverride = if (maxHrTrimmed.isEmpty()) null else maxHrValue,
                                weeklyGoalKm = goal
                            )
                            scope.launch { snackbarHostState.showSnackbar("Settings saved") }
                        },
                        enabled = dirty && ageValid && maxHrValid && goalValid,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save") }
                }
            }

            CoachCard(
                settings = settings,
                keyState = keyState,
                apiKeyInput = apiKeyInput,
                onApiKeyChange = { apiKeyInput = it },
                primaryModel = primaryModelText,
                onPrimaryModelChange = { primaryModelText = it },
                fallbackModel = fallbackModelText,
                onFallbackModelChange = { fallbackModelText = it },
                primaryValid = primaryValid,
                fallbackValid = fallbackValid,
                modelsDirty = modelsDirty,
                onSaveKey = {
                    viewModel.saveKey(apiKeyInput)
                    apiKeyInput = ""
                },
                onTestKey = viewModel::testKey,
                onDeleteKey = viewModel::deleteKey,
                onSaveModels = {
                    viewModel.saveModels(primaryTrimmed, fallbackTrimmed)
                    scope.launch { snackbarHostState.showSnackbar("Model IDs saved") }
                }
            )

            Text(
                text = "Heart rate zones use percent of max HR: 50–60 %, 60–70 %, 70–80 %, 80–90 % and 90–100 %.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CoachCard(
    settings: UserSettings,
    keyState: CoachKeyUiState,
    apiKeyInput: String,
    onApiKeyChange: (String) -> Unit,
    primaryModel: String,
    onPrimaryModelChange: (String) -> Unit,
    fallbackModel: String,
    onFallbackModelChange: (String) -> Unit,
    primaryValid: Boolean,
    fallbackValid: Boolean,
    modelsDirty: Boolean,
    onSaveKey: () -> Unit,
    onTestKey: () -> Unit,
    onDeleteKey: () -> Unit,
    onSaveModels: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Coach (Google Gemini)", style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (keyState.hasKey) {
                    "An API key is saved. It is encrypted with an Android Keystore key, kept out of backups and never written to logs."
                } else {
                    "No API key saved. Create a key in Google AI Studio, then paste it here."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = onApiKeyChange,
                label = { Text("Gemini API key") },
                placeholder = {
                    Text(if (keyState.hasKey) "Type a new key to replace the saved key" else "Paste your API key")
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                enabled = !keyState.testing,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onSaveKey,
                    enabled = apiKeyInput.isNotBlank() && !keyState.testing,
                    modifier = Modifier.weight(1f)
                ) { Text("Save key") }
                OutlinedButton(
                    onClick = onTestKey,
                    enabled = keyState.hasKey && !keyState.testing,
                    modifier = Modifier.weight(1f)
                ) { Text(if (keyState.testing) "Testing..." else "Test key") }
            }
            TextButton(
                onClick = onDeleteKey,
                enabled = keyState.hasKey && !keyState.testing
            ) { Text("Delete key") }
            val message = keyState.message
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (message.startsWith("Test failed") || message.startsWith("Could not")) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            OutlinedTextField(
                value = primaryModel,
                onValueChange = onPrimaryModelChange,
                label = { Text("Primary model ID") },
                supportingText = {
                    Text(
                        if (primaryValid) "Default: ${UserSettings.DEFAULT_COACH_MODEL}. Used first."
                        else "Use letters, digits, dots, dashes or underscores only (no spaces, no 'models/')."
                    )
                },
                isError = !primaryValid,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = fallbackModel,
                onValueChange = onFallbackModelChange,
                label = { Text("Fallback model ID") },
                supportingText = {
                    Text(
                        if (fallbackValid) "Default: ${UserSettings.DEFAULT_COACH_FALLBACK}. Used once when the primary model is rate-limited."
                        else "Use letters, digits, dots, dashes or underscores only (no spaces, no 'models/')."
                    )
                },
                isError = !fallbackValid,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = onSaveModels,
                enabled = modelsDirty && primaryValid && fallbackValid,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save model IDs") }
        }
    }
}

private fun formatGoalKm(km: Double): String =
    if (km == Math.floor(km)) {
        km.toInt().toString()
    } else {
        String.format(Locale.UK, "%.1f", km)
    }
