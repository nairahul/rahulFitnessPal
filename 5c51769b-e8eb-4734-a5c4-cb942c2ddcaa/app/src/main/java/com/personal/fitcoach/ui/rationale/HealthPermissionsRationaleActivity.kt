package com.personal.fitcoach.ui.rationale

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.personal.fitcoach.ui.theme.FitCoachTheme

/**
 * Shown when Health Connect sends ACTION_SHOW_PERMISSIONS_RATIONALE (or the Android 14+
 * VIEW_PERMISSION_USAGE intent). It explains why the app reads health data.
 */
class HealthPermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FitCoachTheme {
                RationaleContent()
            }
        }
    }
}

@Composable
private fun RationaleContent() {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            Text(
                text = "Health data permissions",
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = "RahulFitnessPal is a private app for one person. It reads exercise, heart rate, " +
                    "steps, sleep and related health records from Health Connect only to show them " +
                    "on this phone. The app has no backend. It does not upload, sell or share your " +
                    "health data. It has no analytics, ads or accounts. You can remove access at any " +
                    "time in the Health Connect app.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 16.dp)
            )
        }
    }
}
