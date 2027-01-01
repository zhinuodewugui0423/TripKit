package com.mytravel.widget

data class DayTrip(
    val date: String,
    val city: String,
    val transport: String,
    val hotel: String,
    val spots: List<String>,
    val note: String
)

data class FlightAction(
    val flightCode: String,
    val origin: String = ""
)

data class TransportLeg(
    val rawLine: String,
    val serviceName: String,
    val departTime: String,
    val arriveTime: String,
    val origin: String,
    val destination: String,
    val isFlight: Boolean,
    val flightCode: String,
    val endMinutes: Int?,
    val platformInfo: String? = null
)

data class NavPlace(
    val type: String,        // "交通", "酒店", or "景点"
    val displayName: String, // Cleaned place name shown on card
    val searchQuery: String, // Pure place name for Google Maps (no city prefix)
    val flightAction: FlightAction? = null
)

object TripParser {

    private val dayHeaderRegex = Regex("""^##\s+(\d{4}-\d{2}-\d{2})(?:\s+(.*))?$""")
    private val sectionItemRegex = Regex("""^[-*]\s*(?:\*\*|__)?(交通|住宿|景点|备注)(?:\*\*|__)?\s*[:：]\s*(.*)$""")
    private val subItemRegex = Regex("""^\s+[-*]\s*(.*)$""")

    private val leadingTimeRegex = Regex(
        """^\s*(?:\d{1,2}[:：.]\d{2}(?:\s*[-–—~]\s*\d{1,2}[:：.]\d{2})?|上午|中午|下午|傍晚|晚上|晚间|凌晨)\s*[·:：\-–—]?\s*"""
    )
    private val platformTagStripRegex = Regex("""\[[^\]]*?(?:番線|ホーム)[^\]]*\]\s*""")
    private val leadingMealRegex = Regex("""^(?:早餐|午餐|晚餐|午饭|晚饭|早饭)\s*[:：]\s*""")
    private val trailingParensRegex = Regex("""\s*[（(][^()（）]*[)）]\s*$""")
    private val anyParensRegex = Regex("""[（(][^()（）]*[)）]""")
    private val timeRangeRegex = Regex("""\d{1,2}[:：.]\d{2}\s*[-–—~]\s*\d{1,2}[:：.]\d{2}""")
    private val transportEndTimeRangeRegex = Regex(
        """(?<!\d)(\d{1,2})\s*[:：]\s*(\d{2})\s*[-–—~～]\s*(\d{1,2})\s*[:：]\s*(\d{2})(?!\d)"""
    )
    private val transportSingleTimeRegex = Regex(
        """(?<!\d)(\d{1,2})\s*[:：]\s*(\d{2})(?!\d)"""
    )

