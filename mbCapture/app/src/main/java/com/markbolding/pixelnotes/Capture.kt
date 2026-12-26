package com.markbolding.pixelnotes

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Patterns
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * A place with its own send button. Claude takes shares straight in ([pkg]). Craft's Android app
 * takes none, and Blogger has no app, so both are sent by email to a private address, which is
 * asked for once ([where] says how to get it).
 */
enum class Target(val label: String, val pkg: String?, val where: String = "") {
    Claude("Claude", "com.anthropic.claude"),
    Craft(
        "Craft", null,
        "Find it in Craft on a computer or the web: Settings, Integrations, Email to Craft, Configure. " +
            "Allow the address you send from there too.",
    ),
    Blogger(
        "Blogger", null,
        "Find it at blogger.com: Settings, Email, Post using email. Choose Save emails as draft posts there " +
            "if you want to look before a post goes public. Publish email immediately puts it straight on the blog.",
    ),
}

/**
 * The private addresses. Anyone who has one can post, so they're in their own prefs file, which
 * the backup rules (res/xml/backup.xml) keep on this phone. Never log them.
 */
object Addresses {
    private fun p(ctx: Context) = ctx.getSharedPreferences("addresses", Context.MODE_PRIVATE)
    fun get(ctx: Context, t: Target): String = p(ctx).getString(t.name, "").orEmpty()
    fun set(ctx: Context, t: Target, address: String) = p(ctx).edit().putString(t.name, address.trim()).apply()
    fun valid(address: String) = Patterns.EMAIL_ADDRESS.matcher(address.trim()).matches()
}

/**
 * The email's subject, which becomes the title, and its body. A short first line is the title and
 * isn't repeated, unless there'd be nothing else in the email. A long one is cut short for the
 * title and stays whole in the body.
 */
fun subjectAndBody(text: String, hasPics: Boolean): Pair<String, String> {
    val t = text.trim()
    val first = t.lineSequence().first().trim()
    if (first.isEmpty()) return "Picture" to ""
    if (first.length > 80) return (first.take(70).substringBeforeLast(' ') + "…") to t
    val rest = t.substringAfter('\n', "").trim()
    return first to if (rest.isEmpty() && !hasPics) t else rest
}

/**
 * The one thought being captured: some text and any pictures. It's saved on every change and stays
 * until it's cleared, so a cancelled share, a phone call or a restart loses nothing.
 */
object Capture {
    var text by mutableStateOf("")
        private set
    val pics = mutableStateListOf<File>()

    /** What "undo" brings back after a clear. */
    var cleared by mutableStateOf<Pair<String, List<File>>?>(null)
        private set

    /** Bumped when words arrive from outside the page (a share), so the page shows them. */
    var arrived by mutableIntStateOf(0)
        private set

    /** Pictures still being copied in, and what went wrong, if anything did. */
    var copying by mutableIntStateOf(0)
        private set
    var problem by mutableStateOf<String?>(null)

    // Outlives the page, so a picture still arrives if Android rebuilds it meanwhile.
    private val scope = MainScope()

    private var loaded = false

    val isEmpty get() = text.isBlank() && pics.isEmpty()

