package com.david.radioonline.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.david.radioonline.data.Station
import com.david.radioonline.data.matching
import com.david.radioonline.data.matchingText

private val scheme = darkColorScheme(
    primary = Color(0xFFFFA94D), onPrimary = Color(0xFF2A1700),
    background = Color(0xFF101114), surface = Color(0xFF101114),
    surfaceVariant = Color(0xFF24262C), surfaceContainer = Color(0xFF1A1C21),
)

@Composable
fun RadioApp(m: RadioModel) {
    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            bottomBar = {
                Column {
                    NowPlayingBar(m)
                    NavigationBar {
                        NavigationBarItem(m.tab == Tab.Home, { m.tab = Tab.Home }, { Icon(Icons.Filled.Home, null) }, label = { Text("Home") })
                        NavigationBarItem(m.tab == Tab.Search, { m.tab = Tab.Search }, { Icon(Icons.Filled.Search, null) }, label = { Text("Search") })
                        NavigationBarItem(m.tab == Tab.Countries, { m.tab = Tab.Countries; m.loadCountries() }, { Icon(Icons.Filled.Flag, null) }, label = { Text("Countries") })
                        NavigationBarItem(m.tab == Tab.Globe, { m.tab = Tab.Globe }, { Icon(Icons.Filled.Public, null) }, label = { Text("Globe") })
                    }
                }
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (m.fromBackup) Text(
                    "Showing saved station list, online directory not answering",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
                when (m.tab) {
                    Tab.Home -> HomeTab(m)
                    Tab.Search -> SearchTab(m)
                    Tab.Countries -> CountriesTab(m)
                    Tab.Globe -> GlobeTab(m)
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp))

@Composable
internal fun Loading() = Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable
internal fun Note(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))

@Composable
private fun HomeTab(m: RadioModel) {
    LazyColumn(Modifier.fillMaxSize()) {
        if (m.pins.isNotEmpty()) {
            item { Header("Pinned") }
            items(m.pins.toList(), key = { "p" + it.url }) { StationRow(m, it) }
        }
        item { Header("Top stations") }
        if (m.topLoading) item { Loading() }
        items(m.top, key = { "t" + it.url }) { StationRow(m, it) }
    }
}

@Composable
private fun SearchTab(m: RadioModel) {
    val kb = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            m.query, { m.query = it },
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            placeholder = { Text("Station name or style, e.g. techno") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (m.query.isNotEmpty()) IconButton({ m.query = ""; m.results = null }) { Icon(Icons.Filled.Close, "Clear") } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { kb?.hide(); m.search() }),
        )
        val r = m.results
        when {
            m.searching -> Loading()
            r == null -> Note("Type a name or a style and press search.")
            r.isEmpty() -> Note("No stations found.")
            else -> LazyColumn(Modifier.fillMaxSize()) { items(r, key = { it.url }) { StationRow(m, it) } }
        }
    }
}

@Composable
private fun CountriesTab(m: RadioModel) {
    LaunchedEffect(Unit) { m.loadCountries() }
    val c = m.country
    if (c != null) {
        BackHandler { m.openCountry(null) }
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ m.openCountry(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text(c.name, style = MaterialTheme.typography.titleLarge)
            }
            val kb2 = LocalSoftwareKeyboardController.current
            if (m.countryLoading) Loading()
            else if (m.countryStations.isEmpty()) Note("No stations found.")
            else {
                OutlinedTextField(
                    m.countryStationQuery, { m.countryStationQuery = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    placeholder = { Text("Search in ${c.name}") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (m.countryStationQuery.isNotEmpty()) IconButton({ m.countryStationQuery = "" }) { Icon(Icons.Filled.Close, "Clear") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { kb2?.hide() }),
                )
                val shownStations = m.countryStations.matchingText(m.countryStationQuery)
                if (shownStations.isEmpty()) Note("No station by that name.")
                else LazyColumn(Modifier.fillMaxSize()) { items(shownStations, key = { it.url }) { StationRow(m, it) } }
            }
        }
        return
    }
    if (m.countriesLoading) { Loading(); return }
    val kb = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize()) {
    OutlinedTextField(
        m.countryQuery, { m.countryQuery = it },
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        placeholder = { Text("Find a country, e.g. Bosnia") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (m.countryQuery.isNotEmpty()) IconButton({ m.countryQuery = "" }) { Icon(Icons.Filled.Close, "Clear") } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { kb?.hide() }),
    )
    val shown = m.countries.matching(m.countryQuery)
    val pinnedShown = m.pinnedCountries.toList().matching(m.countryQuery)
        .map { p -> m.countries.firstOrNull { it.name == p.name } ?: p }
    if (shown.isEmpty() && pinnedShown.isEmpty()) Note("No country by that name.")
    LazyColumn(Modifier.fillMaxSize()) {
        if (pinnedShown.isNotEmpty()) {
            item { Header("Pinned countries") }
            items(pinnedShown, key = { "p" + it.name }) { co -> CountryRow(m, co) { kb?.hide(); m.openCountry(co) } }
            item { Header("All countries") }
        }
        items(shown, key = { it.name + it.code }) { co ->
            ListItem(
                headlineContent = { Text(co.name) },
                trailingContent = { CountryTrail(m, co) },
                modifier = Modifier.clickable { kb?.hide(); m.openCountry(co) },
            )
        }
    }
    }
}

@Composable
private fun CountryTrail(m: RadioModel, co: com.david.radioonline.data.Country) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${co.count}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton({ m.togglePin(co) }) {
            val pinned = m.isPinned(co)
            Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (pinned) "Unpin country" else "Pin country",
                tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CountryRow(m: RadioModel, co: com.david.radioonline.data.Country, onOpen: () -> Unit) = ListItem(
    headlineContent = { Text(co.name) },
    trailingContent = { CountryTrail(m, co) },
    modifier = Modifier.clickable(onClick = onOpen),
)

@Composable
internal fun StationRow(m: RadioModel, s: Station) {
    val isCurrent = m.current?.url == s.url
    ListItem(
        leadingContent = { StationIcon(s.favicon) },
        headlineContent = {
            Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified, fontWeight = if (isCurrent) FontWeight.SemiBold else null)
        },
        supportingContent = {
            val line = listOf(com.david.radioonline.data.shortCountry(s.country), s.tagList.take(3).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · ")
            if (line.isNotEmpty()) Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = {
            IconButton({ m.togglePin(s) }) {
                val pinned = m.isPinned(s)
                Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (pinned) "Unpin" else "Pin",
                    tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        modifier = Modifier.clickable { m.play(s) },
    )
}

@Composable
private fun NowPlayingBar(m: RadioModel) {
    val s = m.current ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StationIcon(s.favicon.ifBlank { m.top.firstOrNull { it.url == s.url }?.favicon ?: "" })
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(
                        when { m.error != null -> "Stopped"; m.playing -> "Playing"; m.buffering -> "Connecting…"; else -> "Stopped" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (m.buffering && !m.playing) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                FilledIconButton({ m.toggle() }) {
                    Icon(if (m.playing || m.buffering) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (m.playing) "Stop" else "Play")
                }
            }
            m.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}
