package io.github.gernalix.sonda.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.SondaModel
import io.github.gernalix.sonda.core.*
import rikka.shizuku.Shizuku

enum class Page(val label: String, val icon: G) {
    HOME("Stato", G.Pulse), USAGE("Analisi", G.Bars), LAB("Prove A/B", G.Lab), SOURCES("Fonti", G.Layers),
    TRACES("Tracce CPU", G.Cpu), DETAIL("Dettaglio UID", G.Trends), GUIDE("Guida alle misure", G.Info)
}

class Controls(
    val model: SondaModel,
    val go: (Page) -> Unit,
    val showAnalysis: (Int) -> Unit,
    val detail: (Consumer, Ranking) -> Unit,
    val inspectTrace: (Long) -> Unit,
    val preview: (Boolean) -> Unit,
    val usageSettings: () -> Unit,
    val requestBridge: () -> Unit,
    val pick: (Boolean) -> Unit,
    val export: () -> Unit,
)
private val LocalControls = staticCompositionLocalOf<Controls> { error("Controlli mancanti") }
val actions: Controls @Composable get() = LocalControls.current

@Composable
fun SondaScreen(model: SondaModel) {
    val context = LocalContext.current
    val current by model.state.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val initialError by model.initialError.collectAsStateWithLifecycle()
    val notices = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.notices.collect { message ->
            notices.currentSnackbarData?.dismiss()
            launch { notices.showSnackbar(message) }
        }
    }
    val pages = remember { Page.entries.take(4) }
    var tab by rememberSaveable { mutableStateOf(Page.HOME) }
    var stack by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val secondary = stack.lastOrNull()?.let { Page.valueOf(it) }
    var analysisSection by rememberSaveable { mutableIntStateOf(-1) }
    var focused by rememberSaveable { mutableStateOf(-1) }
    var focusedPackages by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var focusedTrace by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedOrigin by rememberSaveable { mutableStateOf<Origin?>(null) }
    var cumulative by rememberSaveable { mutableStateOf(false) }
    val page = secondary ?: tab
    val holder = rememberSaveableStateHolder()
    fun go(target: Page) {
        if (target == Page.TRACES) focusedTrace = null
        if (target in pages) {
            tab = target
            stack = arrayListOf()
        } else if (target != secondary) stack = ArrayList(stack + target.name)
    }
    fun back() {
        if (stack.isNotEmpty()) stack = ArrayList(stack.dropLast(1)) else tab = Page.HOME
    }
    BackHandler(enabled = page != Page.HOME) { back() }
    var traceFile by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importFile(uri, traceFile)
    }
    val database = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) {
        if (it != null) model.export(it)
    }
    val control = Controls(
        model, ::go,
        showAnalysis = { target ->
            analysisSection = target
            holder.removeState(Page.USAGE.name)
            go(Page.USAGE)
        },
        detail = { user, summary ->
            focused = user.uid
            focusedPackages = ArrayList(user.packages)
            selectedOrigin = summary.origin
            cumulative = summary.cumulative
            go(Page.DETAIL)
        },
        inspectTrace = { timestamp -> go(Page.TRACES); focusedTrace = timestamp },
        preview = { demo ->
            pages.forEach { holder.removeState(it.name) }
            analysisSection = if (demo && tab == Page.USAGE) 0 else -1
            go(if (demo && tab in listOf(Page.USAGE, Page.LAB)) tab else Page.HOME)
            model.demo(demo)
        },
        usageSettings = {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(intent) }.recoverCatching {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }.onFailure { model.message("Apri Accesso ai dati di utilizzo nelle impostazioni di Android.") }
        },
        requestBridge = {
            runCatching { Shizuku.requestPermission(410) }
                .onFailure { model.message("Avvia Shizuku prima di autorizzare la lettura.") }
        },
        pick = { trace ->
            traceFile = trace
            runCatching { pick.launch(arrayOf("*/*")) }.onFailure { model.message("Selettore di file non disponibile.") }
        },
        export = {
            runCatching {
                database.launch("sonda-${System.currentTimeMillis()}.sqlite")
            }.onFailure { model.message("Impossibile aprire il selettore di destinazione.") }
        },
    )
    CompositionLocalProvider(LocalControls provides control) {
        Scaffold(
            containerColor = c.bg,
            topBar = {
                Column(Modifier.fillMaxWidth().background(c.bg).statusBarsPadding()) {
                    Top(page, current, ::back)
                    if (current?.demo == true) {
                        Row(Modifier.fillMaxWidth().background(c.amber).padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Txt("Demo · dati simulati", 13, FontWeight.Bold, c.orange, Modifier.weight(1f))
                            LinkButton("Esci dalla demo", { control.preview(false) }, c.orange)
                        }
                    }
                    busy?.let {
                        Column(Modifier.fillMaxWidth()) {
                            Txt(it, 13, FontWeight.SemiBold, c.brand, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.brand, trackColor = c.tint)
                        }
                    }
                }
            },
            bottomBar = {
                if (secondary == null) Column(Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding()) {
                    Line()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp)) {
                        pages.forEach { dest ->
                            val on = dest == tab
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                                    .clickable(role = Role.Tab) { go(dest) }
                                    .semantics { selected = on }.padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Box(Modifier.size(60.dp, 32.dp)
                                    .then(if (on) Modifier.background(c.tint, CircleShape) else Modifier),
                                    contentAlignment = Alignment.Center) {
                                    Glyph(dest.icon, 22, if (on) c.brand else c.muted, weight = if (on) 2.25f else 1.8f)
                                }
                                Txt(dest.label, 12, if (on) FontWeight.Bold else FontWeight.Medium,
                                    if (on) c.brand else c.muted, lines = 1)
                            }
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(notices) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
                contentAlignment = Alignment.TopCenter) {
                val state = current
                if (state == null) {
                    if (initialError) Column(Modifier.padding(24.dp)) {
                        Txt("Impossibile aprire i dati locali.", 16, FontWeight.SemiBold)
                        Primary("Riprova", onClick = model::reload)
                    } else CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    val key = when (page) {
                        Page.DETAIL -> "UID-$focused-${focusedPackages.hashCode()}-${selectedOrigin}-$cumulative"
                        Page.TRACES -> "trace-$focusedTrace"
                        else -> page.name
                    }
                    holder.SaveableStateProvider(key) {
                        val scroll = rememberScrollState()
                        val scope = rememberCoroutineScope()
                        Column(
                            Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(scroll)
                                .padding(start = 18.dp, end = 18.dp, top = 7.dp, bottom = 30.dp),
                            verticalArrangement = Arrangement.spacedBy(15.dp),
                        ) {
                            when (page) {
                                Page.HOME -> Home(state)
                                Page.USAGE -> Analysis(state, analysisSection) {
                                    analysisSection = it
                                    scope.launch { scroll.scrollTo(0) }
                                }
                                Page.LAB -> Laboratory(state)
                                Page.SOURCES -> Sources(state)
                                Page.GUIDE -> Guide()
                                Page.TRACES -> Traces(state, focusedTrace)
                                Page.DETAIL -> {
                                    val ranking = (if (cumulative) state.cycles else state.rankings)[selectedOrigin]
                                    val user = ranking?.rows?.find { it.uid == focused && it.packages == focusedPackages }
                                    if (user != null) UserDetail(state, ranking, user)
                                    else Note("Dati aggiornati", "Torna alla classifica per selezionare un UID disponibile.")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Top(page: Page, state: Dashboard?, back: () -> Unit) {
    val nav = actions
    Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(min = 61.dp).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (page == Page.HOME) {
            Badge(G.Pulse, forest, mint, 36)
            Txt("Sonda", 25, FontWeight.Bold, modifier = Modifier.weight(1f), tracking = -0.8)
            if (state != null) {
                val on = state.prefs.recording
                Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable { nav.go(Page.SOURCES) },
                    contentAlignment = Alignment.Center) {
                    Tag(if (on) "Monitor attivo" else "In pausa", if (on) c.tint else c.line,
                        if (on) c.brand else c.muted, true)
                }
            }
        } else {
            if (page.ordinal >= 4) IconButton(onClick = back, modifier = Modifier.size(44.dp)) {
                Glyph(G.Back, 23, c.ink, "Indietro")
            }
            Txt(when (page) {
                Page.USAGE -> "Analisi"
                Page.LAB -> "Prove A/B"
                Page.SOURCES -> "Fonti e dati"
                else -> page.label
            }, if (page.ordinal < 4) 26 else 21, FontWeight.Bold, modifier = Modifier.weight(1f), tracking = -0.5)
            if (page != Page.GUIDE) IconButton(onClick = { nav.go(Page.GUIDE) }) {
                Glyph(G.Info, 23, c.muted, "Guida alle misure")
            }
        }
    }
}
