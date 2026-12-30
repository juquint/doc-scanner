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

/** A PDF that another app has shared. The app may read it until it [isTaken]. */
class SharedPdf(val uri: Uri) {
    /** Completed once the PDF was copied or refused. */
    val isTaken = CompletableDeferred<Unit>()
}

/** The PDFs that were shared and that no main screen has begun to copy yet, in their order. */
object SharedPdfs {
    private val arrived = MutableStateFlow(emptyList<SharedPdf>())

    fun add(pdf: SharedPdf) = arrived.update { it + pdf }

    /** Gives each PDF, now or as soon as it arrives, to [take]. None is lost or given twice when the screen is recreated. */
    suspend fun collect(take: (SharedPdf) -> Unit): Nothing = arrived.collect { pdfs ->
        pdfs.forEach { pdf ->
            var isMine = false
            arrived.update { left ->
                isMine = pdf in left
                left - pdf
            }
            if (isMine) take(pdf)
        }
    }
}

/**
 * Accepts a PDF from another app and leads to the main screen. That one cannot accept it itself: Android would
 * open a second one, which knows nothing of an open scan, or close the scanner in front of the first.
 *
 * This screen shows nothing. It stays behind the main screen until the PDF was copied, because the access to it ends
 * with this screen. The manifest gives it a task of its own, so that the user goes back to the other app.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // It has handed its PDF over already.
            finishAndRemoveTask()
            return
        }
        // Without a file, the user learns that it could not be fetched.
        val pdf = SharedPdf(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: Uri.EMPTY)
        SharedPdfs.add(pdf)
        showMainScreen()
        lifecycleScope.launch {
            pdf.isTaken.await()
            finishAndRemoveTask()
        }
    }

    /** The user has left the main screen while the PDF is still being copied. */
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
