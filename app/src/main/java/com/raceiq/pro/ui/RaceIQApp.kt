package com.raceiq.pro.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AutoGraph
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raceiq.pro.engine.BettingTimelineReport
import com.raceiq.pro.engine.CarPrediction
import com.raceiq.pro.engine.DiscoveredTechnique
import com.raceiq.pro.engine.JudgeAlignment
import com.raceiq.pro.engine.PredictionInputMode
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.PsychologySignalType
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.SpeedMatrix
import com.raceiq.pro.engine.TechniqueStatus
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import com.raceiq.pro.llm.LocalModelManager
import com.raceiq.pro.llm.ModelInstallState
import com.raceiq.pro.llm.ModelInstallStatus
import com.raceiq.pro.llm.RemoteJudgeConfig
import com.raceiq.pro.llm.RemoteJudgeProvider
import com.raceiq.pro.service.LiveOverlayState
import com.raceiq.pro.service.OverlayCaptureService
import java.util.Locale
import kotlin.math.roundToInt

private enum class AppTab(val label: String, val icon: ImageVector) {
    PREDICT("প্রেডিক্ট", Icons.Outlined.AutoGraph),
    MATRIX("স্পিড ম্যাট্রিক্স", Icons.Outlined.GridView),
    LEARNING("লার্নিং", Icons.Outlined.Psychology)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceIQApp(viewModel: RaceIQViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var currentTab by remember { mutableStateOf(AppTab.PREDICT) }

    Scaffold(
        containerColor = RaceIQColors.BgDark,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RaceIQColors.BgDark,
                    titleContentColor = RaceIQColors.TextPrimary
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Speed,
                            contentDescription = null,
                            tint = RaceIQColors.PrimaryCyan,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "RaceIQ Pro",
                                style = MaterialTheme.typography.titleLarge,
                                color = RaceIQColors.TextPrimary
                            )
                            Text(
                                text = "Chamet 3-Slot AI • ${state.engineSnapshot.roundsTrained} রাউন্ড শেখা",
                                style = MaterialTheme.typography.labelMedium,
                                color = RaceIQColors.TextSecondary
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = RaceIQColors.SurfaceCard,
                tonalElevation = 0.dp
            ) {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, fontSize = 12.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = RaceIQColors.PrimaryCyan,
                            selectedTextColor = RaceIQColors.PrimaryCyan,
                            indicatorColor = RaceIQColors.SurfaceElevated,
                            unselectedIconColor = RaceIQColors.TextSecondary,
                            unselectedTextColor = RaceIQColors.TextSecondary
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (currentTab) {
                AppTab.PREDICT -> PredictScreen(
                    state = state,
                    viewModel = viewModel,
                    onOpenModelsTab = { currentTab = AppTab.LEARNING }
                )
                AppTab.MATRIX -> SpeedMatrixScreen()
                AppTab.LEARNING -> LearningScreen(state = state, viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PredictScreen(
    state: RaceIQUiState,
    viewModel: RaceIQViewModel,
    onOpenModelsTab: () -> Unit = {}
) {
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.analyzeScreenshot(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            LiveAutoLoggerCard(overlay = state.liveOverlay)
        }

        item {
            ScreenshotReaderCard(
                isAnalyzing = state.isAnalyzingScreenshot,
                statusMessage = state.screenshotStatusMessage,
                warnings = state.screenshotWarnings,
                onPickScreenshot = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            )
        }

        item {
            SectionCard(title = "১. ৩টি গাড়ি ও বাজারের অডস") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.slots.forEachIndexed { idx, slot ->
                        VehicleSlotRow(
                            index = idx,
                            slot = slot,
                            manualTimelineEnabled = state.manualTimelineEnabled,
                            onSelectVehicle = { viewModel.selectVehicle(idx, it) },
                            onOddsChange = { viewModel.updateOdds(idx, it) },
                            onPoolChange = { viewModel.updatePool(idx, it) },
                            onFirst10sChange = { viewModel.updateFirst10sPool(idx, it) },
                            onSecond10sChange = { viewModel.updateSecond10sPool(idx, it) }
                        )
                    }

                    HorizontalDivider(color = RaceIQColors.SurfaceBorder)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "বেটিং স্পিড ও ১০সে/২০সে টাইমলাইন",
                                color = RaceIQColors.TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.liveOverlay.bettingSamples.size >= 2 && !state.manualTimelineEnabled) {
                                    "লাইভ ওভারলে থেকে স্বয়ংক্রিয় (${state.liveOverlay.bettingSamples.size} পয়েন্ট) সংগ্রহ হচ্ছে"
                                } else {
                                    "ম্যানুয়াল ০–১০সে. / ১০–২০সে. / শেষ ডায়মন্ড ইনপুট দিন"
                                },
                                color = RaceIQColors.TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = state.manualTimelineEnabled,
                            onCheckedChange = { viewModel.setManualTimelineEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = RaceIQColors.BgDark,
                                checkedTrackColor = RaceIQColors.PrimaryCyan
                            )
                        )
                    }

                    if (state.manualTimelineEnabled) {
                        OutlinedTextField(
                            value = state.bettingDurationSecondsText,
                            onValueChange = { viewModel.updateBettingDuration(it) },
                            label = { Text("মোট বেটিং সময় (সেকেন্ড, যেমন 25 বা 30)", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = RaceIQColors.PrimaryCyan,
                                unfocusedBorderColor = RaceIQColors.SurfaceBorder
                            )
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "২. ট্র্যাক কনফিগারেশন") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PredictionInputMode.entries.forEach { mode ->
                            val selected = state.inputMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.setInputMode(mode) },
                                label = { Text(mode.label, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RaceIQColors.PrimaryCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = RaceIQColors.PrimaryCyan
                                )
                            )
                        }
                    }

                    if (state.inputMode == PredictionInputMode.CHAMET_3_SLOT) {
                        ChametThreeSlotSelector(
                            knownTrack = state.chametKnownTrack,
                            knownSlot = state.chametKnownSlot,
                            onSelectTrack = { viewModel.selectChametKnownTrack(it) },
                            onSelectSlot = { viewModel.selectChametKnownSlot(it) }
                        )
                    } else {
                        CustomSegmentsSelector(state = state, viewModel = viewModel)
                    }
                }
            }
        }

        item {
            RoadAnalysisAndForecastCard(state = state)
        }

