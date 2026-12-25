package com.markbolding.pixeldrawer

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.IntentCompat
import kotlin.concurrent.thread

/**
 * The ways text and pictures get into the drawer, Android's equivalents of dropping it on the Mac's tab:
 * - "Drawer" in the Share sheet (ACTION_SEND, or ACTION_SEND_MULTIPLE for several pictures)
 * - paste, from the Quick Settings tile or the widget: the clipboard, read once, then left alone
 * It has no window of its own: it keeps the card, says so, and closes.
 */
class TakeActivity : Activity() {
    private var waitingToPaste = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val from = appName(this, referrer?.host)
        when (intent?.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val pictures = (IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)))
                if (pictures.isNotEmpty()) {
                    keepPictures(pictures, intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(), from)
                    return
                }
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
                keep(text, from)
                finish()
            }
            ACTION_PASTE -> waitingToPaste = true // Android only lets us read the clipboard once we have focus.
            else -> finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && waitingToPaste) {
            waitingToPaste = false
            val pictures = Pictures.onClipboard(this)
            if (pictures.isNotEmpty()) {
                keepPictures(pictures, null, null)
                return
            }
            val text = clipboardText(this)
            if (text == null) say("Nothing copied to paste") else keep(text, null)
            finish()
        }
    }

    /** Copy the pictures in, then close: once this closes, Android takes back the right to read them. */
    private fun keepPictures(uris: List<Uri>, text: String?, from: String?) {
        val app = applicationContext
        thread {
            val names = uris.map { Pictures.keep(app, it) }
            runOnUiThread {
                val withText = !text.isNullOrBlank() && Cards.add(app, text, from)
                // The first one ends up on top.
                names.filterNotNull().reversed().forEach { Cards.addPicture(app, it, from) }
                val failed = names.count { it == null }
                say(
                    when {
                        failed == 0 || (withText && failed == names.size) -> "In the drawer"
                        failed == names.size -> if (failed == 1) "That picture couldn't be read" else "Those pictures couldn't be read"
                        else -> "In the drawer, but $failed couldn't be read"
                    }
                )
                finish()
            }
        }
    }

    private fun keep(text: String?, from: String?) {
        if (text != null && Cards.add(this, text, from)) say("In the drawer") else if (text.isNullOrBlank()) say("No text to keep")
    }

    private fun say(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_SHORT).show()

    companion object {
        const val ACTION_PASTE = "com.markbolding.pixeldrawer.PASTE"

        fun pasteIntent(ctx: Context): Intent =
            Intent(ctx, TakeActivity::class.java).setAction(ACTION_PASTE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** Quick Settings tile: "Paste to Drawer" keeps what you've just copied as a card. */
class PasteTile : TileService() {
    override fun onStartListening() {
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val i = TakeActivity.pasteIntent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

/** A tap on a card in the widget: copy it. */
class CopyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val card = Cards.get(ctx, id) ?: return
        copyCard(ctx, card)
        // Android 13 and later show their own note when something is copied.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_ID = "id"
    }
}