    // Route connectors for extracting departure origin from transport line
    private val routeConnectorRegex = Regex(
        """(→|->|飞往|开往|发往|前往|至|到|(?<=[^\d\s])\s*[-–—]\s*(?=[^\d\s]))"""
    )
    private val transportPrefixTokenRegex = Regex(
        """^(?:全日空|中国国航|国航|东航|南航|海航|厦航|深航|春秋|吉祥|日航|ANA|JAL|CA|MU|CZ|航班|高铁|动车|火车|新干线|特急|快车|巴士|大巴|从|乘|乘坐|坐|去程|返程|\d{1,2}[:：.]\d{2}|[A-Za-z]{1,12}\s?\d{1,5}[A-Za-z]?号?|[^\s]*\d+号|[^\s]+号|[^\s]+线)$""",
        RegexOption.IGNORE_CASE
    )
    private val leadingTransitNoiseRegex = Regex(
        """^(?:(?:从|乘|乘坐|坐|去程|返程|全日空|国航|东航|南航|日航|ANA|JAL|航班|高铁|动车|新干线|特急|大巴|巴士)\s*|\d{1,2}[:：.]\d{2}\s*|[A-Za-z]{1,12}\s?\d{1,5}[A-Za-z]?号?\s*)+""",
        RegexOption.IGNORE_CASE
    )
    private val trailingDepartureVerbRegex = Regex("""\s*(?:出发|离港|起飞|发车|始发)$""")
    private val flightCodeRegex = Regex("""(?<![A-Za-z0-9])([A-Za-z]{2}\s?\d{2,4})(?![A-Za-z0-9])""")
    private val explicitFlightKeywordRegex = Regex(
        """飞往|航班|离港|起飞|航站楼|航空|全日空|国航|东航|南航|海航|厦航|深航|春秋|吉祥|日航|ANA|JAL""",
        RegexOption.IGNORE_CASE
    )
    private val airportStationKeywordRegex = Regex(
        """机场|空港|SHA|HND|NRT|PVG|PEK|PKX|CAN|KIX|CTS|FUK|OKA""",
        RegexOption.IGNORE_CASE
    )
    private val railKeywordRegex = Regex(
        """特急|新干线|新幹線|急行|快速|电铁|電鉄|铁道|鉄道|电车|電車|地铁|地下鉄|单轨|モノレール|号|線|线|JR|ＪＲ|NEX|N'EX|スカイライナー|ラピート|はるか|エクスプレス|ロマンスカー|スペーシア|のぞみ|ひかり|こだま|やまびこ|はやぶさ|こまち|つばさ|かがやき|はくたか|あさま|とき|なすの|踊り子|あずさ|かいじ|ひたち|ときわ|しなの|ひだ|サンダーバード|くろしお|ソニック|かもめ|ゆふいんの森|ミュースカイ|しまかぜ|ひのとり""",
        RegexOption.IGNORE_CASE
    )
    private val nonFlightPrefixes = setOf("JR", "SL", "NO", "AM", "PM", "TO")

    fun parse(markdown: String): List<DayTrip> {
        val result = mutableListOf<DayTrip>()

        var currentDate: String? = null
        var currentCity = ""
        val transportLines = mutableListOf<String>()
        val hotelLines = mutableListOf<String>()
        val spotLines = mutableListOf<String>()
        val noteLines = mutableListOf<String>()
        var currentSection: String? = null

        fun flushCurrentDay() {
            val date = currentDate ?: return
            result.add(
                DayTrip(
                    date = date,
                    city = currentCity,
                    transport = transportLines.joinToString("\n"),
                    hotel = hotelLines.joinToString("\n"),
                    spots = spotLines.toList(),
                    note = noteLines.joinToString("\n")
                )
            )
            currentDate = null
            currentCity = ""
            transportLines.clear()
            hotelLines.clear()
            spotLines.clear()
            noteLines.clear()
            currentSection = null
        }

        for (rawLine in markdown.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val headerMatch = dayHeaderRegex.matchEntire(trimmed)
            if (headerMatch != null) {
                flushCurrentDay()
                currentDate = headerMatch.groupValues[1].trim()
                currentCity = cleanMarkdown(headerMatch.groupValues[2])
                continue
            }

            if (currentDate == null) continue

            // Check section header first (even if accidentally indented)
            val sectionMatch = sectionItemRegex.matchEntire(trimmed)
            if (sectionMatch != null) {
                val key = sectionMatch.groupValues[1]
                val value = cleanMarkdown(sectionMatch.groupValues[2])
                currentSection = key
                if (value.isNotEmpty()) {
                    when (key) {
                        "交通" -> transportLines.add(value)
                        "住宿" -> hotelLines.add(value)
                        "景点" -> spotLines.add(value)
                        "备注" -> noteLines.add(value)
                    }
                }
                continue
            }

            // Check indented sub-list item (allows "-Toki306" without space and "- Toki306" with space)
            val subMatch = subItemRegex.matchEntire(rawLine)
            if (subMatch != null) {
                val value = cleanMarkdown(subMatch.groupValues[1])
                if (value.isNotEmpty()) {
                    when (currentSection) {
                        "交通" -> transportLines.add(value)
                        "住宿" -> hotelLines.add(value)
                        "备注" -> noteLines.add(value)
                        else -> spotLines.add(value)
                    }
                }
                continue
            }

            // Also support indented continuation lines without leading bullet under an active section
            if (rawLine.first().isWhitespace() && currentSection != null) {
                val value = cleanMarkdown(trimmed)
                if (value.isNotEmpty()) {
                    when (currentSection) {
                        "交通" -> transportLines.add(value)
                        "住宿" -> hotelLines.add(value)
                        "景点" -> spotLines.add(value)
                        "备注" -> noteLines.add(value)
                    }
                }
            }
        }

        flushCurrentDay()
        return result
    }

