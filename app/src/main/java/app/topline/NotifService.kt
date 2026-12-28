package app.topline

import android.app.Notification
import android.app.NotificationManager.Policy
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/** What a card shows. Pictures are decoded once, off the main thread, when the notification arrives. */
class Content(
    val app: String, val appIcon: Drawable?, val barIcon: Drawable?,
    val title: CharSequence?, val short: CharSequence?, val full: CharSequence?,
    val large: Drawable?, val picture: Drawable?,
)

/** An active notification together with how Android ranks it. */
data class Item(
    val sbn: StatusBarNotification, val content: Content, val rank: Int,
    val silent: Boolean, val minimal: Boolean, val conversation: Boolean,
    /** Do Not Disturb can hide a notification from the bar while keeping it in the shade. */
    val inBar: Boolean, val inList: Boolean,
    val channel: String?, val channelId: String?, val replies: List<CharSequence>,
) {
    val key: String get() = sbn.key
    val n: Notification get() = sbn.notification
    val clearable get() = sbn.isClearable
    val summary get() = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
    /** Null when it belongs to no group. */
    val group: String? get() = sbn.groupKey.takeIf { sbn.isGroup }
    /** Android gives every update a new post time, so nothing visible changes without one of these changing. */
    fun looksLike(o: Item) = sbn.postTime == o.sbn.postTime && silent == o.silent && conversation == o.conversation && channel == o.channel &&
        replies.map { it.toString() } == o.replies.map { it.toString() }
}

/**
 * Keeps the list of active notifications in step with Android. Changes are applied one by one on a
 * worker thread, and the finished list is handed to the main thread, at most a few times a second.
 */
class NotifService : NotificationListenerService() {
    private val thread = HandlerThread("notifications").apply { start() }
    private val work = Handler(thread.looper)

    // Only touched on the worker thread.
    private val active = HashMap<String, Item>()
    /** Dismissed here, but not yet confirmed by Android. */
    private val leaving = HashMap<String, Long>()
    private val apps = HashMap<String, Pair<String, Drawable?>>()
    private var ranking: RankingMap? = null
    private var lastPublish = 0L
    private val publish = Runnable { publishNow() }

    override fun onListenerConnected() {
        live = this; main.removeCallbacks(rebind)
        work.post {
            active.clear(); leaving.clear()
            ranking = safely("ranking") { currentRanking }
            safely("active list") { activeNotifications }?.forEach { add(it) }
            publishNow()
        }
    }

    /** Android may drop a listener at any time, for example after an update. Ask to be connected again. */
    override fun onListenerDisconnected() {
        if (live === this) live = null
        work.post { active.clear(); leaving.clear(); publishNow() }
        rebindSoon(applicationContext)
    }
    override fun onDestroy() { if (live === this) live = null; thread.quitSafely(); super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification?, map: RankingMap?) {
        sbn ?: return
        work.post { ranking = map ?: ranking; leaving -= sbn.key; add(sbn); publishSoon() }
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification?, map: RankingMap?, reason: Int) {
        sbn ?: return
        work.post { ranking = map ?: ranking; active -= sbn.key; leaving -= sbn.key; publishSoon() }
    }
    override fun onNotificationRankingUpdate(map: RankingMap?) {
        work.post { ranking = map ?: ranking; publishSoon() }
    }

    private fun <T> safely(what: String, f: () -> T): T? = runCatching(f).onFailure { Log.w("Topline", "notifications, $what: $it") }.getOrNull()

    private fun add(s: StatusBarNotification) {
        // One broken notification must not take the others down with it.
        val c = safely("content of ${s.packageName}") { read(s) } ?: return
        active[s.key] = Item(s, c, Int.MAX_VALUE, silent = false, minimal = false, conversation = false, inBar = true, inList = true, null, null, emptyList())
    }

    /** The first change shows at once; a burst of them, such as a download's progress, is gathered up. */
    private fun publishSoon() {
        if (work.hasCallbacks(publish)) return
        work.postDelayed(publish, (lastPublish + 200 - SystemClock.uptimeMillis()).coerceIn(30, 200))
    }

    private fun publishNow() {
        work.removeCallbacks(publish); lastPublish = SystemClock.uptimeMillis()
        val map = ranking; val r = Ranking()
        val shown = active.values.mapNotNull { i ->
            if (i.key in leaving) return@mapNotNull null
            if (map == null || !map.getRanking(i.key, r)) return@mapNotNull i
            if (r.isSuspended) return@mapNotNull null
            i.copy(rank = r.rank, silent = r.importance <= 2, minimal = r.importance <= 1, conversation = r.isConversation,
                inBar = r.suppressedVisualEffects and Policy.SUPPRESSED_EFFECT_STATUS_BAR == 0,
                inList = r.suppressedVisualEffects and Policy.SUPPRESSED_EFFECT_NOTIFICATION_LIST == 0,
                channel = r.channel?.name?.toString(), channelId = r.channel?.id, replies = r.smartReplies.orEmpty())
        }
        val parents = shown.filter { !it.summary }.mapNotNullTo(HashSet()) { it.group }
        val list = shown.filter { i ->
            // A group's summary only stands in for children that aren't there.
            !(i.summary && i.group in parents) &&
                // Playback controls are shown in the media card.
                !i.n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        }.sortedBy { it.rank }
        apps.keys.retainAll(active.values.mapTo(HashSet()) { appKey(it.sbn) })
        main.post { items = list; listener?.invoke() }
    }

