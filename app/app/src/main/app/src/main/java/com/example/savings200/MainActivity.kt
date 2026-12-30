package com.example.savings200

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

// --- Theme ---
private val AlabasterBg = Color(0xFFF8F7F4)
private val CardSurface = Color(0xFFECEAE4)
private val ForestGreen = Color(0xFF1E4D3B)
private val ChampagneGold = Color(0xFFC5A059)
private val CharcoalText = Color(0xFF1C1C1E)
private val MutedText = Color(0xFF6E6E73)
private val SubtleBorder = Color(0xFFDAD7CE)

@Composable
private fun Savings200Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = ForestGreen,
            secondary = ChampagneGold,
            background = AlabasterBg,
            surface = CardSurface,
            onPrimary = Color.White,
            onBackground = CharcoalText,
            onSurface = CharcoalText
        ),
        content = content
    )
}

// --- Persistence ---
private val Context.dataStore by preferencesDataStore(name = "savings_200_prefs")

class SavingsRepository(private val context: Context) {
    private val savedBoxesKey = stringSetPreferencesKey("saved_boxes")
    private val remindersEnabledKey = booleanPreferencesKey("reminders_enabled")

    val savedBoxesFlow: Flow<Set<Int>> = context.dataStore.data.map { prefs ->
        prefs[savedBoxesKey]?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet()
    }

    val remindersEnabledFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[remindersEnabledKey] ?: true
    }

    suspend fun toggleBox(boxNumber: Int) {
        context.dataStore.edit { prefs ->
            val current = prefs[savedBoxesKey]?.toMutableSet() ?: mutableSetOf()
            val key = boxNumber.toString()
            if (current.contains(key)) current.remove(key) else current.add(key)
            prefs[savedBoxesKey] = current
        }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[remindersEnabledKey] = enabled
        }
    }
}

// --- Daily Worker ---
class DailyReminderWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repo = SavingsRepository(applicationContext)
        val savedBoxes = repo.savedBoxesFlow.first()
        val remaining = (1..200).filter { it !in savedBoxes }
        if (remaining.isEmpty()) return Result.success()

        val suggestedAmount = remaining.random()
        val totalSaved = savedBoxes.sum()

        showNotification(
            title = "Today's Savings Pick: $$suggestedAmount",
            body = "Saved $${"%,d".format(totalSaved)} of $20,100. Tap to check off box #$suggestedAmount."
        )
        return Result.success()
    }

    private fun showNotification(title: String, body: String) {
        val channelId = "savings_daily_reminder"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Daily Savings Reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        manager.notify(2001, notification)
    }

    companion object {
        private const val WORK_NAME = "daily_savings_200_reminder"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DailyReminderWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}

// --- ViewModel ---
data class SavingsUiState(
    val savedBoxes: Set<Int> = emptySet(),
    val totalSaved: Int = 0,
    val goalAmount: Int = 20100,
    val boxesCompleted: Int = 0,
    val remainingBoxes: Int = 200,
    val progress: Float = 0f,
    val remindersEnabled: Boolean = true,
    val suggestedPick: Int? = null
)

class SavingsViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = SavingsRepository(application)

    val uiState: StateFlow<SavingsUiState> = combine(
        repo.savedBoxesFlow,
        repo.remindersEnabledFlow
    ) { saved, reminders ->
        val total = saved.sum()
        val remainingList = (1..200).filter { it !in saved }
        SavingsUiState(
            savedBoxes = saved,
            totalSaved = total,
            goalAmount = 20100,
            boxesCompleted = saved.size,
            remainingBoxes = 200 - saved.size,
            progress = total / 20100f,
            remindersEnabled = reminders,
            suggestedPick = remainingList.randomOrNull()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SavingsUiState()
    )

    fun toggleBox(number: Int) {
        viewModelScope.launch { repo.toggleBox(number) }
    }

    fun toggleReminders() {
        viewModelScope.launch {
            val next = !uiState.value.remindersEnabled
            repo.setRemindersEnabled(next)
            if (next) DailyReminderWorker.schedule(getApplication())
            else DailyReminderWorker.cancel(getApplication())
        }
    }
}

