package com.pdftoolbox.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen
object TabsScreen : Screen
class ToolS(val tool: Tool, val preset: List<File>) : Screen
class ResultS(val files: List<File>, val note: String?) : Screen
class OrganizeS(val file: Picked) : Screen
class EditorS(val file: Picked, val sign: Boolean) : Screen

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        Prefs.init(applicationContext)
        File(cacheDir, "in").deleteRecursively() // leftovers from the last session
        File(cacheDir, "unz").deleteRecursively()
        if (intent?.action == Intent.ACTION_VIEW) incoming = intent.data
        setContent { AppTheme { App(this, incoming) { incoming = null } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) incoming = intent.data
    }
}

@Composable
fun App(activity: ComponentActivity, incoming: Uri?, onIncomingHandled: () -> Unit) {
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf<Screen>(TabsScreen) }
    var tab by remember { mutableIntStateOf(2) }
    var opened by remember { mutableStateOf<Picked?>(null) }

    val nav = remember {
        Nav(
            back = { screen = TabsScreen },
            toResult = { files, note -> screen = ResultS(files, note) },
            toOrganize = { screen = OrganizeS(it) },
            toEditor = { p, sign -> screen = EditorS(p, sign) },
            toTool = { t, f -> screen = ToolS(t, f) },
        )
    }

    LaunchedEffect(incoming) {
        if (incoming != null) {
            try { opened = withContext(Dispatchers.IO) { Io.copyPicked(activity, incoming) } } catch (e: Throwable) { }
            onIncomingHandled()
        }
    }

    BackHandler(screen !is TabsScreen) { screen = TabsScreen }

    when (val s = screen) {
        is ToolS -> ToolScreen(s.tool, s.preset, nav)
        is ResultS -> ResultScreen(s.files, s.note) { screen = TabsScreen }
        is OrganizeS -> OrganizeScreen(s.file, nav)
        is EditorS -> EditorScreen(s.file, s.sign, nav)
        TabsScreen -> Scaffold(
            bottomBar = {
                NavigationBar {
                    val items = listOf("Home" to Icons.Filled.Home, "Files" to Icons.Filled.Folder, "Tools" to Icons.Filled.Build, "Scanner" to Icons.Filled.DocumentScanner, "Settings" to Icons.Filled.Settings)
                    items.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) })
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad)) {
                when (tab) {
                    0 -> HomeTab(nav) { tab = it }
                    1 -> FilesTab(nav)
                    2 -> ToolsTab(nav)
                    3 -> ScannerTab(activity, nav)
                    else -> SettingsTab()
                }
            }
        }
    }

    opened?.let { p ->
        AlertDialog(
            onDismissRequest = { opened = null },
            title = { Text("Open ${p.name} with…") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    toolsFor(p.file).forEach { t -> TextButton(onClick = { opened = null; screen = ToolS(t, listOf(p.file)) }) { Text(t.title) } }
                }
            },
            confirmButton = { TextButton(onClick = { opened = null }) { Text("Cancel") } },
        )
    }
}
