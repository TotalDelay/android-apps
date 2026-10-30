package com.david.radio.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.david.radio.MainActivity
import com.david.radio.data.RadioBrowser
import com.david.radio.data.Station
import com.david.radio.data.Store
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val TABS = listOf("Pinned", "Search", "Globe", "Recent")
private val ORDERS = listOf("clickcount" to "Popular", "votes" to "Most liked", "clicktrend" to "Trending", "bitrate" to "Best sound", "random" to "Random")

@Composable
fun RadioApp(a: MainActivity, store: Store) {
    val now by a.now
    val pins by store.pins.collectAsStateWithLifecycle()
    val recent by store.recent.collectAsStateWithLifecycle()
    val sync by store.sync.collectAsStateWithLifecycle()
    val pending by store.pending.collectAsStateWithLifecycle()
    val syncOn by store.syncOn.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(containerColor = Ink, topBar = {
        Row(Modifier.statusBarsPadding().fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("RADIO", fontFamily = Mono, fontWeight = FontWeight.Medium, letterSpacing = 3.sp, fontSize = 18.sp, color = Amber, modifier = Modifier.weight(1f))
            SyncChip(syncOn, sync, pending.size, onSync = { a.syncNow() }, onSwitch = { store.setSyncOn(it) })
        }
    }, bottomBar = { NowPlaying(a, now, pins, store) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                TABS.forEachIndexed { i, t ->
                    val on = tab == i
                    Box(Modifier.weight(1f).clickable { tab = i }.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(t.uppercase(), fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold, color = if (on) Paper else Fog)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(2.dp)) { TABS.indices.forEach { i -> Box(Modifier.weight(1f).fillMaxHeight().background(if (tab == i) Amber else Line)) } }
            when (tab) {
                0 -> PinnedList(a, store, pins, now)
                1 -> SearchTab(a, store, now)
                2 -> GlobeTab(a, store, now)
                else -> StationList(recent, now, store, empty = "Nothing played yet.") { s -> a.play(s, recent) }
            }
        }
    }
}

/** Top right: the PC sync state. Tapping opens the switch (sync pins with the PC, off by default) and Sync now. */
@Composable
private fun SyncChip(on: Boolean, s: Store.SyncState, waiting: Int, onSync: () -> Unit, onSwitch: (Boolean) -> Unit) {
    val (text, color) = when {
        !on -> "On its own" to Dim
        s.busy -> "Syncing…" to Fog
        s.error != null -> (if (waiting > 0) "${s.error} · $waiting waiting" else s.error) to Rose
        s.syncedAt > 0 -> "Synced with PC" to Fog
        else -> "Not synced yet" to Dim
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clickable { open = true }.border(1.dp, Line).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (!on) Icons.Default.PhoneAndroid else if (s.error != null) Icons.Default.CloudOff else Icons.Default.CloudDone, null, tint = color, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp)); Text(text, color = color, fontSize = 11.sp, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Ink, border = androidx.compose.foundation.BorderStroke(1.dp, Line)) {
            Row(Modifier.clickable { onSwitch(!on) }.padding(start = 16.dp, end = 10.dp, top = 4.dp, bottom = 4.dp).widthIn(min = 220.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sync pins with PC", color = Paper, fontSize = 13.sp)
                    Text(if (on) "Pinned stations are kept the same as on the PC" else "Pins stay on this phone only", color = Dim, fontSize = 11.sp)
                }
                Spacer(Modifier.width(10.dp))
                Switch(checked = on, onCheckedChange = { onSwitch(it) }, colors = SwitchDefaults.colors(checkedThumbColor = Ink, checkedTrackColor = Amber))
            }
            if (on) DropdownMenuItem(text = { Text("Sync now", color = Paper, fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Sync, null, tint = Fog, modifier = Modifier.size(16.dp)) }, onClick = { open = false; onSync() })
        }
    }
}