    fun cleanMarkdown(input: String): String {
        return input
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace(Regex("""\*([^*]+)\*"""), "$1")
            .trim()
    }

    fun extractTransportOrigins(transport: String): List<String> {
        if (transport.isBlank()) return emptyList()
        val origins = mutableListOf<String>()

        val segments = transport.split(Regex("""[\n；;]"""))
        for (rawSegment in segments) {
            val cleaned = parseTransportLeg(rawSegment).origin.trim()
            if (cleaned.length >= 2 && cleaned !in origins) {
                origins.add(cleaned)
            }
        }
        return origins
    }

    private fun cleanTransportOrigin(raw: String): String {
        var s = raw.trim().trim(':', '：', '·', '/', '、', ',')
        // Strip leading flight/train/time tokens separated by whitespace
        val tokens = s.split(Regex("""\s+""")).toMutableList()
        while (tokens.size > 1 && transportPrefixTokenRegex.matches(tokens.first())) {
            tokens.removeAt(0)
        }
        s = tokens.joinToString(" ")
        // Also strip tightly attached leading prefixes (e.g. "NH969羽田机场" or "08:30上海虹桥")
        s = leadingTransitNoiseRegex.replace(s, "").trim()
        s = trailingDepartureVerbRegex.replace(s, "").trim()
        return s.trim(':', '：', '·', '/', '、', ',')
    }

    fun extractNavPlaces(day: DayTrip): List<NavPlace> {
        val places = mutableListOf<NavPlace>()

        fun cleanPlaceName(raw: String): String {
            var s = cleanMarkdown(raw)
            repeat(2) {
                s = leadingTimeRegex.replace(s, "").trim()
            }
            s = leadingMealRegex.replace(s, "").trim()
            var stripped = trailingParensRegex.replace(s, "").trim()
            if (stripped.isEmpty()) stripped = s
            return stripped
        }

        // 1. Transport legs at the very top (with flight status / Yahoo Transit action)
        for (place in extractTransportNavPlaces(day)) {
            places.add(place)
        }

        // 2. Hotel (pure name, no city prefix)
        if (day.hotel.isNotBlank()) {
            for (line in day.hotel.lines()) {
                val name = cleanPlaceName(line)
                if (name.isNotEmpty()) {
                    places.add(NavPlace("酒店", name, name))
                }
            }
        }

        // 3. Spots (pure name, no city prefix)
        for (spot in day.spots) {
            val parts = spot.split(Regex("""\s+[&＆]\s+"""))
            for (part in parts) {
                val name = cleanPlaceName(part)
                if (name.isNotEmpty()) {
                    places.add(NavPlace("景点", name, name))
                }
            }
        }

        return places
    }

    /**
     * Extract the expiration time (minutes from 00:00) for a transport line:
     * - If a time range (e.g. 10:05-12:17) exists, use the arrival (end) time.
     *   (If arrival < departure, e.g. overnight train 22:45-00:19, add 24h so it doesn't expire early.)
     * - If only a departure time (e.g. 10:05) exists, expire 1 hour after departure (+60 min).
     * - Prefer times outside parentheses (to avoid matching backup trains in notes), falling back to full line.
     * - Return null if no valid HH:mm time is found.
     */
    fun extractTransportEndMinutes(line: String): Int? {
        val mainPart = anyParensRegex.replace(line, " ")
        return findEndMinutesInText(mainPart) ?: findEndMinutesInText(line)
    }

