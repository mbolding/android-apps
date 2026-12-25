package com.markbolding.pixeldrawer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** The home-screen drawer: the cards, newest first; tap one to copy it, "paste" to add one. */
class DrawerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        DrawerWidget.update(ctx)
    }
}

object DrawerWidget {
    private const val MAX_PICTURES = 12

    fun update(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, DrawerWidgetProvider::class.java))
        if (ids.isEmpty()) return
        Cards.load(ctx)
        val views = build(ctx)
        ids.forEach { mgr.updateAppWidget(it, views) }
    }

    private fun build(ctx: Context): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_drawer)
        val cards = Cards.all

        rv.setTextViewText(R.id.title, if (cards.isEmpty()) "Drawer" else "Drawer  ${cards.size}")
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        rv.setOnClickPendingIntent(R.id.title, open)
        rv.setOnClickPendingIntent(
            R.id.paste,
            PendingIntent.getActivity(ctx, 1, TakeActivity.pasteIntent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )

        rv.setViewVisibility(R.id.empty, if (cards.isEmpty()) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.cards, if (cards.isEmpty()) View.GONE else View.VISIBLE)

        // Each card fills in its id; the template (mutable, so it can take the id) copies it.
        val template = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, CopyReceiver::class.java),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        rv.setPendingIntentTemplate(R.id.cards, template)

        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        // The whole widget travels to the home screen in one parcel, so only so many small pictures.
        var pictures = 0
        cards.forEach { c ->
            val item = RemoteViews(ctx.packageName, R.layout.widget_card)
            item.setTextViewText(R.id.text, (if (c.pinned) "• " else "") + if (c.picture != null) "Picture" else c.text)
            val thumb = c.picture?.takeIf { pictures < MAX_PICTURES }?.let { Pictures.thumb(ctx, it, 160) }
            if (thumb != null) {
                pictures++
                item.setImageViewBitmap(R.id.picture, thumb)
            }
            item.setViewVisibility(R.id.picture, if (thumb != null) View.VISIBLE else View.GONE)
            // With the picture showing, the text line is only needed for the pin's dot.
            item.setViewVisibility(R.id.text, if (thumb != null && !c.pinned) View.GONE else View.VISIBLE)
            item.setTextViewText(R.id.caption, stamp(ctx, c))
            item.setOnClickFillInIntent(R.id.card, Intent().putExtra(CopyReceiver.EXTRA_ID, c.id))
            items.addItem(c.id.hashCode().toLong(), item)
        }
        rv.setRemoteAdapter(R.id.cards, items.build())
        return rv
    }
}
