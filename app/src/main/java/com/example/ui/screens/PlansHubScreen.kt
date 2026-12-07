package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.CheerPlan
import com.example.domain.RaceFormatters
import com.example.domain.RaceStatus
import com.example.domain.UiState
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.theme.MilepostTextStyles
import com.example.viewmodel.PlansHubViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlansHubScreen(
    viewModel: PlansHubViewModel,
    currentUserId: String,
    userDisplayName: String,
    onCreateNewPlan: () -> Unit,
    onOpenPlan: (String) -> Unit,
    onSignOut: () -> Unit
) {
    val plansState by viewModel.plansState.collectAsStateWithLifecycle()
    val joinMessage by viewModel.joinMessage.collectAsStateWithLifecycle()
    val isJoining by viewModel.isJoining.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showJoinDialog by remember { mutableStateOf(false) }
    var planPendingRemove by remember { mutableStateOf<CheerPlan?>(null) }

    LaunchedEffect(joinMessage) {
        val msg = joinMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearJoinMessage()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    Column {
                        EditorialSectionKicker("Cheer Guidebooks")
                        Text(
                            text = "Milepost",
                            style = MaterialTheme.typography.headlineMedium
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showJoinDialog = true },
                        modifier = Modifier.testTag("join_crew_toolbar_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GroupAdd,
                            contentDescription = "Join friend's cheer plan with code",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onSignOut,
                        modifier = Modifier.testTag("sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = "Sign out",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onCreateNewPlan,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.testTag("new_cheer_plan_fab")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("New Cheer Plan")
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            when (val state = plansState) {
                is UiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                is UiState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .padding(20.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Could not load cheer plans",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
                is UiState.Success -> {
                    val plans = state.data
                    LazyColumn(
                        modifier = Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item {
                            WelcomeGreetingStrip(
                                displayName = userDisplayName,
                                planCount = plans.size,
                                onJoinClick = { showJoinDialog = true }
                            )
                        }

                        if (plans.isEmpty()) {
                            item {
                                EmptyGuidebookCard(
                                    onCreateNewPlan = onCreateNewPlan,
                                    onJoinWithCode = { showJoinDialog = true }
                                )
                            }
                        } else {
                            items(plans, key = { it.id }) { plan ->
                                CheerPlanGuidebookCard(
                                    plan = plan,
                                    isOwner = plan.ownerId == currentUserId,
                                    onClick = { onOpenPlan(plan.id) },
                                    onRemoveClick = { planPendingRemove = plan }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showJoinDialog) {
        JoinByCodeDialog(
            isJoining = isJoining,
            onDismiss = { showJoinDialog = false },
            onJoin = { code ->
                viewModel.joinByShareCode(code) { planId ->
                    showJoinDialog = false
                    onOpenPlan(planId)
                }
            }
        )
    }

    val pending = planPendingRemove
    if (pending != null) {
        val isOwner = pending.ownerId == currentUserId
        AlertDialog(
            onDismissRequest = { planPendingRemove = null },
            title = {
                Text(if (isOwner) "Delete cheer plan?" else "Leave cheer crew?")
            },
            text = {
                Text(
                    if (isOwner) {
                        "This removes \"${pending.raceName}\" for the entire crew, disables its join code, and deletes its viewing spots, crew records, and splits."
                    } else {
                        "You will leave \"${pending.raceName}\" and stop receiving live split updates."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteOrLeavePlan(pending)
                        planPendingRemove = null
                    }
                ) {
                    Text(if (isOwner) "Delete" else "Leave")
                }
            },
            dismissButton = {
                TextButton(onClick = { planPendingRemove = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun WelcomeGreetingStrip(
    displayName: String,
    planCount: Int,
    onJoinClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Welcome back, ${displayName.substringBefore(" ")}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (planCount == 0) {
                        "Start a race guidebook or join a friend's crew."
                    } else {
                        "$planCount active cheer ${if (planCount == 1) "plan" else "plans"} synced live"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = onJoinClick,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier.testTag("join_crew_inline_button")
            ) {
                Text("Join Code")
            }
        }
    }
}

@Composable
private fun EmptyGuidebookCard(
    onCreateNewPlan: () -> Unit,
    onJoinWithCode: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_guidebook_1796601355144),
                contentDescription = "Vintage folded marathon map and brass stopwatch on warm linen paper",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Text(
                text = "Your Race-Day Playbook Awaits",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Pick a major marathon preset or import a .gpx course to calculate optimal spectator spots around pace, transit, and race-day crowds.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onCreateNewPlan,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("empty_create_plan_button")
                ) {
                    Text("Create Plan")
                }
                OutlinedButton(
                    onClick = onJoinWithCode,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("empty_join_code_button")
                ) {
                    Text("Join Crew")
                }
            }
        }
    }
}

@Composable
private fun CheerPlanGuidebookCard(
    plan: CheerPlan,
    isOwner: Boolean,
    onClick: () -> Unit,
    onRemoveClick: () -> Unit
) {
    val status = plan.parsedRaceStatus()
    val (statusBg, statusFg) = when (status) {
        RaceStatus.LIVE -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        RaceStatus.FINISHED -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        RaceStatus.PLANNED -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .testTag("cheer_plan_card_${plan.id}")
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = statusBg,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = status.label.uppercase(),
                                style = MilepostTextStyles.TelemetrySmall,
                                color = statusFg,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "CODE ${plan.shareCode}",
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = plan.raceName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val bibLabel = if (plan.runnerBib.isNotBlank()) " · Bib #${plan.runnerBib}" else ""
                    Text(
                        text = "Cheering for ${plan.runnerName}$bibLabel",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onRemoveClick,
                    modifier = Modifier.testTag("remove_plan_${plan.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = if (isOwner) "Delete plan" else "Leave crew",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlanMetaChip(
                    icon = Icons.Filled.Speed,
                    label = RaceFormatters.formatPace(plan.targetPaceSecPerKm, plan.useMiles)
                )
                PlanMetaChip(
                    icon = Icons.Filled.Schedule,
                    label = RaceFormatters.formatClockTime(plan.waveStartEpochMillis)
                )
                PlanMetaChip(
                    icon = Icons.Filled.Groups,
                    label = "${plan.memberUids.size} crew"
                )
            }
        }
    }
}

@Composable
private fun PlanMetaChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MilepostTextStyles.TelemetrySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun JoinByCodeDialog(
    isJoining: Boolean,
    onDismiss: () -> Unit,
    onJoin: (String) -> Unit
) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join a Cheer Crew") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the 6-character code shared by your friend to coordinate spots and see live splits together.",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { input ->
                        code = input.uppercase().filter { it.isLetterOrDigit() }.take(6)
                    },
                    label = { Text("6-Character Code") },
                    placeholder = { Text("e.g. BOS42A") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("join_code_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onJoin(code) },
                enabled = code.length == 6 && !isJoining,
                modifier = Modifier.testTag("confirm_join_code_button")
            ) {
                if (isJoining) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Join Crew")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
