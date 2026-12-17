// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.concat.editor.engine.Wakefulness
import app.concat.editor.ui.EngineFailedScreen
import app.concat.editor.ui.editor.EditorScreen
import app.concat.editor.ui.editor.PendingImport
import app.concat.editor.ui.projects.ProjectsScreen
import app.concat.editor.ui.settings.SettingsScreen
import app.concat.editor.ui.theme.ConcatTheme
import kotlinx.coroutines.launch

/** Three screens: the projects, the editor on one of them, and settings. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Light bar icons over the dark theme, whatever the phone's own setting.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Edge to edge already draws under the keyboard; resizing the window
        // as well made every IME animation re-lay the whole editor out
        // (45% janky frames). The panels lift themselves with imePadding.
        if (Build.VERSION.SDK_INT >= 30) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        // For a run driven over adb: --es open <project folder> [--es tool captions|speech]
        val opening = intent.getStringExtra("open")
        val openingTool = intent.getStringExtra("tool")
        val failure = concat.engineFailure
        if (failure != null) {
            setContent { ConcatTheme { EngineFailedScreen(failure) } }
            return
        }
        Smoke.run(concat)
        // The screen stays on while the engine runs a job (#695).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Wakefulness.held.collect { held ->
                    if (held) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }
        setContent {
            ConcatTheme {
                var open by rememberSaveable { mutableStateOf(opening) }
                var tool by rememberSaveable { mutableStateOf(openingTool) }
                var initialImport by remember { mutableStateOf<PendingImport?>(null) }
                // A new editor each time a project opens, even the same one again.
                var session by rememberSaveable { mutableIntStateOf(0) }
                var settings by rememberSaveable { mutableStateOf(false) }
                var pauseTick by remember { mutableIntStateOf(0) }
                val path = open
                Box(Modifier.fillMaxSize()) {
                    // P0-2: Isolate underlying screen semantics when Settings is open so TalkBack never leaks through.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (settings) Modifier.clearAndSetSemantics {} else Modifier),
                    ) {
                        if (path == null) {
                            ProjectsScreen(
                                onOpen = { project, startTool, pending ->
                                    session += 1
                                    tool = startTool
                                    initialImport = pending
                                    open = project
                                },
                                onSettings = { settings = true },
                            )
                        } else {
                            EditorScreen(
                                path = path,
                                session = session,
                                onClosed = {
                                    open = null
                                    tool = null
                                    initialImport = null
                                    settings = false
                                },
                                startTool = tool,
                                initialImport = initialImport,
                                onInitialImportConsumed = { initialImport = null },
                                cleanIfEmpty = (opening == null && tool == "speech" && initialImport == null),
                                pauseSignal = pauseTick,
                                onOpenSettings = {
                                    pauseTick += 1
                                    settings = true
                                },
                            )
                        }
                    }
                    if (settings) {
                        SettingsScreen(onBack = { settings = false })
                    }
                }
            }
        }
    }
}
