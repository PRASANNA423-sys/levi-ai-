package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.FamilyGroup
import com.example.data.FamilyItem
import com.example.data.FamilyItemType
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyHubScreen(
    viewModel: LeviViewModel,
    modifier: Modifier = Modifier
) {
    val familiesUi by viewModel.familiesState.collectAsStateWithLifecycle()
    val activeFamily by viewModel.activeFamily.collectAsStateWithLifecycle()
    val itemsUi by viewModel.familyItemsState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    var showCreateFamilyDialog by remember { mutableStateOf(false) }
    var showJoinFamilyDialog by remember { mutableStateOf(false) }
    var showAddItemSheet by remember { mutableStateOf(false) }
    var selectedFilter by remember { mutableStateOf<FamilyItemType?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        floatingActionButton = {
            if (activeFamily != null) {
                FloatingActionButton(
                    onClick = { showAddItemSheet = true },
                    shape = CircleShape,
                    containerColor = TitaniumWhite,
                    contentColor = ObsidianBlack,
                    modifier = Modifier.testTag("add_family_item_fab")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add family item")
                }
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
                when (val famState = familiesUi) {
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
                            Text(text = famState.message, color = MaterialTheme.colorScheme.error)
                        }
                    }

                    is UiState.Success -> {
                        val families = famState.data
                        if (families.isEmpty()) {
                            FamilyOnboardingView(
                                horizPad = horizPad,
                                onCreateClick = { showCreateFamilyDialog = true },
                                onJoinClick = { showJoinFamilyDialog = true }
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(
                                    start = horizPad,
                                    end = horizPad,
                                    top = 12.dp,
                                    bottom = 96.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                item(key = "family_hero") {
                                    FamilyHeaderCard(
                                        families = families,
                                        activeFamily = activeFamily,
                                        onSelectFamily = { viewModel.selectActiveFamily(it.id) },
                                        onCopyInvite = { code ->
                                            clipboard.setText(AnnotatedString(code))
                                            viewModel.showBanner("Invite code $code copied")
                                        },
                                        onCreateNew = { showCreateFamilyDialog = true },
                                        onJoinAnother = { showJoinFamilyDialog = true }
                                    )
                                }

                                item(key = "family_filters") {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FamilyFilterPill(
                                            label = "All",
                                            selected = selectedFilter == null,
                                            onClick = { selectedFilter = null }
                                        )
                                        FamilyItemType.entries.forEach { type ->
                                            FamilyFilterPill(
                                                label = type.label,
                                                selected = selectedFilter == type,
                                                onClick = {
                                                    selectedFilter = if (selectedFilter == type) null else type
                                                }
                                            )
                                        }
                                    }
                                }

                                when (val listState = itemsUi) {
                                    is UiState.Loading -> {
                                        item {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(32.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    color = TitaniumWhite,
                                                    strokeWidth = 2.dp
                                                )
                                            }
                                        }
                                    }

                                    is UiState.Error -> {
                                        item {
                                            Text(
                                                text = listState.message,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.padding(16.dp)
                                            )
                                        }
                                    }

                                    is UiState.Success -> {
                                        val filtered = if (selectedFilter == null) {
                                            listState.data
                                        } else {
                                            listState.data.filter {
                                                FamilyItemType.fromRaw(it.itemType) == selectedFilter
                                            }
                                        }

                                        if (filtered.isEmpty()) {
                                            item {
                                                GlassCard(
                                                    shape = RoundedCornerShape(20.dp),
                                                    contentPadding = PaddingValues(24.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalAlignment = Alignment.CenterHorizontally
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Campaign,
                                                            contentDescription = null,
                                                            tint = SilverText,
                                                            modifier = Modifier.size(30.dp)
                                                        )
                                                        Spacer(Modifier.height(10.dp))
                                                        Text(
                                                            text = "Nothing shared yet",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            color = TitaniumWhite
                                                        )
                                                        Spacer(Modifier.height(4.dp))
                                                        Text(
                                                            text = "Tap + or ask Levi: \"Remind everyone to take out recycling.\"",
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = SilverText
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            items(filtered, key = { it.id }) { item ->
                                                FamilyItemCard(
                                                    item = item,
                                                    onToggle = { viewModel.toggleFamilyItem(item) },
                                                    onDelete = { viewModel.deleteFamilyItem(item.id) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateFamilyDialog) {
        CreateFamilyDialog(
            onDismiss = { showCreateFamilyDialog = false },
            onCreate = { name ->
                viewModel.createFamily(name) { showCreateFamilyDialog = false }
            }
        )
    }

    if (showJoinFamilyDialog) {
        JoinFamilyDialog(
            onDismiss = { showJoinFamilyDialog = false },
            onJoin = { code ->
                viewModel.joinFamily(code) { showJoinFamilyDialog = false }
            }
        )
    }

    if (showAddItemSheet) {
        AddFamilyItemSheet(
            onDismiss = { showAddItemSheet = false },
            onSave = { title, details, type, assignedTo, trigger ->
                viewModel.addFamilyItem(title, details, type, assignedTo, trigger) {
                    showAddItemSheet = false
                }
            }
        )
    }
}

@Composable
private fun FamilyFilterPill(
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
private fun FamilyOnboardingView(
    horizPad: androidx.compose.ui.unit.Dp,
    onCreateClick: () -> Unit,
    onJoinClick: () -> Unit
) {
    val monoFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = horizPad.coerceAtLeast(20.dp), vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(R.drawable.img_family_hub),
            contentDescription = stringResource(R.string.cd_family_banner),
            contentScale = ContentScale.Crop,
            colorFilter = monoFilter,
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .clip(RoundedCornerShape(24.dp))
                .border(
                    1.dp,
                    Color.White.copy(alpha = 0.15f),
                    RoundedCornerShape(24.dp)
                )
        )
        Spacer(Modifier.height(22.dp))
        Text(
            text = "Family Hub",
            style = MaterialTheme.typography.headlineMedium,
            color = TitaniumWhite
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Create a private hub for your household or join with an invite code so Levi AI syncs tasks, broadcasts, and reminders in real time.",
            style = MaterialTheme.typography.bodyLarge,
            color = SilverText
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onCreateClick,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = TitaniumWhite,
                contentColor = ObsidianBlack
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("create_family_button")
        ) {
            Icon(Icons.Rounded.FamilyRestroom, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Create Family Hub", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = onJoinClick,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = PlatinumText),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("join_family_button")
        ) {
            Icon(Icons.Rounded.GroupAdd, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Join with Invite Code")
        }
    }
}

@Composable
private fun FamilyHeaderCard(
    families: List<FamilyGroup>,
    activeFamily: FamilyGroup?,
    onSelectFamily: (FamilyGroup) -> Unit,
    onCopyInvite: (String) -> Unit,
    onCreateNew: () -> Unit,
    onJoinAnother: () -> Unit
) {
    val monoFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }

    GlassCard(
        shape = RoundedCornerShape(24.dp),
        borderAlpha = 0.16f,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.img_family_hub),
                contentDescription = stringResource(R.string.cd_family_banner),
                contentScale = ContentScale.Crop,
                colorFilter = monoFilter,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.35f),
                                Color.Black.copy(alpha = 0.90f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            ) {
                Text(
                    text = activeFamily?.name ?: "Family Hub",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TitaniumWhite
                )
                Text(
                    text = "${activeFamily?.memberUids?.size ?: 1} connected member(s)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )
            }
        }

        Column(modifier = Modifier.padding(16.dp)) {
            if (activeFamily != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "INVITE CODE",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateMuted
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = activeFamily.inviteCode,
                            style = MaterialTheme.typography.titleLarge,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = Color.White.copy(alpha = 0.08f),
                        borderColor = Color.White.copy(alpha = 0.18f),
                        onClick = { onCopyInvite(activeFamily.inviteCode) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = PlatinumText,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Copy",
                                style = MaterialTheme.typography.labelLarge,
                                color = PlatinumText
                            )
                        }
                    }
                }
            }

            if (families.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    families.forEach { fam ->
                        FamilyFilterPill(
                            label = fam.name,
                            selected = fam.id == activeFamily?.id,
                            onClick = { onSelectFamily(fam) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onCreateNew) {
                    Text("+ New Hub", color = TitaniumWhite)
                }
                TextButton(onClick = onJoinAnother) {
                    Text("Join Code", color = SilverText)
                }
            }
        }
    }
}

@Composable
private fun FamilyItemCard(
    item: FamilyItem,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    val itemType = FamilyItemType.fromRaw(item.itemType)
    GlassCard(
        shape = RoundedCornerShape(18.dp),
        borderAlpha = if (item.completed) 0.08f else 0.14f,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            IconButton(
                onClick = onToggle,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (item.completed) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.RadioButtonUnchecked
                    },
                    contentDescription = "Toggle completion",
                    tint = if (item.completed) TitaniumWhite else SlateMuted
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassPill(
                        containerColor = Color.White.copy(alpha = 0.08f),
                        borderColor = Color.White.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = itemType.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = PlatinumText,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${item.assignedTo} · ${item.authorName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateMuted
                    )
                }

                Spacer(Modifier.height(6.dp))

                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None,
                    color = if (item.completed) SilverText else TitaniumWhite
                )

                if (item.details.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = item.details,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SilverText
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete item",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun CreateFamilyDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GraphiteElevated,
        title = { Text("Create Family Hub", color = TitaniumWhite) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = { Text("Family Name") },
                placeholder = { Text("e.g., The Sai Family") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name) },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = TitaniumWhite,
                    contentColor = ObsidianBlack
                )
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = SilverText) }
        }
    )
}

@Composable
private fun JoinFamilyDialog(
    onDismiss: () -> Unit,
    onJoin: (String) -> Unit
) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GraphiteElevated,
        title = { Text("Join Family Hub", color = TitaniumWhite) },
        text = {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().take(12) },
                label = { Text("Invite Code") },
                placeholder = { Text("e.g., LEVI4X8K") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onJoin(code) },
                enabled = code.trim().length >= 6,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TitaniumWhite,
                    contentColor = ObsidianBlack
                )
            ) {
                Text("Join")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = SilverText) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddFamilyItemSheet(
    onDismiss: () -> Unit,
    onSave: (String, String, FamilyItemType, String, String?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var itemType by remember { mutableStateOf(FamilyItemType.TASK) }
    var assignedTo by remember { mutableStateOf("Everyone") }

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
            Text("Add to Family Hub", style = MaterialTheme.typography.headlineSmall, color = TitaniumWhite)

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FamilyItemType.entries.forEach { type ->
                    FilterChip(
                        selected = itemType == type,
                        onClick = { itemType = type },
                        label = { Text(type.label) }
                    )
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(120) },
                label = { Text("Title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = details,
                onValueChange = { details = it.take(500) },
                label = { Text("Details (Optional)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = assignedTo,
                onValueChange = { assignedTo = it.take(60) },
                label = { Text("For Who") },
                placeholder = { Text("Everyone, Mom, Dad, Kids…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel", color = SilverText) }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(title, details, itemType, assignedTo, null) },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    )
                ) {
                    Text("Share", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
