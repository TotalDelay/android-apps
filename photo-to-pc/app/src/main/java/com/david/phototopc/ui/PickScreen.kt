package com.david.phototopc.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.david.phototopc.data.Chat
import com.david.phototopc.data.Chats
import com.david.phototopc.data.PcApi
import com.david.phototopc.data.PcError
import com.david.phototopc.data.Shot
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** What is happening with the picked chat. */
sealed class SendState {
    object Idle : SendState()
    class Sending(val to: Chat) : SendState()
    class Sent(val to: Chat, val names: List<String>) : SendState()
    class Failed(val to: Chat, val why: String) : SendState()
}

/**
 * The photo(s) just taken or picked on top, and under it every chat open on the PC (grouped by
 * environment, the one on screen first), then recent chats without a window.
 * Tapping one sends every photo there, in order.
 */
@Composable
fun PickScreen(shots: List<Shot>, api: PcApi, onRetake: () -> Unit, onSettings: () -> Unit, onSent: () -> Unit) {
    val shot = shots.first()
    var chats by remember { mutableStateOf<Chats?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }
    var send by remember { mutableStateOf<SendState>(SendState.Idle) }
    var progress by remember { mutableStateOf(0) }   // photos already on the PC in this sending (kept apart from `send`, which restarts the job when it changes)
    val thumb = remember(shot.file) {
        val o = BitmapFactory.Options().apply { inSampleSize = 4 }
        BitmapFactory.decodeFile(shot.file.path, o)
    }

    // the list follows the desktop: a fresh look every 3 s while nothing is being sent
    LaunchedEffect(refreshTick) {
        while (true) {
            if (send is SendState.Idle) {
                try { chats = api.chats(); error = null } catch (e: PcError) { error = e.message } catch (e: Exception) { error = "Can't reach the PC" }
            }
            delay(3000)
        }
    }
    LaunchedEffect(send) {
        val s = send
        if (s is SendState.Sending) {
            val names = ArrayList<String>()
            progress = 0
            try {
                for (sh in shots) {
                    names.add(api.sendPhoto(sh.file, s.to, sh.name))
                    progress = names.size
                }
                send = SendState.Sent(s.to, names)
            } catch (e: Exception) {
                val why = e.message ?: "Sending failed"
                send = SendState.Failed(s.to, if (names.isEmpty()) why else "$why. ${names.size} of ${shots.size} got there.")
            }
        }
        if (s is SendState.Sent) { delay(1100); onSent() }
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        Column(Modifier.fillMaxSize()) {
            // the photo, with Retake on it
            Box(Modifier.fillMaxWidth().height(230.dp)) {
                if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = "Your photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent, Ink), startY = 0f)))
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Pill(if (shots.size > 1 || shot.name.length != 19) "Back" else "Retake", onClick = onRetake)
                    Row {
                        IconButton(onClick = { refreshTick++ }) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = Paper) }
                        IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = Paper) }
                    }
                }
                Text(
                    "Send to…", color = Paper, fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 6.dp),
                )
                if (shots.size > 1) Text(
                    "${shots.size} photos", color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp)
                        .clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            val c = chats
            when {
                c == null && error == null -> Center { CircularProgressIndicator(color = Sky, strokeWidth = 2.dp, modifier = Modifier.size(28.dp)) }
                c == null -> Center {
                    Text(error ?: "", color = Rose, fontSize = 15.sp)
                    Spacer(Modifier.height(14.dp))
                    Pill("Try again", onClick = { refreshTick++ })
                    Spacer(Modifier.height(8.dp))
                    Pill("Settings", onClick = onSettings, quiet = true)
                }
                else -> ChatList(c, error, onPick = { send = SendState.Sending(it) })
            }
        }

        // sending / sent / failed, over everything
        val s = send
        AnimatedVisibility(visible = s !is SendState.Idle, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Ink.copy(alpha = 0.92f)).clickable(enabled = s is SendState.Failed) { send = SendState.Idle }, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                    when (s) {
                        is SendState.Sending -> {
                            CircularProgressIndicator(color = Sky, strokeWidth = 3.dp, modifier = Modifier.size(56.dp))
                            Spacer(Modifier.height(22.dp))
                            Text(if (shots.size > 1) "Sending ${(progress + 1).coerceAtMost(shots.size)} of ${shots.size} to" else "Sending to", color = Fog, fontSize = 14.sp)
                            Text(s.to.label, color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        }
                        is SendState.Sent -> {
                            Box(Modifier.size(64.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = Ink, modifier = Modifier.size(36.dp))
                            }
                            Spacer(Modifier.height(22.dp))
                            Text("In the chat", color = Fog, fontSize = 14.sp)
                            Text(s.to.label, color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(6.dp))
                            Text(if (s.names.size > 1) "${s.names.size} photos" else "${s.names.first()}.jpg", color = Fog, fontSize = 13.sp)
                        }
                        is SendState.Failed -> {
                            Text("Could not send", color = Rose, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(8.dp))
                            Text(s.why, color = Paper, fontSize = 15.sp)
                            Spacer(Modifier.height(22.dp))
                            Pill("Try again", onClick = { send = SendState.Sending(s.to) })
                            Spacer(Modifier.height(8.dp))
                            Pill("Pick another chat", onClick = { send = SendState.Idle }, quiet = true)
                        }
                        else -> {}
                    }
                }
            }
        }
    }
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { content() }
}

@Composable
fun Pill(text: String, onClick: () -> Unit, quiet: Boolean = false) {
    Text(
        text, color = if (quiet) Fog else Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(CircleShape).background(if (quiet) Color.Transparent else Color.Black.copy(alpha = 0.45f))
            .border(1.dp, if (quiet) Line else Color.White.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun ChatList(c: Chats, error: String?, onPick: (Chat) -> Unit) {
    val groups = c.open.sortedByDescending { g -> g.chats.any { it.focused } }
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error != null) item { Text(error, color = Rose, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        if (groups.isEmpty()) item {
            Text("No chat window is open on the PC right now.", color = Fog, fontSize = 15.sp, modifier = Modifier.padding(vertical = 10.dp))
        }
        for (g in groups) {
            item(key = "env:" + g.envId) { SectionTitle("${g.envName}  ·  on screen") }
            items(g.chats, key = { "${it.win}:${it.key}" }) { ChatCard(it, onPick) }
        }
        if (c.recent.isNotEmpty()) {
            item(key = "recent") { SectionTitle("Recent chats  ·  opens a window") }
            items(c.recent, key = { "s:" + it.session }) { ChatCard(it, onPick) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text.uppercase(), color = Fog, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp, start = 2.dp))
}

@Composable
private fun ChatCard(chat: Chat, onPick: (Chat) -> Unit) {
    val hi = chat.focused
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (hi) PanelHi else Panel)
            .border(1.dp, if (hi) Sky.copy(alpha = 0.6f) else Line, RoundedCornerShape(14.dp))
            .clickable { onPick(chat) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(when { hi -> Sky; chat.win != null -> Mint; else -> Line }))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(chat.label, color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chat.detail.isNotBlank()) Text(chat.detail, color = if (hi) Sky else Fog, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
