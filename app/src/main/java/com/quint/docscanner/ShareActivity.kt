package com.quint.docscanner

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The files that another app has shared at once. The app may read them until they are [isTaken]. */
class SharedFiles(val uris: List<Uri>) {
    /** Completed once each was copied or refused. */
    val isTaken = CompletableDeferred<Unit>()
}

/** What was shared and no main screen has begun to copy yet, in its order. */
object SharedPdfs {
    private val arrived = MutableStateFlow(emptyList<SharedFiles>())

    fun add(files: SharedFiles) = arrived.update { it + files }

    /** Gives each of them, now or as soon as it arrives, to [take]. None is lost or given twice when the screen is recreated. */
    suspend fun collect(take: (SharedFiles) -> Unit): Nothing = arrived.collect { shares ->
        shares.forEach { files ->
            var isMine = false
            arrived.update { left ->
                isMine = files in left
                left - files
            }
            if (isMine) take(files)
        }
    }
}

/**
 * Accepts PDFs from another app and leads to the main screen. That one cannot accept them itself: Android would
 * open a second one, which knows nothing of an open scan, or close the scanner in front of the first.
 *
 * This screen shows nothing. It stays behind the main screen until they were copied, because the access to them ends
 * with this screen. The manifest gives it a task of its own, so that the user goes back to the other app.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // It has handed its files over already.
            finishAndRemoveTask()
            return
        }
        val uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        // Without a file, the user learns that it could not be fetched.
        val files = SharedFiles(uris.ifEmpty { listOf(Uri.EMPTY) })
        SharedPdfs.add(files)
        showMainScreen()
        lifecycleScope.launch {
            files.isTaken.await()
            finishAndRemoveTask()
        }
    }

    /** The user has left the main screen while the files are still being copied. */
    override fun onRestart() {
        super.onRestart()
        moveTaskToBack(true)
    }

    /**
     * Brings the main screen to the front with whatever is open in front of it, such as the scanner. Starting it as
     * the launcher does is not enough: if the app was first opened by the installer, Android would add a second one.
     */
    private fun showMainScreen() {
        val mainScreen = ComponentName(this, MainActivity::class.java)
        try {
            val open = getSystemService(ActivityManager::class.java).appTasks
                .firstOrNull { it.taskInfo?.baseIntent?.component == mainScreen }
            if (open != null) {
                open.moveToFront()
                return
            }
        } catch (error: RuntimeException) {
            // It was closed at this moment.
            Log.w("ShareActivity", "Could not show the open main screen: ${error.javaClass.simpleName}")
        }
        startActivity(Intent.makeMainActivity(mainScreen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