@Composable
private fun PinnedList(a: MainActivity, store: Store, pins: List<Station>, now: com.david.radio.Now) {
    if (pins.isEmpty()) { Empty("No pinned stations yet. Find one in Search and tap its star."); return }
    var editing by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val syncOn by store.syncOn.collectAsStateWithLifecycle()
            Text(if (syncOn) "${pins.size} pinned · the same on the PC" else "${pins.size} pinned", color = Dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { editing = !editing }) { Text(if (editing) "DONE" else "ORDER", fontSize = 11.sp, letterSpacing = 1.5.sp) }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(pins, key = { _, s -> s.uuid }) { i, s ->
                StationRow(s, now.station?.uuid == s.uuid, number = i + 1, pinned = true,
                    trailing = if (editing) ({
                        IconButton(onClick = { store.move(s.uuid, i - 1) }, enabled = i > 0) { Icon(Icons.Default.KeyboardArrowUp, "Move up") }
                        IconButton(onClick = { store.move(s.uuid, i + 1) }, enabled = i < pins.size - 1) { Icon(Icons.Default.KeyboardArrowDown, "Move down") }
                    }) else null,
                    onPin = { store.togglePin(s) }) { a.play(s, pins) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTab(a: MainActivity, store: Store, now: com.david.radio.Now) {
    var q by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf("") }
    var ccCode by rememberSaveable { mutableStateOf("") }
    var ccName by rememberSaveable { mutableStateOf("") }
    var lang by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf("clickcount") }
    var results by remember { mutableStateOf<List<Station>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf<List<RadioBrowser.Named>>(emptyList()) }
    var countries by remember { mutableStateOf<List<RadioBrowser.Named>>(emptyList()) }
    var langs by remember { mutableStateOf<List<RadioBrowser.Named>>(emptyList()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { runCatching { tags = RadioBrowser.tags(); countries = RadioBrowser.countries(); langs = RadioBrowser.languages() } }
    LaunchedEffect(q, tag, ccCode, lang, order) {
        delay(450)
        busy = true; err = ""
        results = try { RadioBrowser.search(q, tag, ccCode, lang, order, 120).also(store::remember) } catch (e: Exception) { err = e.message ?: "Search failed"; emptyList() }
        busy = false
    }
    Column {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), singleLine = true,
            placeholder = { Text("Station name, or a genre like jazz") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Close, "Clear") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = {}),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Amber, unfocusedBorderColor = Line), shape = androidx.compose.ui.graphics.RectangleShape)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Filter(tag.ifBlank { "Genre" }, tag.isNotBlank(), listOf("" to "Any genre") + tags.map { it.name to "${it.name} · ${it.count}" }) { tag = it }
            Filter(ccName.ifBlank { "Country" }, ccCode.isNotBlank(), listOf("" to "Any country") + countries.map { it.code to "${it.name} · ${it.count}" }) { code -> ccCode = code; ccName = countries.firstOrNull { it.code == code }?.name ?: "" }
            Filter(lang.ifBlank { "Language" }, lang.isNotBlank(), listOf("" to "Any language") + langs.map { it.name to "${it.name} · ${it.count}" }) { lang = it }
            Filter(ORDERS.first { it.first == order }.second, order != "clickcount", ORDERS) { order = it }
        }
        when {
            busy && results.isNullOrEmpty() -> Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Amber, strokeWidth = 2.dp) }
            err.isNotBlank() -> Empty(err)
            else -> StationList(results ?: emptyList(), now, store, empty = "No stations found.") { s -> a.play(s, results ?: listOf(s)) }
        }
    }
}

@Composable
private fun Filter(label: String, set: Boolean, options: List<Pair<String, String>>, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.border(1.dp, if (set) Amber.copy(alpha = .6f) else Line).clickable { open = true }.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label.uppercase(), fontSize = 11.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = if (set) Amber else Fog, maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, null, tint = Dim, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 420.dp).background(Panel)) {
            options.forEach { (v, l) -> DropdownMenuItem(text = { Text(l, fontSize = 14.sp) }, onClick = { open = false; pick(v) }) }
        }
    }
}

@Composable
internal fun StationList(list: List<Station>, now: com.david.radio.Now, store: Store, empty: String, play: (Station) -> Unit) {
    if (list.isEmpty()) { Empty(empty); return }
    val pins by store.pins.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState()) {
        itemsIndexed(list, key = { _, s -> s.uuid }) { _, s ->
            StationRow(s, now.station?.uuid == s.uuid, pinned = pins.any { it.uuid == s.uuid }, onPin = { store.togglePin(s) }) { play(s) }
        }
    }
}

