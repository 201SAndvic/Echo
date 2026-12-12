package app.resound.ui.voiceprint

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.resound.ui.theme.Rs
import app.resound.ui.theme.RsType
import app.resound.ui.verify.*
import app.resound.voiceprint.VoiceprintPerson
import app.resound.voiceprint.VoiceprintRepository
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SpeakerGestures(val enabled: Boolean, val left: Long, val right: Long)

private fun SharedPreferences.gestures() = SpeakerGestures(
    getBoolean("speakerSwipe", false), getLong("swipeLeftPerson", 0L), getLong("swipeRightPerson", -1L))

@Composable
internal fun rememberSpeakerGestures(): SpeakerGestures {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("transcribe", Context.MODE_PRIVATE) }
    var choices by remember(prefs) { mutableStateOf(prefs.gestures()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, _ -> choices = store.gestures() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        choices = prefs.gestures()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return choices
}

@Composable
internal fun SpeakerGestureCard(people: List<VoiceprintPerson>) {
    val c = Rs.colors
    val prefs = LocalContext.current.getSharedPreferences("transcribe", Context.MODE_PRIVATE)
    val choices = rememberSpeakerGestures()
    var selecting by remember { mutableStateOf<String?>(null) }
    RsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("滑动标记说话人", style = RsType.body, color = c.text, modifier = Modifier.weight(1f))
            RsToggle(choices.enabled) { prefs.edit().putBoolean("speakerSwipe", it).apply() }
        }
        if (choices.enabled) {
            Text("在原话上左右滑动，松手后标记同段中该说话人的发言。", style = RsType.caption, color = c.textSecondary)
            for ((direction, id) in listOf("左滑" to choices.left, "右滑" to choices.right)) {
                val person = people.firstOrNull { it.id == id }
                Row(Modifier.fillMaxWidth().springClick { selecting = direction }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(direction, style = RsType.subhead, color = c.text)
                    Spacer(Modifier.width(16.dp))
                    Text(person?.name ?: "选择人物", style = RsType.subhead, color = c.accent,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
                    Text(" ›", style = RsType.body, color = c.textTertiary)
                }
            }
        }
    }
    selecting?.let { direction ->
        val key = if (direction == "左滑") "swipeLeftPerson" else "swipeRightPerson"
        RsSheet("$direction 标记为", onDismiss = { selecting = null }) {
            people.forEach { person ->
                Row(Modifier.fillMaxWidth().springClick {
                    prefs.edit().putLong(key, person.id).apply()
                    selecting = null
                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(person, 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(person.name, style = RsType.body, color = c.text)
                }
            }
            Pill("清除此方向", filled = false) {
                prefs.edit().putLong(key, -1L).apply()
                selecting = null
            }
        }
    }
}

@Composable
internal fun SpeakerSwipeRow(
    lineId: Long, repo: VoiceprintRepository?, gestures: SpeakerGestures,
    content: @Composable () -> Unit,
) {
    if (!gestures.enabled || repo == null) {
        content()
        return
    }
    val people by repo.people.collectAsStateWithLifecycle()
    val left = people.firstOrNull { it.id == gestures.left }
    val right = people.firstOrNull { it.id == gestures.right }
    var shift by remember(lineId, left?.id, right?.id) { mutableFloatStateOf(0f) }
    val target = if (shift < 0) left else right
    val c = Rs.colors
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pointerInput(lineId, left?.id, right?.id) {
        val trigger = 64.dp.toPx()
        val maxShift = 108.dp.toPx()
        detectHorizontalDragGestures(
            onDragCancel = { shift = 0f },
            onDragEnd = {
                val person = if (shift < 0) left else right
                if (abs(shift) >= trigger && person != null && repo.people.value.any { it.id == person.id }) {
                    repo.assignPerson(lineId, person.id)
                }
                shift = 0f
            }
        ) { change, dx ->
            change.consume()
            shift = (shift + dx).coerceIn(if (left == null) 0f else -maxShift, if (right == null) 0f else maxShift)
        }
    }) {
        if (shift != 0f && target != null) {
            val distance = with(androidx.compose.ui.platform.LocalDensity.current) { abs(shift).toDp() }
            Box(Modifier.align(if (shift < 0) Alignment.CenterEnd else Alignment.CenterStart)
                .width(distance).background(if (distance >= 64.dp) c.accent else c.accentSoft, RoundedCornerShape(10.dp))
                .padding(vertical = 8.dp, horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text(target.name, style = RsType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (distance >= 64.dp) c.onAccent else c.accent)
            }
        }
        Box(Modifier.offset { IntOffset(shift.roundToInt(), 0) }) { content() }
    }
}
