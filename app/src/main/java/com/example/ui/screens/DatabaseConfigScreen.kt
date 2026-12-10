package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiTethering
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.DatabaseConfig
import com.example.service.DatabaseSyncRepository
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
fun DatabaseConfigScreen(
    viewModel: MainViewModel,
    uploadAfterSave: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val existingConfig by viewModel.databaseConfig.collectAsStateWithLifecycle()
    val testState by viewModel.connectionTestState.collectAsStateWithLifecycle()

    val isUpdatingExisting = existingConfig?.isConfigured == true

    var databaseName by remember(existingConfig) { mutableStateOf(existingConfig?.databaseName.orEmpty()) }
    var hostName by remember(existingConfig) { mutableStateOf(existingConfig?.hostName.orEmpty()) }
    var port by remember(existingConfig) { mutableStateOf(existingConfig?.port?.ifBlank { "3306" } ?: "3306") }
    var username by remember(existingConfig) { mutableStateOf(existingConfig?.username.orEmpty()) }
    var password by remember(existingConfig) { mutableStateOf(existingConfig?.password.orEmpty()) }
    var caCertPem by remember(existingConfig) { mutableStateOf(existingConfig?.caCertPem.orEmpty()) }

    var showPassword by remember { mutableStateOf(false) }
    var showAdvancedTls by remember { mutableStateOf(existingConfig?.caCertPem?.isNotBlank() == true) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    val caFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.onSuccess { pemText ->
                if (!pemText.isNullOrBlank()) {
                    caCertPem = pemText.trim()
                    validationError = null
                }
            }
        }
    }

    BackHandler(onBack = onBack)

    DisposableEffect(Unit) {
        onDispose {
            viewModel.resetConnectionTestState()
        }
    }

    fun buildConfig(): DatabaseConfig = DatabaseConfig(
        databaseName = databaseName.trim(),
        hostName = hostName.trim(),
        port = port.trim(),
        username = username.trim(),
        password = password,
        caCertPem = caCertPem.trim(),
        pinnedServerCertSha256 = existingConfig?.pinnedServerCertSha256.orEmpty()
    )

    fun validate(): Boolean {
        val cfg = buildConfig()
        val res = DatabaseSyncRepository.validateConfig(cfg)
        if (res.isFailure) {
            validationError = res.exceptionOrNull()?.message ?: "Please complete all 5 database fields."
            return false
        }
        validationError = null
        return true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
    ) {
        // Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavyPrimary)
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("db_config_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = PureWhite
                    )
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isUpdatingExisting) "Update Database Configuration" else "Database Configuration",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = PureWhite
                    )
                    Text(
                        text = "Aiven MySQL (Direct TLS Sync)",
                        style = MaterialTheme.typography.bodySmall,
                        color = SoftBlueSurface
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // TLS Security Notice
                Surface(
                    color = IceBlueSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = NavyPrimary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Direct Aiven MySQL TLS Connection",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = NavyPrimary
                            )
                            Text(
                                text = "Enter your 5 Aiven MySQL credentials below. Credentials are encrypted on this device and backups are uploaded over TLS directly to table app_backups (${DatabaseSyncRepository.FIXED_BACKUP_FILE_NAME}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }

                // 5 Required Aiven MySQL Fields Card
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    border = BorderStroke(1.dp, OutlineSubtle.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Storage,
                                contentDescription = null,
                                tint = NavyPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Aiven MySQL Details",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = NavyPrimary
                            )
                        }

                        // 1. Database Name
                        OutlinedTextField(
                            value = databaseName,
                            onValueChange = {
                                databaseName = it
                                validationError = null
                            },
                            label = { Text("1. Database Name *") },
                            placeholder = { Text("defaultdb") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_db_name")
                        )

                        // 2. Host Name & 3. Port
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = hostName,
                                onValueChange = {
                                    hostName = it
                                    validationError = null
                                },
                                label = { Text("2. Host Name *") },
                                placeholder = { Text("mysql-xxx.aivencloud.com") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(2f)
                                    .testTag("input_db_host")
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = { input ->
                                    if (input.all { it.isDigit() } && input.length <= 5) {
                                        port = input
                                        validationError = null
                                    }
                                },
                                label = { Text("3. Port *") },
                                placeholder = { Text("12345") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_db_port")
                            )
                        }

                        // 4. Username
                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                validationError = null
                            },
                            label = { Text("4. Username *") },
                            placeholder = { Text("avnadmin") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_db_username")
                        )

                        // 5. Password
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                validationError = null
                            },
                            label = { Text("5. Password *") },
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_db_password")
                        )
                    }
                }

                // Optional Collapsible Aiven CA Certificate Section
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    border = BorderStroke(1.dp, OutlineSubtle.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvancedTls = !showAdvancedTls }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = NavyPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Aiven CA Certificate (Optional)",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = if (caCertPem.isNotBlank()) {
                                            "Custom Aiven CA certificate loaded"
                                        } else {
                                            "TLS enabled automatically • Load ca.pem for strict CA pinning"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (caCertPem.isNotBlank()) GetGreen else TextSecondary
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (showAdvancedTls) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (showAdvancedTls) "Collapse certificate section" else "Expand certificate section",
                                tint = TextSecondary
                            )
                        }

                        AnimatedVisibility(visible = showAdvancedTls) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = caCertPem,
                                    onValueChange = { caCertPem = it },
                                    label = { Text("Aiven ca.pem (Optional)") },
                                    placeholder = { Text("-----BEGIN CERTIFICATE-----\n...") },
                                    minLines = 3,
                                    maxLines = 5,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("input_aiven_ca_pem")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { caFilePicker.launch(arrayOf("*/*")) },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("import_ca_pem_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Import ca.pem", style = MaterialTheme.typography.labelMedium)
                                    }
                                    if (caCertPem.isNotBlank()) {
                                        TextButton(onClick = { caCertPem = "" }) {
                                            Text("Clear", color = PayRed, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Validation Error Banner
                validationError?.let { err ->
                    Surface(
                        color = PayRedBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = PayRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = PayRed
                            )
                        }
                    }
                }

                // Test Connection Status Banner
                when (val state = testState) {
                    ConnectionTestState.Idle -> Unit
                    ConnectionTestState.Testing -> {
                        Surface(
                            color = IceBlueSurface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_connection_loading")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = AccentBlue,
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Connecting to Database...",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = NavyPrimary
                                )
                            }
                        }
                    }

                    is ConnectionTestState.Success -> {
                        Surface(
                            color = GetGreenBg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_connection_success")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = GetGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = GetGreen
                                )
                            }
                        }
                    }

                    is ConnectionTestState.Failed -> {
                        Surface(
                            color = PayRedBg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_connection_failed")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = PayRed,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Database Connection Failed.",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = PayRed
                                    )
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                // Action Buttons: Test Database Connection + Save / Update Configuration
                OutlinedButton(
                    onClick = {
                        if (validate()) {
                            viewModel.testDatabaseConnection(buildConfig())
                        }
                    },
                    enabled = testState !is ConnectionTestState.Testing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("test_connection_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.2.dp, NavyPrimary)
                ) {
                    Icon(
                        imageVector = Icons.Default.WifiTethering,
                        contentDescription = null,
                        tint = NavyPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Test Database Connection",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = NavyPrimary
                    )
                }

                Button(
                    onClick = {
                        if (validate()) {
                            viewModel.saveDatabaseConfig(
                                config = buildConfig(),
                                uploadAfterSave = uploadAfterSave
                            )
                            onBack()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("save_db_config_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NavyPrimary,
                        contentColor = PureWhite
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            uploadAfterSave -> "Save Configuration & Upload"
                            isUpdatingExisting -> "Update Configuration"
                            else -> "Save Configuration"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }

                if (isUpdatingExisting) {
                    TextButton(
                        onClick = { showClearDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_db_config_button"),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = null,
                            tint = PayRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Remove Saved Database Configuration",
                            color = PayRed,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showClearDialog) {
        ConfirmDestructiveDialog(
            title = "Database Configuration মুছে ফেলবেন?",
            message = "সংরক্ষিত Aiven MySQL ক্রেডেনশিয়াল এই ডিভাইস থেকে মুছে ফেলা হবে। আপনার লোকাল মেসের হিসাব ডেটা সম্পূর্ণ সুরক্ষিত থাকবে।",
            confirmLabel = "Remove",
            onDismiss = { showClearDialog = false },
            onConfirm = {
                viewModel.clearDatabaseConfig()
                showClearDialog = false
                onBack()
            }
        )
    }
}