        item {
            SectionCard(title = "৩. মন্টে কার্লো সিমুলেশন") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(1000, 3000, 5000).forEach { count ->
                            val selected = state.simulationCount == count
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.setSimulationCount(count) },
                                label = { Text("$count রান") },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RaceIQColors.PrimaryCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = RaceIQColors.PrimaryCyan
                                )
                            )
                        }
                    }

                    if (state.inputError != null) {
                        Surface(
                            color = RaceIQColors.SkipRed.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, RaceIQColors.SkipRed.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = state.inputError,
                                color = RaceIQColors.SkipRed,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Button(
                        onClick = { viewModel.runPrediction() },
                        enabled = !state.isSimulating,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RaceIQColors.PrimaryCyan,
                            contentColor = RaceIQColors.OnPrimaryDark
                        )
                    ) {
                        if (state.isSimulating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = RaceIQColors.OnPrimaryDark
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("সিমুলেশন চলছে...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("প্রেডিক্ট করুন", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }

        val prediction = state.prediction
        val activeTimeline = prediction?.bettingTimeline ?: state.liveOverlay.bettingTimeline
        if (prediction != null) {
            item {
                SupremeJudgeVerdictCard(
                    result = prediction,
                    state = state,
                    onRunAiJudge = { viewModel.runSupremeJudgeAiAudit() },
                    onOpenModelsTab = onOpenModelsTab
                )
            }
        }
        if (activeTimeline != null) {
            item {
                BettingTimelineComparisonCard(report = activeTimeline)
            }
        }
        if (prediction != null) {
            item {
                PredictionResultCard(result = prediction)
            }
            item {
                PsychologyAndTechniquesCard(
                    result = prediction,
                    allTechniques = state.discoveredTechniques
                )
            }
            item {
                PostRaceTrainingCard(
                    state = state,
                    onSelectWinner = { viewModel.selectActualWinner(it) },
                    onSelectHidden1 = { viewModel.selectChametHiddenTrack1(it) },
                    onSelectHidden2 = { viewModel.selectChametHiddenTrack2(it) },
                    onSelectCustomHidden = { viewModel.selectActualHiddenTrack(it) },
                    onRecordOutcome = { viewModel.recordOutcome() }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ScreenshotReaderCard(
    isAnalyzing: Boolean,
    statusMessage: String?,
    warnings: List<String>,
    onPickScreenshot: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaceIQColors.SurfaceCard),
        border = BorderStroke(1.dp, RaceIQColors.PrimaryCyan.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ImageSearch,
                        contentDescription = null,
                        tint = RaceIQColors.PrimaryCyan,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "স্ক্রিনশট AI অ্যানালাইজার",
                            color = RaceIQColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "স্ক্রিনশট দিলেই গাড়ি, ট্র্যাক ও অডস অটো-রিড হবে",
                            color = RaceIQColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            FilledTonalButton(
                onClick = onPickScreenshot,
                enabled = !isAnalyzing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                if (isAnalyzing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("স্ক্রিনশট বিশ্লেষণ চলছে...")
                } else {
                    Icon(Icons.Outlined.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("গেমের স্ক্রিনশট সিলেক্ট করুন", fontWeight = FontWeight.SemiBold)
                }
            }

            if (statusMessage != null) {
                Surface(
                    color = RaceIQColors.HighConfidence.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, RaceIQColors.HighConfidence.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = statusMessage,
                        color = RaceIQColors.HighConfidence,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            warnings.forEach { warn ->
                Text(
                    text = "⚠️ $warn",
                    color = RaceIQColors.UpsetAlert,
                    fontSize = 12.sp
                )
            }

            Text(
                text = "টিপ: Chamet Race-এ স্ক্রিনশট নিয়ে সরাসরি Share → RaceIQ Pro করলে ১ সেকেন্ডে অটো-প্রেডিক্ট পাবেন।",
                color = RaceIQColors.TextMuted,
                fontSize = 11.sp
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveAutoLoggerCard(overlay: LiveOverlayState) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasNotificationPerm by remember { mutableStateOf(hasPostNotificationPermission(context)) }
    var autoCapturePreferred by remember { mutableStateOf(overlay.isAutoCaptureEnabled) }
    var hudScaleUi by remember { mutableStateOf(OverlayCaptureService.loadPreferredHudScale(context)) }

    LaunchedEffect(overlay.hudScale) {
        if (overlay.isOverlayRunning && kotlin.math.abs(overlay.hudScale - hudScaleUi) > 0.02f) {
            hudScaleUi = overlay.hudScale
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canDrawOverlays = Settings.canDrawOverlays(context)
                hasNotificationPerm = hasPostNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            OverlayCaptureService.startWithProjection(
                context = context,
                resultCode = result.resultCode,
                resultData = data,
                autoCapture = autoCapturePreferred
            )
        } else if (Settings.canDrawOverlays(context)) {
            OverlayCaptureService.startOverlayOnly(context)
        }
    }

    fun launchProjectionConsent() {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr != null) {
            projectionLauncher.launch(mgr.createScreenCaptureIntent())
        } else {
            OverlayCaptureService.startOverlayOnly(context)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPerm = granted || hasPostNotificationPermission(context)
        launchProjectionConsent()
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        canDrawOverlays = Settings.canDrawOverlays(context)
        if (canDrawOverlays) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationPermission(context)) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                launchProjectionConsent()
            }
        }
    }

    fun startOverlayWithPermissions() {
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            overlayPermissionLauncher.launch(intent)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationPermission(context)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchProjectionConsent()
    }

    val badgeColor = when {
        overlay.isOverlayRunning && overlay.hasProjection -> RaceIQColors.HighConfidence
        overlay.isOverlayRunning -> RaceIQColors.UpsetAlert
        else -> RaceIQColors.TextMuted
    }
    val badgeText = when {
        overlay.isOverlayRunning && overlay.hasProjection -> "LIVE ক্যাপচার"
        overlay.isOverlayRunning -> "HUD চালু"
        else -> "বন্ধ"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaceIQColors.SurfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (overlay.isOverlayRunning) RaceIQColors.HighConfidence.copy(alpha = 0.65f) else RaceIQColors.PrimaryCyan.copy(alpha = 0.45f)
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Layers,
                        contentDescription = null,
                        tint = if (overlay.isOverlayRunning) RaceIQColors.HighConfidence else RaceIQColors.PrimaryCyan,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "লাইভ ভাসমান অটো-লগার (Overlay)",
                            color = RaceIQColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Chamet গেমের উপর থেকেই অটো-ফিল, প্রেডিক্ট ও অটো-সেভ",
                            color = RaceIQColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            if (!canDrawOverlays || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPerm)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!canDrawOverlays) {
                        Surface(
                            color = RaceIQColors.UpsetAlert.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "অন্য অ্যাপের উপর ডিসপ্লে অনুমতি প্রয়োজন",
                                color = RaceIQColors.UpsetAlert,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPerm) {
                        Surface(
                            color = RaceIQColors.UpsetAlert.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "নোটিফিকেশন অনুমতি প্রয়োজন",
                                color = RaceIQColors.UpsetAlert,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Surface(
                color = RaceIQColors.SurfaceElevated,
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = overlay.statusMessage,
                        color = RaceIQColors.TextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (overlay.roundsTrained > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        val accTxt = overlay.accuracyPct?.let { " • $it%" }.orEmpty()
                        Text(
                            text = "${overlay.roundsTrained}R$accTxt",
                            color = RaceIQColors.PrimaryCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "অটো ৩-সেকেন্ড লাইভ স্ক্যান",
                    color = RaceIQColors.TextSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Switch(
                    checked = autoCapturePreferred,
                    onCheckedChange = { enabled ->
                        autoCapturePreferred = enabled
                        if (overlay.isOverlayRunning) {
                            OverlayCaptureService.setAutoCapture(context, enabled)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = RaceIQColors.BgDark,
                        checkedTrackColor = RaceIQColors.PrimaryCyan
                    )
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ফ্লোটিং HUD-এর সাইজ (কর্নারে ◢ টেনেও ছোট/বড় করা যায়)",
                        color = RaceIQColors.TextSecondary,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${(hudScaleUi * 100).roundToInt()}%",
                        color = RaceIQColors.PrimaryCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                Slider(
                    value = hudScaleUi,
                    onValueChange = { hudScaleUi = it },
                    onValueChangeFinished = { OverlayCaptureService.setHudScale(context, hudScaleUi) },
                    valueRange = 0.70f..1.50f,
                    colors = SliderDefaults.colors(
                        thumbColor = RaceIQColors.PrimaryCyan,
                        activeTrackColor = RaceIQColors.PrimaryCyan
                    )
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "ছোট 80%" to 0.80f,
                        "মাঝারি 100%" to 1.00f,
                        "বড় 122%" to 1.22f,
                        "মেগা 142%" to 1.42f
                    ).forEach { (label, presetScale) ->
                        PresetChip(label = label) {
                            hudScaleUi = presetScale
                            OverlayCaptureService.setHudScale(context, presetScale)
                        }
                    }
                }
            }

            if (!overlay.isOverlayRunning) {
                Button(
                    onClick = { startOverlayWithPermissions() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RaceIQColors.PrimaryCyan,
                        contentColor = RaceIQColors.BgDark
                    )
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("ফ্লোটিং HUD ও লাইভ ক্যাপচার চালু করুন", fontWeight = FontWeight.Bold)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            if (overlay.hasProjection) {
                                OverlayCaptureService.requestCaptureNow(context)
                            } else {
                                launchProjectionConsent()
                            }
                        },
                        enabled = !overlay.isScanning,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Outlined.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                !overlay.hasProjection -> "ক্যাপচার দিন"
                                overlay.isScanning -> "স্ক্যান হচ্ছে..."
                                else -> "এখনই স্ক্যান"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    OutlinedButton(
                        onClick = { OverlayCaptureService.stopService(context) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RaceIQColors.UpsetAlert.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, tint = RaceIQColors.UpsetAlert, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("বন্ধ", color = RaceIQColors.UpsetAlert, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun hasPostNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoadAnalysisAndForecastCard(state: RaceIQUiState) {
    val ongoing = state.ongoingRoadSegments
    val forecast = state.upcomingRoadPrediction
    if (ongoing.isEmpty() && forecast == null) return

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaceIQColors.SurfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (ongoing.isNotEmpty()) RaceIQColors.HighConfidence.copy(alpha = 0.55f) else RaceIQColors.SurfaceBorder
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (ongoing.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "চলমান রেসের রোড ও % বিশ্লেষণ",
                        color = RaceIQColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp
                    )
                    Surface(
                        color = RaceIQColors.HighConfidence.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, RaceIQColors.HighConfidence.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "১০০% লাইভ",
                            color = RaceIQColors.HighConfidence,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // আনুপাতিক রঙিন ট্র্যাক প্রোগ্রেস বার (বাম থেকে ডান)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp)),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    ongoing.forEach { seg ->
                        Box(
                            modifier = Modifier
                                .weight(seg.percentage.toFloat().coerceAtLeast(1f))
                                .fillMaxHeight()
                                .background(RaceIQColors.trackColor(seg.trackType))
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ongoing.forEach { seg ->
                        val c = RaceIQColors.trackColor(seg.trackType)
                        Surface(
                            color = c.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, c.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "${seg.slotIndex + 1}. ${seg.trackType.label}: ${fmt1(seg.percentage)}%",
                                color = RaceIQColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            if (forecast != null) {
                if (ongoing.isNotEmpty()) {
                    HorizontalDivider(color = RaceIQColors.SurfaceBorder)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (ongoing.isNotEmpty()) {
                            "পরবর্তী রাউন্ডের রোড ও % পূর্বাভাস"
                        } else {
                            "আসন্ন ??? রোড ও % পূর্বাভাস"
                        },
                        color = RaceIQColors.PrimaryCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp
                    )
                    Text(
                        text = "${forecast.confidencePct.roundToInt()}% কনফিডেন্স",
                        color = RaceIQColors.UpsetAlert,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    forecast.slotPredictions.forEach { slotPred ->
                        val slotTitle = when (slotPred.slot) {
                            TrackSlot.LEFT -> "বাম (১ম)"
                            TrackSlot.MIDDLE -> "মাঝ (২য়)"
                            TrackSlot.RIGHT -> "ডান (৩য়)"
                        }
                        val trackColor = RaceIQColors.trackColor(slotPred.primaryTrack)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(RaceIQColors.SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(trackColor)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (slotPred.isKnown) {
                                            "$slotTitle: ${slotPred.primaryTrack.label} (নিশ্চিত ✓)"
                                        } else {
                                            "$slotTitle: সম্ভাব্য ${slotPred.primaryTrack.label}"
                                        },
                                        color = RaceIQColors.TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.5.sp
                                    )
                                }
                                Text(
                                    text = "~${fmt1(slotPred.expectedPct)}% (${slotPred.pctRangeMin.roundToInt()}–${slotPred.pctRangeMax.roundToInt()}%)",
                                    color = if (slotPred.isKnown) RaceIQColors.HighConfidence else RaceIQColors.PrimaryCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            if (!slotPred.isKnown && slotPred.candidates.isNotEmpty()) {
                                val topList = slotPred.candidates.joinToString(" • ") { cand ->
                                    "${cand.trackType.label} ${cand.probabilityPct.roundToInt()}%"
                                }
                                Text(
                                    text = "বিকল্প সম্ভাবনা: $topList",
                                    color = RaceIQColors.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChametThreeSlotSelector(
    knownTrack: TrackType,
    knownSlot: TrackSlot,
    onSelectTrack: (TrackType) -> Unit,
    onSelectSlot: (TrackSlot) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // ৩-স্লট Chamet Race প্রিভিউ বার
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TrackSlot.entries.forEach { slot ->
                val isKnownHere = slot == knownSlot && knownTrack != TrackType.UNKNOWN
                val slotTrack = if (isKnownHere) knownTrack else TrackType.UNKNOWN
                val bgColor = RaceIQColors.trackColor(slotTrack)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(bgColor.copy(alpha = if (isKnownHere) 0.30f else 0.22f))
                        .border(
                            width = 1.5.dp,
                            color = if (isKnownHere) bgColor else RaceIQColors.SurfaceBorder,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable { onSelectSlot(slot) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isKnownHere) knownTrack.label else "???",
                        color = if (isKnownHere) RaceIQColors.TextPrimary else RaceIQColors.TextSecondary,
                        fontWeight = if (isKnownHere) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp
                    )
                }
            }
        }

        Text(
            text = "দৃশ্যমান ট্র্যাক কোনটি? (১টি স্লট ১০%–৩০%, বাকি ২টি ??? স্লট ৭০%–৯০%)",
            color = RaceIQColors.TextSecondary,
            fontSize = 12.sp
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TrackType.entries.forEach { track ->
                val selected = knownTrack == track
                val trackColor = RaceIQColors.trackColor(track)
                FilterChip(
                    selected = selected,
                    onClick = { onSelectTrack(track) },
                    label = {
                        Text(
                            text = if (track == TrackType.UNKNOWN) "??? অজানা" else track.label,
                            fontSize = 12.sp
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = trackColor.copy(alpha = 0.25f),
                        selectedLabelColor = trackColor,
                        containerColor = RaceIQColors.SurfaceElevated,
                        labelColor = RaceIQColors.TextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = RaceIQColors.SurfaceBorder,
                        selectedBorderColor = trackColor
                    )
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomSegmentsSelector(state: RaceIQUiState, viewModel: RaceIQViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TrackDistributionBar(
            trackPercents = state.trackPercents,
            unknownPct = state.unknownPct
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "জানা: ${state.knownTotalPct}%",
                color = RaceIQColors.PrimaryCyan,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            Text(
                text = "অজানা (???): ${state.unknownPct}%",
                color = RaceIQColors.TextSecondary,
                fontSize = 13.sp
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PresetChip("20% Exp + 80% ???") {
                viewModel.applyTrackPreset(mapOf(TrackType.EXPRESSWAY to 20))
            }
            PresetChip("100% Highway") {
                viewModel.applyTrackPreset(mapOf(TrackType.HIGHWAY to 100))
            }
            PresetChip("50% Dirt + 50% Bumpy") {
                viewModel.applyTrackPreset(
                    mapOf(TrackType.DIRT to 50, TrackType.BUMPY to 50)
                )
            }
            PresetChip("রিসেট") {
                viewModel.applyTrackPreset(emptyMap())
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TrackType.knownTypes.forEach { track ->
                val active = (state.trackPercents[track] ?: 0) > 0
                val trackColor = RaceIQColors.trackColor(track)
                FilterChip(
                    selected = active,
                    onClick = { viewModel.toggleTrackPresence(track) },
                    label = { Text(track.label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = trackColor.copy(alpha = 0.22f),
                        selectedLabelColor = trackColor,
                        containerColor = RaceIQColors.SurfaceElevated,
                        labelColor = RaceIQColors.TextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = active,
                        borderColor = RaceIQColors.SurfaceBorder,
                        selectedBorderColor = trackColor
                    )
                )
            }
        }

        state.trackPercents.entries.forEach { (track, pct) ->
            val maxPossible = pct + state.unknownPct
            TrackPercentSliderRow(
                track = track,
                pct = pct,
                maxPossible = maxPossible,
                onChange = { viewModel.setTrackPercent(track, it) }
            )
        }
    }
}

@Composable
private fun VehicleSlotRow(
    index: Int,
    slot: VehicleSlotUi,
    manualTimelineEnabled: Boolean,
    onSelectVehicle: (Vehicle) -> Unit,
    onOddsChange: (String) -> Unit,
    onPoolChange: (String) -> Unit,
    onFirst10sChange: (String) -> Unit,
    onSecond10sChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RaceIQColors.SurfaceElevated)
            .border(1.dp, RaceIQColors.SurfaceBorder, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(RaceIQColors.PrimaryCyan.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${index + 1}",
                        color = RaceIQColors.PrimaryCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Outlined.DirectionsCar,
                    contentDescription = null,
                    tint = RaceIQColors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        text = slot.vehicle.label,
                        color = RaceIQColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "বেস অডস: ${slot.vehicle.baseOdds}x",
                        color = RaceIQColors.TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Box {
                FilledTonalButton(
                    onClick = { expanded = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("বদলান", fontSize = 12.sp)
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    Vehicle.entries.forEach { vehicle ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "${vehicle.label} (${vehicle.baseOdds}x)",
                                    fontWeight = if (vehicle == slot.vehicle) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                expanded = false
                                onSelectVehicle(vehicle)
                            }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = slot.oddsText,
                onValueChange = onOddsChange,
                label = { Text("Live Odds (যেমন 2.4)", fontSize = 11.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = RaceIQColors.PrimaryCyan,
                    unfocusedBorderColor = RaceIQColors.SurfaceBorder
                )
            )
            OutlinedTextField(
                value = slot.poolText,
                onValueChange = onPoolChange,
                label = { Text(if (manualTimelineEnabled) "সমাপ্তি মোট M" else "Pool M (যেমন 12.9)", fontSize = 11.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = RaceIQColors.PrimaryCyan,
                    unfocusedBorderColor = RaceIQColors.SurfaceBorder
                )
            )
        }

        if (manualTimelineEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = slot.first10sPoolText,
                    onValueChange = onFirst10sChange,
                    label = { Text("প্রথম ১০সেঃ M", fontSize = 10.5.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RaceIQColors.PrimaryCyan,
                        unfocusedBorderColor = RaceIQColors.SurfaceBorder
                    )
                )
                OutlinedTextField(
                    value = slot.second10sPoolText,
                    onValueChange = onSecond10sChange,
                    label = { Text("পরের ১০সেঃ +M", fontSize = 10.5.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RaceIQColors.PrimaryCyan,
                        unfocusedBorderColor = RaceIQColors.SurfaceBorder
                    )
                )
            }
        }
    }
}

@Composable
private fun TrackDistributionBar(trackPercents: Map<TrackType, Int>, unknownPct: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(14.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(RaceIQColors.trackColor(TrackType.UNKNOWN))
    ) {
        trackPercents.entries.forEach { (track, pct) ->
            if (pct > 0) {
                Box(
                    modifier = Modifier
                        .weight(pct.toFloat())
                        .fillMaxHeight()
                        .background(RaceIQColors.trackColor(track))
                )
            }
        }
        if (unknownPct > 0) {
            Box(
                modifier = Modifier
                    .weight(unknownPct.toFloat())
                    .fillMaxHeight()
                    .background(RaceIQColors.trackColor(TrackType.UNKNOWN))
            )
        }
    }
}

@Composable
private fun TrackPercentSliderRow(
    track: TrackType,
    pct: Int,
    maxPossible: Int,
    onChange: (Int) -> Unit
) {
    val trackColor = RaceIQColors.trackColor(track)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(RaceIQColors.SurfaceElevated)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(trackColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${track.label} (${track.bnLabel})",
                    color = RaceIQColors.TextPrimary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp
                )
            }
            Text(
                text = "$pct%",
                color = trackColor,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { onChange((pct - 5).coerceAtLeast(0)) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.width(36.dp)
            ) {
                Text("-5", fontSize = 12.sp, color = RaceIQColors.TextSecondary)
            }
            Slider(
                value = pct.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = trackColor,
                    activeTrackColor = trackColor,
                    inactiveTrackColor = RaceIQColors.SurfaceBorder
                )
            )
            TextButton(
                onClick = { onChange((pct + 5).coerceAtMost(maxPossible)) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.width(36.dp)
            ) {
                Text("+5", fontSize = 12.sp, color = RaceIQColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun PredictionResultCard(result: PredictionResult) {
    val accent = when (result.verdict) {
        VerdictType.HIGH_CONFIDENCE -> RaceIQColors.HighConfidence
        VerdictType.UPSET_ALERT -> RaceIQColors.UpsetAlert
        VerdictType.SKIP -> RaceIQColors.SkipRed
    }
    val verdictTitle = when (result.verdict) {
        VerdictType.HIGH_CONFIDENCE -> "HIGH CONFIDENCE • ${result.primaryPick?.label.orEmpty()}"
        VerdictType.UPSET_ALERT -> "UPSET ALERT • ${result.primaryPick?.label.orEmpty()}"
        VerdictType.SKIP -> "SKIP • ঝুঁকিপূর্ণ রেস"
    }
    val verdictIcon = when (result.verdict) {
        VerdictType.HIGH_CONFIDENCE -> Icons.Outlined.CheckCircle
        VerdictType.UPSET_ALERT -> Icons.Outlined.WarningAmber
        VerdictType.SKIP -> Icons.Outlined.Info
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaceIQColors.SurfaceCard),
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = verdictIcon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = verdictTitle,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = result.reason,
                        color = RaceIQColors.TextPrimary,
                        fontSize = 13.sp
                    )
                }
            }

            if (result.valueBetVehicle != null && result.valueBetEv != null) {
                Surface(
                    color = RaceIQColors.HighConfidence.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, RaceIQColors.HighConfidence.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.TrendingUp,
                            contentDescription = null,
                            tint = RaceIQColors.HighConfidence,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "বেস্ট রিটার্ন ভ্যালু: ${result.valueBetVehicle.label} (EV ${fmt2(result.valueBetEv)}x)",
                            color = RaceIQColors.HighConfidence,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatPill("লিড", "${fmt1(result.confidenceMarginPct)}%", Modifier.weight(1f))
                StatPill("অজানা ট্র্যাক", "${fmt1(result.unknownTrackPct)}%", Modifier.weight(1f))
                StatPill(
                    "ওয়েট",
                    "${(result.usedSpeedWeight * 100).roundToInt()}/${(result.usedOddsWeight * 100).roundToInt()}",
                    Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = RaceIQColors.SurfaceBorder)

            result.rankedCars.forEachIndexed { index, car ->
                CarPredictionRow(rank = index + 1, car = car, isTop = index == 0)
            }
        }
    }
}

@Composable
private fun SupremeJudgeVerdictCard(
    result: PredictionResult,
    state: RaceIQUiState,
    onRunAiJudge: () -> Unit,
    onOpenModelsTab: () -> Unit
) {
    val judge = result.supremeJudge ?: return
    val judgeAccent = when (judge.alignment) {
        JudgeAlignment.UNANIMOUS -> RaceIQColors.HighConfidence
        JudgeAlignment.TRAP_VETO -> RaceIQColors.UpsetAlert
        JudgeAlignment.CONFLICT_RESOLVED -> RaceIQColors.PrimaryCyan
        JudgeAlignment.HIGH_VARIANCE_SKIP -> RaceIQColors.SkipRed
    }
    val hasExternalAi = state.onDeviceLlmState.loadedModelPath != null || state.remoteJudgeConfig.isConfigured

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaceIQColors.SurfaceCard),
        border = BorderStroke(1.8.dp, judgeAccent.copy(alpha = 0.78f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Gavel,
                        contentDescription = null,
                        tint = judgeAccent,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "সর্বোচ্চ বিচারক (Supreme Judge)",
                        color = RaceIQColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    color = judgeAccent.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, judgeAccent.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = judge.alignment.label,
                        color = judgeAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Surface(
                color = judgeAccent.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, judgeAccent.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "চূড়ান্ত রায়: ${judge.finalPick?.label ?: "SKIP (বেট এড়িয়ে যান)"}",
                            color = judgeAccent,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = "${fmt1(judge.finalConfidencePct)}%",
                            color = judgeAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                    Text(
                        text = "স্টেক পরামর্শ: ${judge.stakeAdvice}" +
                            (judge.backupPick?.let { " • ব্যাকআপ: ${it.label}" }.orEmpty()),
                        color = RaceIQColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "১. পর্যবেক্ষণ: ${judge.observationSummary}",
                    color = RaceIQColors.TextSecondary,
                    fontSize = 12.sp
                )
                Text(
                    text = "৩. চূড়ান্ত বিশ্লেষণ: ${judge.deepReasoningSummary}",
                    color = RaceIQColors.TextPrimary,
                    fontSize = 12.sp
                )
            }

            Text(
                text = "২. পরীক্ষণ — ${judge.specialistVotes.size}টি স্পেশালিস্ট মডেলের ক্রস-এক্সামিনেশন",
                color = RaceIQColors.PrimaryCyan,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                judge.specialistVotes.forEach { vote ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(RaceIQColors.SurfaceElevated)
                            .padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = vote.modelName,
                                color = RaceIQColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${vote.favoredVehicle?.label ?: "SKIP"} (${fmt0Or1(vote.confidencePct)}% • ওয়েট ${vote.reliabilityWeightPct.roundToInt()}%)",
                                color = RaceIQColors.PrimaryCyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                        Text(
                            text = vote.rationale,
                            color = RaceIQColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            HorizontalDivider(color = RaceIQColors.SurfaceBorder)

            val audit = judge.llmAudit
            if (audit != null) {
                Surface(
                    color = RaceIQColors.SurfaceElevated,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, RaceIQColors.SecondaryIndigo.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "AI মডেল অডিট: ${audit.modelDisplayName}",
                                color = RaceIQColors.SecondaryIndigo,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp
                            )
                            Text(
                                text = "${audit.recommendedVehicle?.label ?: "SKIP"} (${audit.latencyMs}ms)",
                                color = RaceIQColors.HighConfidence,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                        Text(
                            text = "পর্যবেক্ষণ: ${audit.observation}",
                            color = RaceIQColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                        Text(
                            text = "পরীক্ষণ: ${audit.verification}",
                            color = RaceIQColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                        Text(
                            text = "রায় ও যুক্তি: ${audit.reasoning}",
                            color = RaceIQColors.TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasExternalAi) {
                    FilledTonalButton(
                        onClick = onRunAiJudge,
                        enabled = !state.isRunningLlmJudge,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp)
                    ) {
                        if (state.isRunningLlmJudge) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("AI বিচার করছে...", fontSize = 12.sp)
                        } else {
                            Text(
                                text = if (audit == null) "লোড করা AI জাজ চালান" else "পুনরায় AI বিচার করুন",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenModelsTab,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp)
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("অফলাইন AI মডেল ডাউনলোড / লিংক", fontSize = 12.sp)
                    }
                }
            }

            state.llmJudgeMessage?.let { msg ->
                Text(
                    text = msg,
                    color = RaceIQColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }
    }
}

private fun fmt0Or1(v: Double): String = String.format(Locale.US, "%.0f", v)

@Composable
private fun BettingTimelineComparisonCard(report: BettingTimelineReport) {
    SectionCard(title = "বেটিং স্পিড, ১০সে/২০সে ডায়মন্ড প্রবাহ ও পূর্বের তুলনা") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = null,
                        tint = RaceIQColors.PrimaryCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = report.velocityTrendLabel,
                        color = RaceIQColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp
                    )
                }
                report.countdownSecondsRemaining?.let { sec ->
                    Surface(
                        color = RaceIQColors.UpsetAlert.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, RaceIQColors.UpsetAlert.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "⏱ বাকি ${sec}s",
                            color = RaceIQColors.UpsetAlert,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatPill(
                    label = "১ম ১০সে. (${fmt0Or1(report.first10sShareOfFinalPct)}%)",
                    value = if (report.hasMultiSecondSamples) "${fmt1(report.first10sTotalM)}M (${fmt2(report.first10sSpeedMPerSec)}/s)" else "—",
                    modifier = Modifier.weight(1f)
                )
                StatPill(
                    label = "২য় ১০সে. (${fmt0Or1(report.second10sShareOfFinalPct)}%)",
                    value = if (report.hasMultiSecondSamples && report.elapsedSeconds > 10.0) "+${fmt1(report.second10sTotalM)}M (${fmt2(report.second10sSpeedMPerSec)}/s)" else "—",
                    modifier = Modifier.weight(1f)
                )
                StatPill(
                    label = "শেষ মোট (${fmt0Or1(report.elapsedSeconds)}s)",
                    value = "${fmt1(report.endTotalPoolM)}M",
                    modifier = Modifier.weight(1f)
                )
            }

            if (report.hasMultiSecondSamples && report.endTotalPoolM > 0.0) {
                val f1 = (report.first10sShareOfFinalPct / 100.0).toFloat().coerceIn(0f, 1f)
                val f2 = (report.second10sShareOfFinalPct / 100.0).toFloat().coerceIn(0f, 1f)
                val f3 = (report.lateEndShareOfFinalPct / 100.0).toFloat().coerceIn(0f, 1f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(RaceIQColors.SurfaceElevated)
                ) {
                    if (f1 > 0.01f) {
                        Box(
                            modifier = Modifier
                                .weight(f1)
                                .fillMaxHeight()
                                .background(RaceIQColors.PrimaryCyan)
                        )
                    }
                    if (f2 > 0.01f) {
                        Box(
                            modifier = Modifier
                                .weight(f2)
                                .fillMaxHeight()
                                .background(RaceIQColors.UpsetAlert)
                        )
                    }
                    if (f3 > 0.01f) {
                        Box(
                            modifier = Modifier
                                .weight(f3)
                                .fillMaxHeight()
                                .background(RaceIQColors.HighConfidence)
                        )
                    }
                }
            }

            Text(
                text = report.howTotalFormedSummary,
                color = RaceIQColors.TextSecondary,
                fontSize = 12.sp
            )

            if (report.perVehicleFlows.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    report.perVehicleFlows.forEach { vf ->
                        val isSmart = report.smartMoneyFlowVehicle == vf.vehicle
                        val isTrap = report.earlyTrapVehicle == vf.vehicle
                        val borderColor = when {
                            isSmart -> RaceIQColors.HighConfidence.copy(alpha = 0.55f)
                            isTrap -> RaceIQColors.UpsetAlert.copy(alpha = 0.55f)
                            else -> RaceIQColors.SurfaceBorder
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(RaceIQColors.SurfaceElevated)
                                .border(1.dp, borderColor, RoundedCornerShape(9.dp))
                                .padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${vf.vehicle.label} (${fmt0Or1(vf.finalSharePct)}% পুল)",
                                    color = RaceIQColors.TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = if (report.hasMultiSecondSamples) {
                                        "${fmt1(vf.first10sDiamondsM)}M → +${fmt1(vf.second10sDiamondsM)}M → মোট ${fmt1(vf.finalTotalDiamondsM)}M"
                                    } else {
                                        "মোট ${fmt1(vf.finalTotalDiamondsM)}M"
                                    },
                                    color = RaceIQColors.PrimaryCyan,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.5.sp
                                )
                            }
                            Text(
                                text = vf.flowPatternLabel,
                                color = when {
                                    isSmart -> RaceIQColors.HighConfidence
                                    isTrap -> RaceIQColors.UpsetAlert
                                    else -> RaceIQColors.TextMuted
                                },
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            report.previousComparison?.let { prev ->
                Surface(
                    color = RaceIQColors.SecondaryIndigo.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, RaceIQColors.SecondaryIndigo.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "পূর্বের বেটের সাথে তুলনা (${prev.previousRoundCount} রাউন্ড ইতিহাস)",
                            color = RaceIQColors.SecondaryIndigo,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = prev.comparisonSummary,
                            color = RaceIQColors.TextPrimary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PsychologyAndTechniquesCard(
    result: PredictionResult,
    allTechniques: List<DiscoveredTechnique>
) {
    val report = result.psychologyReport
    val currentTechniques = result.activeTechniques.filter { it.appliesToCurrentRace }
    if (report == null && currentTechniques.isEmpty()) return

    val score = report?.crowdIrrationalityScore ?: 0
    val barColor = when {
        score >= 65 -> RaceIQColors.SkipRed
        score >= 38 -> RaceIQColors.UpsetAlert
        else -> RaceIQColors.HighConfidence
    }

    SectionCard(title = "ক্রাউড সাইকোলজি ও লজিক্যাল প্যাটার্ন") {
        if (report != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Psychology,
                        contentDescription = null,
                        tint = RaceIQColors.SecondaryIndigo,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = report.regimeLabel,
                        color = RaceIQColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = barColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, barColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "বায়াস $score/100",
                        color = barColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(RaceIQColors.SurfaceElevated)
            ) {
                val fraction = (score.coerceIn(0, 100) / 100f).coerceAtLeast(0.04f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(barColor)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val favLabel = buildString {
                    append(report.crowdFavorite?.label ?: "নেই")
                    report.crowdFavoriteSharePct?.let { append(" (${it.roundToInt()}%)") }
                }
                StatPill("ক্রাউড ফেভ", favLabel, Modifier.weight(1f))
                StatPill(
                    "ভ্যালু টার্গেট",
                    report.contrarianTarget?.label ?: "—",
                    Modifier.weight(1f)
                )
                StatPill(
                    "লেট মানি",
                    report.lateSmartMoneyVehicle?.label ?: "—",
                    Modifier.weight(1f)
                )
            }

            Text(
                text = report.tacticalSummary,
                color = RaceIQColors.TextSecondary,
                fontSize = 12.sp
            )

            if (report.signals.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report.signals.forEach { signal ->
                        val signalColor = when (signal.type) {
                            PsychologySignalType.ANCHORING_BAIT_TRAP,
                            PsychologySignalType.EXTREME_HERD_BUBBLE,
                            PsychologySignalType.LATE_RETAIL_FOMO_SPIKE -> RaceIQColors.UpsetAlert
                            PsychologySignalType.NEGLECTED_ALL_TERRAIN_SLEEPER,
                            PsychologySignalType.LATE_SMART_MONEY_INFLOW -> RaceIQColors.HighConfidence
                            PsychologySignalType.CHALK_STREAK_OVERCONFIDENCE,
                            PsychologySignalType.UPSET_VARIANCE_REGIME -> RaceIQColors.SecondaryIndigo
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(RaceIQColors.SurfaceElevated)
                                .border(
                                    1.dp,
                                    signalColor.copy(alpha = 0.32f),
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = signal.title,
                                    color = signalColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                val nudgeText = if (signal.targetVehicle != null && kotlin.math.abs(signal.probabilityNudgePct) >= 0.1) {
                                    val sign = if (signal.probabilityNudgePct >= 0) "+" else ""
                                    "${signal.targetVehicle.label} $sign${fmt1(signal.probabilityNudgePct)}%"
                                } else {
                                    "বায়াস ${fmt1(signal.biasSeverityPct)}%"
                                }
                                Text(
                                    text = nudgeText,
                                    color = RaceIQColors.PrimaryCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = signal.reasoning,
                                color = RaceIQColors.TextPrimary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        if (currentTechniques.isNotEmpty()) {
            HorizontalDivider(color = RaceIQColors.SurfaceBorder)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AutoGraph,
                    contentDescription = null,
                    tint = RaceIQColors.PrimaryCyan,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "এই রেসে শনাক্ত করা লজিক্যাল টেকনিক (${currentTechniques.size})",
                    color = RaceIQColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                currentTechniques.forEach { technique ->
                    TechniqueRowCard(technique = technique)
                }
            }
        } else if (allTechniques.isNotEmpty()) {
            HorizontalDivider(color = RaceIQColors.SurfaceBorder)
            Text(
                text = "ইঞ্জিন মোট ${allTechniques.size}টি প্যাটার্ন পর্যবেক্ষণ করছে — বিস্তারিত দেখতে 'লার্নিং' ট্যাব খুলুন।",
                color = RaceIQColors.TextMuted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun AiPatternLabCard(techniques: List<DiscoveredTechnique>) {
    val activeCount = techniques.count { it.status == TechniqueStatus.ACTIVE }
    val testingCount = techniques.count { it.status == TechniqueStatus.TESTING }
    val observingCount = techniques.count { it.status == TechniqueStatus.OBSERVING }

    SectionCard(title = "AI লজিক, প্যাটার্ন ও সাইকোলজি ল্যাব") {
        Text(
            text = "প্রতিটি সেভ করা রেস থেকে ইঞ্জিন নিজেই হাইপোথিসিস যাচাই করে প্রমাণিত লজিক্যাল টেকনিক 'সক্রিয়' করে এবং লাইভ প্রেডিকশনে কাজে লাগায়।",
            color = RaceIQColors.TextSecondary,
            fontSize = 12.sp
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatPill("সক্রিয় টেকনিক", "$activeCount", Modifier.weight(1f))
            StatPill("পরীক্ষাধীন", "$testingCount", Modifier.weight(1f))
            StatPill("পর্যবেক্ষণ", "$observingCount", Modifier.weight(1f))
        }

        if (techniques.isEmpty()) {
            Text(
                text = "এখনো যথেষ্ট ডেটা নেই — কয়েকটি রাউন্ড সেভ করলেই এখানে প্যাটার্ন তৈরি হবে।",
                color = RaceIQColors.TextSecondary,
                fontSize = 13.sp
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                techniques.forEach { technique ->
                    TechniqueRowCard(technique = technique)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TechniqueRowCard(technique: DiscoveredTechnique) {
    val (statusLabel, statusColor) = when (technique.status) {
        TechniqueStatus.ACTIVE -> "সক্রিয়" to RaceIQColors.HighConfidence
        TechniqueStatus.TESTING -> "পরীক্ষাধীন" to RaceIQColors.UpsetAlert
        TechniqueStatus.OBSERVING -> "পর্যবেক্ষণ" to RaceIQColors.TextSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(RaceIQColors.SurfaceElevated)
            .border(
                1.dp,
                if (technique.appliesToCurrentRace) RaceIQColors.PrimaryCyan.copy(alpha = 0.45f)
                else RaceIQColors.SurfaceBorder,
                RoundedCornerShape(10.dp)
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Surface(
                color = statusColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = statusLabel,
                    color = statusColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
            Surface(
                color = RaceIQColors.SurfaceCard,
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = technique.categoryLabel,
                    color = RaceIQColors.PrimaryCyan,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
            if (technique.appliesToCurrentRace) {
                Surface(
                    color = RaceIQColors.HighConfidence.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "চলমান রেসে প্রযোজ্য",
                        color = RaceIQColors.HighConfidence,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
        }

        Text(
            text = technique.title,
            color = RaceIQColors.TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
        )
        Text(
            text = "লজিক: ${technique.logicalRule}",
            color = RaceIQColors.PrimaryCyan,
            fontSize = 11.sp
        )
        Text(
            text = technique.hypothesisReason,
            color = RaceIQColors.TextSecondary,
            fontSize = 11.sp
        )

        val liftSign = if (technique.empiricalLiftPct >= 0.0) "+" else ""
        val proofText = if (technique.evidenceTrials > 0) {
            "প্রমাণ: ${technique.evidenceHits}/${technique.evidenceTrials} (${fmt1(technique.winRatePct)}%) • বেসলাইন ${fmt1(technique.baselineRatePct)}% • লিফট $liftSign${fmt1(technique.empiricalLiftPct)}%"
        } else {
            "প্রমাণ: ০ রাউন্ড (ডেটা সংগ্রহ চলছে)"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = proofText,
                color = RaceIQColors.TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f)
            )
            if (technique.status == TechniqueStatus.ACTIVE && kotlin.math.abs(technique.probabilityNudgePct) >= 0.1) {
                val nSign = if (technique.probabilityNudgePct >= 0.0) "+" else ""
                Text(
                    text = "$nSign${fmt1(technique.probabilityNudgePct)}%",
                    color = RaceIQColors.HighConfidence,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun CarPredictionRow(rank: Int, car: CarPrediction, isTop: Boolean) {
    val barColor = if (isTop) RaceIQColors.PrimaryCyan else RaceIQColors.SecondaryIndigo
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(RaceIQColors.SurfaceElevated)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val oddsLabel = car.odds?.let { " • ${fmt1(it)}x" }.orEmpty()
            Text(
                text = "#$rank ${car.vehicle.label}$oddsLabel",
                color = RaceIQColors.TextPrimary,
                fontWeight = if (isTop) FontWeight.Bold else FontWeight.Medium,
                fontSize = 14.sp
            )
            Text(
                text = "${fmt1(car.winProbabilityPct)}%",
                color = barColor,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        LinearProgressIndicator(
            progress = { (car.winProbabilityPct / 100.0).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = barColor,
            trackColor = RaceIQColors.SurfaceBorder
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "গতি: ${fmt1(car.expectedSpeed)} km/h • ম্যাথ: ${fmt1(car.mathWinProbabilityPct)}%",
                color = RaceIQColors.TextSecondary,
                fontSize = 12.sp
            )
            val ev = car.expectedValue
            val edge = car.valueEdgePct
            if (ev != null) {
                val evColor = if (ev >= 1.05) RaceIQColors.HighConfidence else RaceIQColors.TextSecondary
                Text(
                    text = "EV: ${fmt2(ev)}x",
                    color = evColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            } else if (edge != null) {
                val edgeSign = if (edge >= 0) "+" else ""
                val edgeColor = if (edge >= 5.0) RaceIQColors.HighConfidence else RaceIQColors.TextSecondary
                Text(
                    text = "Edge: $edgeSign${fmt1(edge)}%",
                    color = edgeColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostRaceTrainingCard(
    state: RaceIQUiState,
    onSelectWinner: (Vehicle) -> Unit,
    onSelectHidden1: (TrackType) -> Unit,
    onSelectHidden2: (TrackType) -> Unit,
    onSelectCustomHidden: (TrackType) -> Unit,
    onRecordOutcome: () -> Unit
) {
    SectionCard(title = "৪. রেসের আসল ফলাফল সেভ (Self-Learning)") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "কে জিতেছে?",
                color = RaceIQColors.TextSecondary,
                fontSize = 13.sp
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.slots.forEach { slot ->
                    val selected = state.selectedActualWinner == slot.vehicle
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectWinner(slot.vehicle) },
                        label = { Text(slot.vehicle.label) }
                    )
                }
            }

            if (state.inputMode == PredictionInputMode.CHAMET_3_SLOT) {
                Text(
                    text = "১ম ??? স্লটে কোন ট্র্যাক ছিল?",
                    color = RaceIQColors.TextSecondary,
                    fontSize = 13.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TrackType.knownTypes.forEach { track ->
                        FilterChip(
                            selected = state.chametHiddenTrack1 == track,
                            onClick = { onSelectHidden1(track) },
                            label = { Text(track.label, fontSize = 12.sp) }
                        )
                    }
                }

                Text(
                    text = "২য় ??? স্লটে কোন ট্র্যাক ছিল?",
                    color = RaceIQColors.TextSecondary,
                    fontSize = 13.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TrackType.knownTypes.forEach { track ->
                        FilterChip(
                            selected = state.chametHiddenTrack2 == track,
                            onClick = { onSelectHidden2(track) },
                            label = { Text(track.label, fontSize = 12.sp) }
                        )
                    }
                }
            } else if (state.unknownPct >= 5) {
                Text(
                    text = "অজানা (${state.unknownPct}%) অংশে কোন ট্র্যাক ছিল?",
                    color = RaceIQColors.TextSecondary,
                    fontSize = 13.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TrackType.knownTypes.forEach { track ->
                        val selected = state.selectedHiddenTrack == track
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectCustomHidden(track) },
                            label = { Text(track.label, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (state.outcomeRecordedMessage != null) {
                Text(
                    text = state.outcomeRecordedMessage,
                    color = RaceIQColors.HighConfidence,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp
                )
            }

            OutlinedButton(
                onClick = onRecordOutcome,
                enabled = !state.outcomeSavedForCurrentPrediction && state.selectedActualWinner != null,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, RaceIQColors.PrimaryCyan)
            ) {
                Text(
                    text = if (state.outcomeSavedForCurrentPrediction) {
                        "এই রাউন্ড সেভ করা হয়েছে ✓"
                    } else {
                        "ফলাফল সেভ ও ইঞ্জিন ট্রেইন করুন"
                    },
                    color = RaceIQColors.PrimaryCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedMatrixScreen() {
    var selectedTrack by remember { mutableStateOf<TrackType?>(null) }
    val tracksToShow = selectedTrack?.let { listOf(it) } ?: TrackType.knownTypes

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard(title = "৬x৯ আসল স্পিড ম্যাট্রিক্স (km/h)") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedTrack == null,
                        onClick = { selectedTrack = null },
                        label = { Text("সব ট্র্যাক") }
                    )
                    TrackType.knownTypes.forEach { track ->
                        FilterChip(
                            selected = selectedTrack == track,
                            onClick = { selectedTrack = track },
                            label = { Text(track.label) }
                        )
                    }
                }
            }
        }

        items(tracksToShow) { track ->
            val trackColor = RaceIQColors.trackColor(track)
            val rankedVehicles = Vehicle.entries
                .map { it to SpeedMatrix.getSpeed(track, it) }
                .sortedByDescending { it.second }
            val maxSpeed = rankedVehicles.first().second.coerceAtLeast(1.0)

            SectionCard(title = "${track.label} (${track.bnLabel})") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rankedVehicles.forEachIndexed { idx, (vehicle, speed) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}. ${vehicle.label}",
                                color = RaceIQColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.width(128.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                progress = { (speed / maxSpeed).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (idx == 0) RaceIQColors.HighConfidence else trackColor,
                                trackColor = RaceIQColors.SurfaceElevated
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "${speed.roundToInt()}",
                                color = RaceIQColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier.width(34.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LearningScreen(state: RaceIQUiState, viewModel: RaceIQViewModel) {
    var showResetDialog by remember { mutableStateOf(false) }
    val snap = state.engineSnapshot
    val accuracyPct = if (snap.roundsTrained > 0) {
        (snap.correctPredictions.toDouble() / snap.roundsTrained) * 100.0
    } else {
        0.0
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("লার্নিং ডেটা রিসেট?") },
            text = { Text("শেখা সব ট্র্যাক প্যাটার্ন, ওয়েট এবং রেস হিস্ট্রি মুছে যাবে।") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        viewModel.resetLearning()
                    }
                ) {
                    Text("হ্যাঁ, রিসেট করুন", color = RaceIQColors.SkipRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("বাতিল")
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionCard(title = "অ্যাডাপ্টিভ ইঞ্জিন অবস্থা") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatPill("ট্রেইনড", "${snap.roundsTrained}", Modifier.weight(1f))
                        StatPill("সঠিক", "${snap.correctPredictions}", Modifier.weight(1f))
                        StatPill("অ্যাকুরেসি", "${fmt1(accuracyPct)}%", Modifier.weight(1f))
                    }

                    Text(
                        text = "বর্তমান ওয়েট: স্পিড ${(snap.speedWeight * 100).roundToInt()}% • অডস ${(snap.oddsWeight * 100).roundToInt()}%",
                        color = RaceIQColors.TextSecondary,
                        fontSize = 13.sp
                    )

                    LinearProgressIndicator(
                        progress = { snap.speedWeight.toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = RaceIQColors.PrimaryCyan,
                        trackColor = RaceIQColors.UpsetAlert
                    )
                }
            }
        }

        item {
            AiModelsHubCard(state = state, viewModel = viewModel)
        }

        item {
            SectionCard(title = "স্পিড হিসাবের পদ্ধতি") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedAggregationMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(RaceIQColors.SurfaceElevated)
                                .clickable { viewModel.setSpeedMode(mode) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = snap.speedMode == mode,
                                onClick = { viewModel.setSpeedMode(mode) }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = mode.label,
                                    color = RaceIQColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = mode.description,
                                    color = RaceIQColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "শেখা লুকানো ট্র্যাক প্যাটার্ন") {
                if (snap.transitionCounts.isEmpty()) {
                    Text(
                        text = "এখনো কোনো রাউন্ড ট্রেইন করা হয়নি। প্রেডিকশন শেষে ফলাফল সেভ করলে এখানে প্যাটার্ন তৈরি হবে।",
                        color = RaceIQColors.TextSecondary,
                        fontSize = 13.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        snap.transitionCounts.forEach { (visible, hiddenMap) ->
                            val total = hiddenMap.values.sum().coerceAtLeast(1)
                            val summary = hiddenMap.entries
                                .sortedByDescending { it.value }
                                .joinToString(" • ") { (h, w) ->
                                    "${h.label} ${(w * 100.0 / total).roundToInt()}%"
                                }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(RaceIQColors.SurfaceElevated)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "দৃশ্যমান: ${visible.label}",
                                    color = RaceIQColors.PrimaryCyan,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = "লুকানো সম্ভাব্যতা: $summary",
                                    color = RaceIQColors.TextPrimary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "রোড % ও স্লট-ভিত্তিক প্রবণতা") {
                val hasRoadStats = snap.trackPctCounts.isNotEmpty() || snap.slotPctCounts.isNotEmpty()
                if (!hasRoadStats) {
                    Text(
                        text = "চলমান রেসে লাইভ স্ক্যান করলে প্রতিটি রোডের আসল % এবং বাম/মাঝ/ডান স্লটের গড় দৈর্ঘ্য এখানে জমা হবে।",
                        color = RaceIQColors.TextSecondary,
                        fontSize = 13.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (snap.slotPctCounts.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TrackSlot.entries.forEach { slot ->
                                    val cnt = snap.slotPctCounts[slot] ?: 0
                                    val avg = if (cnt > 0) (snap.slotPctSums[slot] ?: 0.0) / cnt else null
                                    val shortSlot = when (slot) {
                                        TrackSlot.LEFT -> "বাম"
                                        TrackSlot.MIDDLE -> "মাঝ"
                                        TrackSlot.RIGHT -> "ডান"
                                    }
                                    StatPill(
                                        label = "$shortSlot গড়",
                                        value = avg?.let { "${fmt1(it)}%" } ?: "--",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        TrackType.knownTypes.forEach { track ->
                            val cnt = snap.trackPctCounts[track] ?: 0
                            if (cnt > 0) {
                                val avg = (snap.trackPctSums[track] ?: 0.0) / cnt
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(RaceIQColors.SurfaceElevated)
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${track.label} (${cnt}x)",
                                        color = RaceIQColors.TextPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "গড় ${fmt1(avg)}%",
                                        color = RaceIQColors.trackColor(track),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            AiPatternLabCard(techniques = state.discoveredTechniques)
        }

        item {
            SectionCard(title = "সাম্প্রতিক রেস হিস্ট্রি (${state.history.size})") {
                if (state.history.isEmpty()) {
                    Text(
                        text = "কোনো সেভ করা রেস নেই।",
                        color = RaceIQColors.TextSecondary,
                        fontSize = 13.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.history.take(15).forEach { entry ->
                            HistoryItemRow(entry)
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, RaceIQColors.SkipRed.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = RaceIQColors.SkipRed
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("লার্নিং ডেটা রিসেট করুন", color = RaceIQColors.SkipRed)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiModelsHubCard(state: RaceIQUiState, viewModel: RaceIQViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showRemoteEditor by remember { mutableStateOf(false) }
    var remoteProvider by remember(state.remoteJudgeConfig) { mutableStateOf(state.remoteJudgeConfig.provider) }
    var remoteEndpoint by remember(state.remoteJudgeConfig) { mutableStateOf(state.remoteJudgeConfig.endpointUrl) }
    var remoteModel by remember(state.remoteJudgeConfig) { mutableStateOf(state.remoteJudgeConfig.modelName) }
    var remoteApiKey by remember(state.remoteJudgeConfig) { mutableStateOf(state.remoteJudgeConfig.apiKey) }

    val modelFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importCustomAiModel(uri)
        }
    }

    fun openUrlInBrowser(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "লিংক খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    fun copyDownloadUrl(name: String, url: String) {
        clipboard.setText(AnnotatedString(url))
        Toast.makeText(context, "$name-এর ডাউনলোড লিংক কপি হয়েছে", Toast.LENGTH_SHORT).show()
    }

    SectionCard(title = "সর্বোচ্চ বিচারক AI মডেল হাব (ডাউনলোড ও লিংক)") {
        Text(
            text = "মডেলগুলোর সাইজ 328 MB – 2.3 GB হওয়ায় APK ফাইলের সাথে আগে থেকে যুক্ত করা যায় না; এখান থেকে সরাসরি অ্যাপেই ডাউনলোড করুন অথবা অফিসিয়াল লিংক থেকে ডাউনলোড করে ফাইলটি ইমপোর্ট করুন।",
            color = RaceIQColors.TextSecondary,
            fontSize = 12.sp
        )

        val llm = state.onDeviceLlmState
        Surface(
            color = RaceIQColors.SurfaceElevated,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                1.dp,
                if (llm.loadedModelPath != null) RaceIQColors.HighConfidence.copy(alpha = 0.55f)
                else RaceIQColors.SurfaceBorder
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (llm.loadedModelPath != null) {
                            "সক্রিয় অফলাইন AI: ${llm.loadedModelName} (${if (llm.usedGpu) "GPU" else "CPU"})"
                        } else {
                            "বিল্ট-ইন ৪-মডেল অফলাইন সুপ্রিম কোর্ট চালু"
                        },
                        color = if (llm.loadedModelPath != null) RaceIQColors.HighConfidence else RaceIQColors.PrimaryCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (llm.loadedModelPath != null) {
                        TextButton(
                            onClick = { viewModel.unloadLocalAiModel() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("আনলোড", color = RaceIQColors.UpsetAlert, fontSize = 11.sp)
                        }
                    }
                }
                Text(
                    text = state.llmJudgeMessage ?: llm.statusMessage,
                    color = RaceIQColors.TextSecondary,
                    fontSize = 11.5.sp
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = { modelFilePicker.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(9.dp)
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(".litertlm ফাইল ইমপোর্ট", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { openUrlInBrowser("https://huggingface.co/litert-community") },
                shape = RoundedCornerShape(9.dp)
            ) {
                Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("সব মডেল পেজ", fontSize = 12.sp)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.modelCatalog.forEach { spec ->
                val install = state.modelInstallStates[spec.id] ?: ModelInstallState(spec.id)
                val isLoadedNow = llm.loadedModelPath != null && install.filePath == llm.loadedModelPath

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(RaceIQColors.SurfaceElevated)
                        .border(
                            1.dp,
                            if (isLoadedNow) RaceIQColors.HighConfidence.copy(alpha = 0.65f)
                            else RaceIQColors.SurfaceBorder,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = spec.name,
                            color = RaceIQColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = RaceIQColors.SurfaceCard,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = spec.badge,
                                color = RaceIQColors.PrimaryCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Text(
                        text = "${spec.roleDescription} (সর্বনিম্ন ${spec.minRamGb}GB RAM)",
                        color = RaceIQColors.TextSecondary,
                        fontSize = 11.5.sp
                    )

                    if (install.status == ModelInstallStatus.DOWNLOADING || install.status == ModelInstallStatus.IMPORTING) {
                        LinearProgressIndicator(
                            progress = { (install.progressPct / 100f).coerceIn(0.02f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = RaceIQColors.PrimaryCyan,
                            trackColor = RaceIQColors.SurfaceCard
                        )
                    }

                    install.message?.let { msg ->
                        Text(
                            text = msg,
                            color = if (install.status == ModelInstallStatus.ERROR) RaceIQColors.SkipRed else RaceIQColors.HighConfidence,
                            fontSize = 11.sp
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        when (install.status) {
                            ModelInstallStatus.INSTALLED -> {
                                val path = install.filePath
                                if (path != null) {
                                    Button(
                                        onClick = { if (!isLoadedNow) viewModel.loadLocalAiModel(path, spec) },
                                        enabled = !isLoadedNow && !llm.isLoading,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isLoadedNow) RaceIQColors.HighConfidence else RaceIQColors.PrimaryCyan,
                                            contentColor = RaceIQColors.BgDark
                                        )
                                    ) {
                                        Text(
                                            text = if (isLoadedNow) "লোড আছে ✓" else "লোড ও সক্রিয়",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.deleteLocalAiModel(path) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("মুছুন", color = RaceIQColors.SkipRed, fontSize = 11.sp)
                                    }
                                }
                            }
                            ModelInstallStatus.DOWNLOADING -> {
                                OutlinedButton(
                                    onClick = { viewModel.cancelAiModelDownload(spec.id) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("বাতিল", color = RaceIQColors.SkipRed, fontSize = 11.sp)
                                }
                            }
                            ModelInstallStatus.IMPORTING -> {
                                Text("ইমপোর্ট হচ্ছে...", color = RaceIQColors.PrimaryCyan, fontSize = 11.sp)
                            }
                            ModelInstallStatus.NOT_INSTALLED, ModelInstallStatus.ERROR -> {
                                if (spec.directInAppDownload) {
                                    Button(
                                        onClick = { viewModel.downloadAiModel(spec) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = RaceIQColors.PrimaryCyan,
                                            contentColor = RaceIQColors.BgDark
                                        )
                                    ) {
                                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("অ্যাপে ডাউনলোড", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val target = if (spec.directInAppDownload) spec.downloadUrl else spec.modelPageUrl
                                openUrlInBrowser(target)
                            },
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (spec.directInAppDownload) "ডাউনলোড লিংক" else "লাইসেন্স ও লিংক", fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = { copyDownloadUrl(spec.name, spec.downloadUrl) },
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("লিংক কপি", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        if (state.customModels.isNotEmpty()) {
            HorizontalDivider(color = RaceIQColors.SurfaceBorder)
            Text(
                text = "ইমপোর্ট করা কাস্টম মডেল (${state.customModels.size})",
                color = RaceIQColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.5.sp
            )
            state.customModels.forEach { custom ->
                val isLoadedNow = llm.loadedModelPath == custom.filePath
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(RaceIQColors.SurfaceElevated)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = custom.fileName,
                            color = RaceIQColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = LocalModelManager.formatMb(custom.sizeBytes),
                            color = RaceIQColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { if (!isLoadedNow) viewModel.loadLocalAiModel(custom.filePath, null) },
                            enabled = !isLoadedNow && !llm.isLoading,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(if (isLoadedNow) "লোড আছে" else "লোড", fontSize = 11.sp)
                        }
                        TextButton(onClick = { viewModel.deleteLocalAiModel(custom.filePath) }) {
                            Text("মুছুন", color = RaceIQColors.SkipRed, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = RaceIQColors.SurfaceBorder)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { showRemoteEditor = !showRemoteEditor }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "ঐচ্ছিক: Gemini API / Ollama / OpenRouter জাজ",
                color = RaceIQColors.PrimaryCyan,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
            Text(
                text = if (showRemoteEditor) "লুকান" else if (state.remoteJudgeConfig.isConfigured) "সক্রিয় ✓" else "সেটআপ",
                color = if (state.remoteJudgeConfig.isConfigured) RaceIQColors.HighConfidence else RaceIQColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        if (showRemoteEditor) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RemoteJudgeProvider.entries.forEach { p ->
                        FilterChip(
                            selected = remoteProvider == p,
                            onClick = {
                                remoteProvider = p
                                if (p != RemoteJudgeProvider.NONE) {
                                    if (remoteEndpoint.isBlank()) remoteEndpoint = p.defaultEndpoint
                                    if (remoteModel.isBlank()) remoteModel = p.defaultModel
                                }
                            },
                            label = { Text(p.name, fontSize = 11.sp) }
                        )
                    }
                }
                if (remoteProvider != RemoteJudgeProvider.NONE) {
                    OutlinedTextField(
                        value = remoteEndpoint,
                        onValueChange = { remoteEndpoint = it },
                        label = { Text("এন্ডপয়েন্ট URL", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = remoteModel,
                        onValueChange = { remoteModel = it },
                        label = { Text("মডেল নাম (যেমন gemini-2.5-flash / deepseek-r1)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = remoteApiKey,
                        onValueChange = { remoteApiKey = it },
                        label = { Text("API কী (লোকাল Ollama-তে খালি রাখুন)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Button(
                    onClick = {
                        viewModel.updateRemoteJudgeConfig(
                            RemoteJudgeConfig(
                                provider = remoteProvider,
                                endpointUrl = remoteEndpoint,
                                modelName = remoteModel,
                                apiKey = remoteApiKey
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(9.dp)
                ) {
                    Text("রিমোট AI জাজ সেভ করুন", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun HistoryItemRow(entry: RoundHistoryEntry) {
    val badgeColor = when {
        entry.predictedWinner == null -> RaceIQColors.TextSecondary
        entry.wasCorrect -> RaceIQColors.HighConfidence
        else -> RaceIQColors.SkipRed
    }
    val statusText = when {
        entry.predictedWinner == null -> "SKIP"
        entry.wasCorrect -> "সঠিক"
        else -> "ভুল"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(RaceIQColors.SurfaceElevated)
            .padding(10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val trackSummary = if (entry.observedSegments.isNotEmpty()) {
                entry.observedSegments.joinToString(" | ") { seg ->
                    "${seg.trackType.label} ${fmt1(seg.percentage)}%"
                }
            } else {
                val hiddenLabels = listOfNotNull(entry.hiddenTrack, entry.hiddenTrack2).joinToString(", ") { it.label }
                val hiddenText = if (hiddenLabels.isNotEmpty()) " + ???:($hiddenLabels)" else ""
                "${entry.primaryVisibleTrack.label}$hiddenText"
            }
            Text(
                text = trackSummary,
                color = RaceIQColors.TextPrimary,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp
            )
            Text(
                text = "পিক: ${entry.predictedWinner?.label ?: "SKIP"} → জয়ী: ${entry.actualWinner.label}",
                color = RaceIQColors.TextSecondary,
                fontSize = 12.sp
            )
            val psychTags = buildList {
                entry.actualWinnerOdds?.let { add("জয়ী অডস ${fmt1(it)}x") }
                if (entry.hadBaitTrap) add("বেইট ট্র্যাপ")
                val cf = entry.crowdFavorite
                if (cf != null && cf != entry.actualWinner) add("আপসেট vs ${cf.label}")
                entry.lateMoverVehicle?.let { add("লেট মানি: ${it.label}") }
            }
            if (psychTags.isNotEmpty()) {
                Text(
                    text = psychTags.joinToString(" • "),
                    color = RaceIQColors.PrimaryCyan,
                    fontSize = 11.sp
                )
            }
        }
        Surface(
            color = badgeColor.copy(alpha = 0.18f),
            shape = RoundedCornerShape(6.dp)
        ) {
            Text(
                text = statusText,
                color = badgeColor,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaceIQColors.SurfaceCard),
        border = BorderStroke(1.dp, RaceIQColors.SurfaceBorder),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = RaceIQColors.TextPrimary
            )
            content()
        }
    }
}

@Composable
private fun StatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(RaceIQColors.SurfaceElevated)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = label, color = RaceIQColors.TextSecondary, fontSize = 11.sp)
        Text(
            text = value,
            color = RaceIQColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
    }
}

@Composable
private fun PresetChip(label: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        color = RaceIQColors.SurfaceElevated,
        border = BorderStroke(1.dp, RaceIQColors.SurfaceBorder),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = label,
            color = RaceIQColors.PrimaryCyan,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun fmt1(value: Double): String = String.format(Locale.US, "%.1f", value)
private fun fmt2(value: Double): String = String.format(Locale.US, "%.2f", value)
