package app.hearth.data

import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.str
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One event on one day (a repeating event has many), or a picked dinner (server/hearth/calendar.go). */
@Serializable
data class Occurrence(
    val event: String = "", val kind: String = "event", val date: String = "", val until: String? = null,
    val start: String? = null, val end: String? = null, val allDay: Boolean = true, val title: String = "",
    val icon: String = "", val who: List<String> = emptyList(), val away: Boolean = false, val remind: Boolean = false,
    val note: String? = null, val repeat: String? = null,
)

/** An event as it's edited. Times are local; all-day events have none. */
data class EventDraft(
    val id: String? = null, val title: String = "", val allDay: Boolean = true,
    val day: LocalDate = LocalDate.now(), val time: LocalTime = LocalTime.of(9, 0),
    val endDay: LocalDate? = null, val endTime: LocalTime? = null, val repeat: String = "",
    val who: List<String> = emptyList(), val away: Boolean = false, val remind: Boolean = false, val note: String = "",
    val icon: String = "",
    /** The last day it repeats on; null: keeps going. */
    val until: LocalDate? = null,
) : java.io.Serializable { // kept while the phone rotates
    /** Another first day: a stay of several days stays as long. */
    fun movedTo(to: LocalDate) = copy(day = to, endDay = if (allDay) endDay?.plusDays(java.time.temporal.ChronoUnit.DAYS.between(day, to)) else null)

    /** The day a timed event ends: the same one, or the next when it runs past midnight. */
    val lastDay: LocalDate get() = if (endTime != null && !endTime.isAfter(time)) day.plusDays(1) else day
}

val REPEATS = linkedMapOf("" to "Once", "weekly" to "Every week", "fortnightly" to "Every two weeks", "monthly" to "Every month", "yearly" to "Every year")

/** The household's calendar. */
class CalendarRepository(private val pb: PocketBase) {
    private val list = ListSerializer(Occurrence.serializer())

    fun calendar(from: LocalDate, to: LocalDate): Flow<List<Occurrence>> = pb.observe("events", "meals") {
        val r = pb.send("GET", "api/hearth/calendar", query = mapOf("from" to from.toString(), "to" to to.toString()))
        r?.let { pb.json.decodeFromJsonElement(list, it) }.orEmpty()
    }

    suspend fun load(id: String): EventDraft? {
        val o = pb.getOne("events", id) ?: return null
        val allDay = o["all_day"]?.toString() == "true"
        val start = parse(o.str("start"))
        val end = o.str("end").takeIf { it.isNotBlank() }?.let(::parse)
        fun local(t: LocalDateTime) = t.atOffset(ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
        return EventDraft(
            id = id, title = o.str("title"), allDay = allDay, icon = o.str("icon"),
            day = if (allDay) start.toLocalDate() else local(start).toLocalDate(),
            time = if (allDay) LocalTime.of(9, 0) else local(start).toLocalTime(),
            endDay = end?.takeIf { allDay }?.toLocalDate(),
            until = o.str("until").takeIf { it.isNotBlank() }?.let { parse(it).toLocalDate() },
            endTime = end?.takeIf { !allDay }?.let { local(it).toLocalTime() },
            repeat = o.str("repeat"),
            who = (o["who"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
            away = o["away"]?.toString() == "true", remind = o["remind"]?.toString() == "true", note = o.str("note"),
        )
    }

    suspend fun save(hid: String, uid: String, d: EventDraft, titleChanged: Boolean) {
        fun stored(day: LocalDate, time: LocalTime?): String = if (time == null) "$day 00:00:00.000Z"
            else day.atTime(time).atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).format(STORED)
        val body = buildJsonObject {
            put("title", d.title.trim()); put("all_day", d.allDay); put("repeat", d.repeat); put("away", d.away)
            put("remind", d.remind); put("note", d.note.trim())
            put("start", if (d.allDay) stored(d.day, null) else stored(d.day, d.time))
            put("end", when {
                d.allDay && d.endDay != null && d.endDay.isAfter(d.day) -> stored(d.endDay, null)
                !d.allDay && d.endTime != null -> stored(d.lastDay, d.endTime)
                else -> ""
            })
            put("until", if (d.repeat.isNotEmpty() && d.until != null) stored(d.until, null) else "")
            putJsonArray("who") { d.who.forEach { add(JsonPrimitive(it)) } }
            if (titleChanged) put("icon", "") // a new title picks a new emoji
        }
        if (d.id == null) {
            pb.create("events", JsonObject(body + mapOf("household" to JsonPrimitive(hid), "created_by" to JsonPrimitive(uid))))
        } else {
            pb.update("events", d.id, body)
        }
    }

    suspend fun delete(id: String) = pb.delete("events", id)

    companion object {
        private val STORED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'")
        private fun parse(s: String): LocalDateTime =
            LocalDateTime.parse(s.trim().removeSuffix("Z").replace(' ', 'T').let { if (it.length == 16) "$it:00" else it })
    }
}
