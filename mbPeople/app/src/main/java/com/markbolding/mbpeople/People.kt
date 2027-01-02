package com.markbolding.mbpeople

import android.Manifest
import android.accounts.AccountManager
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import android.telephony.PhoneNumberUtils
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Reads the phone's contacts, all accounts together. Never writes. */
object People {
    fun allowed(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private class Row(val kind: Kind, val value: String, val label: String, val source: String, val primary: Boolean, val day: String?)

    /** Everyone with a name or a detail. Slow enough to keep off the main thread. */
    fun load(ctx: Context): List<Person> {
        val cr = ctx.contentResolver

        // Which account each entry belongs to, and which person Android has merged it into.
        class Raw(val contact: Long, val type: String?, val name: String?)
        val raws = HashMap<Long, Raw>()
        cr.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf("_id", "contact_id", "account_type", "account_name"), "deleted=0", null, null
        )?.use { c ->
            while (c.moveToNext()) if (!c.isNull(1)) raws[c.getLong(0)] = Raw(c.getLong(1), c.str(2), c.str(3))
        }
        val several = raws.values.map { it.type to it.name }.distinct().groupingBy { it.first }.eachCount()
        val labels = HashMap<Pair<String?, String?>, String>()
        fun source(raw: Long): String {
            val r = raws[raw] ?: return "this phone"
            return labels.getOrPut(r.type to r.name) {
                val kind = accountLabel(ctx, r.type)
                if ((several[r.type] ?: 0) > 1 && r.name != null) "$kind (${r.name})" else kind
            }
        }
        val sourcesOf = HashMap<Long, LinkedHashSet<String>>()
        raws.forEach { (id, r) -> sourcesOf.getOrPut(r.contact) { LinkedHashSet() }.add(source(id)) }

        val rows = HashMap<Long, MutableList<Row>>()
        val kinds = mapOf(
            CommonDataKinds.Phone.CONTENT_ITEM_TYPE to Kind.PHONE,
            CommonDataKinds.Email.CONTENT_ITEM_TYPE to Kind.EMAIL,
            CommonDataKinds.Organization.CONTENT_ITEM_TYPE to Kind.WORK,
            CommonDataKinds.Nickname.CONTENT_ITEM_TYPE to Kind.NICKNAME,
            CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE to Kind.ADDRESS,
            CommonDataKinds.Website.CONTENT_ITEM_TYPE to Kind.WEB,
            CommonDataKinds.Event.CONTENT_ITEM_TYPE to Kind.DATE,
            CommonDataKinds.Relation.CONTENT_ITEM_TYPE to Kind.RELATION,
            CommonDataKinds.Note.CONTENT_ITEM_TYPE to Kind.NOTE,
        )
        val marksHere = kinds.keys.joinToString(",") { "?" }
        cr.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf("contact_id", "raw_contact_id", "mimetype", "data1", "data2", "data3", "data4", "is_primary", "is_super_primary"),
            "mimetype IN ($marksHere)", kinds.keys.toTypedArray(), "is_super_primary DESC, is_primary DESC, _id"
        )?.use { c ->
            while (c.moveToNext()) {
                val kind = kinds[c.getString(2)] ?: continue
                val (value, label) = describe(ctx, kind, c) ?: continue
                rows.getOrPut(c.getLong(0)) { ArrayList() }
                    .add(Row(kind, value, label, source(c.getLong(1)), c.getInt(8) != 0, if (kind == Kind.DATE) monthDay(c.str(3)) else null))
            }
        }

