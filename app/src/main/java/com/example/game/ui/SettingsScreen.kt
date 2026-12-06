package com.example.game.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.findActivity
import com.example.game.network.TacticalSettingsManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.ThreatRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    pilotEmail: String,
    pilotUid: String,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val settingsManager = remember(context) { TacticalSettingsManager.getInstance(context) }
    val settings by settingsManager.settings.collectAsState()
    val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
    val isPrivacyOptionsRequired by AdConsentManager.isPrivacyOptionsRequired.collectAsState()
    var uidCopied by remember(pilotUid) { mutableStateOf(false) }

    LaunchedEffect(uidCopied) {
        if (uidCopied) {
            delay(2000L)
            uidCopied = false
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Text(
                        text = "TACTICAL SETTINGS",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = AmberWarning,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0C121A))
            )
        },
        bottomBar = { com.example.game.ads.AdMobBannerBar() },
        containerColor = GunmetalBlack,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "COMBAT AUDIO & HAPTICS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = CyberCyan,
                    fontFamily = FontFamily.Monospace
                )

                SettingToggleItem(
                    title = stringResource(R.string.settings_global_sound_music_title),
                    subtitle = stringResource(R.string.settings_global_sound_music_subtitle),
                    checked = settings.soundAndMusicEnabled,
                    testTag = "setting_global_audio_toggle",
                    icon = if (settings.soundAndMusicEnabled) {
                        Icons.AutoMirrored.Filled.VolumeUp
                    } else {
                        Icons.AutoMirrored.Filled.VolumeOff
                    },
                    onCheckedChange = { settingsManager.setSoundAndMusicEnabled(it) }
                )
                SettingToggleItem(
                    title = stringResource(R.string.settings_sfx_title),
                    subtitle = stringResource(R.string.settings_sfx_subtitle),
                    checked = settings.isSfxActive,
                    enabled = settings.soundAndMusicEnabled,
                    testTag = "setting_sfx_toggle",
                    onCheckedChange = { settingsManager.setSfxEnabled(it) }
                )
                SettingToggleItem(
                    title = stringResource(R.string.settings_music_title),
                    subtitle = stringResource(R.string.settings_music_subtitle),
                    checked = settings.isMusicActive,
                    enabled = settings.soundAndMusicEnabled,
                    icon = Icons.Filled.MusicNote,
                    testTag = "setting_music_toggle",
                    onCheckedChange = { settingsManager.setMusicEnabled(it) }
                )
                SettingToggleItem(
                    title = stringResource(R.string.settings_radio_title),
                    subtitle = stringResource(R.string.settings_radio_subtitle),
                    checked = settings.isRadioActive,
                    enabled = settings.soundAndMusicEnabled,
                    icon = Icons.Filled.HeadsetMic,
                    testTag = "setting_radio_toggle",
                    onCheckedChange = { settingsManager.setRadioEnabled(it) }
                )
                SettingVolumeSliderItem(
                    title = stringResource(R.string.settings_music_volume_title),
                    value = settings.musicVolume,
                    enabled = settings.isMusicActive,
                    accentColor = CyberCyan,
                    testTag = "setting_music_volume_slider",
                    onValueChange = { settingsManager.setMusicVolume(it) }
                )
                SettingVolumeSliderItem(
                    title = stringResource(R.string.settings_sfx_volume_title),
                    value = settings.sfxVolume,
                    enabled = settings.isSfxActive,
                    accentColor = AmberWarning,
                    testTag = "setting_sfx_volume_slider",
                    onValueChange = { settingsManager.setSfxVolume(it) }
                )
                SettingVolumeSliderItem(
                    title = stringResource(R.string.settings_radio_volume_title),
                    value = settings.radioVolume,
                    enabled = settings.isRadioActive,
                    accentColor = HealthGreen,
                    testTag = "setting_radio_volume_slider",
                    onValueChange = { settingsManager.setRadioVolume(it) }
                )
                SettingToggleItem(
                    title = "WEAPON RECOIL HAPTICS",
                    subtitle = "Tactile pulse on missiles, rockets & Overdrive",
                    checked = settings.hapticsEnabled,
                    testTag = "setting_haptics_toggle",
                    onCheckedChange = { settingsManager.setHapticsEnabled(it) }
                )

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "FLIGHT & CAMERA SYSTEMS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = CyberCyan,
                    fontFamily = FontFamily.Monospace
                )

                SettingToggleItem(
                    title = "AUTO-FIRE ON SORTIE LAUNCH",
                    subtitle = "Optional: arm 30mm autocannons automatically (OFF by default)",
                    checked = settings.autoFireByDefault,
                    testTag = "setting_autofire_toggle",
                    onCheckedChange = { settingsManager.setAutoFireByDefault(it) }
                )
                SettingToggleItem(
                    title = "EXPLOSION CAMERA SHAKE",
                    subtitle = "Cinematic impact recoil on explosions & boss emergence",
                    checked = settings.screenShakeEnabled,
                    testTag = "setting_shake_toggle",
                    onCheckedChange = { settingsManager.setScreenShakeEnabled(it) }
                )

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "CLOUD SESSION & SECURITY ISOLATION",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = HealthGreen,
                    fontFamily = FontFamily.Monospace
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0F1722), RoundedCornerShape(10.dp))
                        .border(1.dp, Color(0xFF263238), RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "BACKEND: CLOUD FIRESTORE (LIVE SYNC)",
                        fontSize = 10.sp,
                        color = HealthGreen,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "SECURITY: ZERO-TRUST UID ISOLATION (OWNER-ONLY RULES)",
                        fontSize = 9.5.sp,
                        color = CyberCyan,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "ACCOUNT: ${pilotEmail.ifBlank { "Google Pilot" }}",
                        fontSize = 10.sp,
                        color = Color.White,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "UID: $pilotUid",
                        fontSize = 9.5.sp,
                        color = Color(0xFF90A4AE),
                        fontFamily = FontFamily.Monospace
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    val copyLabel = if (uidCopied) {
                        stringResource(R.string.settings_user_id_copied)
                    } else {
                        stringResource(R.string.settings_copy_user_id)
                    }

                    OutlinedButton(
                        onClick = {
                            if (pilotUid.isNotBlank()) {
                                clipboardManager.setText(AnnotatedString(pilotUid))
                                uidCopied = true
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar("User ID copied for support")
                                }
                            }
                        },
                        enabled = pilotUid.isNotBlank(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (uidCopied) HealthGreen else CyberCyan
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (uidCopied) HealthGreen else CyberCyan.copy(alpha = 0.7f)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("copy_user_id_button")
                    ) {
                        Icon(
                            imageVector = if (uidCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = "Copy User ID",
                            tint = if (uidCopied) HealthGreen else CyberCyan
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = copyLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = if (canRequestAds) {
                            "AD CONSENT STATUS: PERMITTED"
                        } else {
                            "AD CONSENT STATUS: PENDING / RESTRICTED"
                        },
                        fontSize = 10.sp,
                        color = if (canRequestAds) HealthGreen else AmberWarning,
                        fontFamily = FontFamily.Monospace
                    )

                    if (isPrivacyOptionsRequired) {
                        val privacyUpdatedMsg = stringResource(R.string.settings_privacy_ad_consent_updated)
                        OutlinedButton(
                            onClick = {
                                val activity = context.findActivity()
                                AdConsentManager.showPrivacyOptionsForm(activity) { allowed ->
                                    if (allowed) {
                                        AdMobManager.initialize(context)
                                    }
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(privacyUpdatedMsg)
                                    }
                                }
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
                            border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.8f)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("privacy_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PrivacyTip,
                                contentDescription = "Privacy and Ad Consent Options",
                                tint = AmberWarning
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.settings_privacy_ad_consent),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    } else if (!canRequestAds) {
                        val consentOkMsg = stringResource(R.string.settings_retry_ad_consent_ok)
                        val consentPendingMsg = stringResource(R.string.settings_retry_ad_consent_pending)
                        OutlinedButton(
                            onClick = {
                                val activity = context.findActivity()
                                if (activity != null) {
                                    AdConsentManager.gatherConsent(activity) { allowed ->
                                        if (allowed) {
                                            AdMobManager.initialize(context)
                                        }
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(
                                                if (allowed) consentOkMsg else consentPendingMsg
                                            )
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
                            border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.8f)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("retry_ad_consent_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PrivacyTip,
                                contentDescription = "Retry Ad Consent",
                                tint = AmberWarning
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.settings_retry_ad_consent),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    val privacyPolicyUrl = stringResource(R.string.settings_privacy_policy_url)
                    val privacyPolicyErrorMsg = stringResource(R.string.settings_privacy_policy_error)
                    OutlinedButton(
                        onClick = {
                            val opened = runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(privacyPolicyUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                                true
                            }.getOrDefault(false)
                            if (!opened) {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(privacyPolicyErrorMsg)
                                }
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CyberCyan),
                        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("privacy_policy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Policy,
                            contentDescription = "Privacy Policy",
                            tint = CyberCyan
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.settings_privacy_policy),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Button(
                        onClick = onSignOut,
                        colors = ButtonDefaults.buttonColors(containerColor = ThreatRed),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "Sign Out",
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "SIGN OUT OF ACCOUNT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val contentAlpha = if (enabled) 1f else 0.52f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0F1722), RoundedCornerShape(10.dp))
            .border(
                width = 1.dp,
                color = if (icon != null && checked) CyberCyan.copy(alpha = 0.65f) else Color(0xFF263238),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked && enabled) CyberCyan else Color(0xFF607D8B),
                modifier = Modifier.padding(end = 10.dp)
            )
        }
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = contentAlpha),
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = subtitle,
                fontSize = 9.5.sp,
                color = Color(0xFF90A4AE).copy(alpha = contentAlpha)
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AmberWarning,
                checkedTrackColor = AmberWarning.copy(alpha = 0.4f)
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SettingVolumeSliderItem(
    title: String,
    value: Float,
    enabled: Boolean,
    accentColor: Color,
    testTag: String,
    onValueChange: (Float) -> Unit
) {
    val contentAlpha = if (enabled) 1f else 0.52f
    val pct = (value.coerceIn(0f, 1f) * 100f).roundToInt()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0F1722), RoundedCornerShape(10.dp))
            .border(
                width = 1.dp,
                color = if (enabled) accentColor.copy(alpha = 0.42f) else Color(0xFF263238),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = contentAlpha),
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "$pct%",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Black,
                color = accentColor.copy(alpha = contentAlpha),
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("${testTag}_value")
            )
        }
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            enabled = enabled,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = Color(0xFF263238)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(testTag)
        )
    }
}
