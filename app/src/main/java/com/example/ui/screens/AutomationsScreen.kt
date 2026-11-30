package com.example.ui.screens

import android.app.TimePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AutomationActionType
import com.example.data.AutomationCategory
import com.example.data.AutomationRoutine
import com.example.ui.LeviViewModel
import com.example.ui.UiState
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassPill
import com.example.ui.components.adaptiveHorizontalPadding
import com.example.ui.theme.GraphiteElevated
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.TitaniumWhite
import com.example.voice.DailyScheduleConfig
import com.example.voice.DailyScheduleItem
import com.example.voice.DailyScheduleKind
import com.example.voice.DailyScheduleMath
import com.example.voice.MealAnchor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationsScreen(
    viewModel: LeviViewModel,
    onRunAndViewLive: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val automationsUi by viewModel.automationsState.collectAsStateWithLifecycle()
    val dailyScheduleConfig by viewModel.dailyScheduleConfig.collectAsStateWithLifecycle()
    val canExactAlarms by viewModel.canScheduleExactAlarms.collectAsStateWithLifecycle()
    var selectedCategory by remember { mutableStateOf<AutomationCategory?>(null) }
    var editingRoutine by remember { mutableStateOf<AutomationRoutine?>(null) }
    var showEditorSheet by remember { mutableStateOf(false) }
    var showDailyItemSheet by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingRoutine = null
                    showEditorSheet = true
                },
                shape = CircleShape,
                containerColor = TitaniumWhite,
                contentColor = ObsidianBlack,
                modifier = Modifier.testTag("add_automation_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create automation")
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            val horizPad = adaptiveHorizontalPadding(maxWidth)

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
            ) {
                Column(modifier = Modifier.padding(horizontal = horizPad, vertical = 12.dp)) {
                    Text(
                        text = "Voice Routines",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TitaniumWhite
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Trigger custom tasks, Meta apps, calls, or message reading hands-free.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SilverText
                    )
                }

                // Monochrome Glass Filter Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = horizPad, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonoFilterPill(
                        label = "All",
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null }
                    )
                    AutomationCategory.entries.forEach { cat ->
                        MonoFilterPill(
                            label = cat.label,
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = if (selectedCategory == cat) null else cat }
                        )
                    }
                }

                when (val state = automationsUi) {
                    is UiState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = TitaniumWhite, strokeWidth = 2.dp)
                        }
                    }

                    is UiState.Error -> {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = state.message, color = MaterialTheme.colorScheme.error)
                        }
                    }

                    is UiState.Success -> {
                        val filtered = if (selectedCategory == null) {
                            state.data
                        } else {
                            state.data.filter { AutomationCategory.fromRaw(it.category) == selectedCategory }
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = horizPad,
                                end = horizPad,
                                top = 8.dp,
                                bottom = 96.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "daily_meal_tablet_schedule") {
                                OptInDailyScheduleCard(
                                    config = dailyScheduleConfig,
                                    canExactAlarms = canExactAlarms,
                                    onToggleEnabled = { viewModel.setDailyScheduleEnabled(it) },
                                    onToggleTamil = { viewModel.setDailyScheduleTamil(it) },
                                    onPickMealTime = { mealName, curMinutes ->
                                        TimePickerDialog(
                                            context,
                                            { _, h, m -> viewModel.updateMealAnchorTime(mealName, h, m) },
                                            curMinutes / 60,
                                            curMinutes % 60,
                                            false
                                        ).show()
                                    },
                                    onToggleItem = { id, en -> viewModel.toggleDailyScheduleItem(id, en) },
                                    onDeleteItem = { id -> viewModel.deleteDailyScheduleItem(id) },
                                    onTestVoice = { item -> viewModel.testDailyAlertSpeechNow(item) },
                                    onAddTabletOrRoutine = { showDailyItemSheet = true },
                                    onGrantExactAlarms = { viewModel.openExactAlarmPermissionSettings() }
                                )
                            }

                            if (filtered.isEmpty()) {
                                item(key = "empty_routines_hint") {
                                    GlassCard(
                                        shape = RoundedCornerShape(22.dp),
                                        contentPadding = PaddingValues(20.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Bolt,
                                                contentDescription = null,
                                                tint = SilverText,
                                                modifier = Modifier.size(32.dp)
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                text = "No voice routines in this category",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = TitaniumWhite
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "Tap + to create a custom voice routine.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = SilverText
                                            )
                                        }
                                    }
                                }
                            } else {
                                items(filtered, key = { it.id }) { routine ->
                                    AutomationCard(
                                        routine = routine,
                                        onToggle = { enabled ->
                                            viewModel.toggleAutomation(routine, enabled)
                                        },
                                        onRun = {
                                            viewModel.runAutomationManually(routine)
                                            onRunAndViewLive()
                                        },
                                        onEdit = {
                                            editingRoutine = routine
                                            showEditorSheet = true
                                        },
                                        onDelete = { viewModel.deleteAutomation(routine.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditorSheet) {
        AutomationEditorSheet(
            initial = editingRoutine,
            onDismiss = { showEditorSheet = false },
            onSave = { name, trigger, category, actionType, payload, enabled ->
                viewModel.saveAutomation(
                    existingId = editingRoutine?.id,
                    name = name,
                    triggerPhrase = trigger,
                    category = category,
                    actionType = actionType,
                    actionPayload = payload,
                    enabled = enabled,
                    onComplete = { showEditorSheet = false }
                )
            }
        )
    }

    if (showDailyItemSheet) {
        DailyScheduleItemSheet(
            onDismiss = { showDailyItemSheet = false },
            onSave = { title, kind, anchor, offsetMin, hour, minute ->
                viewModel.addOrUpdateDailyScheduleItem(
                    title = title,
                    kind = kind,
                    anchor = anchor,
                    offsetMinutes = offsetMin,
                    fixedHour = hour,
                    fixedMinute = minute
                )
                showDailyItemSheet = false
            }
        )
    }
}

@Composable
private fun OptInDailyScheduleCard(
    config: DailyScheduleConfig,
    canExactAlarms: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleTamil: (Boolean) -> Unit,
    onPickMealTime: (String, Int) -> Unit,
    onToggleItem: (String, Boolean) -> Unit,
    onDeleteItem: (String) -> Unit,
    onTestVoice: (DailyScheduleItem) -> Unit,
    onAddTabletOrRoutine: () -> Unit,
    onGrantExactAlarms: () -> Unit
) {
    GlassCard(
        shape = RoundedCornerShape(22.dp),
        borderAlpha = if (config.isEnabled) 0.20f else 0.10f,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("opt_in_daily_schedule_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = TitaniumWhite,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Daily Meal & Tablet Schedule",
                        style = MaterialTheme.typography.titleMedium,
                        color = TitaniumWhite
                    )
                    Text(
                        text = if (config.isEnabled) "OPT-IN ACTIVE • REAL PHONE TIME" else "OPT-IN (OFF BY DEFAULT)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (config.isEnabled) TitaniumWhite else SlateMuted
                    )
                }
            }
            Switch(
                checked = config.isEnabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = ObsidianBlack,
                    checkedTrackColor = TitaniumWhite
                ),
                modifier = Modifier.testTag("daily_schedule_master_switch")
            )
        }

        Spacer(Modifier.height(6.dp))

        Text(
            text = "Only active when you turn it on. Updates dependent tablet reminders in real time if Breakfast, Lunch, or Dinner times shift, and speaks alerts using your phone's real clock.",
            style = MaterialTheme.typography.bodyMedium,
            color = SilverText
        )

        AnimatedVisibility(visible = config.isEnabled) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Speak in Tamil (தமிழ்)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = PlatinumText
                        )
                        Text(
                            text = "Uses simple everyday Tamil for meal & tablet alerts",
                            style = MaterialTheme.typography.labelSmall,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = config.tamilEnabled,
                        onCheckedChange = onToggleTamil,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("daily_schedule_tamil_switch")
                    )
                }

                if (!canExactAlarms) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onGrantExactAlarms,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Allow Exact Alarms for On-the-Dot Timing")
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Tap meal times to sync tablet schedules in real time:",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlatinumText
                )
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MealAnchorChip(
                        label = "Breakfast",
                        timeText = DailyScheduleMath.formatMinutesOfDay(config.breakfastMinutes, config.tamilEnabled),
                        onClick = { onPickMealTime("Breakfast", config.breakfastMinutes) }
                    )
                    MealAnchorChip(
                        label = "Lunch",
                        timeText = DailyScheduleMath.formatMinutesOfDay(config.lunchMinutes, config.tamilEnabled),
                        onClick = { onPickMealTime("Lunch", config.lunchMinutes) }
                    )
                    MealAnchorChip(
                        label = "Dinner",
                        timeText = DailyScheduleMath.formatMinutesOfDay(config.dinnerMinutes, config.tamilEnabled),
                        onClick = { onPickMealTime("Dinner", config.dinnerMinutes) }
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                Spacer(Modifier.height(8.dp))

                config.items.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 6.dp),
                            color = Color.White.copy(alpha = 0.06f)
                        )
                    }
                    val resolvedMin = DailyScheduleMath.resolveTriggerMinutes(item, config)
                    val resolvedStr = DailyScheduleMath.formatMinutesOfDay(resolvedMin, config.tamilEnabled)
                    val subtitle = when (item.anchor) {
                        MealAnchor.FIXED_TIME -> "$resolvedStr • ${item.kind.label}"
                        else -> "$resolvedStr • ${item.anchor.label} (${item.offsetMinutes}m)"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (item.enabled) TitaniumWhite else SlateMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = SilverText
                            )
                        }
                        IconButton(
                            onClick = { onTestVoice(item) },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Speak ${item.title} alert now",
                                tint = TitaniumWhite,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (item.kind != DailyScheduleKind.MEAL) {
                            IconButton(
                                onClick = { onDeleteItem(item.id) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete ${item.title}",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Switch(
                            checked = item.enabled,
                            onCheckedChange = { onToggleItem(item.id, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianBlack,
                                checkedTrackColor = TitaniumWhite
                            )
                        )
                    }
                }

                if (!config.lastFiredAlert.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Last alert: ${config.lastFiredAlert}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlatinumText
                    )
                }

                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onAddTabletOrRoutine,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("add_tablet_routine_button")
                ) {
                    Icon(Icons.Rounded.Medication, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Tablet or Daily Routine", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MealAnchorChip(
    label: String,
    timeText: String,
    onClick: () -> Unit
) {
    GlassPill(
        containerColor = Color.White.copy(alpha = 0.08f),
        borderColor = Color.White.copy(alpha = 0.16f),
        onClick = onClick
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = SilverText)
            Text(text = timeText, style = MaterialTheme.typography.labelLarge, color = TitaniumWhite)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DailyScheduleItemSheet(
    onDismiss: () -> Unit,
    onSave: (String, DailyScheduleKind, MealAnchor, Int, Int, Int) -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(DailyScheduleKind.TABLET) }
    var anchor by remember { mutableStateOf(MealAnchor.AFTER_BREAKFAST) }
    var offsetMinutes by remember { mutableStateOf(20) }
    var fixedHour by remember { mutableStateOf(9) }
    var fixedMinute by remember { mutableStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = GraphiteElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Add Tablet or Daily Routine",
                style = MaterialTheme.typography.headlineSmall,
                color = TitaniumWhite
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(80) },
                label = { Text("Tablet or routine name") },
                placeholder = { Text("e.g., Dolo 650, Vitamin D, Walk") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("daily_item_title_input")
            )

            Text("Type", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(DailyScheduleKind.TABLET, DailyScheduleKind.CUSTOM).forEach { k ->
                    FilterChip(
                        selected = kind == k,
                        onClick = { kind = k },
                        label = { Text(k.label) }
                    )
                }
            }

            Text("When to Remind", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MealAnchor.entries.forEach { a ->
                    FilterChip(
                        selected = anchor == a,
                        onClick = { anchor = a },
                        label = { Text(a.label) }
                    )
                }
            }

            if (anchor == MealAnchor.FIXED_TIME) {
                OutlinedButton(
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, h, m ->
                                fixedHour = h
                                fixedMinute = m
                            },
                            fixedHour,
                            fixedMinute,
                            false
                        ).show()
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Time: ${DailyScheduleMath.formatMinutesOfDay(fixedHour * 60 + fixedMinute)}")
                }
            } else {
                Text("Minutes offset (${if (anchor.name.startsWith("BEFORE")) "before" else "after"} meal)", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5, 10, 15, 20, 30, 45, 60).forEach { mins ->
                        FilterChip(
                            selected = offsetMinutes == mins,
                            onClick = { offsetMinutes = mins },
                            label = { Text("${mins}m") }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = SilverText)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(title, kind, anchor, offsetMinutes, fixedHour, fixedMinute) },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier.testTag("save_daily_item_button")
                ) {
                    Text("Schedule", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MonoFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    GlassPill(
        containerColor = if (selected) TitaniumWhite else Color.White.copy(alpha = 0.05f),
        borderColor = if (selected) TitaniumWhite else Color.White.copy(alpha = 0.14f),
        onClick = onClick
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) ObsidianBlack else PlatinumText,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun AutomationCard(
    routine: AutomationRoutine,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val category = AutomationCategory.fromRaw(routine.category)
    val actionType = AutomationActionType.fromRaw(routine.actionType)

    GlassCard(
        shape = RoundedCornerShape(22.dp),
        borderAlpha = if (routine.enabled) 0.16f else 0.08f,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("automation_card_${routine.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassPill(
                        containerColor = Color.White.copy(alpha = 0.08f),
                        borderColor = Color.White.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = category.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = PlatinumText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = actionType.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = routine.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = TitaniumWhite
                )
            }

            Switch(
                checked = routine.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = ObsidianBlack,
                    checkedTrackColor = TitaniumWhite,
                    uncheckedThumbColor = SilverText,
                    uncheckedTrackColor = Color.White.copy(alpha = 0.10f)
                ),
                modifier = Modifier.testTag("toggle_automation_${routine.id}")
            )
        }

        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = "Say: \"${routine.triggerPhrase}\"",
                style = MaterialTheme.typography.labelMedium,
                color = PlatinumText
            )
        }

        if (routine.actionPayload.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = routine.actionPayload,
                style = MaterialTheme.typography.bodyMedium,
                color = SilverText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Executed ${routine.runCount}×",
                style = MaterialTheme.typography.labelSmall,
                color = SlateMuted
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit automation",
                        tint = SilverText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete automation",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TitaniumWhite)
                        .clickable(onClick = onRun)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("run_automation_${routine.id}")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = ObsidianBlack,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Run",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ObsidianBlack
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutomationEditorSheet(
    initial: AutomationRoutine?,
    onDismiss: () -> Unit,
    onSave: (String, String, AutomationCategory, AutomationActionType, String, Boolean) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var triggerPhrase by remember { mutableStateOf(initial?.triggerPhrase ?: "") }
    var category by remember { mutableStateOf(AutomationCategory.fromRaw(initial?.category)) }
    var actionType by remember { mutableStateOf(AutomationActionType.fromRaw(initial?.actionType)) }
    var payload by remember { mutableStateOf(initial?.actionPayload ?: "") }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = GraphiteElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (initial == null) "New Voice Routine" else "Edit Routine",
                style = MaterialTheme.typography.headlineSmall,
                color = TitaniumWhite
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                label = { Text("Routine Name") },
                placeholder = { Text("e.g., Open Instagram") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automation_name_input")
            )

            OutlinedTextField(
                value = triggerPhrase,
                onValueChange = { triggerPhrase = it.take(120) },
                label = { Text("Voice Trigger Phrase") },
                placeholder = { Text("e.g., open my feed") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automation_trigger_input")
            )

            Text("Category", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AutomationCategory.entries.forEach { item ->
                    FilterChip(
                        selected = category == item,
                        onClick = { category = item },
                        label = { Text(item.label) }
                    )
                }
            }

            Text("Action Type", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AutomationActionType.entries.forEach { item ->
                    FilterChip(
                        selected = actionType == item,
                        onClick = { actionType = item },
                        label = { Text(item.label) }
                    )
                }
            }

            val payloadHint = when (actionType) {
                AutomationActionType.SET_ALARM -> "Format HH:mm|Label (e.g., 07:30|Wake up)"
                AutomationActionType.TIMER_REMINDER -> "Format seconds|Label (e.g., 600|Homework timer)"
                AutomationActionType.OPEN_APP_URL -> "App name or URL (e.g., Instagram, WhatsApp, Facebook, or https://...)"
                AutomationActionType.PHONE_CALL -> "Format Number|Label (e.g., +15551234567|Mom)"
                AutomationActionType.READ_MESSAGES -> "App filter (e.g., WhatsApp, Instagram, or blank for all)"
                AutomationActionType.FAMILY_BROADCAST -> "Announcement text sent to your Family Hub"
                AutomationActionType.AI_BRIEFING,
                AutomationActionType.MULTI_STEP -> "Instructions for Levi AI to execute"
            }

            OutlinedTextField(
                value = payload,
                onValueChange = { payload = it.take(500) },
                label = { Text("Action Payload / Instructions") },
                placeholder = { Text(payloadHint) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automation_payload_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Voice trigger active", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = SilverText)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(name, triggerPhrase, category, actionType, payload, enabled)
                    },
                    enabled = name.isNotBlank() && triggerPhrase.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier.testTag("save_automation_button")
                ) {
                    Text("Save Routine", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