@Composable
private fun StationRow(s: Station, current: Boolean, number: Int? = null, pinned: Boolean, trailing: (@Composable RowScope.() -> Unit)? = null, onPin: () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).background(if (current) Amber.copy(alpha = .07f) else Color.Transparent)
        .padding(start = if (current) 0.dp else 3.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        if (current) Box(Modifier.width(3.dp).fillMaxHeight().background(Amber))
        Spacer(Modifier.width(12.dp))
        if (number != null) { Text("$number", fontFamily = Mono, fontSize = 12.sp, color = if (current) Amber else Dim, modifier = Modifier.width(22.dp)) }
        Box(Modifier.padding(vertical = 8.dp)) { Logo(s, 42.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, color = if (current) Paper else Paper.copy(alpha = .9f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.meta, color = Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing() else IconButton(onClick = onPin) {
            Icon(if (pinned) Icons.Default.Star else Icons.Outlined.StarOutline, if (pinned) "Unpin" else "Pin", tint = if (pinned) Amber else Dim)
        }
        Spacer(Modifier.width(4.dp))
    }
}

@Composable private fun Empty(t: String) = Text(t, color = Dim, fontSize = 14.sp, modifier = Modifier.padding(24.dp))

@Composable
private fun NowPlaying(a: MainActivity, now: com.david.radio.Now, pins: List<Station>, store: Store) {
    val s = now.station
    val clip = LocalClipboardManager.current
    var sleepMenu by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(now.sleepAt) { while (now.sleepAt > 0) { tick = System.currentTimeMillis(); delay(15_000) } }
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(PanelHi, Panel))).border(1.dp, Line).navigationBarsPadding().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s != null) { Logo(s, 52.dp); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if (now.playing) Amber else Dim, androidx.compose.foundation.shape.CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(when { now.buffering -> "TUNING"; now.error.isNotBlank() -> "NO SIGNAL"; now.playing -> "LIVE"; s != null -> "PAUSED"; else -> "OFF" } +
                        (s?.let { " · " + listOf(it.countryCode, it.codec.uppercase(), if (it.bitrate > 0) "${it.bitrate}K" else "").filter(String::isNotBlank).joinToString(" · ") } ?: "") +
                        (if (now.sleepAt > 0) " · SLEEP ${((now.sleepAt - tick) / 60000 + 1).coerceAtLeast(1)}M" else ""),
                        fontFamily = Mono, fontSize = 10.sp, letterSpacing = 1.5.sp, color = Amber.copy(alpha = .8f), maxLines = 1)
                }
                Text((s?.name ?: "Pick a station").uppercase(), fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 19.sp, color = if (s != null) Amber else Dim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.shadow(0.dp))
                Text(now.song.ifBlank { s?.tags?.split(",")?.take(3)?.joinToString(" · ") ?: "Pinned, search or recent" }, fontSize = 13.sp,
                    color = if (now.song.isNotBlank()) Paper else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(enabled = now.song.isNotBlank()) { clip.setText(AnnotatedString(now.song)) })
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Ctl(Icons.Default.SkipPrevious, "Previous") { a.prev() }
            Box(Modifier.size(56.dp).background(Amber).clickable { if (s == null) a.random(pins) else a.toggle() }, contentAlignment = Alignment.Center) {
                Icon(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = Ink, modifier = Modifier.size(30.dp))
            }
            Ctl(Icons.Default.SkipNext, "Next") { a.next() }
            Ctl(Icons.Default.Stop, "Stop") { a.stop() }
            Ctl(Icons.Default.Shuffle, "Random pinned station") { a.random(pins.ifEmpty { store.recent.value }) }
            Ctl(if (s != null && pins.any { it.uuid == s.uuid }) Icons.Default.Star else Icons.Outlined.StarOutline, "Pin", on = s != null && pins.any { it.uuid == s.uuid }) { s?.let(store::togglePin) }
            Box {
                Ctl(Icons.Outlined.Bedtime, "Sleep timer", on = now.sleepAt > 0) { sleepMenu = true }
                DropdownMenu(sleepMenu, { sleepMenu = false }, Modifier.background(Panel)) {
                    listOf(0 to "Off", 15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour", 90 to "1½ hours").forEach { (m, l) ->
                        DropdownMenuItem(text = { Text(l) }, onClick = { sleepMenu = false; a.sleep(m) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Ctl(icon: ImageVector, desc: String, on: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).border(1.dp, if (on) Amber.copy(alpha = .6f) else Line).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = if (on) Amber else Fog, modifier = Modifier.size(22.dp))
    }
