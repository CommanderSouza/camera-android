package local.camera.android

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The notes at the bottom of the screen. There is one at a time, each goes by itself, and none outlives the place it is about. */
class Teller(private val scope: CoroutineScope, val snack: SnackbarHostState = SnackbarHostState()) {
    private var job: Job? = null
    private var place: Any? = null

    /** [place]: what is open now. [onGone]: the note went and its button was not touched. */
    fun say(text: String, place: Any, action: String? = null, onGone: () -> Unit = {}, onAction: () -> Unit = {}) {
        job?.cancel()
        this.place = place
        job = scope.launch {
            var touched = false
            try {
                // With a button Material would leave it there for ever
                touched = snack.showSnackbar(text, action, duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long) == SnackbarResult.ActionPerformed
            } finally {
                if (!touched) onGone()
            }
            if (touched) onAction()
        }
    }

    /** Something is open now, maybe something else than before. */
    fun at(place: Any) {
        if (place != this.place) job?.cancel()
    }
}
