package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.ServerConfig
import com.example.service.WebSyncRepository
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AppBackground
import com.example.ui.theme.GetGreen
import com.example.ui.theme.GetGreenBg
import com.example.ui.theme.IceBlueSurface
import com.example.ui.theme.NavyPrimary
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.PayRed
import com.example.ui.theme.PayRedBg
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftBlueSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.ConnectionTestState
import com.example.ui.viewmodel.MainViewModel

@Composable
fun ServerConfigScreen(
    viewModel: MainViewModel,
    uploadAfterSave: Boolean,
    onBack: () -> Unit
) {
    val savedConfig by viewModel.serverConfig.collectAsStateWithLifecycle()
    val testState by viewModel.connectionTestState.collectAsStateWithLifecycle()

    var apiBaseUrl by remember(savedConfig) { mutableStateOf(savedConfig?.apiBaseUrl.orEmpty()) }
    var apiToken by remember(savedConfig) { mutableStateOf(savedConfig?.apiToken.orEmpty()) }
    var dbHost by remember(savedConfig) { mutableStateOf(savedConfig?.dbHost.orEmpty()) }
    var dbPort by remember(savedConfig) { mutableStateOf(savedConfig?.dbPort?.ifBlank { "3306" } ?: "3306") }
    var dbName by remember(savedConfig) { mutableStateOf(savedConfig?.dbName.orEmpty()) }
    var dbUsername by remember(savedConfig) { mutableStateOf(savedConfig?.dbUsername.orEmpty()) }
    var dbPassword by remember(savedConfig) { mutableStateOf(savedConfig?.dbPassword.orEmpty()) }

    var showPassword by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.resetConnectionTestState()
    }

    fun currentFormConfig(): ServerConfig = ServerConfig(
        dbHost = dbHost.trim(),
        dbPort = dbPort.trim().ifBlank { "3306" },
        dbName = dbName.trim(),
        dbUsername = dbUsername.trim(),
        dbPassword = dbPassword,
        apiBaseUrl = apiBaseUrl.trim().removeSuffix("/"),
        apiToken = apiToken.trim()
    )

    fun validateForSave(config: ServerConfig): String? {
        if (config.apiBaseUrl.isBlank()) {
            return "PHP API / Server URL লিখুন (e.g., https://yourdomain.com/mess2/php)"
        }
        if (!config.apiBaseUrl.startsWith("https://", ignoreCase = true)) {
            return "নিরাপত্তার জন্য HTTPS URL আবশ্যক (https://...)"
        }
        if (WebSyncRepository.resolveEndpointUrl(config.apiBaseUrl, "upload.php").isFailure) {
            return "সঠিক PHP API / Server URL লিখুন"
        }
        if (config.apiToken.isBlank()) {
            return "API Upload Token লিখুন (php/config.php-এর সাথে মিল থাকতে হবে)"
        }
        if (config.dbHost.isBlank()) {
            return "Database Host Name / IP Address লিখুন"
        }
        val portInt = config.dbPort.toIntOrNull()
        if (portInt == null || portInt !in 1..65535) {
            return "সঠিক Database Port লিখুন (যেমন: 3306)"
        }
        if (config.dbName.isBlank()) {
            return "Database Name লিখুন"
        }
        if (config.dbUsername.isBlank()) {
            return "Database Username লিখুন"
        }
        return null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavyPrimary)
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("server_config_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = PureWhite
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Server Configuration",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = PureWhite
                )
                Text(
                    text = "PHP API & MySQL ওয়েব সিঙ্ক সেটিংস",
                    style = MaterialTheme.typography.bodySmall,
                    color = SoftBlueSurface
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Security notice banner
            Surface(
                color = IceBlueSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = NavyPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Secure HTTPS & Encrypted Device Storage",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = NavyPrimary
                        )
                        Text(
                            text = "আপনার সেটিংস ফোনে এনক্রিপ্ট করে সংরক্ষিত থাকবে। আপলোডের সময় শুধুমাত্র HTTPS PHP API ও API Token ব্যবহৃত হয় — MySQL পাসওয়ার্ড কখনোই রিকোয়েস্ট বা লগে পাঠানো হয় না।",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            // Card 1: PHP API Connection
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = PureWhite),
                border = BorderStroke(1.dp, OutlineSubtle.copy(alpha = 0.55f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SoftBlueSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CloudDone, contentDescription = null, tint = NavyPrimary, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("PHP API / Server Endpoint", style = MaterialTheme.typography.titleMedium, color = NavyPrimary)
                            Text("Backup File: ${WebSyncRepository.FIXED_BACKUP_FILE_NAME}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                    }

                    OutlinedTextField(
                        value = apiBaseUrl,
                        onValueChange = {
                            apiBaseUrl = it
                            validationError = null
                        },
                        label = { Text("PHP API / Server URL (HTTPS)") },
                        placeholder = { Text("https://yourdomain.com/mess2/php") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_api_url_input")
                    )

                    OutlinedTextField(
                        value = apiToken,
                        onValueChange = {
                            apiToken = it
                            validationError = null
                        },
                        label = { Text("API Upload Token") },
                        placeholder = { Text("Server php/config.php API token") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showToken) "Hide token" else "Show token"
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_api_token_input")
                    )
                }
            }

            // Card 2: MySQL Database Settings
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = PureWhite),
                border = BorderStroke(1.dp, OutlineSubtle.copy(alpha = 0.55f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SoftBlueSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Storage, contentDescription = null, tint = NavyPrimary, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("MySQL Database Configuration", style = MaterialTheme.typography.titleMedium, color = NavyPrimary)
                            Text("Saved securely on device • Server uses php/config.php", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = dbHost,
                            onValueChange = {
                                dbHost = it
                                validationError = null
                            },
                            label = { Text("Database Host / IP") },
                            placeholder = { Text("localhost") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.7f)
                                .testTag("server_config_db_host_input")
                        )
                        OutlinedTextField(
                            value = dbPort,
                            onValueChange = {
                                dbPort = it.filter { ch -> ch.isDigit() }.take(5)
                                validationError = null
                            },
                            label = { Text("Port") },
                            placeholder = { Text("3306") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("server_config_db_port_input")
                        )
                    }

                    OutlinedTextField(
                        value = dbName,
                        onValueChange = {
                            dbName = it
                            validationError = null
                        },
                        label = { Text("Database Name") },
                        placeholder = { Text("messer_hisab_db") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_db_name_input")
                    )

                    OutlinedTextField(
                        value = dbUsername,
                        onValueChange = {
                            dbUsername = it
                            validationError = null
                        },
                        label = { Text("Database Username") },
                        placeholder = { Text("db_user") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_db_user_input")
                    )

                    OutlinedTextField(
                        value = dbPassword,
                        onValueChange = {
                            dbPassword = it
                            validationError = null
                        },
                        label = { Text("Database Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "Hide password" else "Show password"
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_db_pass_input")
                    )
                }
            }

            // Validation Error Banner
            validationError?.let { err ->
                Surface(
                    color = PayRedBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PayRed.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = PayRed, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = PayRed)
                    }
                }
            }

            // Connection Test Status Banner
            when (val state = testState) {
                ConnectionTestState.Idle -> Unit
                ConnectionTestState.Testing -> {
                    Surface(
                        color = IceBlueSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentBlue)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Connecting to Server...",
                                style = MaterialTheme.typography.labelLarge,
                                color = NavyPrimary
                            )
                        }
                    }
                }
                is ConnectionTestState.Success -> {
                    Surface(
                        color = GetGreenBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GetGreen.copy(alpha = 0.3f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_test_success")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = GetGreen, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(state.message, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = GetGreen)
                        }
                    }
                }
                is ConnectionTestState.Failed -> {
                    Surface(
                        color = PayRedBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, PayRed.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_config_test_failed")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = PayRed, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Connection Failed. ${state.message}", style = MaterialTheme.typography.bodySmall, color = PayRed)
                        }
                    }
                }
            }

            // Action Buttons: Test Connection + Save Configuration
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val cfg = currentFormConfig()
                        val apiCheck = WebSyncRepository.resolveEndpointUrl(cfg.apiBaseUrl, "test-connection.php")
                        if (apiCheck.isFailure) {
                            validationError = apiCheck.exceptionOrNull()?.message ?: "সঠিক HTTPS URL দিন"
                        } else if (cfg.apiToken.isBlank()) {
                            validationError = "Test Connection-এর জন্য API Token লিখুন"
                        } else {
                            validationError = null
                            viewModel.testServerConnection(cfg)
                        }
                    },
                    enabled = testState !is ConnectionTestState.Testing,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("server_config_test_btn"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Test Connection", style = MaterialTheme.typography.labelLarge)
                }

                Button(
                    onClick = {
                        val cfg = currentFormConfig()
                        val err = validateForSave(cfg)
                        if (err != null) {
                            validationError = err
                        } else {
                            validationError = null
                            viewModel.saveServerConfig(cfg, uploadAfterSave = uploadAfterSave)
                            onBack()
                        }
                    },
                    enabled = testState !is ConnectionTestState.Testing,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("server_config_save_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = NavyPrimary),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (uploadAfterSave) "Save & Upload" else "Save Config", style = MaterialTheme.typography.labelLarge)
                }
            }

            if (savedConfig?.isConfigured == true) {
                OutlinedButton(
                    onClick = { showClearDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("server_config_clear_btn"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PayRed),
                    border = BorderStroke(1.dp, PayRed.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Remove Saved Server Configuration")
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showClearDialog) {
        ConfirmDestructiveDialog(
            title = "Server Configuration মুছে ফেলবেন?",
            message = "সংরক্ষিত PHP সার্ভার ও ডাটাবেস সেটিংস মুছে যাবে। আপনার মেসের লোকাল কোনো হিসাব বা ব্যাকআপ মুছবে না।",
            confirmLabel = "Remove Config",
            onDismiss = { showClearDialog = false },
            onConfirm = {
                viewModel.clearServerConfig()
                apiBaseUrl = ""
                apiToken = ""
                dbHost = ""
                dbPort = "3306"
                dbName = ""
                dbUsername = ""
                dbPassword = ""
            }
        )
    }
}
