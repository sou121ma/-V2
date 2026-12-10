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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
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

const val SAMPLE_ADMIN_PANEL_URL_PLACEHOLDER = "https://sou121ma.thsite.top/mess2/admin/"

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
    var adminUsername by remember(existingConfig) {
        mutableStateOf(existingConfig?.adminUsername.orEmpty())
    }
    var adminPassword by remember(existingConfig) {
        mutableStateOf(existingConfig?.adminPassword.orEmpty())
    }
    var passwordVisible by remember { mutableStateOf(false) }
    var showAutoLoginSection by remember(existingConfig) {
        mutableStateOf(existingConfig?.hasAutoUploadCredentials == true)
    }
    var urlError by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val trimmedUrl = adminUrl.trim()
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
                    text = "মেসের হিসাব V2 • Website Admin Panel সংযোগ",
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
                val savedUrl = existingConfig?.adminPanelUrl.orEmpty()
                val hasSaved = existingConfig?.isUrlConfigured == true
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
                                text = if (hasSaved) "বর্তমানে সংরক্ষিত Website Admin URL" else "Website URL কনফিগার করা হয়নি",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (hasSaved) GetGreen else NavyPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (hasSaved) savedUrl else stringResource(R.string.status_url_missing),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }

            // URL Input & Action Card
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
                                    text = "Website Admin Panel URL",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = NavyPrimary
                                )
                                Text(
                                    text = "আপনার হোস্টিং অনুযায়ী যেকোনো বৈধ HTTP/HTTPS URL দিন",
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
                            label = { Text("Website Admin URL") },
                            placeholder = { Text(SAMPLE_ADMIN_PANEL_URL_PLACEHOLDER) },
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

                        // Primary: Save URL
                        Button(
                            onClick = {
                                val result = viewModel.saveWebsiteConfig(
                                    config = WebsiteConfig(
                                        adminPanelUrl = adminUrl,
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
                                    "Save URL & Update to Web"
                                } else {
                                    stringResource(R.string.btn_save_url)
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }

                        // Secondary: Open Admin Panel (Test/Open Website)
                        OutlinedButton(
                            onClick = {
                                val targetUrl = adminUrl.trim().ifEmpty {
                                    existingConfig?.adminPanelUrl.orEmpty()
                                }
                                when (val check = WebsiteUrlValidator.validate(targetUrl)) {
                                    is WebsiteUrlValidationResult.Valid -> {
                                        urlError = null
                                        FileShareUtils.openWebsiteUrl(context, check.normalizedUrl)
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

            // Optional Collapsible Automatic Upload Credentials Card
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
                                        text = "Automatic Upload Login (Optional)",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = NavyPrimary
                                    )
                                    Text(
                                        text = "ঐচ্ছিক — না দিলেও Browser-এ Admin Panel খুলে যাবে",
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
                                        text = "সার্ভার সরাসরি upload সাপোর্ট করলে এখানকার Admin Username ও Password ব্যবহার করে অটোমেটিক upload হবে। Free hosting-এ browser verification প্রয়োজন হলে নিরাপদে Admin Panel খুলে যাবে। তথ্য ডিভাইসে encrypted অবস্থায় থাকে।",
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

            // Remove Saved URL option when configured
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
                        Text("Remove Saved Website URL")
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        ConfirmDestructiveDialog(
            title = "Website URL মুছে ফেলবেন?",
            message = "সংরক্ষিত Website Admin URL মুছে ফেলা হবে। আপনার লোকাল মেস হিসাব ও ব্যাকআপ ডেটা সম্পূর্ণ নিরাপদ থাকবে।",
            confirmLabel = "Remove URL",
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                viewModel.clearWebsiteConfig()
                adminUrl = ""
                adminUsername = ""
                adminPassword = ""
            }
        )
    }
}

/**
 * Reusable popup dialog used when the user taps "Update to Web" or "Visit Admin Panel"
 * before a Website Admin Panel URL has been configured.
 */
@Composable
fun WebsiteUrlConfigDialog(
    initialUrl: String = "",
    title: String = "Website Admin URL Configure করুন",
    subtitle: String = "আপনার Website Admin Panel URL দিন। একবার Save করলে ভবিষ্যতে আর জিজ্ঞাসা করা হবে না।",
    confirmLabel: String = "Save URL",
    onDismiss: () -> Unit,
    onSaveUrl: (String) -> Unit
) {
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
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
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    label = { Text("Website Admin Panel URL") },
                    placeholder = { Text(SAMPLE_ADMIN_PANEL_URL_PLACEHOLDER) },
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
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (val result = WebsiteUrlValidator.validate(urlInput)) {
                        is WebsiteUrlValidationResult.Valid -> {
                            onSaveUrl(result.normalizedUrl)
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