    private fun findEndMinutesInText(text: String): Int? {
        val rangeMatch = transportEndTimeRangeRegex.find(text)
        if (rangeMatch != null) {
            val startHour = rangeMatch.groupValues[1].toIntOrNull()
            val startMin = rangeMatch.groupValues[2].toIntOrNull()
            val endHour = rangeMatch.groupValues[3].toIntOrNull()
            val endMin = rangeMatch.groupValues[4].toIntOrNull()
            if (endHour != null && endMin != null && endHour in 0..23 && endMin in 0..59) {
                val endTotal = endHour * 60 + endMin
                val startTotal = if (startHour != null && startMin != null && startHour in 0..23 && startMin in 0..59) {
                    startHour * 60 + startMin
                } else null
                return if (startTotal != null && endTotal < startTotal) endTotal + 24 * 60 else endTotal
            }
        }
        val singleMatch = transportSingleTimeRegex.find(text)
        if (singleMatch != null) {
            val hour = singleMatch.groupValues[1].toIntOrNull()
            val min = singleMatch.groupValues[2].toIntOrNull()
            if (hour != null && min != null && hour in 0..23 && min in 0..59) {
                return hour * 60 + min + 60
            }
        }
        return null
    }

    /**
     * Select up to [maxCount] transport lines for widget display (default max 2):
     * - When [isToday] is false (previewing future/past days), keep the first [maxCount] lines as-is.
     * - When [isToday] is true, hide lines whose expiration time is earlier than [nowMinutes] and take the first [maxCount].
     * - If all lines have already expired, fall back to the last [maxCount] lines so the widget can show a gentle status.
     */
    fun selectWidgetTransportLines(
        transport: String,
        isToday: Boolean,
        nowMinutes: Int,
        maxCount: Int = 2
    ): List<String> {
        val allLines = transport.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (allLines.isEmpty()) return emptyList()
        if (!isToday) return allLines.take(maxCount)

        val upcoming = allLines.filter { line ->
            val endMinutes = extractTransportEndMinutes(line)
            endMinutes == null || endMinutes >= nowMinutes
        }
        return if (upcoming.isNotEmpty()) {
            upcoming.take(maxCount)
        } else {
            allLines.takeLast(maxCount)
        }
    }

    /**
     * Compute expiration minutes for each spot in [spots]:
     * 1. Time range (e.g. 09:30-11:00): expires after end time (11:00).
     * 2. Start time only (e.g. 09:30 浅草寺): if a later timed spot exists, expires at
     *    min(start + 90min, nextSpotStart); if it's the last timed spot, expires at start + 90min.
     * 3. No time written: returns null (valid all day, never hidden or grayed out).
     */
    fun computeSpotEndMinutes(spots: List<String>): List<Int?> {
        val parsed = spots.map { extractSpotStartAndEndMinutes(it) }
        return parsed.mapIndexed { idx, (startMin, explicitEndMin) ->
            when {
                explicitEndMin != null -> explicitEndMin
                startMin != null -> {
                    val defaultEnd = startMin + 90
                    val nextStart = parsed
                        .drop(idx + 1)
                        .mapNotNull { it.first }
                        .firstOrNull { it > startMin }
                    if (nextStart != null) minOf(defaultEnd, nextStart) else defaultEnd
                }
                else -> null
            }
        }
    }

