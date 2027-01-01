package com.mytravel.widget

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object YahooTransitPlatformFetcher {

    sealed class FetchResult {
        data class Found(val platform: String, val matchedSummary: String = "") : FetchResult()
        data class NotFound(val reason: String = "") : FetchResult()
        data class Error(val message: String) : FetchResult()
    }

    private data class CandidateRoute(
        val index: Int,
        val departTimeMinutes: Int?,
        val transportText: String,
        val platform: String
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val exactStationMap = mapOf(
        "东京" to "東京",
        "新宿" to "新宿",
        "涩谷" to "渋谷",
        "池袋" to "池袋",
        "品川" to "品川",
        "上野" to "上野",
        "横滨" to "横浜",
        "新横滨" to "新横浜",
        "宇都宫" to "宇都宮",
        "越后汤泽" to "越後湯沢",
        "大宫" to "大宮",
        "今市" to "今市",
        "下今市" to "下今市",
        "日光" to "日光",
        "东武日光" to "東武日光",
        "鬼怒川温泉" to "鬼怒川温泉",
        "铁道博物馆" to "鉄道博物館",
        "浦和" to "浦和",
        "河口湖" to "河口湖",
        "大船" to "大船",
        "镰仓" to "鎌倉",
        "镰仓高校前" to "鎌倉高校前",
        "江之岛" to "江ノ島",
        "藤泽" to "藤沢",
        "三岛" to "三島",
        "富士" to "富士",
        "富士川" to "富士川",
        "新富士" to "新富士",
        "吉原" to "吉原",
        "岳南江尾" to "岳南江尾",
        "热海" to "熱海",
        "伊东" to "伊東",
        "城崎海岸" to "城ヶ崎海岸",
        "伊豆高原" to "伊豆高原",
        "小田原" to "小田原",
        "箱根汤本" to "箱根湯本",
        "轻井泽" to "軽井沢",
        "长野" to "長野",
        "仙台" to "仙台",
        "金泽" to "金沢",
        "京都" to "京都",
        "大阪" to "大阪",
        "新大阪" to "新大阪",
        "奈良" to "奈良",
        "名古屋" to "名古屋",
        "广岛" to "広島",
        "博多" to "博多",
        "札幌" to "札幌",
        "秋叶原" to "秋葉原",
        "浅草" to "浅草",
        "银座" to "銀座",
        "舞滨" to "舞浜",
        "高崎" to "高崎",
        "水户" to "水戸",
        "千叶" to "千葉",
        "立川" to "立川",
        "八王子" to "八王子",
        "町田" to "町田",
        "羽田机场" to "羽田空港",
        "羽田空港" to "羽田空港",
        "成田机场" to "成田空港",
        "成田空港" to "成田空港",
        "关西机场" to "関西空港"
    )

    private val simplifiedToJapaneseKanji = mapOf(
        '东' to '東',
        '宫' to '宮',
        '泽' to '沢',
        '后' to '後',
        '铁' to '鉄',
        '馆' to '館',
        '镰' to '鎌',
        '仓' to '倉',
        '岛' to '島',
        '热' to '熱',
        '涩' to '渋',
        '滨' to '浜',
        '长' to '長',
        '轻' to '軽',
        '汤' to '湯',
        '广' to '広',
        '关' to '関',
        '叶' to '葉',
        '银' to '銀',
        '户' to '戸',
        '车' to '車',
        '桥' to '橋',
        '线' to '線',
        '园' to '園',
        '树' to '樹',
        '游' to '遊',
        '千' to '千',
        '崎' to '崎',
        '坂' to '坂',
        '冈' to '岡',
        '福' to '福',
        '岛' to '島',
        '静' to '静',
        '爱' to '愛',
        '边' to '辺',
        '樱' to '桜',
        '万' to '万',
        '两' to '両',
        '丰' to '豊',
        '宝' to '宝',
        '实' to '実',
        '学' to '学',
        '乐' to '楽',
        '龙' to '竜',
        '鸟' to '鳥',
        '马' to '馬',
        '飞' to '飛',
        '黑' to '黒',
        '齐' to '斉',
        '龟' to '亀'
    )

    private val trainAliasMap = listOf(
        "yamabiko" to "やまびこ",
        "toki" to "とき",
        "nasuno" to "なすの",
        "kodama" to "こだま",
        "hikari" to "ひかり",
        "nozomi" to "のぞみ",
        "hayabusa" to "はやぶさ",
        "komachi" to "こまち",
        "tsubasa" to "つばさ",
        "kagayaki" to "かがやき",
        "hakutaka" to "はくたか",
        "asama" to "あさま",
        "azusa" to "あずさ",
        "kaiji" to "かいじ",
        "hitachi" to "ひたち",
        "tokiwa" to "ときわ",
        "nex" to "成田エクスプレス",
        "odoriko" to "踊り子",
        "富士回游" to "富士回遊",
        "草津四万" to "草津",
        "大树" to "大樹",
        "日光线" to "日光線",
        "东海道" to "東海道",
        "伊东线" to "伊東線",
        "伊豆急行" to "伊豆急行",
        "鬼怒川" to "鬼怒川"
    )

    private val exitSuffixRegex = Regex("""(?:西口|东口|東口|南口|北口|中央口|八重洲口|丸之内口|丸の内口|巴士站)$""")
    private val leadingOperatorRegex = Regex("""^(?:JR|ＪＲ)\s*""", RegexOption.IGNORE_CASE)
    private val timeHhMmRegex = Regex("""(\d{1,2}):(\d{2})""")
    private val platformBansenRegex = Regex(
        """(?:地下|地上|新幹線)?\s*[0-9０-９A-Za-z]+(?:[・･,、/\-][0-9０-９A-Za-z]+)?\s*番線(?:発)?"""
    )
    private val platformHomeRegex = Regex(
        """[0-9０-９A-Za-z]+(?:[・･,、/\-][0-9０-９A-Za-z]+)?\s*(?:番)?ホーム(?:発)?"""
    )
    private val trainNumberRegex = Regex("""(\d{1,4})""")

    fun mapToJapaneseStationName(rawStation: String): String {
        var s = rawStation.trim()
        if (s.isEmpty()) return ""

        // Remove parenthetical notes if any slipped through
        s = s.replace(Regex("""[（(][^()（）]*[)）]"""), "").trim()
        // Strip exit names like 越后汤泽站西口 -> 越后汤泽站
        s = exitSuffixRegex.replace(s, "").trim()
        // Strip trailing 站 / 駅
        s = s.removeSuffix("站").removeSuffix("駅").trim()

        // Check exact map before stripping JR/东武
        exactStationMap[s]?.let { return it }

        // Strip leading JR prefix (e.g., JR吉原 -> 吉原)
        val withoutJr = leadingOperatorRegex.replace(s, "").trim()
        exactStationMap[withoutJr]?.let { return it }

        // Character-level Simplified Chinese -> Japanese Kanji fallback
        return buildString(withoutJr.length) {
            for (ch in withoutJr) {
                append(simplifiedToJapaneseKanji[ch] ?: ch)
            }
        }
    }

    fun buildYahooTransitUrl(
        date: String,
        departTime: String,
        origin: String,
        destination: String
    ): String? {
        val dateParts = date.trim().split("-")
        if (dateParts.size != 3) return null
        val y = dateParts[0].toIntOrNull() ?: return null
        val m = dateParts[1].toIntOrNull() ?: return null
        val d = dateParts[2].toIntOrNull() ?: return null

        val timeParts = departTime.trim().split(":")
        if (timeParts.size != 2) return null
        val hh = timeParts[0].toIntOrNull() ?: return null
        val mm = timeParts[1].toIntOrNull() ?: return null
        if (hh !in 0..23 || mm !in 0..59) return null

        val fromJp = mapToJapaneseStationName(origin)
        val toJp = mapToJapaneseStationName(destination)
        if (fromJp.isEmpty() || toJp.isEmpty()) return null

        val m1 = (mm / 10).toString()
        val m2 = (mm % 10).toString()

        return "https://transit.yahoo.co.jp/search/result".toHttpUrl()
            .newBuilder()
            .addQueryParameter("from", fromJp)
            .addQueryParameter("to", toJp)
            .addQueryParameter("y", String.format("%04d", y))
            .addQueryParameter("m", String.format("%02d", m))
            .addQueryParameter("d", String.format("%02d", d))
            .addQueryParameter("hh", String.format("%02d", hh))
            .addQueryParameter("m1", m1)
            .addQueryParameter("m2", m2)
            .addQueryParameter("type", "1")
            .addQueryParameter("shin", "1")
            .addQueryParameter("ex", "1")
            .addQueryParameter("hb", "1")
            .addQueryParameter("al", "0")
            .addQueryParameter("lb", "1")
            .addQueryParameter("sr", "1")
            .addQueryParameter("ticket", "ic")
            .addQueryParameter("expkind", "1")
            .addQueryParameter("ws", "3")
            .addQueryParameter("s", "0")
            .build()
            .toString()
    }

    fun fetchPlatform(date: String, leg: TransportLeg): FetchResult {
        if (leg.isFlight) return FetchResult.NotFound("航班不适用站台查询")
        if (leg.departTime.isBlank() || leg.origin.isBlank() || leg.destination.isBlank()) {
            return FetchResult.NotFound("缺少出发时间或起终点")
        }

        val url = buildYahooTransitUrl(date, leg.departTime, leg.origin, leg.destination)
            ?: return FetchResult.NotFound("日期或时间格式无效")

        return try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                )
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ja,zh-CN;q=0.8,en;q=0.6")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return FetchResult.Error("HTTP ${response.code}")
                }
                val html = response.body?.string().orEmpty()
                if (html.isBlank()) {
                    return FetchResult.NotFound("空页面响应")
                }
                parsePlatformFromHtml(html, url, leg)
            }
        } catch (e: Exception) {
            FetchResult.Error(e.localizedMessage ?: "网络请求失败")
        }
    }

    internal fun parsePlatformFromHtml(
        html: String,
        baseUrl: String,
        leg: TransportLeg
    ): FetchResult {
        val doc = Jsoup.parse(html, baseUrl)
        val candidates = extractCandidatesFromDom(doc)

        if (candidates.isNotEmpty()) {
            val targetMinutes = parseTimeToMinutes(leg.departTime)
            val best = selectBestCandidate(candidates, targetMinutes, leg.serviceName)
            if (best != null && best.platform.isNotEmpty()) {
                return FetchResult.Found(
                    platform = best.platform,
                    matchedSummary = best.transportText
                )
            }
        }

        // Fallback: check Next.js __NEXT_DATA__ JSON or raw platform text in first route section
        val fallbackPlatform = extractFallbackPlatform(doc, html)
        if (fallbackPlatform.isNotEmpty()) {
            return FetchResult.Found(platform = fallbackPlatform)
        }

        return FetchResult.NotFound("未查到站台")
    }

    private fun extractCandidatesFromDom(doc: Document): List<CandidateRoute> {
        val routes: List<Element> = doc.select("div[id^=route]").toList().filter {
            it.id().matches(Regex("""^route\d+$"""))
        }.ifEmpty {
            doc.select("div.routeDetail").toList()
        }
        if (routes.isEmpty()) return emptyList()

        val candidates = mutableListOf<CandidateRoute>()
        routes.forEachIndexed { idx, routeEl ->
            val firstStation = routeEl.selectFirst(".routeDetail .station") ?: routeEl.selectFirst(".station")
            val departMinutes = extractDepartureMinutes(routeEl, firstStation)
            val firstTransport = routeEl.selectFirst(".routeDetail .transport")?.text()?.trim()
                ?: routeEl.selectFirst(".transport")?.text()?.trim()
                ?: routeEl.selectFirst(".access")?.text()?.trim()
                ?: ""
            val platform = extractDeparturePlatformFromRoute(routeEl)
                .ifEmpty { extractDeparturePlatformFromStation(firstStation) }

            candidates.add(
                CandidateRoute(
                    index = idx,
                    departTimeMinutes = departMinutes,
                    transportText = firstTransport,
                    platform = platform
                )
            )
        }
        return candidates
    }

    private fun extractDepartureMinutes(routeEl: Element, firstStation: Element?): Int? {
        val stationTimeText = firstStation?.selectFirst(".time")?.text().orEmpty()
        findFirstTimeMinutes(stationTimeText)?.let { return it }

        val summaryTimeText = routeEl.selectFirst(".routeSummary .time")?.text().orEmpty()
        return findFirstTimeMinutes(summaryTimeText)
    }

    private fun extractDeparturePlatformFromStation(stationEl: Element?): String {
        if (stationEl == null) return ""
        // Yahoo! Transit typically renders departure platform in .platform or li.platform / p.platform
        val platformEls = stationEl.select(".platform, [class*=platform], [class*=Platform]")
        for (el in platformEls) {
            val found = extractPlatformToken(el.text(), preferDeparture = true)
            if (found.isNotEmpty()) return found
        }
        return extractPlatformToken(stationEl.text(), preferDeparture = true)
    }

    private fun extractDeparturePlatformFromRoute(routeEl: Element): String {
        // Yahoo! Transit renders the first leg's platform in <li class="platform">[発] 22番線 → [着] 12番線</li>
        val firstPlatformEl = routeEl.selectFirst(".routeDetail li.platform, .routeDetail .platform, .platform")
        if (firstPlatformEl != null) {
            return extractPlatformToken(firstPlatformEl.text(), preferDeparture = true)
        }
        return ""
    }

    private fun extractFallbackPlatform(doc: Document, rawHtml: String): String {
        val nextData = doc.selectFirst("script#__NEXT_DATA__")?.data().orEmpty()
        if (nextData.isNotEmpty()) {
            // Look for departure platform keys in JSON
            val jsonPlatformRegex = Regex(
                """"(?:departurePlatform|platform|departPlatform|home)"\s*:\s*"([^"]{1,24})""""
            )
            for (m in jsonPlatformRegex.findAll(nextData)) {
                val token = extractPlatformToken(m.groupValues[1], preferDeparture = true)
                if (token.isNotEmpty()) return token
            }
        }
        // Last resort: look for explicit "XX番線発" in the first route block of HTML
        val routeStartIdx = rawHtml.indexOf("route01").takeIf { it >= 0 } ?: 0
        val snippet = rawHtml.substring(routeStartIdx, minOf(rawHtml.length, routeStartIdx + 12000))
        val explicitDepartRegex = Regex(
            """(?:地下|地上|新幹線)?\s*[0-9０-９A-Za-z]+(?:[・･,、/\-][0-9０-９A-Za-z]+)?\s*番線発"""
        )
        val match = explicitDepartRegex.find(snippet)
        if (match != null) {
            return normalizePlatformLabel(match.value)
        }
        return ""
    }

    private fun selectBestCandidate(
        candidates: List<CandidateRoute>,
        targetMinutes: Int?,
        serviceName: String
    ): CandidateRoute? {
        val normalizedService = normalizeServiceForMatch(serviceName)
        val targetTrainNumber = trainNumberRegex.find(serviceName)?.groupValues?.get(1) ?: ""

        var best: CandidateRoute? = null
        var bestScore = Int.MIN_VALUE

        for (c in candidates) {
            var score = 0

            if (targetMinutes != null && c.departTimeMinutes != null) {
                val diff = abs(c.departTimeMinutes - targetMinutes)
                score += when {
                    diff == 0 -> 100
                    diff <= 3 -> 75
                    diff <= 10 -> 45
                    diff <= 30 -> 20
                    else -> -diff
                }
            }

            if (c.transportText.isNotEmpty()) {
                val transportLower = c.transportText.lowercase()
                if (normalizedService.isNotEmpty() && transportLower.contains(normalizedService)) {
                    score += 65
                }
                if (targetTrainNumber.isNotEmpty()) {
                    val hasExactNum = c.transportText.contains("${targetTrainNumber}号") ||
                        Regex("""(?<!\d)$targetTrainNumber(?!\d)""").containsMatchIn(c.transportText)
                    if (hasExactNum) score += 80
                }
            }

            if (c.platform.isNotEmpty()) {
                score += 20
            }

            // Slight preference for earlier routes in Yahoo's ranking on ties
            score -= c.index

            if (score > bestScore) {
                bestScore = score
                best = c
            }
        }
        return best
    }

    private fun normalizeServiceForMatch(serviceName: String): String {
        val s = serviceName.trim().lowercase()
        if (s.isEmpty()) return ""
        for ((alias, jp) in trainAliasMap) {
            if (s.contains(alias)) return jp.lowercase()
        }
        // Strip train numbers and generic suffixes
        val stripped = s
            .replace(Regex("""\d+号?"""), "")
            .replace("jr", "")
            .replace("特急", "")
            .replace("新干线", "")
            .replace("号", "")
            .trim()
        return buildString(stripped.length) {
            for (ch in stripped) {
                append(simplifiedToJapaneseKanji[ch] ?: ch)
            }
        }
    }

    private fun extractPlatformToken(text: String, preferDeparture: Boolean): String {
        if (text.isBlank()) return ""

        // Handle Yahoo! Transit format: "[発] 22番線 → [着] 12番線" or "[発] 情報なし → [着] 4番線"
        val targetText = if (preferDeparture && (text.contains("[発]") || text.contains("→"))) {
            val beforeArrow = text.substringBefore("→").substringBefore("[着]")
            if (beforeArrow.contains("情報なし")) return ""
            beforeArrow
        } else {
            text
        }

        val matches = platformBansenRegex.findAll(targetText).map { it.value.trim() }.toList()
        if (matches.isNotEmpty()) {
            if (preferDeparture) {
                matches.firstOrNull { it.contains("発") }?.let { return normalizePlatformLabel(it) }
            }
            // Avoid picking an arrival-only token like "22番線着"
            for (m in matches) {
                val idx = targetText.indexOf(m)
                val afterChar = targetText.getOrNull(idx + m.length)
                if (afterChar != '着') {
                    return normalizePlatformLabel(m)
                }
            }
        }
        val homeMatch = platformHomeRegex.find(targetText)
        if (homeMatch != null) {
            return normalizePlatformLabel(homeMatch.value)
        }
        return ""
    }

    private fun normalizePlatformLabel(raw: String): String {
        val halfWidth = buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    in '０'..'９' -> append(('0'.code + (ch.code - '０'.code)).toChar())
                    in 'Ａ'..'Ｚ' -> append(('A'.code + (ch.code - 'Ａ'.code)).toChar())
                    in 'ａ'..'ｚ' -> append(('a'.code + (ch.code - 'ａ'.code)).toChar())
                    else -> append(ch)
                }
            }
        }
        return halfWidth
            .replace(Regex("""\s+"""), "")
            .removeSuffix("発")
            .trim()
    }

    private fun parseTimeToMinutes(hhMm: String): Int? {
        val parts = hhMm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return if (h in 0..23 && m in 0..59) h * 60 + m else null
    }

    private fun findFirstTimeMinutes(text: String): Int? {
        val m = timeHhMmRegex.find(text) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        return if (h in 0..23 && min in 0..59) h * 60 + min else null
    }
}