        val out = ArrayList<Person>()
        cr.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf("_id", "lookup", "display_name", "starred"), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val key = c.str(1) ?: continue
                val facts = foldRepeats(rows[id].orEmpty())
                val name = c.str(2) ?: facts.firstOrNull()?.value ?: continue
                out += Person(id, key, name, c.getInt(3) != 0, facts, sourcesOf[id]?.toList() ?: listOf("this phone"))
            }
        }
        return out
    }

    /** The same number or address from two accounts becomes one line naming both. */
    private fun foldRepeats(rows: List<Row>): List<Fact> =
        rows.groupBy { r ->
            r.kind to when (r.kind) {
                Kind.PHONE -> sameNumber(r.value)
                else -> r.value.trim().lowercase()
            }
        }.map { (k, l) ->
            Fact(k.first, l[0].value, l.firstOrNull { it.label.isNotEmpty() }?.label.orEmpty(), l.map { it.source }.distinct(), l.any { it.primary }, l[0].day)
        }.sortedBy { it.kind }

    /** The value as shown, and its label: mobile, home, birthday. */
    private fun describe(ctx: Context, kind: Kind, c: Cursor): Pair<String, String>? {
        val res = ctx.resources
        val type = c.getInt(4)
        val custom = c.str(5).orEmpty()
        if (kind == Kind.WORK) {
            val v = listOfNotNull(c.str(6), c.str(3)).joinToString(", ")
            return if (v.isEmpty()) null else v to ""
        }
        val v = c.str(3) ?: return null
        return when (kind) {
            Kind.PHONE -> (PhoneNumberUtils.formatNumber(v, Locale.getDefault().country) ?: v) to
                CommonDataKinds.Phone.getTypeLabel(res, type, custom).toString().lowercase()
            Kind.EMAIL -> v to CommonDataKinds.Email.getTypeLabel(res, type, custom).toString().lowercase()
            Kind.ADDRESS -> v to CommonDataKinds.StructuredPostal.getTypeLabel(res, type, custom).toString().lowercase()
            Kind.DATE -> date(v) to CommonDataKinds.Event.getTypeLabel(res, type, custom).toString().lowercase()
            Kind.RELATION -> v to CommonDataKinds.Relation.getTypeLabel(res, type, custom).toString().lowercase()
            Kind.NICKNAME -> v to "nickname"
            Kind.NOTE -> v to "note in contacts"
            else -> v to ""
        }
    }

    /** 1980-05-09 or --05-09 (no year), the two ways accounts write a birthday. */
    private fun date(s: String): String = try {
        if (s.startsWith("--")) LocalDate.parse("2000-" + s.drop(2)).format(DateTimeFormatter.ofPattern("MMMM d"))
        else LocalDate.parse(s.take(10)).format(DateTimeFormatter.ofPattern("MMMM d, yyyy"))
    } catch (e: Exception) {
        s
    }

    private val DAY_END = Regex("""(\d\d)-(\d\d)$""")
    private fun monthDay(s: String?): String? = s?.substringBefore('T')?.let { DAY_END.find(it)?.value }

    /** "com.google" as a person would say it. */
    private fun accountLabel(ctx: Context, type: String?): String {
        if (type == null || type == ContactsContract.RawContacts.getLocalAccountType(ctx)) return "this phone"
        when (type) {
            "com.google" -> return "Google"
            "com.android.exchange", "com.google.android.gm.exchange" -> return "Exchange"
        }
        if (type.contains("sim", true) && type.contains("contacts")) return "SIM card"
        // The app that owns the account knows its name, when Android lets us see that app.
        try {
            val d = AccountManager.get(ctx).authenticatorTypes.firstOrNull { it.type == type }
            val t = d?.let { ctx.packageManager.getText(it.packageName, it.labelId, null) }?.toString()
            if (!t.isNullOrBlank()) return t
        } catch (e: Exception) {
        }
        val skip = setOf("com", "org", "net", "android", "account", "accounts", "contacts", "app")
        val w = type.split('.').lastOrNull { it.lowercase() !in skip } ?: type
        return w.replaceFirstChar { it.uppercase() }
    }

    /** Someone's place in contacts can shift when accounts sync. Ask Android where [m] went. */
    fun refind(ctx: Context, m: Mark): Long? = try {
        val old = ContactsContract.Contacts.getLookupUri(m.id, m.key)
        ContactsContract.Contacts.lookupContact(ctx.contentResolver, old)?.lastPathSegment?.toLongOrNull()
    } catch (e: Exception) {
        null
    }

    fun uri(p: Person): Uri = ContactsContract.Contacts.getLookupUri(p.id, p.key)

    private fun Cursor.str(i: Int): String? = getString(i)?.trim()?.ifEmpty { null }
}
