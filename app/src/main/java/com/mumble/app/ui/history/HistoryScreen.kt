package com.mumble.app.ui.history

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.data.SessionEntity
import com.mumble.app.dictation.SessionStats
import com.mumble.app.model.OutputStyle
import com.mumble.app.text.TextStats
import com.mumble.app.triggers.shareText
import com.mumble.app.ui.components.CardShape
import com.mumble.app.ui.components.Label
import com.mumble.app.ui.components.OutputCard
import com.mumble.app.ui.components.PrimaryButton
import com.mumble.app.ui.components.QuietButton
import com.mumble.app.ui.components.StyleSelector
import com.mumble.app.ui.components.Symbol
import com.mumble.app.ui.components.count
import com.mumble.app.ui.components.hairline
import com.mumble.app.ui.theme.MonoText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val navigator = rememberListDetailPaneScaffoldNavigator<Long>()
    val selectedId = navigator.currentDestination?.contentKey
    NavigableListDetailPaneScaffold(
        navigator = navigator,
        listPane = {
            AnimatedPane {
                SessionList(container, selectedId) { id ->
                    scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, id) }
                }
            }
        },
        detailPane = {
            AnimatedPane {
                if (selectedId == null) {
                    Placeholder("Pick a dictation to read it here")
                } else {
                    val alone = navigator.scaffoldValue[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Hidden
                    SessionDetail(
                        container, selectedId,
                        showBack = alone,
                        onClose = { scope.launch { navigator.navigateBack() } },
                    )
                }
            }
        },
    )
}

@Composable
private fun SessionList(container: AppContainer, selectedId: Long?, onOpen: (Long) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = query.isNotEmpty() && selectedId == null) { query = "" }
    // null means still loading, which must not flash the "nothing here" message.
    val sessions by produceState<List<SessionEntity>?>(null, query) {
        if (query.isNotBlank()) delay(120)
        container.sessions.search(query).collect { value = it }
    }

    // The scaffold focuses whichever pane it shows. Taking that focus here keeps it off the search
    // field, which would open the keyboard every time.
    Column(Modifier.fillMaxSize().focusable().windowInsetsPadding(WindowInsets.statusBars)) {
        Text(
            "history",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 20.dp).semantics { heading() },
        )
        TextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search dictations") },
            leadingIcon = { Symbol(R.drawable.ic_search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Symbol(R.drawable.ic_close, "Clear search") }
            },
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().padding(16.dp).border(hairline(), CircleShape),
        )
        val list = sessions ?: return@Column
        if (list.isEmpty()) {
            Placeholder(if (query.isBlank()) "Everything you dictate is kept here, on this phone only" else "No matches for “$query”")
            return@Column
        }
        val days = remember(list) { list.groupBy { it.day() } }
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            days.forEach { (day, entries) ->
                item(key = "day-$day", contentType = "day") {
                    Label(dayLabel(day), Modifier.animateItem().padding(start = 8.dp, top = 16.dp, bottom = 4.dp))
                }
                items(entries, key = { it.id }, contentType = { "session" }) { session ->
                    SessionRow(session, session.id == selectedId, Modifier.animateItem()) { onOpen(session.id) }
                }
            }
        }
    }
}

@Composable
private fun SessionRow(session: SessionEntity, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CardShape,
        color = if (selected) colors.secondaryContainer else colors.surfaceContainer,
        border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.4f)) else hairline(),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.clickable(onClick = onClick).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(session.cleanText, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val time = DateUtils.formatDateTime(context, session.createdAt, DateUtils.FORMAT_SHOW_TIME)
                Text(time, style = MonoText, color = colors.onSurfaceVariant)
                Text(session.style.label, style = MonoText, color = colors.onSurfaceVariant)
                Text(
                    count(session.spokenWords, "word"),
                    Modifier.weight(1f),
                    style = MonoText,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun Placeholder(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Rewrites a saved session. Lives in composition, so leaving the screen stops the work. */
private class Restyler(private val container: AppContainer, private val id: Long, private val scope: CoroutineScope) {
    var streaming by mutableStateOf<Pair<OutputStyle, String>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    fun select(session: SessionEntity, style: OutputStyle) {
        if (streaming == null && session.style == style) return
        job?.cancel()
        error = null
        job = scope.launch {
            try {
                val variants = container.sessions.variants(id)
                var text = variants[style]
                if (text == null) {
                    streaming = style to ""
                    val source = variants[OutputStyle.CLEAN] ?: session.rawText
                    container.rewriter.rewrite(source, style, session.language).collect { streaming = style to it }
                    text = streaming?.second.orEmpty()
                }
                if (text.isNotBlank()) container.sessions.saveStyle(id, style, text)
                streaming = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                streaming = null
                error = e.message ?: "Couldn't rewrite this one. Try again."
            }
        }
    }
}

@Composable
private fun SessionDetail(container: AppContainer, id: Long, showBack: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val session by remember(id) { container.sessions.observe(id) }.collectAsStateWithLifecycle(null)
    val restyler = remember(id) { Restyler(container, id, scope) }
    var copied by remember(id) { mutableStateOf(false) }
    val current = session ?: return
    val streaming = restyler.streaming
    LaunchedEffect(current.style) { copied = false }

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBack) IconButton(onClick = onClose) { Symbol(R.drawable.ic_arrow_back, "Back") }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(dayLabel(current.day()), style = MaterialTheme.typography.titleLarge)
                Text(
                    DateUtils.formatDateTime(context, current.createdAt, DateUtils.FORMAT_SHOW_TIME) + "   " + current.language.label,
                    style = MonoText,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        StyleSelector(
            selected = streaming?.first ?: current.style,
            onSelect = { restyler.select(current, it) },
            contentPadding = PaddingValues(horizontal = 16.dp),
        )
        restyler.error?.let {
            Text(it, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.error)
        }
        OutputCard(
            raw = current.rawText,
            text = streaming?.second ?: current.cleanText,
            language = current.language,
            streaming = streaming != null,
            copied = copied,
            stats = SessionStats(
                wpm = current.wpm,
                fillersRemoved = current.fillerCount,
                vocabFixes = current.vocabFixes,
                timeSavedMs = TextStats.timeSavedMs(current.spokenWords, current.durationMs, settings.typingWpm),
            ),
            onCopy = {
                container.clipboard.copy(it)
                copied = true
            },
            onShare = context::shareText,
            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            actions = {
                DeleteButton {
                    // Close first: the detail pane has nothing to show once the row is gone.
                    onClose()
                    container.scope.launch { container.sessions.delete(id) }
                }
            },
        )
    }
}

/** Deleting can't be undone, so the first tap only arms the button for a few seconds. */
@Composable
private fun DeleteButton(onDelete: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(3_000)
            armed = false
        }
    }
    if (armed) {
        PrimaryButton(
            onClick = onDelete,
            color = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
            modifier = Modifier.height(52.dp),
        ) { Text("Delete") }
    } else {
        QuietButton(R.drawable.ic_delete, "Delete", onClick = { armed = true })
    }
}

private fun SessionEntity.day(): LocalDate = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }
}
