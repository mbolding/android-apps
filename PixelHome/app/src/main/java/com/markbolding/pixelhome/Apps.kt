package com.markbolding.pixelhome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One launchable app. [key] identifies it across restarts: component plus user (work profile). */
data class AppEntry(
    val key: String,
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    val work: Boolean,
)

/**
 * Every app with a launcher icon, from LauncherApps (the API launchers use), kept up to date as
 * apps are installed, updated or removed. Also the pinned (favorite) and hidden lists.
 */
object Apps {
    var all by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    /** Pinned apps' keys, in order. */
    var favorites by mutableStateOf<List<String>>(emptyList())
        private set
    var hidden by mutableStateOf<Set<String>>(emptySet())
        private set

    private var started = false
    private val main = Handler(Looper.getMainLooper())

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val p = prefs(app)
        favorites = (p.getString("fav", "") ?: "").split('\n').filter { it.isNotBlank() }
        hidden = p.getStringSet("hidden", emptySet())?.toSet() ?: emptySet()
        app.getSystemService(LauncherApps::class.java).registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = reload(app)
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = reload(app)
            override fun onPackageChanged(packageName: String?, user: UserHandle?) = reload(app)
            override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = reload(app)
            override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = reload(app)
        }, main)
        reload(app)
    }

    /** Reads labels off the main thread (it takes a moment with many apps), then swaps the list in. */
    fun reload(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            val list = load(app)
            main.post { all = list }
        }.start()
    }

    private fun load(ctx: Context): List<AppEntry> {
        val la = ctx.getSystemService(LauncherApps::class.java)
        val um = ctx.getSystemService(UserManager::class.java)
        val me = Process.myUserHandle()
        val out = mutableListOf<AppEntry>()
        for (user in um.userProfiles) {
            val acts = try {
                la.getActivityList(null, user)
            } catch (e: Exception) {
                emptyList()
            }
            val serial = um.getSerialNumberForUser(user)
            for (a in acts) {
                val cn = a.componentName
                if (cn.packageName == ctx.packageName) continue
                out += AppEntry(cn.flattenToString() + "#" + serial, a.label.toString(), cn, user, user != me)
            }
        }
        return out.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    fun favoriteEntries(): List<AppEntry> {
        val byKey = all.associateBy { it.key }
        return favorites.mapNotNull { byKey[it] }
    }

    fun launch(ctx: Context, a: AppEntry): Boolean = try {
        ctx.getSystemService(LauncherApps::class.java).startMainActivity(a.component, a.user, null, null)
        true
    } catch (e: Exception) {
        false
    }

    fun info(ctx: Context, a: AppEntry) {
        try {
            ctx.getSystemService(LauncherApps::class.java).startAppDetailsActivity(a.component, a.user, null, null)
        } catch (e: Exception) {
        }
    }

    fun uninstall(ctx: Context, a: AppEntry) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.component.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
        }
    }

    fun toggleFavorite(ctx: Context, key: String) {
        favorites = if (key in favorites) favorites - key else favorites + key
        prefs(ctx).edit().putString("fav", favorites.joinToString("\n")).apply()
    }

    fun moveUp(ctx: Context, key: String) {
        val i = favorites.indexOf(key)
        if (i <= 0) return
        val m = favorites.toMutableList()
        m.removeAt(i)
        m.add(i - 1, key)
        favorites = m
        prefs(ctx).edit().putString("fav", favorites.joinToString("\n")).apply()
    }

    fun toggleHidden(ctx: Context, key: String) {
        hidden = if (key in hidden) hidden - key else hidden + key
        prefs(ctx).edit().putStringSet("hidden", hidden).apply()
    }
}

/**
 * Search: names starting with the query first, then a word starting with it ("maps" finds
 * Google Maps), then initials ("gm"), then anywhere in the name. Alphabetical within each.
 */
fun matches(query: String, list: List<AppEntry>): List<AppEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return list
    fun score(label: String): Int {
        val l = label.lowercase()
        val words = l.split(' ', '-', '.', '_').filter { it.isNotEmpty() }
        return when {
            l.startsWith(q) -> 0
            words.any { it.startsWith(q) } -> 1
            words.joinToString("") { it.take(1) }.startsWith(q) -> 2
            l.contains(q) -> 3
            else -> 9
        }
    }
    return list.map { it to score(it.label) }.filter { it.second < 9 }.sortedBy { it.second }.map { it.first }
}
