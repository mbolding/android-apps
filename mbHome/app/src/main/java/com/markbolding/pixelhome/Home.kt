package com.markbolding.pixelhome

import android.app.AlarmManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

/** Wall-clock time, updated just after each minute turns over while on screen. */
@Composable
fun rememberMinute(onScreen: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(onScreen) {
        now = System.currentTimeMillis()
        if (onScreen) {
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
                now = System.currentTimeMillis()
            }
        }
    }
    return now
}

fun clockText(ctx: Context, wall: Long): String = DateFormat.getTimeFormat(ctx).format(Date(wall))

fun batteryText(ctx: Context): String {
    val i = ContextCompat.registerReceiver(
        ctx, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
    ) ?: return ""
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    if (level < 0 || scale <= 0) return ""
    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    return "battery ${level * 100 / scale}%" + if (charging) ", charging" else ""
}

/** The next alarm set in any clock app, with its weekday if it isn't within the next 20 hours. */
fun alarmText(ctx: Context): String? {
    val t = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime ?: return null
    val day = if (t - System.currentTimeMillis() > 20 * 3_600_000L) {
        Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE")) + " "
    } else {
        ""
    }
    return "alarm $day${clockText(ctx, t)}"
}

fun isDefaultHome(ctx: Context): Boolean =
    ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)

private fun start(ctx: Context, intent: Intent) {
    try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
    }
}

/** The clock opens mbClock if it's installed, otherwise the phone's clock app. */
fun openClock(ctx: Context) {
    val pixelClock = ctx.packageManager.getLaunchIntentForPackage("com.markbolding.pixelclock")
    start(ctx, pixelClock ?: Intent(AlarmClock.ACTION_SHOW_ALARMS))
}

fun openCalendar(ctx: Context) {
    start(ctx, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))
}

@Composable
fun HomeScreen(
    onScreen: Boolean,
    themeMode: Int,
    onTheme: (Int) -> Unit,
    onOpenDrawer: (String) -> Unit,
    onEdit: () -> Unit,
) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val now = rememberMinute(onScreen)
    var expanded by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var tagError by remember { mutableStateOf<String?>(null) }
    var isDefault by remember { mutableStateOf(true) }
    val askRole = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = isDefaultHome(ctx)
    }
    LaunchedEffect(onScreen, now) {
        if (onScreen) {
            status = listOfNotNull(batteryText(ctx).ifEmpty { null }, alarmText(ctx)).joinToString(" · ")
            isDefault = isDefaultHome(ctx)
        }
        if (!onScreen) {
            expanded = null
            tagError = null
        }
    }

    val zdt = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    val h24 = DateFormat.is24HourFormat(ctx)
    val hm = if (h24) fmt("%02d:%02d", zdt.hour, zdt.minute) else fmt("%d:%02d", (zdt.hour + 11) % 12 + 1, zdt.minute)

    val clock: @Composable () -> Unit = {
        Row(Modifier.clickable { openClock(ctx) }, verticalAlignment = Alignment.Bottom) {
            Text(hm, style = Num.copy(fontSize = 76.sp, lineHeight = 80.sp), color = pal.ink)
            if (!h24) {
                Text(
                    if (zdt.hour < 12) "am" else "pm",
                    style = Num.copy(fontSize = 22.sp),
                    color = pal.muted,
                    modifier = Modifier.padding(start = 6.dp, bottom = 14.dp)
                )
            }
        }
        Text(
            zdt.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.clickable { openCalendar(ctx) }.padding(vertical = 2.dp)
        )
        if (status.isNotEmpty()) {
            Text(status, style = Num.copy(fontSize = 15.sp), color = pal.muted)
        }
    }

    val pins: @Composable () -> Unit = {
        val favs = Apps.favoriteEntries()
        favs.forEach { a ->
            AppRow(
                a, big = true, expanded = expanded == a.key,
                onExpand = { expanded = if (it) a.key else null },
                onLaunched = { expanded = null },
            )
        }
        if (favs.isEmpty() && Apps.all.isNotEmpty()) {
            Note("Swipe up or tap search, then long-press an app and choose pin to put it here.")
        }
    }

    val bottom: @Composable () -> Unit = {
        // The tag line: words that run when tapped, as in acme. Ones that need more open search.
        val tags = Commands.tag()
        if (tags.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                tags.forEach { t ->
                    Text(
                        t,
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.ink,
                        modifier = Modifier
                            .clickable {
                                val c = Commands.parse(t)
                                if (c == null || c.keepOpen) {
                                    onOpenDrawer(if (c == null) "$t " else t)
                                } else {
                                    tagError = c.run(ctx)
                                }
                            }
                            .padding(end = 22.dp, top = 8.dp, bottom = 8.dp)
                    )
                }
            }
        }
        tagError?.let { Note(it, pal.accent) }
        if (!isDefault) {
            Note("mbHome isn't your home screen yet. Make it the default so the Home button comes here.")
            Row {
                ActionText("make default", pal.accent) {
                    askRole.launch(ctx.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME))
                }
                Spacer(Modifier.width(24.dp))
                ActionText("home app settings", pal.muted) { start(ctx, Intent(Settings.ACTION_HOME_SETTINGS)) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "search",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.clickable { onOpenDrawer("") }.padding(vertical = 12.dp)
            )
            Spacer(Modifier.width(24.dp))
            ActionText("edit", pal.muted) { onEdit() }
            Spacer(Modifier.weight(1f))
            val label = when (themeMode) {
                1 -> "○"
                2 -> "●"
                else -> "◐"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 28.dp)
            .pointerInput(Unit) {
                // Swipe up to search all apps, anywhere that isn't a list long enough to scroll.
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (total < -100.dp.toPx()) onOpenDrawer("") },
                ) { _, dy -> total += dy }
            }
    ) {
        if (maxWidth > maxHeight) {
            // Sideways: the clock and search on the left, the pinned apps on the right.
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    FitOrScroll(Modifier.weight(1f)) {
                        Spacer(Modifier.weight(1f))
                        clock()
                        Spacer(Modifier.weight(1f))
                    }
                    bottom()
                }
                Spacer(Modifier.width(36.dp))
                FitOrScroll(Modifier.weight(1f).fillMaxHeight()) {
                    Spacer(Modifier.weight(1f))
                    pins()
                    Spacer(Modifier.weight(1f))
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                FitOrScroll(Modifier.weight(1f)) {
                    Spacer(Modifier.weight(0.55f))
                    clock()
                    Spacer(Modifier.height(22.dp))
                    Hairline(Modifier.width(48.dp))
                    Spacer(Modifier.height(10.dp))
                    pins()
                    Spacer(Modifier.weight(1f))
                }
                bottom()
            }
        }
    }
}

/**
 * A column at least as tall as its place, so weighted spacers share out the room that's left.
 * When there's too much to fit it scrolls, and only then, so it doesn't take the swipe up to search.
 */
@Composable
private fun FitOrScroll(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val tooLong = scroll.maxValue in 1 until Int.MAX_VALUE
    BoxWithConstraints(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll, enabled = tooLong).heightIn(min = maxHeight), content = content)
    }
}