    fun selectWidgetSpotLines(
        spots: List<String>,
        isToday: Boolean,
        nowMinutes: Int
    ): List<String> {
        val cleaned = spots.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty() || !isToday) return cleaned
        val endMinutesList = computeSpotEndMinutes(cleaned)
        return cleaned.filterIndexed { idx, _ ->
            val endMin = endMinutesList[idx]
            endMin == null || endMin >= nowMinutes
        }
    }

    private fun extractSpotStartAndEndMinutes(rawSpot: String): Pair<Int?, Int?> {
        val cleaned = cleanMarkdown(rawSpot).trim()
        val mainPart = anyParensRegex.replace(cleaned, " ")
        val rangeMatch = transportEndTimeRangeRegex.find(mainPart)
            ?: transportEndTimeRangeRegex.find(cleaned)
        if (rangeMatch != null) {
            val sh = rangeMatch.groupValues[1].toIntOrNull()
            val sm = rangeMatch.groupValues[2].toIntOrNull()
            val eh = rangeMatch.groupValues[3].toIntOrNull()
            val em = rangeMatch.groupValues[4].toIntOrNull()
            if (sh != null && sm != null && eh != null && em != null &&
                sh in 0..23 && sm in 0..59 && eh in 0..23 && em in 0..59
            ) {
                val startTotal = sh * 60 + sm
                val endTotal = eh * 60 + em
                val normalizedEnd = if (endTotal < startTotal) endTotal + 24 * 60 else endTotal
                return Pair(startTotal, normalizedEnd)
            }
        }
        val singleMatch = transportSingleTimeRegex.find(mainPart)
            ?: transportSingleTimeRegex.find(cleaned)
        if (singleMatch != null) {
            val h = singleMatch.groupValues[1].toIntOrNull()
            val m = singleMatch.groupValues[2].toIntOrNull()
            if (h != null && m != null && h in 0..23 && m in 0..59) {
                return Pair(h * 60 + m, null)
            }
        }
        return Pair(null, null)
    }

    private fun extractTransportNavPlaces(day: DayTrip): List<NavPlace> {
        if (day.transport.isBlank()) return emptyList()
        val result = mutableListOf<NavPlace>()
        val seenOrigins = mutableSetOf<String>()

        val segments = day.transport.split(Regex("""[\n；;]"""))
        for (rawSegment in segments) {
            val cleanedFull = cleanMarkdown(rawSegment).trim()
            if (cleanedFull.isEmpty()) continue

            val leg = parseTransportLeg(cleanedFull)
            if (leg.origin.length >= 2) {
                if (seenOrigins.add(leg.origin)) {
                    val flightAction = if (leg.isFlight) FlightAction(leg.flightCode, leg.origin) else null
                    result.add(NavPlace("交通", leg.origin, leg.origin, flightAction))
                }
            } else if (leg.isFlight && leg.flightCode.isNotEmpty() && seenOrigins.add(leg.flightCode)) {
                result.add(NavPlace("交通", leg.flightCode, leg.flightCode, FlightAction(leg.flightCode)))
            }
        }
        return result
    }

    fun cleanPlaceNameForNav(raw: String): String {
        var s = cleanMarkdown(raw)
        repeat(2) {
            s = leadingTimeRegex.replace(s, "").trim()
        }
        s = leadingMealRegex.replace(s, "").trim()
        var stripped = trailingParensRegex.replace(s, "").trim()
        if (stripped.isEmpty()) stripped = s
        return stripped
    }

    fun extractSpotTimeAndName(rawSpot: String): Pair<String, String> {
        val cleaned = cleanMarkdown(rawSpot).trim()
        val rangeMatch = transportEndTimeRangeRegex.find(cleaned)
        if (rangeMatch != null && rangeMatch.range.first <= 2) {
            val sh = rangeMatch.groupValues[1].toIntOrNull()
            val sm = rangeMatch.groupValues[2].toIntOrNull()
            val eh = rangeMatch.groupValues[3].toIntOrNull()
            val em = rangeMatch.groupValues[4].toIntOrNull()
            if (sh != null && sm != null && eh != null && em != null &&
                sh in 0..23 && sm in 0..59 && eh in 0..23 && em in 0..59
            ) {
                val timeStr = String.format(java.util.Locale.US, "%02d:%02d-%02d:%02d", sh, sm, eh, em)
                val rest = cleaned.substring(rangeMatch.range.last + 1).trim()
                    .trimStart('·', ':', '：', '-', '–', '—').trim()
                return Pair(timeStr, rest)
            }
        }
        val m = transportSingleTimeRegex.find(cleaned)
        if (m != null && m.range.first <= 2) {
            val h = m.groupValues[1].toIntOrNull()
            val min = m.groupValues[2].toIntOrNull()
            if (h != null && min != null && h in 0..23 && min in 0..59) {
                val timeStr = String.format(java.util.Locale.US, "%02d:%02d", h, min)
                val rest = cleaned.substring(m.range.last + 1).trim().trimStart('·', ':', '：', '-', '–', '—').trim()
                return Pair(timeStr, rest)
            }
        }
        return Pair("", cleaned)
    }

    fun parseTransportLeg(rawLine: String): TransportLeg {
        val cleanedFull = cleanMarkdown(rawLine).trim()
        val withoutPlatformTag = platformTagStripRegex.replace(cleanedFull, " ").trim()
        val mainNoParens = anyParensRegex.replace(withoutPlatformTag, " ").trim()

        var departTime = ""
        var arriveTime = ""
        var timeMatchRangeInMain: IntRange? = null

        val rangeMatchMain = transportEndTimeRangeRegex.find(mainNoParens)
        val rangeMatch = rangeMatchMain ?: transportEndTimeRangeRegex.find(withoutPlatformTag)
        if (rangeMatch != null) {
            if (rangeMatchMain != null) timeMatchRangeInMain = rangeMatchMain.range
            val sh = rangeMatch.groupValues[1].toIntOrNull()
            val sm = rangeMatch.groupValues[2].toIntOrNull()
            val eh = rangeMatch.groupValues[3].toIntOrNull()
            val em = rangeMatch.groupValues[4].toIntOrNull()
            if (sh != null && sm != null && sh in 0..23 && sm in 0..59) {
                departTime = String.format(java.util.Locale.US, "%02d:%02d", sh, sm)
            }
            if (eh != null && em != null && eh in 0..23 && em in 0..59) {
                arriveTime = String.format(java.util.Locale.US, "%02d:%02d", eh, em)
            }
        } else {
            val singleMatchMain = transportSingleTimeRegex.find(mainNoParens)
            val singleMatch = singleMatchMain ?: transportSingleTimeRegex.find(withoutPlatformTag)
            if (singleMatch != null) {
                if (singleMatchMain != null) timeMatchRangeInMain = singleMatchMain.range
                val h = singleMatch.groupValues[1].toIntOrNull()
                val m = singleMatch.groupValues[2].toIntOrNull()
                if (h != null && m != null && h in 0..23 && m in 0..59) {
                    departTime = String.format(java.util.Locale.US, "%02d:%02d", h, m)
                }
            }
        }

        val endMinutes = extractTransportEndMinutes(cleanedFull)
        val flightCode = extractFlightCode(cleanedFull)

        // Locate route connector (→ / -> / 至 / 到 ...) outside the time range
        val connMatch = routeConnectorRegex.findAll(mainNoParens).firstOrNull { m ->
            val tRange = timeMatchRangeInMain
            tRange == null || m.range.last < tRange.first || m.range.first > tRange.last
        }

        val origin: String
        val destination: String
        val serviceName: String

        if (connMatch != null) {
            val tRange = timeMatchRangeInMain
            if (tRange != null && tRange.last < connMatch.range.first) {
                // Standard 3-part layout: [serviceName] [time] [origin]→[destination]
                val leftOfTime = trimTransportToken(mainNoParens.substring(0, tRange.first))
                val betweenTimeAndConn = trimTransportToken(
                    mainNoParens.substring(tRange.last + 1, connMatch.range.first)
                )
                val afterConn = mainNoParens.substring(connMatch.range.last + 1).trim()
                destination = extractFirstStationToken(afterConn)

                if (leftOfTime.isNotEmpty()) {
                    // Everything left of the time range is preserved verbatim (including spaces) as serviceName
                    serviceName = leftOfTime
                    origin = extractOriginAdjacentToArrow(betweenTimeAndConn)
                } else {
                    // Time came first (e.g. "19:48-21:13 特急成田エクスプレス 53 号 东京站→成田站" or "19:48-21:13 东京站→成田站")
                    val (svc, orig) = splitPrefixAndOriginAdjacentToArrow(betweenTimeAndConn, flightCode)
                    serviceName = svc
                    origin = orig
                }
            } else if (tRange != null && connMatch.range.last < tRange.first) {
                // Route came before time (e.g. "东京站→成田站 19:48-21:13")
                val beforeConn = trimTransportToken(mainNoParens.substring(0, connMatch.range.first))
                val betweenConnAndTime = mainNoParens.substring(connMatch.range.last + 1, tRange.first).trim()
                destination = extractFirstStationToken(betweenConnAndTime)
                val (svc, orig) = splitPrefixAndOriginAdjacentToArrow(beforeConn, flightCode)
                serviceName = svc
                origin = orig
            } else {
                // No time range in main text (e.g. "特急成田エクスプレス 53 号 东京站→成田站")
                val beforeConn = trimTransportToken(mainNoParens.substring(0, connMatch.range.first))
                val afterConn = mainNoParens.substring(connMatch.range.last + 1).trim()
                destination = extractFirstStationToken(afterConn)
                val (svc, orig) = splitPrefixAndOriginAdjacentToArrow(beforeConn, flightCode)
                serviceName = svc
                origin = orig
            }
        } else {
            origin = ""
            destination = ""
            val tRange = timeMatchRangeInMain
            serviceName = if (tRange != null) {
                trimTransportToken(mainNoParens.substring(0, tRange.first)).ifEmpty { flightCode }
            } else {
                flightCode
            }
        }

        val bothEndpointsAirports = origin.isNotEmpty() && destination.isNotEmpty() &&
            airportStationKeywordRegex.containsMatchIn(origin) &&
            airportStationKeywordRegex.containsMatchIn(destination)
        val isFlight = flightCode.isNotEmpty() ||
            explicitFlightKeywordRegex.containsMatchIn(cleanedFull) ||
            (bothEndpointsAirports && !railKeywordRegex.containsMatchIn(cleanedFull))

        return TransportLeg(
            rawLine = cleanedFull,
            serviceName = serviceName,
            departTime = departTime,
            arriveTime = arriveTime,
            origin = origin,
            destination = destination,
            isFlight = isFlight,
            flightCode = flightCode,
            endMinutes = endMinutes
        )
    }

    private fun trimTransportToken(raw: String): String {
        return raw.trim().trim(':', '：', '·', '/', '、', ',').trim()
    }

    private fun extractFirstStationToken(afterConn: String): String {
        return afterConn.split(Regex("""[\s,，、；;]+"""))
            .firstOrNull()
            ?.let { trimTransportToken(it) }
            ?: ""
    }

    private fun extractOriginAdjacentToArrow(beforeConn: String): String {
        val cleaned = trimTransportToken(beforeConn)
        if (cleaned.isEmpty()) return ""
        val tokens = cleaned.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val candidate = tokens.lastOrNull() ?: cleaned
        return trailingDepartureVerbRegex.replace(trimTransportToken(candidate), "").trim()
    }

    private fun splitPrefixAndOriginAdjacentToArrow(
        beforeConn: String,
        flightCode: String
    ): Pair<String, String> {
        val cleaned = trimTransportToken(beforeConn)
        if (cleaned.isEmpty()) return Pair(flightCode, "")
        val tokens = cleaned.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.size <= 1) {
            val orig = cleanTransportOrigin(cleaned)
            val svc = if (orig.isNotEmpty() && cleaned.length > orig.length) {
                trimTransportToken(cleaned.removeSuffix(orig))
            } else {
                flightCode
            }
            return Pair(svc, orig.ifEmpty { cleaned })
        }
        val orig = trailingDepartureVerbRegex.replace(trimTransportToken(tokens.last()), "").trim()
        val svc = trimTransportToken(cleaned.removeSuffix(tokens.last()))
        return Pair(svc.ifEmpty { flightCode }, orig)
    }

    fun extractTransportLegs(day: DayTrip): List<TransportLeg> {
        if (day.transport.isBlank()) return emptyList()
        return day.transport.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { parseTransportLeg(it) }
    }

    fun formatTransportLine(
        serviceName: String,
        departTime: String,
        arriveTime: String,
        origin: String,
        destination: String
    ): String {
        val parts = mutableListOf<String>()
        val svc = serviceName.trim().replace(Regex("""\s+"""), " ")
        if (svc.isNotEmpty()) parts.add(svc)

        val dep = departTime.trim()
        val arr = arriveTime.trim()
        when {
            dep.isNotEmpty() && arr.isNotEmpty() -> parts.add("$dep-$arr")
            dep.isNotEmpty() -> parts.add(dep)
            arr.isNotEmpty() -> parts.add(arr)
        }

        val orig = origin.trim()
        val dest = destination.trim()
        when {
            orig.isNotEmpty() && dest.isNotEmpty() -> parts.add("$orig→$dest")
            orig.isNotEmpty() -> parts.add(orig)
            dest.isNotEmpty() -> parts.add(dest)
        }
        return parts.joinToString(" ")
    }

    /**
     * Resolve the single primary navigation destination for the widget's [去导航] button:
     * 1. First non-expired transport leg's origin (or first leg's origin when previewing non-today).
     * 2. Fallback: first spot's cleaned place name.
     * 3. Fallback: hotel's cleaned place name.
     */
    fun resolveWidgetPrimaryNavTarget(day: DayTrip, isToday: Boolean, nowMinutes: Int): String? {
        val selectedTransport = selectWidgetTransportLines(day.transport, isToday, nowMinutes, maxCount = 4)
        for (line in selectedTransport) {
            val leg = parseTransportLeg(line)
            if (leg.origin.length >= 2) return leg.origin
        }
        for (spot in day.spots) {
            val firstPart = spot.split(Regex("""\s+[&＆]\s+""")).firstOrNull() ?: continue
            val name = cleanPlaceNameForNav(firstPart)
            if (name.isNotEmpty()) return name
        }
        if (day.hotel.isNotBlank()) {
            val firstHotel = day.hotel.lines().firstOrNull { it.isNotBlank() }
            if (firstHotel != null) {
                val name = cleanPlaceNameForNav(firstHotel)
                if (name.isNotEmpty()) return name
            }
        }
        return null
    }

    fun serializeToMarkdown(trips: List<DayTrip>): String {
        val sb = StringBuilder()
        trips.forEachIndexed { index, day ->
            if (index > 0) sb.append("\n")
            sb.append("## ").append(day.date)
            if (day.city.isNotBlank()) {
                sb.append(" ").append(day.city.trim())
            }
            sb.append("\n")

            val transportLines = day.transport.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (transportLines.size == 1) {
                sb.append("- **交通**: ").append(transportLines.first()).append("\n")
            } else if (transportLines.size > 1) {
                sb.append("- **交通**:\n")
                for (line in transportLines) {
                    sb.append("  - ").append(line).append("\n")
                }
            }

            val hotelLines = day.hotel.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (hotelLines.size == 1) {
                sb.append("- **住宿**: ").append(hotelLines.first()).append("\n")
            } else if (hotelLines.size > 1) {
                sb.append("- **住宿**:\n")
                for (line in hotelLines) {
                    sb.append("  - ").append(line).append("\n")
                }
            }

            val spotLines = day.spots.map { it.trim() }.filter { it.isNotEmpty() }
            if (spotLines.isNotEmpty()) {
                sb.append("- **景点**:\n")
                for (spot in spotLines) {
                    sb.append("  - ").append(spot).append("\n")
                }
            }

            val noteLines = day.note.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (noteLines.size == 1) {
                sb.append("- **备注**: ").append(noteLines.first()).append("\n")
            } else if (noteLines.size > 1) {
                sb.append("- **备注**:\n")
                for (line in noteLines) {
                    sb.append("  - ").append(line).append("\n")
                }
            }
        }
        return sb.toString()
    }

    private fun extractFlightCode(text: String): String {
        for (m in flightCodeRegex.findAll(text)) {
            val raw = m.groupValues[1].replace(" ", "").uppercase()
            val prefix = raw.take(2)
            if (prefix !in nonFlightPrefixes) {
                return raw
            }
        }
        return ""
    }
}
