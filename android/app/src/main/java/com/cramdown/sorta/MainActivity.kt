package com.cramdown.sorta

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.cramdown.sorta.data.IdeaStore
import com.cramdown.sorta.ui.SortaTheme
import com.cramdown.sorta.ui.ideas.IdeaClock
import com.cramdown.sorta.ui.ideas.IdeasBanner
import com.cramdown.sorta.ui.ideas.IdeasModel
import com.cramdown.sorta.ui.ideas.IdeasView
import com.cramdown.sorta.ui.ideas.MapPreview
import com.cramdown.sorta.ui.ideas.ShareIntake
import com.cramdown.sorta.ui.ideas.ShareSheet
import com.cramdown.sorta.ui.ward.WindowShapeHost
import java.io.File

class MainActivity : ComponentActivity() {
    /** S06b: text shared to Sorta, waiting in the share sheet; null when none is. */
    private val shared: MutableState<ShareIntake?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // the maps on sample ideas, for the instrumented tests and the renders
        // (MapPreview), as iOS's -graphPreview; no screen a user reaches opens it
        val preview: String? = intent?.getStringExtra(MAP_PREVIEW)
        if (preview != null) {
            val cells: String? = intent?.getStringExtra(MAP_PREVIEW_CELLS)
            // the proof tour (S05i2): read only beside the "performance" preview
            val tour = preview == "performance" && intent?.getBooleanExtra(MAP_PREVIEW_TOUR, false) == true
            setContent { SortaTheme(dark = isSystemInDarkTheme()) { MapPreview(preview, cells, tour) } }
            return
        }
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        // the store: ideas.json in the files directory, or the tests' own (heeded only in a debuggable
        // build). One store for every window of the process (IdeaStore.shared), so a second window,
        // one a share from another app opens, never writes an older list over another's change.
        val store = IdeaStore.shared((if (debuggable) testPath(this, STORE_DIR) else null) ?: filesDir)
        val testImport = if (debuggable) testPath(this, IMPORT_FILE) else null
        // the tests' Undo notices kept up till acted on (S05h2 repair 3); a release build ignores the extra
        val undoStays = IdeasBanner.undoStays(intent?.getBooleanExtra(UNDO_STAYS, false) == true, debuggable)
        // the tests' fixed clock for the frost and the tide (S06a); heeded only in a debuggable build
        if (debuggable) {
            intent?.getLongExtra(NOW, -1L)?.takeIf { it >= 0L }?.let { IdeaClock.fixed = it }
        }
        // a share is taken once: a turn or a fold rebuilds the activity with the same intent, and
        // the share still waiting in the sheet comes back from the saved state (onSaveInstanceState)
        shared.value = if (savedInstanceState == null) shareOf(intent) else waitingShare(savedInstanceState)
        setContent { SortaRoot(store, testImport, undoStays, shared) }
    }

    /** A share or a sorta:// link while this window is on top (launchMode singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shareOf(intent)?.let { shared.value = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shared.value?.let { outState.putString(SAVED_SHARE_TEXT, it.text); outState.putString(SAVED_SHARE_MARK, it.mark) }
    }

    private fun waitingShare(state: Bundle): ShareIntake? =
        state.getString(SAVED_SHARE_TEXT)?.let { ShareIntake(it, state.getString(SAVED_SHARE_MARK)) }

    /**
     * S06b: the text of a SEND of text/plain, with where it came from: the link's host, else the
     * sending app's name when the system says which app it was (SharedFrom). Nothing else is read.
     */
    private fun shareOf(intent: Intent?): ShareIntake? {
        // Sorta's own link, as iOS's ShareIntake(url:): sorta://share?text=...&from=...
        if (intent?.action == Intent.ACTION_VIEW) return intent.data?.let(::shareLink)
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return null
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return null
        val app = runCatching {
            referrer?.takeIf { it.scheme == "android-app" }?.host?.let { pkg ->
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }
        }.getOrNull()
        return ShareIntake.of(text, app)
    }

    companion object {
        /** The launch extra that shows [MapPreview]: "space", "neurons", "performance" or "board". */
        const val MAP_PREVIEW = "sortaMapPreview"
        /** The Neurons' cell state for every idea in [MapPreview], as iOS's -graphPreviewCells (S05i). */
        const val MAP_PREVIEW_CELLS = "sortaMapPreviewCells"
        /**
         * Beside "performance" in [MAP_PREVIEW], the proof tour (S05i2, as iOS's -graphPreviewPerfTour):
         * 100,000 made-up ideas fly PerfTour's path, each phase's frame numbers to logcat (tag SortaTour).
         */
        const val MAP_PREVIEW_TOUR = "sortaMapPreviewTour"
        /**
         * The tests' launch extras: a directory for the store (a new one gives a fresh store; the
         * same one again reopens it), and a file handed to the import as the picker's result is.
         * Each must lie in the app's own cache directory, so nothing outside the app can point
         * Sorta at a store or a file of its choosing.
         */
        const val STORE_DIR = "sortaStoreDir"
        const val IMPORT_FILE = "sortaImportFile"
        /**
         * The tests' launch extra that keeps a notice with Undo up until it is acted on or dismissed
         * (IdeasBanner), so a slow device's test clock never runs past it; heeded only in a debuggable build.
         */
        const val UNDO_STAYS = "sortaUndoStays"
        /** The tests' launch extra (S06a): the time the frost and the tide read, in ms since 1970, as iOS's -SortaNow. */
        const val NOW = "sortaNow"
        /** The share waiting in the sheet, kept across a turn, a fold or the process ending. */
        private const val SAVED_SHARE_TEXT = "sortaShareText"
        private const val SAVED_SHARE_MARK = "sortaShareMark"

        /** A sorta://share link's words and where they came from (its "from"), as iOS reads it; null for any other link. */
        internal fun shareLink(uri: Uri): ShareIntake? {
            if (uri.scheme != "sorta" || uri.host != "share") return null
            val text = runCatching { uri.getQueryParameter("text") }.getOrNull() ?: return null
            return ShareIntake.of(text, runCatching { uri.getQueryParameter("from") }.getOrNull())
        }

        /** The extra [name] as a path, only if it lies inside the app's cache directory. */
        fun testPath(activity: ComponentActivity, name: String): File? {
            val path = activity.intent?.getStringExtra(name) ?: return null
            return inCache(activity, File(path))
        }

        internal fun inCache(context: Context, file: File): File? {
            val cache = runCatching { context.cacheDir.canonicalFile }.getOrNull() ?: return null
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
            return canonical.takeIf { generateSequence(it.parentFile) { p -> p.parentFile }.any { p -> p == cache } }
        }
    }
}

/** The first screen: the Sort screen on the store, in the window's shape and the system's light or dark. */
@Composable
fun SortaRoot(store: IdeaStore, testImport: File? = null, undoStays: Boolean = false,
              shared: MutableState<ShareIntake?>? = null) {
    SortaTheme(dark = isSystemInDarkTheme()) {
        WindowShapeHost {
            val model = remember(store) { IdeasModel.shared(store) }
            IdeasView(model, testImport, undoStays = undoStays)
            // S06b: a share's sheet over the Sort screen; Save adds the words kept to To sort
            shared?.value?.let { intake ->
                ShareSheet(intake, onDismiss = { shared.value = null }) { text ->
                    model.book.create(text, sharedFrom = intake.mark)
                }
            }
        }
    }
}