// --- Activity ---
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DailyReminderWorker.schedule(this)

        setContent {
            Savings200Theme {
                val vm: SavingsViewModel = viewModel()
                val uiState by vm.uiState.collectAsState()

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                    onResult = {}
                )

                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                SavingsScreen(
                    uiState = uiState,
                    onToggleBox = vm::toggleBox,
                    onToggleReminders = vm::toggleReminders
                )
            }
        }
    }
}

// --- UI ---
@Composable
private fun SavingsScreen(
    uiState: SavingsUiState,
    onToggleBox: (Int) -> Unit,
    onToggleReminders: () -> Unit
) {
    var boxToUndo by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AlabasterBg)
            .padding(horizontal = 20.dp)
            .statusBarsPadding()
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "200 CHALLENGE",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.8.sp,
                    color = ChampagneGold
                )
                Text(
                    text = "Savings Vault",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Light,
                    color = CharcoalText
                )
            }
            IconButton(onClick = onToggleReminders) {
                Icon(
                    imageVector = if (uiState.remindersEnabled)
                        Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff,
                    contentDescription = "Toggle Daily Reminders",
                    tint = if (uiState.remindersEnabled) ForestGreen else MutedText
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = ForestGreen,
            shadowElevation = 2.dp
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = "TOTAL SAVED",
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "$${"%,d".format(uiState.totalSaved)}",
                            fontSize = 34.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                    Text(
                        text = "of $${"%,d".format(uiState.goalAmount)}",
                        fontSize = 13.sp,
                        color = ChampagneGold,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                LinearProgressIndicator(
                    progress = { uiState.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = ChampagneGold,
                    trackColor = Color.White.copy(alpha = 0.18f)
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatLabel("COMPLETED", "${uiState.boxesCompleted} / 200")
                    StatLabel("REMAINING", "$${"%,d".format(uiState.goalAmount - uiState.totalSaved)}")
                    StatLabel("PROGRESS", "${(uiState.progress * 100).toInt()}%")
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        uiState.suggestedPick?.let { pick ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleBox(pick) },
                shape = RoundedCornerShape(12.dp),
                color = CardSurface,
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Need a suggestion? Save $$pick today",
                        fontSize = 13.sp,
                        color = CharcoalText
                    )
                    Text(
                        text = "MARK SAVED",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = ForestGreen
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            modifier = Modifier.weight(1f)
        ) {
            items((1..200).toList(), key = { it }) { number ->
                val isSaved = number in uiState.savedBoxes
                BoxTile(
                    number = number,
                    isSaved = isSaved,
                    onClick = {
                        if (isSaved) boxToUndo = number else onToggleBox(number)
                    }
                )
            }
        }
    }

    boxToUndo?.let { number ->
        AlertDialog(
            onDismissRequest = { boxToUndo = null },
            title = { Text("Undo $$number?") },
            text = { Text("Mark box #$number as unsaved and subtract $$number from your total.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onToggleBox(number)
                        boxToUndo = null
                    }
                ) { Text("Undo", color = ForestGreen) }
            },
            dismissButton = {
                TextButton(onClick = { boxToUndo = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StatLabel(label: String, value: String) {
    Column {
        Text(
            text = label,
            fontSize = 9.sp,
            letterSpacing = 1.sp,
            color = Color.White.copy(alpha = 0.65f)
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White
        )
    }
}

@Composable
private fun BoxTile(
    number: Int,
    isSaved: Boolean,
    onClick: () -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = if (isSaved) ForestGreen else CardSurface,
        label = "box_bg"
    )
    val textColor by animateColorAsState(
        targetValue = if (isSaved) ChampagneGold else CharcoalText,
        label = "box_text"
    )

    Surface(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = if (isSaved) null else BorderStroke(1.dp, SubtleBorder)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isSaved) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Saved",
                    tint = Color.White.copy(alpha = 0.16f),
                    modifier = Modifier.size(34.dp)
                )
            }
            Text(
                text = "$$number",
                fontSize = 13.sp,
                fontWeight = if (isSaved) FontWeight.Bold else FontWeight.Medium,
                color = textColor
            )
        }
    }
}
