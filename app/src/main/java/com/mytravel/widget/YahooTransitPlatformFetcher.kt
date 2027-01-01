package com.mytravel.widget

import android.util.Log
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object YahooTransitPlatformFetcher {

    private const val TAG = "YahooPlatformFetcher"

    sealed class FetchResult {
        data class Found(val platform: String, val matchedSummary: String = "") : FetchResult()
        data class NotFound(val reason: String = "") : FetchResult()
        data class Error(val message: String) : FetchResult()
    }

    private enum class MatchTier(val rank: Int, val label: String) {
        FULL_4_STEP(4, "4步全匹配"),
        SERVICE_AND_NUMBER(3, "匹配车次+数字"),
        DEPART_AND_ARRIVE(2, "匹配出发+到达时间"),
        DEPART_ONLY(1, "仅匹配出发时间"),
        OTHER(0, "基础候选")
    }

    private data class CandidateRoute(
        val index: Int,
        val routeId: String,
        val originText: String,
        val destinationText: String,
        val departTimeMinutes: Int?,
        val departTimeText: String,
        val arriveTimeMinutes: Int?,
        val arriveTimeText: String,
        val transportText: String,
        val platform: String
    )

    private data class ScoredCandidate(
        val candidate: CandidateRoute,
        val tier: MatchTier,
        val totalScore: Int,
        val departScore: Int,
        val arriveScore: Int,
        val timeComboScore: Int,
        val serviceScore: Int,
        val departExact: Boolean,
        val arriveExact: Boolean,
        val keywordMatched: Boolean,
        val numberMatched: Boolean
    )

    private val memoryCookieJar = object : CookieJar {
        private val store = mutableMapOf<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            synchronized(store) {
                val list = store.getOrPut(url.host) { mutableListOf() }
                for (c in cookies) {
                    list.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
                    list.add(c)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            synchronized(store) {
                val list = store[url.host] ?: return emptyList()
                list.removeAll { it.expiresAt < now }
                return list.toList()
            }
        }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(memoryCookieJar)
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
        "武藏小杉" to "武蔵小杉",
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
        '龟' to '亀',
        '藏' to '蔵'
    )

    private val trainAliasMap = listOf(
        // 成田特快 / NEX
        "成田エクスプレス" to "成田エクスプレス",
        "成田特快" to "成田エクスプレス",
        "n'ex" to "成田エクスプレス",
        "nex" to "成田エクスプレス",
        // 希望号 / Nozomi
        "のぞみ" to "のぞみ",
        "希望号" to "のぞみ",
        "希望" to "のぞみ",
        "nozomi" to "のぞみ",
        // 回音号 / Yamabiko
        "やまびこ" to "やまびこ",
        "回音号" to "やまびこ",
        "回音" to "やまびこ",
        "山彦号" to "やまびこ",
        "山彦" to "やまびこ",
        "yamabiko" to "やまびこ",
        // 朱鹭号 / Toki
        "とき" to "とき",
        "朱鹭号" to "とき",
        "朱鹭" to "とき",
        "toki" to "とき",
        // 白鹰号 / Hakutaka
        "はくたか" to "はくたか",
        "白鹰号" to "はくたか",
        "白鹰" to "はくたか",
        "hakutaka" to "はくたか",
        // 舞女号 / Odoriko
        "踊り子" to "踊り子",
        "舞女号" to "踊り子",
        "舞女" to "踊り子",
        "odoriko" to "踊り子",
        // 那须野 / Nasuno
        "なすの" to "なすの",
        "那须野号" to "なすの",
        "那须野" to "なすの",
        "nasuno" to "なすの",
        // 其他常见新干线与特急
        "こだま" to "こだま",
        "回声号" to "こだま",
        "kodama" to "こだま",
        "ひかり" to "ひかり",
        "光号" to "ひかり",
        "hikari" to "ひかり",
        "はやぶさ" to "はやぶさ",
        "隼号" to "はやぶさ",
        "hayabusa" to "はやぶさ",
        "こまち" to "こまち",
        "小町号" to "こまち",
        "komachi" to "こまち",
        "つばさ" to "つばさ",
        "翼号" to "つばさ",
        "tsubasa" to "つばさ",
        "かがやき" to "かがやき",
        "光辉号" to "かがやき",
        "kagayaki" to "かがやき",
        "あさま" to "あさま",
        "浅间号" to "あさま",
        "asama" to "あさま",
        "あずさ" to "あずさ",
        "梓号" to "あずさ",
        "azusa" to "あずさ",
        "かいじ" to "かいじ",
        "甲斐路" to "かいじ",
        "kaiji" to "かいじ",
        "ひたち" to "ひたち",
        "常陆" to "ひたち",
        "hitachi" to "ひたち",
        "ときわ" to "ときわ",
        "常盘" to "ときわ",
        "tokiwa" to "ときわ",
        "富士回游" to "富士回遊",
        "富士回遊" to "富士回遊",
        "草津四万" to "草津",
        "大树" to "大樹",
        "日光线" to "日光線",
        "东海道" to "東海道",
        "伊东线" to "伊東線",
        "伊豆急行" to "伊豆急行",
        "鬼怒川" to "鬼怒川",
        "きぬがわ" to "きぬがわ",
        "kinugawa" to "きぬがわ",
        "スカイライナー" to "スカイライナー",
        "skyliner" to "スカイライナー",
        "ラピート" to "ラピート",
        "rapit" to "ラピート",
        "rapi:t" to "ラピート",
        "はるか" to "はるか",
        "haruka" to "はるか",
        "スペーシアx" to "スペーシアx",
        "spacia x" to "スペーシアx",
        "スペーシア" to "スペーシア",
        "spacia" to "スペーシア",
        "スーパーはこね" to "スーパーはこね",
        "はこね" to "はこね",
        "hakone" to "はこね",
        "ひのとり" to "ひのとり",
        "hinotori" to "ひのとり",
        "しまかぜ" to "しまかぜ",
        "shimakaze" to "しまかぜ",
        "サンダーバード" to "サンダーバード",
        "thunderbird" to "サンダーバード",
        "くろしお" to "くろしお",
        "kuroshio" to "くろしお",
        "しなの" to "しなの",
        "shinano" to "しなの",
        "ひだ" to "ひだ",
        "hida" to "ひだ",
        "ソニック" to "ソニック",
        "sonic" to "ソニック",
        "ゆふいんの森" to "ゆふいんの森",
        "かもめ" to "かもめ",
        "kamome" to "かもめ",
        "ミュースカイ" to "ミュースカイ",
        "ちちぶ" to "ちちぶ",
        "laview" to "ちちぶ",
        "北斗" to "北斗",
        "hokuto" to "北斗"
    )

    // Known named Shinkansen / Limited Express keywords that MUST NOT silently fall back to commuter lines
    private val strictExpressKeywords = setOf(
        "成田エクスプレス",
        "のぞみ",
        "ひかり",
        "こだま",
        "やまびこ",
        "とき",
        "はくたか",
        "踊り子",
        "なすの",
        "はやぶさ",
        "こまち",
        "つばさ",
        "かがやき",
        "あさま",
        "あずさ",
        "かいじ",
        "ひたち",
        "ときわ",
        "富士回遊",
        "草津",
        "大樹"
    )

    // For short urban hops (e.g. 品川→東京 on ときわ85号), Yahoo Transit omits paid limited express trains.
    // Querying the same origin + departure time toward the express's trunk destination surfaces the exact train & [発] platform.
    private val shortHopExpressFallbackDestinations = mapOf(
        "ときわ" to listOf("水戸"),
        "ひたち" to listOf("水戸"),
        "踊り子" to listOf("熱海"),
        "あずさ" to listOf("甲府"),
        "かいじ" to listOf("甲府"),
        "富士回遊" to listOf("河口湖"),
        "成田エクスプレス" to listOf("成田空港", "横浜")
    )

    private val exitSuffixRegex = Regex("""(?:西口|东口|東口|南口|北口|中央口|八重洲口|丸之内口|丸の内口|巴士站)$""")
    private val leadingOperatorRegex = Regex("""^(?:JR|ＪＲ)\s*""", RegexOption.IGNORE_CASE)
    private val timeHhMmRegex = Regex("""(\d{1,2}):(\d{2})""")
    private val arriveTimeTaggedRegex = Regex("""(\d{1,2}):(\d{2})\s*着""")
    private val timeRangeStripRegex = Regex("""\d{1,2}[:：.]\d{2}(?:\s*[-–—~～]\s*\d{1,2}[:：.]\d{2})?""")
    private val routeConnectorStripRegex = Regex("""(→|->|飞往|开往|发往|前往|至|到).*$""")
    private val platformBansenRegex = Regex(
        """(?:(?:地下|地上|新幹線|総武)?\s*[0-9０-９A-Za-z]+(?:[・･,、/\-][0-9０-９A-Za-z]+)?|特急)\s*番線(?:発)?"""
    )
    private val platformHomeRegex = Regex(
        """[0-9０-９A-Za-z]+(?:[・･,、/\-][0-9０-９A-Za-z]+)?\s*(?:番)?ホーム(?:発)?"""
    )
    private val trainNumberRegex = Regex("""\d+""")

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
            .addQueryParameter("y", String.format(Locale.US, "%04d", y))
            .addQueryParameter("m", String.format(Locale.US, "%02d", m))
            .addQueryParameter("d", String.format(Locale.US, "%02d", d))
            .addQueryParameter("hh", String.format(Locale.US, "%02d", hh))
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

        logDebug("[Step1 请求URL] date=$date | $url")

        val primaryResult = fetchUrlAndParse(url, leg, isSecondaryFallback = false)
        if (primaryResult is FetchResult.Found || primaryResult is FetchResult.Error) {
            return primaryResult
        }

        // Secondary fallback for short-hop limited express trains (e.g. ときわ85号 品川→東京):
        // Yahoo Transit omits paid limited express on 1-stop urban hops, so retry toward the express's trunk destination.
        val serviceSearchText = buildServiceSearchText(leg)
        val targetKeyword = normalizeServiceForMatch(serviceSearchText)
        val fallbackDests = shortHopExpressFallbackDestinations[targetKeyword].orEmpty()
        if (fallbackDests.isNotEmpty()) {
            val fromJp = mapToJapaneseStationName(leg.origin)
            val toJp = mapToJapaneseStationName(leg.destination)
            for (fallbackDest in fallbackDests) {
                if (fallbackDest == fromJp || fallbackDest == toJp) continue
                val fallbackUrl = buildYahooTransitUrl(date, leg.departTime, fromJp, fallbackDest) ?: continue
                logDebug("[短途特急兜底查询] 车次=$targetKeyword | $fromJp→$fallbackDest | $fallbackUrl")
                val fallbackLeg = leg.copy(destination = fallbackDest, arriveTime = "")
                val fallbackRes = fetchUrlAndParse(fallbackUrl, fallbackLeg, isSecondaryFallback = true)
                if (fallbackRes is FetchResult.Found) {
                    return fallbackRes
                }
            }
        }

        return primaryResult
    }

    private fun fetchUrlAndParse(
        url: String,
        leg: TransportLeg,
        isSecondaryFallback: Boolean
    ): FetchResult {
        return try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                )
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ja,zh-CN;q=0.8,en;q=0.6")
                .header("Referer", "https://transit.yahoo.co.jp/")
                .header("Upgrade-Insecure-Requests", "1")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logDebug("[请求失败] HTTP ${response.code}")
                    return FetchResult.Error("HTTP ${response.code}")
                }
                val finalUrl = response.request.url.toString()
                val finalPath = response.request.url.encodedPath
                val html = response.body?.string().orEmpty()
                if (html.isBlank()) {
                    logDebug("[请求失败] 空页面响应")
                    return FetchResult.NotFound("空页面响应")
                }
                parsePlatformFromHtml(html, finalUrl, leg, isSecondaryFallback, finalPath)
            }
        } catch (e: Exception) {
            logDebug("[请求异常] ${e.localizedMessage ?: "网络请求失败"}")
            FetchResult.Error(e.localizedMessage ?: "网络请求失败")
        }
    }

    internal fun parsePlatformFromHtml(
        html: String,
        baseUrl: String,
        leg: TransportLeg,
        isSecondaryFallback: Boolean = false,
        finalPath: String = ""
    ): FetchResult {
        val doc = Jsoup.parse(html, baseUrl)
        val fromJp = mapToJapaneseStationName(leg.origin)
        val toJp = mapToJapaneseStationName(leg.destination)
        val candidates = extractCandidatesFromDom(doc)

        val targetDepartMin = parseTimeToMinutes(leg.departTime)
        val targetArriveMin = parseTimeToMinutes(leg.arriveTime)
        val serviceSearchText = buildServiceSearchText(leg)
        val targetKeyword = normalizeServiceForMatch(serviceSearchText)
        val targetTrainNumber = extractTrainNumber(serviceSearchText)
        val requiresStrictTrainMatch = targetKeyword in strictExpressKeywords || targetTrainNumber.isNotEmpty()

        logDebug(
            "[四步漏斗开始${if (isSecondaryFallback) "-兜底" else ""}] 起终=${leg.origin}($fromJp)→${leg.destination}($toJp) | " +
                "目标发车=${leg.departTime.ifBlank { "无" }} | 目标到达=${leg.arriveTime.ifBlank { "未填写" }} | " +
                "车次源=[$serviceSearchText] | 关键词=[${targetKeyword.ifEmpty { "无" }}] | " +
                "数字=[${targetTrainNumber.ifEmpty { "无" }}] | 严格特急校验=$requiresStrictTrainMatch | 候选路线数=${candidates.size}"
        )

        if (candidates.isNotEmpty()) {
            val scoredList = candidates.map { candidate ->
                scoreCandidate(
                    candidate = candidate,
                    targetDepartMin = targetDepartMin,
                    targetArriveMin = targetArriveMin,
                    targetKeyword = targetKeyword,
                    targetTrainNumber = targetTrainNumber
                )
            }

            for (sc in scoredList) {
                val c = sc.candidate
                val routeOrigin = c.originText.ifEmpty { fromJp }
                val routeDest = c.destinationText.ifEmpty { toJp }
                logDebug(
                    "[候选 #${c.routeId}] 级别=${sc.tier.label} | 总分=${sc.totalScore} " +
                        "(发车=${sc.departScore}, 到达=${sc.arriveScore}, 时间联动=${sc.timeComboScore}, 车次=${sc.serviceScore}) | " +
                        "起终=$routeOrigin→$routeDest | " +
                        "发车=${c.departTimeText.ifEmpty { "?" }}(精确命中=${sc.departExact}) | " +
                        "到达=${c.arriveTimeText.ifEmpty { "?" }}(精确命中=${sc.arriveExact}) | " +
                        "车次=[${c.transportText}] | 命中关键词=${sc.keywordMatched} | 命中数字=${sc.numberMatched} | " +
                        "提取[発]站台=${c.platform.ifEmpty { "无" }}"
                )
            }

            val eligibleList = if (isSecondaryFallback) {
                // Secondary fallback must strictly match exact departure time + express keyword (+ train number if specified)
                scoredList.filter { sc ->
                    sc.departExact && sc.keywordMatched && (targetTrainNumber.isEmpty() || sc.numberMatched)
                }
            } else if (requiresStrictTrainMatch) {
                // Named Shinkansen/Limited Express or numbered train: NEVER fall back to an unrelated commuter train
                scoredList.filter { sc ->
                    when {
                        targetKeyword.isNotEmpty() && targetTrainNumber.isNotEmpty() ->
                            (sc.keywordMatched && sc.numberMatched) || (sc.keywordMatched && sc.departExact)
                        targetKeyword.isNotEmpty() ->
                            sc.keywordMatched
                        else ->
                            sc.numberMatched
                    }
                }
            } else {
                scoredList
            }

            if (eligibleList.isEmpty()) {
                logDebug("[未命中目标车次] 候选路线中无匹配「$serviceSearchText」的班次，拒绝误抓普通在来线")
                return FetchResult.NotFound("未查到目标车次")
            }

            val bestScored = selectBestScoredCandidate(eligibleList)
            if (bestScored != null) {
                val best = bestScored.candidate
                logDebug(
                    "[最终锁定] #${best.routeId} | 级别=${bestScored.tier.label} | 总分=${bestScored.totalScore} | " +
                        "发车=${best.departTimeText} 到达=${best.arriveTimeText} | " +
                        "车次=[${best.transportText}] | 最终[発]站台=${best.platform.ifEmpty { "无(情報なし)" }}"
                )
                return if (best.platform.isNotEmpty()) {
                    FetchResult.Found(
                        platform = best.platform,
                        matchedSummary = best.transportText
                    )
                } else {
                    FetchResult.NotFound("目标路线暂无发车站台信息")
                }
            }
        }

        // Fallback only when DOM route blocks were not found at all and not strict express
        if (!requiresStrictTrainMatch && !isSecondaryFallback) {
            val fallbackPlatform = extractFallbackPlatform(doc, html)
            if (fallbackPlatform.isNotEmpty()) {
                logDebug("[兜底提取] DOM未解析到候选路线，兜底提取[発]站台=$fallbackPlatform")
                return FetchResult.Found(platform = fallbackPlatform)
            }
        }

        val pageTitle = doc.title().trim().take(20)
        logDebug("[未查到站台] 起终=$fromJp→$toJp 发车=${leg.departTime} | path=$finalPath | len=${html.length} | title=$pageTitle")
        val reason = if (finalPath == "/" || finalPath.isEmpty()) {
            "请核对起终点站名"
        } else {
            "未查到站台"
        }
        return FetchResult.NotFound(reason)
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
            val routeId = routeEl.id().ifEmpty { String.format(Locale.US, "route%02d", idx + 1) }
            val stations = routeEl.select(".routeDetail .station").ifEmpty { routeEl.select(".station") }
            val firstStation = stations.firstOrNull()
            val lastStation = if (stations.size >= 2) stations.lastOrNull() else null

            val originText = extractStationTitle(firstStation)
            val destinationText = extractStationTitle(lastStation)

            val departMinutes = extractDepartureMinutes(routeEl, firstStation)
            val arriveMinutes = extractArrivalMinutes(routeEl, lastStation)
            val departText = departMinutes?.let { formatMinutes(it) } ?: ""
            val arriveText = arriveMinutes?.let { formatMinutes(it) } ?: ""

            val transports = routeEl.select(".routeDetail .transport")
                .ifEmpty { routeEl.select(".transport") }
                .map { it.text().trim() }
                .filter { it.isNotEmpty() }
            val firstTransport = transports.firstOrNull { !it.startsWith("徒歩") }
                ?: transports.firstOrNull()
                ?: routeEl.selectFirst(".access")?.text()?.trim()
                ?: ""

            val platform = extractDeparturePlatformFromRoute(routeEl)
                .ifEmpty { extractDeparturePlatformFromStation(firstStation) }

            candidates.add(
                CandidateRoute(
                    index = idx,
                    routeId = routeId,
                    originText = originText,
                    destinationText = destinationText,
                    departTimeMinutes = departMinutes,
                    departTimeText = departText,
                    arriveTimeMinutes = arriveMinutes,
                    arriveTimeText = arriveText,
                    transportText = firstTransport,
                    platform = platform
                )
            )
        }
        return candidates
    }

    private fun extractStationTitle(stationEl: Element?): String {
        if (stationEl == null) return ""
        return stationEl.selectFirst("dl dt a, dl dt, dt, .stationName")?.text()?.trim().orEmpty()
    }

    private fun extractDepartureMinutes(routeEl: Element, firstStation: Element?): Int? {
        val stationTimeText = firstStation?.selectFirst(".time")?.text().orEmpty()
        findFirstTimeMinutes(stationTimeText)?.let { return it }

        val summaryTimeText = routeEl.selectFirst(".routeSummary .time")?.text().orEmpty()
        return findFirstTimeMinutes(summaryTimeText)
    }

    private fun extractArrivalMinutes(routeEl: Element, lastStation: Element?): Int? {
        val lastStationTimeText = lastStation?.selectFirst(".time")?.text().orEmpty()
        findLastTimeMinutes(lastStationTimeText)?.let { return it }

        val summaryTimeText = routeEl.selectFirst(".routeSummary .time")?.text().orEmpty()
        if (summaryTimeText.isNotEmpty()) {
            val taggedMatch = arriveTimeTaggedRegex.find(summaryTimeText)
            if (taggedMatch != null) {
                parseHourMin(taggedMatch.groupValues[1], taggedMatch.groupValues[2])?.let { return it }
            }
            val allTimes = timeHhMmRegex.findAll(summaryTimeText).toList()
            if (allTimes.size >= 2) {
                val second = allTimes[1]
                parseHourMin(second.groupValues[1], second.groupValues[2])?.let { return it }
            }
        }
        return null
    }

    private fun extractDeparturePlatformFromStation(stationEl: Element?): String {
        if (stationEl == null) return ""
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
            val jsonPlatformRegex = Regex(
                """"(?:departurePlatform|platform|departPlatform|home)"\s*:\s*"([^"]{1,24})""""
            )
            for (m in jsonPlatformRegex.findAll(nextData)) {
                val token = extractPlatformToken(m.groupValues[1], preferDeparture = true)
                if (token.isNotEmpty()) return token
            }
        }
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

    private fun scoreCandidate(
        candidate: CandidateRoute,
        targetDepartMin: Int?,
        targetArriveMin: Int?,
        targetKeyword: String,
        targetTrainNumber: String
    ): ScoredCandidate {
        // Step 2: 精确出发时间
        val departExact = targetDepartMin != null &&
            candidate.departTimeMinutes != null &&
            candidate.departTimeMinutes == targetDepartMin

        val departScore = if (targetDepartMin != null && candidate.departTimeMinutes != null) {
            val diff = abs(candidate.departTimeMinutes - targetDepartMin)
            when {
                diff == 0 -> 300
                diff <= 2 -> 80
                diff <= 5 -> 40
                diff <= 15 -> 10
                else -> -minOf(diff, 120)
            }
        } else {
            0
        }

        // Step 3: 精确到达时间
        val arriveExact = targetArriveMin != null &&
            candidate.arriveTimeMinutes != null &&
            candidate.arriveTimeMinutes == targetArriveMin

        val arriveScore = if (targetArriveMin != null && candidate.arriveTimeMinutes != null) {
            val diff = abs(candidate.arriveTimeMinutes - targetArriveMin)
            when {
                diff == 0 -> 250
                diff <= 2 -> 60
                diff <= 5 -> 25
                else -> -minOf(diff, 60)
            }
        } else {
            0
        }

        // 出发时间 + 到达时间 同时精确一致的联动权重
        val timeComboScore = if (departExact && arriveExact) 200 else 0

        // Step 4: 车次关键词 + 车次数字 (full-width & half-width normalized)
        val transportText = candidate.transportText
        val transportNorm = normalizeForMatch(transportText)
        val keywordNorm = normalizeForMatch(targetKeyword)
        val keywordMatched = keywordNorm.isNotEmpty() && transportNorm.contains(keywordNorm)
        val numberMatched = targetTrainNumber.isNotEmpty() && (
            transportNorm.contains("${targetTrainNumber}号") ||
                Regex("""(?<!\d)$targetTrainNumber(?!\d)""").containsMatchIn(transportNorm)
            )
        val serviceAndNumberMatched = keywordMatched && numberMatched

        val serviceScore = when {
            serviceAndNumberMatched -> 1200
            keywordMatched && targetTrainNumber.isEmpty() -> 320
            keywordMatched -> 140
            numberMatched -> 160
            else -> 0
        }

        val timeFullMatched = departExact && (targetArriveMin == null || arriveExact)
        val full4StepMatched = timeFullMatched && (
            serviceAndNumberMatched ||
                (targetTrainNumber.isEmpty() && targetKeyword.isNotEmpty() && keywordMatched)
            )

        val tier = when {
            full4StepMatched -> MatchTier.FULL_4_STEP
            serviceAndNumberMatched -> MatchTier.SERVICE_AND_NUMBER
            departExact && arriveExact -> MatchTier.DEPART_AND_ARRIVE
            departExact -> MatchTier.DEPART_ONLY
            else -> MatchTier.OTHER
        }

        val fullBonus = if (full4StepMatched) 500 else 0
        val totalScore = departScore + arriveScore + timeComboScore + serviceScore + fullBonus - candidate.index

        return ScoredCandidate(
            candidate = candidate,
            tier = tier,
            totalScore = totalScore,
            departScore = departScore,
            arriveScore = arriveScore,
            timeComboScore = timeComboScore,
            serviceScore = serviceScore,
            departExact = departExact,
            arriveExact = arriveExact,
            keywordMatched = keywordMatched,
            numberMatched = numberMatched
        )
    }

    private fun selectBestScoredCandidate(scoredList: List<ScoredCandidate>): ScoredCandidate? {
        // Priority: 4步全匹配 > 匹配车次+数字 > 匹配出发+到达时间 > 仅匹配出发时间 > 其他
        // Within the same tier, pick highest totalScore, then prefer non-empty platform, then earlier route index
        return scoredList.maxWithOrNull(
            compareBy<ScoredCandidate> { it.tier.rank }
                .thenBy { it.totalScore }
                .thenBy { if (it.candidate.platform.isNotEmpty()) 1 else 0 }
                .thenBy { -it.candidate.index }
        )
    }

    /**
     * Combine leg.serviceName and the non-time/non-station prefix of leg.rawLine
     * so cases like "NEX 48 20:23-20:40 东京→新宿" preserve both "NEX" and "48".
     */
    private fun buildServiceSearchText(leg: TransportLeg): String {
        val svc = leg.serviceName.trim()
        if (svc.isNotEmpty() && trainNumberRegex.containsMatchIn(svc)) {
            return svc
        }
        val raw = leg.rawLine.trim()
        if (raw.isEmpty()) return svc

        var prefix = routeConnectorStripRegex.replace(raw, "").trim()
        prefix = timeRangeStripRegex.replace(prefix, " ").trim()
        if (leg.origin.isNotBlank()) {
            prefix = prefix.replace(leg.origin, " ").trim()
        }
        return if (prefix.isNotEmpty()) {
            if (svc.isNotEmpty() && !prefix.contains(svc, ignoreCase = true)) "$svc $prefix" else prefix
        } else {
            svc
        }
    }

    private fun extractTrainNumber(serviceSearchText: String): String {
        val cleaned = timeRangeStripRegex.replace(serviceSearchText, " ")
        return trainNumberRegex.find(cleaned)?.value.orEmpty()
    }

    private val sortedTrainAliases: List<Pair<String, String>> by lazy {
        trainAliasMap
            .map { (alias, jp) -> normalizeForMatch(alias) to normalizeForMatch(jp) }
            .sortedByDescending { it.first.length }
    }

    private fun normalizeServiceForMatch(serviceName: String): String {
        val s = normalizeForMatch(serviceName)
        if (s.isEmpty()) return ""
        for ((alias, jp) in sortedTrainAliases) {
            if (s.contains(alias)) return jp
        }
        // Strip train numbers and generic suffixes
        val stripped = s
            .replace(Regex("""\d+号?"""), "")
            .replace("jr", "")
            .replace("特急", "")
            .replace("新干线", "")
            .replace("新幹線", "")
            .replace("号", "")
            .trim()
        return buildString(stripped.length) {
            for (ch in stripped) {
                append(simplifiedToJapaneseKanji[ch] ?: ch)
            }
        }
    }

    private fun normalizeForMatch(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '０'..'９' -> sb.append(('0'.code + (ch.code - '０'.code)).toChar())
                in 'Ａ'..'Ｚ' -> sb.append(('a'.code + (ch.code - 'Ａ'.code)).toChar())
                in 'ａ'..'ｚ' -> sb.append(('a'.code + (ch.code - 'ａ'.code)).toChar())
                '　' -> sb.append(' ')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun extractPlatformToken(text: String, preferDeparture: Boolean): String {
        if (text.isBlank()) return ""

        // Strictly extract only the departure [発] platform and ignore [着]
        val targetText = if (preferDeparture) {
            when {
                text.contains("[発]") -> {
                    val afterDepart = text.substringAfter("[発]")
                    val departPart = afterDepart.substringBefore("→").substringBefore("[着]")
                    if (departPart.contains("情報なし")) return ""
                    departPart
                }
                text.contains("→") -> {
                    val beforeArrow = text.substringBefore("→").substringBefore("[着]")
                    if (beforeArrow.contains("情報なし")) return ""
                    beforeArrow
                }
                text.contains("[着]") -> {
                    // Arrival-only platform text; ignore completely
                    return ""
                }
                else -> text
            }
        } else {
            text
        }

        val matches = platformBansenRegex.findAll(targetText).map { it.value.trim() }.toList()
        if (matches.isNotEmpty()) {
            if (preferDeparture) {
                matches.firstOrNull { it.contains("発") }?.let { return normalizePlatformLabel(it) }
            }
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
        return parseHourMin(parts[0], parts[1])
    }

    private fun findFirstTimeMinutes(text: String): Int? {
        val m = timeHhMmRegex.find(text) ?: return null
        return parseHourMin(m.groupValues[1], m.groupValues[2])
    }

    private fun findLastTimeMinutes(text: String): Int? {
        val m = timeHhMmRegex.findAll(text).lastOrNull() ?: return null
        return parseHourMin(m.groupValues[1], m.groupValues[2])
    }

    private fun parseHourMin(hourStr: String, minStr: String): Int? {
        val h = hourStr.toIntOrNull() ?: return null
        val m = minStr.toIntOrNull() ?: return null
        return if (h in 0..23 && m in 0..59) h * 60 + m else null
    }

    private fun formatMinutes(totalMinutes: Int): String {
        val h = (totalMinutes / 60) % 24
        val m = totalMinutes % 60
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun logDebug(message: String) {
        try {
            Log.d(TAG, message)
        } catch (_: RuntimeException) {
            // Safe no-op in pure JVM unit tests where android.util.Log is unmocked
        }
    }
}
