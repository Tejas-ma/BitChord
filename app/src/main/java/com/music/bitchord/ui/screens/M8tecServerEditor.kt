package com.music.bitchord.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.canvas.M8tecCanvas
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.AddonEditorAlert
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The m8tec animated-artwork server address, editable so it can be pointed at a
 * self-hosted copy. Mounted from MainActivity like SignatureApiEditor.
 */
@Composable
fun M8tecServerEditor(hazeState: HazeState, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stored by AppSettings.m8tecCanvasUrl.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf(stored) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }

    val connected = stringResource(R.string.connected)
    val failed = stringResource(R.string.m8tec_canvas_test_failed)

    val reset: () -> Unit = {
        AppSettings.setM8tecCanvasUrl(AppSettings.DEFAULT_M8TEC_CANVAS_URL)
        onDismiss()
    }

    val test: (onGood: () -> Unit) -> Unit = { onGood ->
        val normalized = AppSettings.normalizeM8tecCanvasUrl(input)
        busy = true
        status = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { M8tecCanvas.checkHealth(normalized) }
            busy = false
            status = (if (ok) connected else failed) to ok
            if (ok) onGood()
        }
    }

    AddonEditorAlert(
        hazeState = hazeState,
        title = stringResource(R.string.m8tec_canvas_server),
        description = stringResource(R.string.m8tec_canvas_server_subtitle),
        urlValue = input,
        onUrlChange = {
            input = it
            status = null
        },
        urlPlaceholder = stringResource(R.string.m8tec_canvas_server_hint),
        status = status?.first,
        statusIsGood = status?.second == true,
        testing = busy,
        canSubmit = input.isNotBlank(),
        onTest = { test {} },
        onSave = {
            test {
                AppSettings.setM8tecCanvasUrl(AppSettings.normalizeM8tecCanvasUrl(input))
                onDismiss()
            }
        },
        onRemove = reset.takeIf { stored != AppSettings.DEFAULT_M8TEC_CANVAS_URL },
        removeLabel = stringResource(R.string.m8tec_canvas_reset),
        onDismiss = onDismiss,
    )
}
