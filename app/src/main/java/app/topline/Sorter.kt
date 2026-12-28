package app.topline

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo

/** What a notification is about. The tabs of each mode are built from these. */
enum class Topic(val label: String) {
    MESSAGES("Messages"), SOCIAL("Social"), EMAIL("Email"), CALLS("Calls"), TASKS("Tasks"), MEDIA("Media"), ALARMS("Alarms"), SYSTEM("System"), APPS("Apps")
}

val TAB_MODES = listOf("off" to "Off", "topics" to "Topics (One UI)", "priority" to "Priority (Pixel)", "essential" to "Essential (Nothing)", "hud" to "HUD (Cyberpunk)")

/** Sorts notifications into tabs, and applies the user's own rules. Used only while the shade is on screen. */
class Sorter(private val c: Context) {
    private val p = c.prefs()
    private val mode = p.getString("tabs", "off")!!
    private val hidden = p.getString("hiddenTopics", "")!!.split(',').toSet()
    private val hideOngoing = p.getBoolean("hideOngoing", false)
    private val routes = routes(c)
    private val apps = HashMap<String, Topic>()
    val on get() = mode != "off"

    fun visible(l: List<Item>) = l.filter { i ->
        val t = topic(i)
        // A running call or alarm must always be reachable, whatever is hidden.
        val vital = i.n.category == Notification.CATEGORY_CALL || i.n.category == Notification.CATEGORY_ALARM
        i.inList && (vital || !(t.name in hidden || hideOngoing && !i.sbn.isClearable))
    }

    fun topic(i: Item): Topic = routes[i.sbn.packageName] ?: when (i.n.category) {
        Notification.CATEGORY_CALL, Notification.CATEGORY_MISSED_CALL, Notification.CATEGORY_VOICEMAIL -> Topic.CALLS
        Notification.CATEGORY_EMAIL -> Topic.EMAIL
        Notification.CATEGORY_MESSAGE -> Topic.MESSAGES
        Notification.CATEGORY_SOCIAL -> Topic.SOCIAL
        Notification.CATEGORY_ALARM, Notification.CATEGORY_STOPWATCH -> Topic.ALARMS
        Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER -> Topic.TASKS
        Notification.CATEGORY_TRANSPORT -> Topic.MEDIA
        Notification.CATEGORY_SYSTEM, Notification.CATEGORY_ERROR -> Topic.SYSTEM
        else -> if (i.conversation) Topic.MESSAGES else apps.getOrPut(i.sbn.packageName) { ofApp(i.sbn.packageName) }
    }

    private fun ofApp(pkg: String): Topic {
        val a = runCatching { c.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return Topic.APPS
        return when (a.category) {
            ApplicationInfo.CATEGORY_SOCIAL -> Topic.SOCIAL
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> Topic.MEDIA
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> Topic.TASKS
            else -> if (a.flags and ApplicationInfo.FLAG_SYSTEM != 0 && c.packageManager.getLaunchIntentForPackage(pkg) == null) Topic.SYSTEM else Topic.APPS
        }
    }

    /** Name of the tab [i] belongs to in the chosen mode. */
    fun tab(i: Item): String {
        val t = topic(i)
        return when (mode) {
            "priority" -> if (i.conversation || t == Topic.MESSAGES) "Conversations" else if (i.silent) "Silent" else "Alerting"
            "essential" -> if (i.conversation || t == Topic.MESSAGES || t == Topic.CALLS || t == Topic.ALARMS) "Essential" else "General"
            "hud" -> when (t) { Topic.MESSAGES, Topic.SOCIAL, Topic.EMAIL, Topic.CALLS -> "COMMS"; Topic.TASKS, Topic.ALARMS -> "TASKS"; Topic.MEDIA -> "AUDIO"; else -> "SYSTEM" }
            else -> t.label
        }
    }

    private fun order() = when (mode) {
        "priority" -> listOf("Conversations", "Alerting", "Silent"); "essential" -> listOf("Essential", "General")
        "hud" -> listOf("COMMS", "TASKS", "AUDIO", "SYSTEM"); else -> Topic.entries.map { it.label }
    }
    /** Tabs that have something in them, with their counts. */
    fun tabs(l: List<Item>): List<Pair<String, Int>> { val n = l.groupingBy { tab(it) }.eachCount(); return order().mapNotNull { t -> n[t]?.let { t to it } } }

    companion object {
        fun routes(c: Context): Map<String, Topic> = c.prefs().getString("routes", "")!!.split(',').mapNotNull { e ->
            val (pkg, t) = e.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            Topic.entries.firstOrNull { it.name == t }?.let { pkg to it }
        }.toMap()
        fun saveRoutes(c: Context, m: Map<String, Topic>) = c.prefs().edit().putString("routes", m.entries.joinToString(",") { "${it.key}=${it.value.name}" }).apply()
    }
}
