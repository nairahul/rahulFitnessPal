package com.personal.fitcoach.ui.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fitcoach.data.coach.CoachChatMessage
import com.personal.fitcoach.data.coach.CoachChatRole
import com.personal.fitcoach.ui.components.LoadingState

private val SUGGESTIONS = listOf(
    "What was my longest run and when?",
    "How has my sleep been this week?",
    "How is my training load this week?"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoachScreen(
    onOpenSettings: () -> Unit,
    viewModel: CoachViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    // The key may have changed in Settings while this screen was away.
    LaunchedEffect(Unit) { viewModel.refreshKeyState() }
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.size - 1)
    }

    fun submit(text: String) {
        val question = text.trim()
        if (question.isEmpty() || !state.canType) return
        input = ""
        viewModel.send(question)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Coach") },
                actions = {
                    if (state.messages.isNotEmpty()) {
                        TextButton(onClick = viewModel::clearChat, enabled = !state.busy) {
                            Text("Clear chat")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            when {
                state.loading -> LoadingState(message = "Loading chat", modifier = Modifier.fillMaxSize())
                !state.noticeAccepted -> NoticeCard(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    onAccept = viewModel::acceptNotice
                )
                else -> {
                    if (!state.hasKey) {
                        NoKeyCard(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            onOpenSettings = onOpenSettings
                        )
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (state.messages.isEmpty()) {
                            item(key = "intro") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Ask about your runs, recovery and training. " +
                                            "The coach reads your saved activities and health data. " +
                                            "It does not get your GPS route or exact location.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Suggestions(enabled = state.canType, onPick = ::submit)
                                }
                            }
                        }
                        items(items = state.messages, key = { it.id }) { message ->
                            MessageBubble(message)
                        }
                        if (state.busy) {
                            item(key = "progress") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.width(18.dp).height(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = state.progress.ifBlank { "Thinking..." },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    InputRow(
                        value = input,
                        onValueChange = { input = it },
                        enabled = state.canType,
                        onSend = { submit(input) }
                    )
                }
            }
        }
    }
}

@Composable
private fun NoticeCard(onAccept: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Before you use the Coach", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "The Coach uses the Google Gemini API. Your question, the saved chat and " +
                    "the tool results (activity summaries, splits, zones, notes, recovery data) " +
                    "are sent to Google.",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "On the free tier, Google may use and review this data to improve its products. " +
                    "Do not send personal details that you do not want reviewed.",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "Route points and raw coordinates are never sent. The weather tool uses " +
                    "rounded coordinates on the phone and sends only the weather result to Gemini.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onAccept,
                modifier = Modifier.fillMaxWidth()
            ) { Text("I understand") }
        }
    }
}

@Composable
private fun NoKeyCard(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "No API key saved",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Text(
                text = "Add your Google AI Studio API key in Settings to use the Coach.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Button(onClick = onOpenSettings) { Text("Open Settings") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Suggestions(enabled: Boolean, onPick: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SUGGESTIONS.forEach { suggestion ->
            SuggestionChip(
                onClick = { onPick(suggestion) },
                enabled = enabled,
                label = { Text(suggestion) }
            )
        }
    }
}

@Composable
private fun MessageBubble(message: CoachChatMessage) {
    val isUser = message.role == CoachChatRole.USER
    val container = when {
        message.isError -> MaterialTheme.colorScheme.errorContainer
        isUser -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when {
        message.isError -> MaterialTheme.colorScheme.onErrorContainer
        isUser -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = container,
            contentColor = content,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.88f else 0.96f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (message.isError) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = content)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Coach could not answer",
                            style = MaterialTheme.typography.labelMedium,
                            color = content
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(text = message.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun InputRow(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onSend: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            enabled = enabled,
            placeholder = { Text("Ask your coach...") },
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() })
        )
        FilledIconButton(
            onClick = onSend,
            enabled = enabled && value.isNotBlank()
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
}
