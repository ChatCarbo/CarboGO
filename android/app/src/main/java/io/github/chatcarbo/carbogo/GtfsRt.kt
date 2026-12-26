package io.github.chatcarbo.carbogo

/**
 * Fichier temps réel lu : son heure (s depuis 1970, si elle est donnée), les courses demandées, une par
 * jour de service, et toutes les courses supprimées du réseau (identifiant, jour s'il est donné).
 */
class GtfsRtFeed(val timeS: Long?, val runs: Map<String, List<TripRun>>, val cancelled: List<Pair<String, String?>>)

/**
 * Lecture d'un fichier GTFS-RT (protobuf), sans dépendance. Le fichier contient toutes les courses
 * d'un réseau, jusqu'à 1,9 Mo : seules celles demandées sont décodées.
 * Format : https://gtfs.org/documentation/realtime/proto/
 */
object GtfsRt {
    private const val VARINT = 0
    private const val FIXED64 = 1
    private const val BYTES = 2
    private const val FIXED32 = 5

    // TripDescriptor.ScheduleRelationship et StopTimeUpdate.ScheduleRelationship
    private const val CANCELED = 3L
    private const val DELETED = 7L
    private const val SKIPPED = 1L
    private const val NO_DATA = 2L

    /**
     * Courses que [key] reconnaît : il reçoit l'identifiant de chaque course du fichier et renvoie
     * la clé demandée, ou null. Lève une exception si le fichier n'est pas du GTFS-RT.
     */
    fun read(buf: ByteArray, key: (String) -> String?): GtfsRtFeed {
        var timeS: Long? = null
        val runs = HashMap<String, ArrayList<TripRun>>()
        val cancelled = ArrayList<Pair<String, String?>>()
        val feed = Reader(buf, 0, buf.size)
        while (feed.next()) {
            if (feed.type != BYTES) continue
            if (feed.field == 1) {
                val header = feed.sub()
                while (header.next()) if (header.field == 3 && header.type == VARINT) timeS = header.value
            } else if (feed.field == 2) {
                val update = feed.sub().find(3) ?: continue // position de véhicule ou alerte
                val trip = update.sub().find(1)?.sub()?.let(::descriptor)
                val id = trip?.id ?: continue
                if (trip.cancelled) cancelled += id to trip.day
                val k = key(id) ?: continue
                runs.getOrPut(k) { ArrayList() } += run(update.sub())
            }
        }
        return GtfsRtFeed(timeS, runs, cancelled)
    }

    private fun run(r: Reader): TripRun {
        var trip = Trip(null, null, false)
        val stops = ArrayList<TripStop>()
        while (r.next()) {
            if (r.type != BYTES) continue
            if (r.field == 1) trip = descriptor(r.sub())
            else if (r.field == 2) stop(r.sub())?.let { stops += it }
        }
        return TripRun(trip.day, trip.cancelled, stops)
    }

    private class Trip(val id: String?, val day: String?, val cancelled: Boolean)

    private fun descriptor(r: Reader): Trip {
        var id: String? = null
        var day: String? = null
        var cancelled = false
        while (r.next()) {
            if (r.field == 1 && r.type == BYTES) id = r.text()
            else if (r.field == 3 && r.type == BYTES) day = r.text().ifEmpty { null }
            else if (r.field == 4 && r.type == VARINT) cancelled = r.value == CANCELED || r.value == DELETED
        }
        return Trip(id, day, cancelled)
    }

    /** Un arrêt de la course ; null s'il ne dit rien de l'heure. Le départ compte avant l'arrivée. */
    private fun stop(r: Reader): TripStop? {
        var id: String? = null
        var arrival: Event? = null
        var departure: Event? = null
        var relation = 0L
        while (r.next()) when {
            r.field == 4 && r.type == BYTES -> id = r.text()
            r.field == 2 && r.type == BYTES -> arrival = event(r.sub())
            r.field == 3 && r.type == BYTES -> departure = event(r.sub())
            r.field == 5 && r.type == VARINT -> relation = r.value
        }
        val e = departure ?: arrival
        return when {
            id == null || relation == NO_DATA -> null
            relation == SKIPPED -> TripStop(id, e?.timeS, null, true)
            e?.timeS == null && e?.delayS == null -> null
            else -> TripStop(id, e.timeS, e.delayS, false)
        }
    }

    private class Event(val timeS: Long?, val delayS: Long?)

    private fun event(r: Reader): Event {
        var time: Long? = null
        var delay: Long? = null
        while (r.next()) {
            if (r.type != VARINT) continue
            // int32 : un retard négatif est écrit sur 64 bits, donc lu tel quel.
            if (r.field == 1) delay = r.value else if (r.field == 2 && r.value > 0) time = r.value
        }
        return Event(time, delay)
    }

    /** Champs d'un message, entre [pos] et [end]. */
    private class Reader(private val buf: ByteArray, private var pos: Int, private val end: Int) {
        var field = 0
        var type = 0
        var value = 0L
        private var from = 0
        private var to = 0

        fun next(): Boolean {
            if (pos >= end) return false
            val tag = varint()
            field = (tag ushr 3).toInt()
            type = (tag and 7).toInt()
            when (type) {
                VARINT -> value = varint()
                BYTES -> {
                    val n = varint()
                    require(n in 0..(end - pos).toLong()) { "fichier coupé" }
                    from = pos
                    to = pos + n.toInt()
                    pos = to
                }
                FIXED64 -> pos += 8
                FIXED32 -> pos += 4
                else -> throw IllegalArgumentException("pas du GTFS-RT")
            }
            return true
        }

        /** Avance jusqu'au champ [want], de type message ou texte ; null s'il n'y est pas. */
        fun find(want: Int): Reader? {
            while (next()) if (field == want && type == BYTES) return this
            return null
        }

        fun sub() = Reader(buf, from, to)
        fun text() = String(buf, from, to - from, Charsets.UTF_8)

        private fun varint(): Long {
            var v = 0L
            var shift = 0
            while (shift < 70) {
                require(pos < end) { "fichier coupé" }
                val b = buf[pos++].toLong()
                v = v or ((b and 127) shl shift)
                if (b >= 0) return v
                shift += 7
            }
            throw IllegalArgumentException("pas du GTFS-RT")
        }
    }
}
