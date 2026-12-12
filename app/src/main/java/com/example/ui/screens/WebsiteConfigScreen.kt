package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.WebsiteConfig
import com.example.service.WebsiteUrlValidationResult
import com.example.service.WebsiteUrlValidator
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AppBackground
import com.example.ui.theme.GetGreen
import com.example.ui.theme.GetGreenBg
import com.example.ui.theme.IceBlueSurface
import com.example.ui.theme.NavyPrimary
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.PayRed
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftBlueSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import com.example.ui.theme.WarmAmberBg
import com.example.ui.viewmodel.MainViewModel
import com.example.util.FileShareUtils

const val SAMPLE_UPLOAD_ENDPOINT_URL_PLACEHOLDER = "https://sou121ma.thsite.top/mess2/admin/upload.php"

@Composable
fun WebsiteConfigScreen(
    viewModel: MainViewModel,
    uploadAfterSave: Boolean,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val existingConfig by viewModel.websiteConfig.collectAsStateWithLifecycle()

    var adminUrl by remember(existingConfig) {
        mutableStateOf(existingConfig?.adminPanelUrl.orEmpty())
    }
    var apiToken by remember(existingConfig) {
        mutableStateOf(existingConfig?.apiToken.orEmpty())
    }
    var adminUsername by remember(existingConfig) {
        mutableStateOf(existingConfig?.adminUsername.orEmpty())
    }
    var adminPassword by remember(existingConfig) {
        mutableStateOf(existingConfig?.adminPassword.orEmpty())
    }
    var tokenVisible by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var showAutoLoginSection by remember(existingConfig) {
        mutableStateOf(existingConfig?.hasAutoUploadCredentials == true)
    }
    var urlError by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val trimmedUrl = adminUrl.trim()
    val urlValidationPreview = remember(trimmedUrl) {
        if (trimmedUrl.isEmpty()) null else WebsiteUrlValidator.validate(trimmedUrl)
    }
    val isHttpOnlyUrl = remember(trimmedUrl) {
        trimmedUrl.lowercase().startsWith("http://")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
    ) {
        // Navy Top Header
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
                modifier = Modifier.testTag("website_config_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = PureWhite
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.website_url_config_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = PureWhite
                )
                Text(
                    text = "মেসের হিসাব V2 • Upload URL, API Token ও Admin Login",
                    style = MaterialTheme.typography.bodySmall,
                    color = SoftBlueSurface
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Current Status Card
            item {
                val hasSaved = existingConfig?.isUrlConfigured == true
                val hasToken = existingConfig?.hasApiToken == true
                val hasLogin = existingConfig?.hasAutoUploadCredentials == true
                val authSummary = when {
                    hasToken && hasLogin -> "Direct Upload: API Token + Admin Login সক্রিয়"
                    hasToken -> "Direct Upload: API Token / Bearer সক্রিয়"
                    hasLogin -> "Direct Upload: Admin Username ও Password সক্রিয়"
                    hasSaved -> "Manual Browser Upload (সরাসরি upload-এর জন্য API Token দিন)"
                    else -> stringResource(R.string.status_url_missing)
                }

                Surface(
                    color = if (hasSaved) GetGreenBg else WarmAmberBg,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        1.dp,
                        if (hasSaved) GetGreen.copy(alpha = 0.35f) else WarmAmber.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("website_config_status_card")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = if (hasSaved) Icons.Default.CheckCircle else Icons.Default.Info,
                            contentDescription = null,
                            tint = if (hasSaved) GetGreen else WarmAmber,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hasSaved) "বর্তমান Website Upload Configuration" else "Website URL কনফিগার করা হয়নি",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (hasSaved) GetGreen else NavyPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            if (hasSaved) {
                                Text(
                                    text = existingConfig?.resolvedUploadEndpointUrl.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = TextPrimary
                                )
                                Spacer(Modifier.height(2.dp))
                            }
                            Text(
                                text = authSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            // URL & API Token Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, OutlineSubtle.copy(alpha = 0.6f))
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
                                Icon(
                                    imageVector = Icons.Default.Language,
                                    contentDescription = null,
                                    tint = NavyPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Upload Endpoint URL & API Token",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = NavyPrimary
                                )
                                Text(
                                    text = "Website Admin Panel থেকে Copy করা URL ও API Token বসান",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }

                        OutlinedTextField(
                            value = adminUrl,
                            onValueChange = {
                                adminUrl = it
                                urlError = null
                            },
                            label = { Text("Upload Endpoint / Website Admin URL") },
                            placeholder = { Text(SAMPLE_UPLOAD_ENDPOINT_URL_PLACEHOLDER) },
                            singleLine = true,
                            isError = urlError != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_website_url")
                        )

                        urlError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = PayRed,
                                modifier = Modifier.testTag("website_url_error_text")
                            )
                        }

                        if (urlValidationPreview is WebsiteUrlValidationResult.Valid && urlError == null) {
                            Surface(
                                color = IceBlueSurface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "Upload Endpoint: ${WebsiteUrlValidator.resolveUploadEndpointUrl(urlValidationPreview.normalizedUrl)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NavyPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Admin Panel: ${WebsiteUrlValidator.resolveAdminBaseUrl(urlValidationPreview.normalizedUrl)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (isHttpOnlyUrl && urlError == null) {
                            Surface(
                                color = WarmAmberBg,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = WarmAmber,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "নিরাপত্তার জন্য https:// ব্যবহার করা উত্তম।",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextPrimary
                                    )
                                }
                            }
                        }

                        // API Token / Bearer Code Input
                        OutlinedTextField(
                            value = apiToken,
                            onValueChange = { apiToken = it },
                            label = { Text("Upload API Token / Bearer Code") },
                            placeholder = { Text("Admin Panel থেকে Copy করা Token বসান") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            singleLine = true,
                            visualTransformation = if (tokenVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                    Icon(
                                        imageVector = if (tokenVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (tokenVisible) "Hide token" else "Show token"
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_api_token")
                        )

                        Text(
                            text = "Header: X-API-Token ও Authorization: Bearer হিসেবে পাঠানো হবে। ডিভাইসে encrypted অবস্থায় সংরক্ষিত থাকে।",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )

                        // Primary: Save Configuration
                        Button(
                            onClick = {
                                val result = viewModel.saveWebsiteConfig(
                                    config = WebsiteConfig(
                                        adminPanelUrl = adminUrl,
                                        apiToken = apiToken,
                                        adminUsername = adminUsername,
                                        adminPassword = adminPassword
                                    ),
                                    uploadAfterSave = uploadAfterSave
                                )
                                when (result) {
                                    is WebsiteUrlValidationResult.Valid -> {
                                        urlError = null
                                        if (uploadAfterSave) {
                                            onBack()
                                        }
                                    }
                                    is WebsiteUrlValidationResult.Invalid -> {
                                        urlError = result.errorMessage
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("save_website_url_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = NavyPrimary),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (uploadAfterSave) {
                                    "Save & Update to Web"
                                } else {
                                    "Save Configuration"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }

                        // Secondary: Open Admin Panel
                        OutlinedButton(
                            onClick = {
                                val targetUrl = adminUrl.trim().ifEmpty {
                                    existingConfig?.adminPanelUrl.orEmpty()
                                }
                                when (val check = WebsiteUrlValidator.validate(targetUrl)) {
                                    is WebsiteUrlValidationResult.Valid -> {
                                        urlError = null
                                        FileShareUtils.openWebsiteUrl(
                                            context,
                                            WebsiteUrlValidator.resolveAdminBaseUrl(check.normalizedUrl)
                                        )
                                    }
                                    is WebsiteUrlValidationResult.Invalid -> {
                                        urlError = check.errorMessage
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_admin_panel_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NavyPrimary)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_open_admin_panel),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                }
            }

            // Optional Collapsible Admin Username & Password Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, OutlineSubtle.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showAutoLoginSection = !showAutoLoginSection }
                                .padding(vertical = 4.dp)
                                .testTag("toggle_auto_upload_creds_section"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(IceBlueSurface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = AccentBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Admin Username & Password (Optional)",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = NavyPrimary
                                    )
                                    Text(
                                        text = "বিকল্প Session Login অথবা Fallback হিসেবে ব্যবহার করুন",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (showAutoLoginSection) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (showAutoLoginSection) "Collapse" else "Expand",
                                tint = NavyPrimary
                            )
                        }

                        AnimatedVisibility(visible = showAutoLoginSection) {
                            Column(
                                modifier = Modifier.padding(top = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = IceBlueSurface,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "API Token না দিলে বা Token বন্ধ থাকলে এই Admin Username ও Password ব্যবহার করে PHP Session login-এর মাধ্যমে upload চেষ্টা করা হবে। তথ্য ডিভাইসে encrypted অবস্থায় সংরক্ষিত থাকে।",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }

                                OutlinedTextField(
                                    value = adminUsername,
                                    onValueChange = { adminUsername = it },
                                    label = { Text("Admin Username (Optional)") },
                                    placeholder = { Text("admin") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("input_admin_username")
                                )

                                OutlinedTextField(
                                    value = adminPassword,
                                    onValueChange = { adminPassword = it },
                                    label = { Text("Admin Password (Optional)") },
                                    singleLine = true,
                                    visualTransformation = if (passwordVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    trailingIcon = {
                                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                            Icon(
                                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (passwordVisible) "Hide password" else "Show password"
                                            )
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("input_admin_password")
                                )
                            }
                        }
                    }
                }
            }

            // Remove Saved Configuration option when configured
            if (existingConfig?.isUrlConfigured == true) {
                item {
                    OutlinedButton(
                        onClick = { showClearConfirm = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clear_website_url_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PayRed),
                        border = BorderStroke(1.dp, PayRed.copy(alpha = 0.45f))
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Remove Saved Website Configuration")
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        ConfirmDestructiveDialog(
            title = "Website Configuration মুছে ফেলবেন?",
            message = "সংরক্ষিত Upload URL, API Token ও Admin Login মুছে ফেলা হবে। আপনার লোকাল মেস হিসাব ও ব্যাকআপ ডেটা সম্পূর্ণ নিরাপদ থাকবে।",
            confirmLabel = "Remove Config",
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                viewModel.clearWebsiteConfig()
                adminUrl = ""
                apiToken = ""
                adminUsername = ""
                adminPassword = ""
            }
        )
    }
}

/**
 * Reusable popup dialog used when the user taps "Update to Web" or "Visit Admin Panel"
 * before a Website URL / Upload Endpoint has been configured.
 */
@Composable
fun WebsiteUrlConfigDialog(
    initialConfig: WebsiteConfig? = null,
    title: String = "Website Upload Configure করুন",
    subtitle: String = "Upload Endpoint URL এবং API Token (অথবা Admin Login) দিন। পরে Settings থেকে যেকোনো সময় পরিবর্তন করতে পারবেন।",
    confirmLabel: String = "Save & Continue",
    includeUploadCredentials: Boolean = true,
    onDismiss: () -> Unit,
    onSaveConfig: (WebsiteConfig) -> Unit
) {
    var urlInput by remember(initialConfig) { mutableStateOf(initialConfig?.adminPanelUrl.orEmpty()) }
    var tokenInput by remember(initialConfig) { mutableStateOf(initialConfig?.apiToken.orEmpty()) }
    var usernameInput by remember(initialConfig) { mutableStateOf(initialConfig?.adminUsername.orEmpty()) }
    var passwordInput by remember(initialConfig) { mutableStateOf(initialConfig?.adminPassword.orEmpty()) }
    var tokenVisible by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var showLoginFields by remember(initialConfig) {
        mutableStateOf(initialConfig?.hasAutoUploadCredentials == true)
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    val isHttpOnly = remember(urlInput) {
        urlInput.trim().lowercase().startsWith("http://")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SoftBlueSurface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Language,
                        contentDescription = null,
                        tint = NavyPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = NavyPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        errorText = null
                    },
                    label = { Text("Upload Endpoint / Admin URL") },
                    placeholder = { Text(SAMPLE_UPLOAD_ENDPOINT_URL_PLACEHOLDER) },
                    singleLine = true,
                    isError = errorText != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_website_url_input")
                )
                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = PayRed,
                        modifier = Modifier.testTag("dialog_website_url_error")
                    )
                }
                if (isHttpOnly && errorText == null) {
                    Text(
                        text = "টিপস: নিরাপত্তার জন্য https:// ব্যবহার করা ভালো।",
                        style = MaterialTheme.typography.labelSmall,
                        color = WarmAmber
                    )
                }

                if (includeUploadCredentials) {
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = { Text("API Token / Bearer Code") },
                        placeholder = { Text("Admin Panel থেকে Copy করা Token") },
                        singleLine = true,
                        visualTransformation = if (tokenVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                Icon(
                                    imageVector = if (tokenVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (tokenVisible) "Hide token" else "Show token"
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dialog_api_token_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showLoginFields = !showLoginFields }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Admin Username & Password (Optional)",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = NavyPrimary
                        )
                        Icon(
                            imageVector = if (showLoginFields) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = NavyPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    AnimatedVisibility(visible = showLoginFields) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = usernameInput,
                                onValueChange = { usernameInput = it },
                                label = { Text("Admin Username") },
                                placeholder = { Text("admin") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dialog_admin_username_input")
                            )
                            OutlinedTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                label = { Text("Admin Password") },
                                singleLine = true,
                                visualTransformation = if (passwordVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (passwordVisible) "Hide password" else "Show password"
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dialog_admin_password_input")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (val result = WebsiteUrlValidator.validate(urlInput)) {
                        is WebsiteUrlValidationResult.Valid -> {
                            onSaveConfig(
                                WebsiteConfig(
                                    adminPanelUrl = result.normalizedUrl,
                                    apiToken = WebsiteUrlValidator.normalizeApiToken(tokenInput),
                                    adminUsername = usernameInput.trim(),
                                    adminPassword = passwordInput
                                )
                            )
                        }
                        is WebsiteUrlValidationResult.Invalid -> {
                            errorText = result.errorMessage
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NavyPrimary),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("dialog_save_website_url_btn")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