    // --- actions ---

    private fun leave(keys: List<String>, act: (List<String>) -> Unit) = work.post {
        val now = SystemClock.uptimeMillis()
        val gone = keys.toHashSet()
        // When the last child goes, its summary would be left behind as a card of its own.
        active.values.filter { it.summary && it.clearable && it.key !in gone }.forEach { s ->
            val kids = active.values.filter { !it.summary && it.group == s.group }
            if (kids.isNotEmpty() && kids.all { it.key in gone }) gone += s.key
        }
        gone.forEach { leaving[it] = now }
        safely("dismiss") { act(gone.toList()) }
        publishNow()
        // Still there after a while: Android or the app kept it, so show it again.
        work.postDelayed({ if (leaving.values.removeAll { it == now }) publishNow() }, 3000)
    }

    // --- reading a notification ---

    private fun appKey(s: StatusBarNotification) = "${s.packageName}/${s.user.hashCode()}"

    private fun read(s: StatusBarNotification): Content {
        val n = s.notification; val x = n.extras
        val (name, icon) = apps.getOrPut(appKey(s)) {
            // The sender's own details travel with the notification, which also covers work profile apps.
            @Suppress("DEPRECATION")
            val info = runCatching { packageManager.getApplicationInfo(s.packageName, 0) }.getOrNull() ?: x.getParcelable<ApplicationInfo>("android.appInfo")
            (info?.let { packageManager.getApplicationLabel(it).toString() } ?: s.packageName) to
                info?.let { i -> runCatching { packageManager.getUserBadgedIcon(packageManager.getApplicationIcon(i), s.user) }.getOrNull() }
        }
        val msgs = messages(x)
        val lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.filterNotNull()?.takeIf { it.isNotEmpty() }
        val text = x.getCharSequence(Notification.EXTRA_TEXT)
        return Content(
            app = x.getCharSequence("android.substName")?.toString()?.takeIf { it.isNotBlank() } ?: name, appIcon = icon, barIcon = load(n.smallIcon)?.mutate(),
            title = (x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.takeIf { it.isNotBlank() },
            short = msgs?.last() ?: text?.takeIf { it.isNotBlank() } ?: lines?.first(),
            full = (msgs?.joinToString("\n") ?: x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() } ?: lines?.joinToString("\n") ?: text)?.takeIf { it.isNotBlank() },
            large = load(n.getLargeIcon()), picture = picture(x),
        )
    }

    private fun load(i: Icon?) = i?.let { runCatching { it.loadDrawable(this) }.getOrNull() }

    @Suppress("DEPRECATION")
    private fun picture(x: Bundle): Drawable? = x.getParcelable<android.graphics.Bitmap>(Notification.EXTRA_PICTURE)?.let { BitmapDrawable(resources, it) }
        ?: load(x.getParcelable("android.pictureIcon"))

    /** The latest messages, oldest first, each with its sender where that isn't obvious. */
    private fun messages(x: Bundle): List<CharSequence>? {
        @Suppress("DEPRECATION")
        val arr = x.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        val group = x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(arr).takeLast(7).map { m ->
            val what = m.text?.toString().orEmpty().ifBlank { if (m.dataMimeType?.startsWith("image/") == true) "Photo" else "" }
            val who = m.senderPerson?.name
            if (who == null) "You: $what" else if (group) "$who: $what" else what
        }.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
    }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var live: NotifService? = null
        val connected get() = live != null
        /** Everything active, best ranked first. Read and replaced on the main thread. */
        var items: List<Item> = emptyList(); private set
        var listener: (() -> Unit)? = null

        /** Removes them straight away. Those that Android keeps come back after a moment. */
        fun dismiss(l: List<Item>) = drop(l.filter { it.clearable }) { s, keys -> s.cancelNotifications(keys.toTypedArray()) }

        fun snooze(l: List<Item>, minutes: Int) = drop(l) { s, keys -> keys.forEach { s.snoozeNotification(it, minutes * 60_000L) } }

        private fun drop(l: List<Item>, act: (NotifService, List<String>) -> Unit) {
            val s = live; if (s == null || l.isEmpty()) return
            val keys = l.map { it.key }
            items = items.filter { it.key !in keys }; listener?.invoke()
            s.leave(keys) { act(s, it) }
        }

        /** Tells Android the user has seen these, as its own shade does. */
        fun seen() { val s = live ?: return; val keys = items.map { it.key }.toTypedArray(); if (keys.isNotEmpty()) s.work.post { s.safely("seen") { s.setNotificationsShown(keys) } } }

        private var asker: Context? = null
        private val rebind = object : Runnable {
            private var wait = 1000L
            override fun run() {
                val c = asker ?: return
                if (connected || !Access.ready(c)) { wait = 1000L; return }
                Log.i("Topline", "notifications: asking to be connected again")
                runCatching { requestRebind(ComponentName(c, NotifService::class.java)) }
                wait = (wait * 2).coerceAtMost(60_000); main.postDelayed(this, wait)
            }
        }
        /** Safe to call at any time; does nothing while connected or without access. */
        fun rebindSoon(c: Context) { asker = c.applicationContext; main.removeCallbacks(rebind); main.postDelayed(rebind, 1000) }
    }
}