    private fun dir(ctx: Context) = File(ctx.filesDir, "capture").apply { mkdirs() }

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        text = p.getString("text", "").orEmpty()
        val d = dir(ctx)
        pics.addAll(p.getString("pics", "").orEmpty().lines().filter { it.isNotBlank() }.map { File(d, it) }.filter { it.exists() })
        // Pictures from cleared captures go after a day, not at once: the app they were sent to
        // may still be reading them.
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val waiting = p.getString("camera", null)
        d.listFiles()?.forEach { if (it !in pics && it.name != waiting && it.lastModified() < dayAgo) it.delete() }
    }

    private fun save(ctx: Context) {
        prefs(ctx).edit().putString("text", text).putString("pics", pics.joinToString("\n") { it.name }).apply()
    }

    fun type(ctx: Context, t: String) {
        text = t
        if (t.isNotEmpty()) cleared = null
        save(ctx)
    }

    /** Add words below what's there, on a line of their own. */
    fun append(ctx: Context, t: String) {
        if (t.isBlank()) return
        type(ctx, if (text.isBlank()) t.trim() else text.trimEnd() + "\n" + t.trim())
        arrived++
    }

    /** Something shared from another app: it joins what's already on the page. */
    fun takeShare(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_SEND_MULTIPLE) return
        val words = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().trim()
        // Browsers send a page's name as the subject and its link as the text. Keep both.
        val subject = i.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
        append(ctx, if (subject.isEmpty() || subject in words) words else "$subject\n$words")
        addUris(ctx, IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
            ?: listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)))
    }

    /** Copy pictures in, off the main thread, one after another so they keep their order. */
    fun addUris(ctx: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = ctx.applicationContext
        copying++
        problem = null
        scope.launch {
            var failed = 0
            uris.forEach { u ->
                val f = withContext(Dispatchers.IO) { copyIn(app, u) }
                if (f != null) add(app, f) else failed++
            }
            copying--
            if (failed > 0) problem = if (failed == 1) "One picture couldn't be read." else "$failed pictures couldn't be read."
        }
    }

    /** The pictures in a clip (copied, dropped, or from the keyboard), if it has any. */
    fun imagesIn(ctx: Context, clip: ClipData): List<Uri> =
        (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.filter { isImage(ctx, it) }

    private fun isImage(ctx: Context, uri: Uri) = uri.scheme == "content" && try {
        ctx.contentResolver.getType(uri)?.startsWith("image/") == true
    } catch (e: Exception) {
        false
    }

    private fun add(ctx: Context, f: File) {
        pics.add(f)
        cleared = null
        save(ctx)
    }

    fun remove(ctx: Context, f: File) {
        pics.remove(f)
        f.setLastModified(System.currentTimeMillis())   // the day until it's deleted starts now
        save(ctx)
    }

    fun clear(ctx: Context) {
        if (isEmpty) return
        cleared = text to pics.toList()
        pics.forEach { it.setLastModified(System.currentTimeMillis()) }   // the day starts now
        text = ""
        pics.clear()
        save(ctx)
    }

    fun undoClear(ctx: Context) {
        val c = cleared ?: return
        text = c.first
        pics.addAll(0, c.second)
        cleared = null
        save(ctx)
    }

    private fun uriOf(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    /** A new file for the camera app to fill. Its name is saved, in case Android closes mbCapture meanwhile. */
    fun cameraFile(ctx: Context): Uri {
        val f = File(dir(ctx), UUID.randomUUID().toString() + ".jpg")
        prefs(ctx).edit().putString("camera", f.name).commit()
        return uriOf(ctx, f)
    }

    fun cameraDone(ctx: Context, ok: Boolean) {
        val name = prefs(ctx).getString("camera", null) ?: return
        prefs(ctx).edit().remove("camera").apply()
        val f = File(dir(ctx), name)
        if (ok && f.length() > 0) add(ctx, f) else f.delete()
    }

    /**
     * Copy a chosen picture in, off the main thread. JPEG, PNG, GIF and WebP stay as they are;
     * anything else (HEIC, say) becomes a JPEG, which every app can read. Null if it can't be read.
     */
    private fun copyIn(ctx: Context, uri: Uri): File? {
        if (!isImage(ctx, uri)) return null
        val ext = when (ctx.contentResolver.getType(uri)) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> null
        }
        val f = File(dir(ctx), UUID.randomUUID().toString() + "." + (ext ?: "jpg"))
        return try {
            if (ext != null) {
                ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            } else {
                val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
            f
        } catch (e: Exception) {
            f.delete()
            null
        }
    }

    private fun sendIntent(ctx: Context): Intent {
        val t = text.trim()
        val uris = ArrayList(pics.map { uriOf(ctx, it) })
        val i = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)
        if (t.isNotEmpty()) i.putExtra(Intent.EXTRA_TEXT, t)
        if (uris.isEmpty()) return i.setType("text/plain")
        i.type = if (uris.size == 1) ctx.contentResolver.getType(uris[0]) ?: "image/*" else "image/*"
        if (uris.size == 1) i.putExtra(Intent.EXTRA_STREAM, uris[0]) else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Ready to use: the app is installed, or it goes by email (the address is asked for if missing). */
    fun available(ctx: Context, t: Target) = t.pkg == null || ctx.packageManager.getLaunchIntentForPackage(t.pkg) != null

    /**
     * The same content as an email, filled in for a mail app, where a tap on send finishes it.
     * Goes to the phone's default mail app, or asks which if there are several and no default.
     *
     * The usual way to offer only mail apps, a mailto: selector on a SEND, fails on Android 17
     * with ActivityNotFoundException, so this looks for screens that take both.
     */
    private fun mailIntent(ctx: Context, t: Target): Intent {
        val (subject, body) = subjectAndBody(text, pics.isNotEmpty())
        val i = sendIntent(ctx)
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(Addresses.get(ctx, t)))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            // Blogger stops reading at #end, which keeps an email signature out of the post.
            .putExtra(Intent.EXTRA_TEXT, if (t == Target.Blogger) "$body\n\n#end".trim() else body)
        val pm = ctx.packageManager
        val mailto = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        fun ResolveInfo.name() = ComponentName(activityInfo.packageName, activityInfo.name)
        val takesThis = pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).map { it.name() }.toSet()
        val apps = pm.queryIntentActivities(mailto, PackageManager.MATCH_DEFAULT_ONLY).map { it.name() }.filter { it in takesThis }
        if (apps.isEmpty()) throw ActivityNotFoundException()
        val default = pm.resolveActivity(mailto, PackageManager.MATCH_DEFAULT_ONLY)?.name()
        val pick = if (default in apps) default else apps.singleOrNull()
        if (pick != null) return i.setComponent(pick)
        return Intent.createChooser(Intent(i).setComponent(apps[0]), null)
            .putExtra(Intent.EXTRA_INITIAL_INTENTS, apps.drop(1).map { Intent(i).setComponent(it) }.toTypedArray())
    }

    /** Send to [target], or open the Share sheet if it's null. Returns what went wrong, or null. */
    fun send(ctx: Context, target: Target?): String? {
        val mail = target != null && target.pkg == null
        val both = text.isNotBlank() && pics.isNotEmpty() && !mail
        try {
            ctx.startActivity(
                when {
                    target == null -> Intent.createChooser(sendIntent(ctx), null)
                        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, MainActivity::class.java)))
                    mail -> mailIntent(ctx, target)
                    else -> sendIntent(ctx).setPackage(target.pkg)
                }
            )
        } catch (e: ActivityNotFoundException) {
            if (mail) return "No mail app found."
            val what = if (pics.isEmpty()) "text" else if (pics.size == 1) "a picture" else "several pictures at once"
            return "${target?.label ?: "No app here"} doesn't take $what from other apps."
        }
        // Some apps keep the pictures and drop the words, so leave the words ready to paste.
        // A toast shows over the app that just
        // opened (but would cover the Share sheet, where Android's own copy bubble has to do).
        if (both) {
            copy(ctx)
            if (target != null) Toast.makeText(ctx, "Words copied too. Paste them if only the picture arrives.", Toast.LENGTH_LONG).show()
        }
        return null
    }

    fun copy(ctx: Context) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mbCapture", text.trim()))
    }
}
