package com.fluxplayer.app.core.data.danmaku

import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.EpisodeInfo
import com.fluxplayer.app.core.model.ParsedVideoTitle
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 影视文件名清洗、季/集提取、多级搜索词生成与弹幕候选打分器。
 *
 * 采用「智能括号分类 + 规则提取 + 同列表上下文兜底」策略，适配：
 * - 多括号字幕组命名（如 `【极影字幕社】【某科学的超电磁炮S】【05】【1080p】.mp4`、`[2026][大王饶命][第三季][02].mp4`）
 * - 书名号命名（如 `《牧神记》第05集.mp4`）
 * - 集数前置命名（如 `02.大王饶命.mp4`、`05 - 葬送的芙莉莲.mkv`、`[05] 进击的巨人.mp4`）
 * - 紧贴剧名数字集数与中文数字集数（如 `牧神记01.mp4`、`大王饶命 第二十三集.mp4`）
 * - 罗马数字/英文序数/Part 季数（如 `II/III`、`2nd Season`、`Part 2`、`S03E02`、`2x05`）
 * - 中文网盘噪声与同播放列表公共剧名推断
 */
object VideoTitleParser {

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts", "m2ts", "rmvb", "mpg", "mpeg", "3gp", "iso",
    )

    private val SKIP_PREFIXES = listOf(
        Regex("""^(VID|IMG|MVI|MOV|DSC|PXL|WP|C360|DCIM|Screenrecorder|Screen_Recording|Screenshot|Record|wx_camera|mmexport|QQVideo)[_\-\s]?\d""", RegexOption.IGNORE_CASE),
        Regex("""^\d{8}[_\-\s]\d{6}"""), // 20250101_123456
        Regex("""^\d{10,}$"""), // 纯时间戳/无意义长数字串
        Regex("""^[0-9a-f]{16,}$""", RegexOption.IGNORE_CASE), // 纯 hash / UUID
    )

    private val URL_SITE_PREFIX_REGEX = Regex(
        """^(?:https?://)?(?:www\.)?[a-z0-9\-]+\.(?:com|cn|net|org|tv|cc|me|io|xyz|top|vip|la|tw|hk|jp)(?:[@._\-\s]+|$)""",
        RegexOption.IGNORE_CASE,
    )

    private val BOOK_TITLE_REGEX = Regex("""《([^》]{2,40})》""")

    private val DECORATION_NOISE_REGEX = Regex("""[★☆✦✧●◆■□▪▫♪♫※]+(?:\d{1,2}月新番|新番|连载|完结)?""")

    private val SEASON_DIR_REGEX = Regex(
        """^(?:Season|S|第)\s*0?([0-9一二两三四五六七八九十]+)\s*(?:季|部)?$""",
        RegexOption.IGNORE_CASE,
    )

    private val SPECIAL_REGEX = Regex(
        """(?<![a-zA-Z0-9])(SP\d*|OVA\d*|OAD\d*|NCOP\d*|NCED\d*|PV\d*|CM\d*|Preview|Trailer|Menu|Extra|Bonus|特典|番外|预告|花絮|先导|彩蛋|幕后)(?![a-zA-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    private val S_E_REGEX = Regex(
        """(?<![a-zA-Z0-9])S(\d{1,2})\s*[._\-\s]*E(?:P)?\.?\s*(\d{1,4})(?!\d)""",
        RegexOption.IGNORE_CASE,
    )

    private val X_SEASON_EP_REGEX = Regex(
        """(?<![a-zA-Z0-9])(\d{1,2})[xX](\d{1,4})(?!\d)""",
    )

    private val CN_SEASON_EP_REGEX = Regex(
        """第\s*([0-9一二两三四五六七八九十]+)\s*[季部].*?第\s*([0-9一二三四五六七八九十百零〇]+)\s*[集话話期回]""",
    )

    private val CN_EP_REGEX = Regex(
        """第\s*([0-9一二三四五六七八九十百零〇]+)\s*[集话話期回]""",
    )

    private val EP_TAG_REGEX = Regex(
        """(?<![a-zA-Z0-9])(?:Episode|EP|E)\s*\.?\s*(\d{1,4})(?!\d)""",
        RegexOption.IGNORE_CASE,
    )

    private val BRACKET_EP_REGEX = Regex(
        """[\[【(]\s*(\d{1,4})(?:v\d)?(?:\s*(?:END|完|话|話|集))?\s*[\]】)]""",
        RegexOption.IGNORE_CASE,
    )

    private val DASH_EP_REGEX = Regex(
        """(?:\s+-\s+|\s+#)(\d{1,4})(?:v\d)?(?:\s|$|[\[【(])""",
        RegexOption.IGNORE_CASE,
    )

    // 集数前置，例如 "02.大王饶命"、"05 - 葬送的芙莉莲"、"03_牧神记"
    private val LEADING_EP_REGEX = Regex(
        """^\s*0*(\d{1,4})\s*(?:[._\-、]|\s+-\s+)\s*(.+)$""",
    )

    // 紧贴中文剧名末尾的集数，例如 "牧神记01"、"凡人修仙传128"、"大王饶命02"
    private val ATTACHED_CJK_EP_REGEX = Regex(
        """([\u4e00-\u9fff])\s*(\d{2,4})(?:v\d)?(?=$|[\s._\-\[【(])""",
        RegexOption.IGNORE_CASE,
    )

    // 类似 "庆余年2 第05集" 或 "大王饶命2_05" 中剧名末尾的季数
    private val ATTACHED_SEASON_REGEX = Regex(
        """([\u4e00-\u9fff])([2-9])$""",
    )

    private val CN_SEASON_REGEX = Regex(
        """第\s*([0-9一二两三四五六七八九十]+)\s*[季部]""",
    )

    private val EN_SEASON_REGEX = Regex(
        """(?<![a-zA-Z0-9])(?:Season\s*|S)(\d{1,2})(?![a-zA-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    private val ORDINAL_SEASON_REGEX = Regex(
        """(?<![a-zA-Z0-9])(\d{1,2})(?:nd|rd|th)\s+Season(?![a-zA-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    private val PART_SEASON_REGEX = Regex(
        """(?<![a-zA-Z0-9])(?:Part|Cour)\s*([2-9])(?![a-zA-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    private val ROMAN_SEASON_REGEX = Regex(
        """(?:^|\s)(II|III|IV|V|VI)(?=$|\s|[\[【(])""",
    )

    private val YEAR_REGEX = Regex("""(?<!\d)(19[5-9]\d|20[0-3]\d)(?!\d)""")

    // 常见英文发布组、编码、分辨率、音轨、压制信息
    private val TECH_NOISE_REGEX = Regex(
        """(?<![a-zA-Z0-9])(2160p|1080p|1080i|720p|480p|1280[xX]720|1920[xX]1080|3840[xX]2160|4K|8K|UHD|FHD|HD|BD|BDRip|BluRay|Blu-Ray|WEB-DL|WEBRip|WEB|HDTV|DVDRip|REMUX|x264|x265|H\.?264|H\.?265|HEVC|AVC|AV1|10bit|8bit|HDR10\+?|HDR|DV|Dolby\.?Vision|AAC|AC3|EAC3|DDP\d?\.?\d?|FLAC|DTS(?:-HD)?|Atmos|TrueHD|Ma10p|Hi10p|CHS|CHT|BIG5|GB|JPN|ENG|SUB|ASS|SRT|MP4|MKV|Baha|CR|NF|AMZN|DSNP|B-Global|Bilibili|V2|V3|PROPER|REPACK|HQ|60fps|120fps|24fps|30fps|SDR)(?![a-zA-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    // 常见中文网盘/影视噪声词
    private val CN_NOISE_REGEX = Regex(
        """(国语中字|粤语中字|国粤双语|中英双字|中英字幕|双语字幕|简繁字幕|简繁内封|简繁内嵌|简体内嵌|繁体内嵌|内封字幕|内嵌字幕|硬字幕|官方中字|国语|粤语|双语|多音轨|中字|简繁|简体|繁体|无水印|高码率|高画质|臻彩视听|臻彩|杜比视界|杜比全景声|杜比|蓝光原盘|蓝光|超清|高清|标清|未删减版|未删减|完整版|修复版|重制版|导演剪辑版|加长版|纯净版|典藏版|60帧|120帧|全\d+集|更至\d+集|更新至\d+集|更新到\d+集|已完结|完结|连载中)""",
    )

    // 用于判断某个括号块 [...] / 【...】 是不是噪声/字幕组/技术标签
    private val BRACKET_TOKEN_REGEX = Regex("""([\[【(])([^\]】)]+)([\]】)])""")
    private val FANSUB_OR_TECH_HINT_REGEX = Regex(
        """(字幕组|字幕社|字幕|压制|搬运|发布|出品|汉化|制作组|新番|Raws|Raw|Sub|Subs|Fansub|Rip|WEB|BD|1080|720|2160|1280|1920|3840|4K|8K|HEVC|x265|x264|AVC|AAC|FLAC|10bit|8bit|CHS|CHT|BIG5|GB|MP4|MKV|Baha|END|蓝光|高清|超清|高码|无水印|国语|粤语|双语|中字|简繁|内嵌|内封|臻彩|杜比|60帧|120帧|www\.|\.com|\.cn|\.net)""",
        RegexOption.IGNORE_CASE,
    )

    private val EXCLUDED_EPISODE_NUMBERS = setOf(480, 720, 1080, 2160, 264, 265)

    /**
     * 解析视频文件名、父目录链与同播放列表兄弟文件名。
     *
     * @param rawName 视频文件名（可能带扩展名）
     * @param parentDirNames 父目录名链（由近到远，例如 `listOf("Season 2", "进击的巨人")`）
     * @param siblingTitles 同播放列表其他视频文件名（用于缺失剧名时推断公共剧名）
     */
    fun parse(
        rawName: String,
        parentDirNames: List<String> = emptyList(),
        siblingTitles: List<String> = emptyList(),
    ): ParsedVideoTitle {
        val decoded = decodeUrlIfNeeded(rawName.trim())
        val baseName = stripVideoExtension(decoded)
        if (baseName.isBlank()) {
            return ParsedVideoTitle(seriesTitle = "", rawTitle = baseName, shouldSkip = true)
        }

        if (SKIP_PREFIXES.any { it.containsMatchIn(baseName) }) {
            return ParsedVideoTitle(seriesTitle = "", rawTitle = baseName, shouldSkip = true)
        }

        val normalizedInput = DECORATION_NOISE_REGEX.replace(
            URL_SITE_PREFIX_REGEX.replace(baseName, ""),
            " ",
        ).trim()
        val isSpecial = SPECIAL_REGEX.containsMatchIn(normalizedInput)
        val year = extractYear(normalizedInput) ?: parentDirNames.firstNotNullOfOrNull { extractYear(it) }

        var season: Int? = null
        var episode: Int? = null
        var workingInput = normalizedInput

        // 1) 季 + 集联合匹配
        S_E_REGEX.find(workingInput)?.let { m ->
            season = m.groupValues[1].toIntOrNull()
            episode = m.groupValues[2].toIntOrNull()
        }
        if (episode == null) {
            X_SEASON_EP_REGEX.find(workingInput)?.let { m ->
                val s = m.groupValues[1].toIntOrNull()
                val e = m.groupValues[2].toIntOrNull()
                if (s != null && s in 1..30 && e != null && e in 1..1999) {
                    season = s
                    episode = e
                }
            }
        }
        if (episode == null) {
            CN_SEASON_EP_REGEX.find(workingInput)?.let { m ->
                season = parseChineseOrArabicNumber(m.groupValues[1])
                episode = parseChineseOrArabicNumber(m.groupValues[2])
            }
        }

        // 2) 单独提取季数
        if (season == null) {
            season = extractSeason(workingInput)
                ?: parentDirNames.firstNotNullOfOrNull { extractSeasonFromDir(it) }
        }

        // 3) 单独提取集数
        if (episode == null) {
            episode = CN_EP_REGEX.find(workingInput)?.groupValues?.get(1)?.let { parseChineseOrArabicNumber(it) }
                ?: EP_TAG_REGEX.find(workingInput)?.groupValues?.get(1)?.toIntOrNull()
                ?: DASH_EP_REGEX.find(workingInput)?.groupValues?.get(1)?.toIntOrNull()
                ?: extractBracketEpisode(workingInput)
                ?: extractLeadingEpisode(workingInput)?.also { (epNum, rest) ->
                    episode = epNum
                    workingInput = rest
                }?.first
                ?: extractAttachedCjkEpisode(workingInput)
                ?: extractPureNumberEpisode(workingInput)
        }

        // 4) 提取并清洗剧名（优先书名号 《...》，再走智能括号分类 + 噪声清洗）
        var seriesTitle = BOOK_TITLE_REGEX.find(workingInput)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.length >= 2 }
            ?.let { cleanTitle(it) }
            ?: cleanTitle(workingInput)

        // 若文件名如 "庆余年2 第05集" / "大王饶命2_05"，已解析出集数但季数未知，提取末尾紧贴的数字作为季数
        if (season == null && episode != null) {
            ATTACHED_SEASON_REGEX.find(seriesTitle)?.let { m ->
                season = m.groupValues[2].toIntOrNull()
                seriesTitle = seriesTitle.dropLast(1).trim()
            }
        }

        // 5) 文件名缺失剧名时（如 "01.mp4", "E05.mkv", "第3集"），依次回退：父目录名 → 同列表公共剧名
        if (seriesTitle.isBlank() || seriesTitle.all { it.isDigit() } || seriesTitle.length <= 1) {
            val fallbackDir = findBestSeriesDirName(parentDirNames)
            if (fallbackDir != null) {
                seriesTitle = cleanTitle(fallbackDir)
                if (season == null) {
                    ATTACHED_SEASON_REGEX.find(seriesTitle)?.let { m ->
                        season = m.groupValues[2].toIntOrNull()
                        seriesTitle = seriesTitle.dropLast(1).trim()
                    }
                }
            }
        }
        if ((seriesTitle.isBlank() || seriesTitle.all { it.isDigit() } || seriesTitle.length <= 1) &&
            siblingTitles.isNotEmpty()
        ) {
            inferCommonSeriesFromSiblings(siblingTitles)?.let { inferred ->
                seriesTitle = inferred
            }
        }

        val shouldSkip = seriesTitle.isBlank() || (seriesTitle.length <= 1 && episode == null)

        return ParsedVideoTitle(
            seriesTitle = seriesTitle,
            rawTitle = baseName,
            season = season,
            episode = episode,
            year = year,
            isSpecial = isSpecial,
            shouldSkip = shouldSkip,
        )
    }

    /**
     * 从同播放列表的其他文件名中推断公共剧名（当单集名为 `02.mp4` 且在通用目录时兜底）。
     */
    internal fun inferCommonSeriesFromSiblings(siblingTitles: List<String>): String? {
        val cleanedCandidates = siblingTitles
            .asSequence()
            .take(12)
            .map { parse(it).seriesTitle }
            .filter { it.length >= 2 && !it.all(Char::isDigit) }
            .toList()
        if (cleanedCandidates.size < 2) return cleanedCandidates.firstOrNull()

        // 统计出现次数最多的剧名，若超过一半则直接采用
        val mostCommon = cleanedCandidates.groupingBy { it }.eachCount().maxByOrNull { it.value }
        if (mostCommon != null && mostCommon.value >= 2) {
            return mostCommon.key
        }
        return null
    }

    /**
     * 根据解析结果生成由泛到精的候选搜索关键词列表（最多 3 个，已去重）。
     * 优先用干净主标题一次搜出全季结果，再靠 [scoreAnimeMatch] 精准挑选目标季。
     */
    fun buildSearchKeywords(parsed: ParsedVideoTitle): List<String> {
        val base = parsed.seriesTitle.trim()
        if (base.isBlank()) return emptyList()

        val candidates = LinkedHashSet<String>()

        val primary = extractPrimaryTitle(base)
        val season = parsed.season

        // 1. 优先用干净的主标题（一次搜出所有季，命中率最高）
        candidates += primary

        // 2. 若有明确第 2+ 季，补充中文季数兜底
        if (season != null && season > 1 && extractSeason(primary) == null) {
            val cnSeason = toChineseSeasonNumber(season)
            if (cnSeason != null) {
                candidates += "$primary 第${cnSeason}季"
            } else {
                candidates += "$primary 第${season}季"
            }
        }

        // 3. 若 primary 与 base 不同，保留原始清洗标题
        if (base != primary) {
            candidates += base
        }

        // 4. 冒号/破折号副标题降级（如 "鬼灭之刃：游郭篇" -> "鬼灭之刃"）
        val mainStem = primary.split(':', '：', '—', '–', '|', '/')
            .firstOrNull()
            ?.trim()
            ?.takeIf { it.length >= 2 && it != primary }
        if (mainStem != null) {
            candidates += mainStem
        }

        return candidates.filter { it.isNotBlank() }.take(3)
    }

    /**
     * 对动漫搜索结果打分，返回 [0.0, 1.0] 的置信度分数。
     */
    fun scoreAnimeMatch(parsed: ParsedVideoTitle, anime: AnimeMatch): Double {
        val query = normalizeForCompare(extractPrimaryTitle(parsed.seriesTitle))
        val candidate = normalizeForCompare(anime.title)
        if (query.isEmpty() || candidate.isEmpty()) return 0.0

        var score = when {
            query == candidate -> 0.90
            candidate.startsWith(query) || query.startsWith(candidate) -> {
                val ratio = min(query.length, candidate.length).toDouble() / max(query.length, candidate.length)
                0.70 + 0.18 * ratio
            }
            candidate.contains(query) || query.contains(candidate) -> {
                val ratio = min(query.length, candidate.length).toDouble() / max(query.length, candidate.length)
                0.55 + 0.25 * ratio
            }
            else -> similarity(query, candidate) * 0.75
        }

        // 季数加减分
        val parsedSeason = parsed.season
        val candidateSeason = extractSeason(anime.title)
        if (parsedSeason != null) {
            when {
                candidateSeason == parsedSeason -> score += 0.12
                candidateSeason != null && candidateSeason != parsedSeason -> score -= 0.25
                parsedSeason == 1 && candidateSeason == null -> score += 0.05
                parsedSeason > 1 && candidateSeason == null -> score -= 0.10
            }
        } else if (candidateSeason != null && candidateSeason > 1) {
            score -= 0.08
        }

        // 年份匹配
        val parsedYear = parsed.year
        val candidateYear = extractYear(anime.title)
        if (parsedYear != null && candidateYear != null) {
            if (parsedYear == candidateYear) score += 0.08 else score -= 0.12
        }

        // 集数范围校验：解析出第 N 集，若候选已知总集数且远小于 N，降低权重
        val parsedEpisode = parsed.episode
        if (parsedEpisode != null && anime.episodeCount > 0 && parsedEpisode > anime.episodeCount + 2) {
            score -= 0.15
        }

        return score.coerceIn(0.0, 1.0)
    }

    /**
     * 从剧集列表中挑选最匹配当前视频的一集。
     */
    fun findBestEpisode(
        parsed: ParsedVideoTitle,
        episodes: List<EpisodeInfo>,
        durationSeconds: Long = 0L,
    ): EpisodeInfo? {
        if (episodes.isEmpty()) return null

        val targetEp = parsed.episode
        if (targetEp != null) {
            val regularEpisodes = if (parsed.isSpecial) {
                episodes
            } else {
                episodes.filterNot { SPECIAL_REGEX.containsMatchIn(it.title) }.ifEmpty { episodes }
            }

            // 1. 精确匹配 episodeNumber
            regularEpisodes.firstOrNull { it.episodeNumber == targetEp }?.let { return it }

            // 2. 从 episode.title 提取集数匹配
            regularEpisodes.firstOrNull { ep ->
                extractEpisodeFromEpisodeTitle(ep.title) == targetEp
            }?.let { return it }

            // 3. 按 1-based 索引兜底（仅当列表长度合理且无明显编号错位时）
            if (targetEp in 1..regularEpisodes.size) {
                val indexed = regularEpisodes[targetEp - 1]
                if (indexed.episodeNumber == 0 || indexed.episodeNumber == targetEp) {
                    return indexed
                }
            }
            return null
        }

        // 未解析出集数：电影或单集 OVA 场景
        if (episodes.size == 1) return episodes.first()
        if (durationSeconds >= 3600L) {
            return episodes.firstOrNull { !SPECIAL_REGEX.containsMatchIn(it.title) } ?: episodes.first()
        }
        return null
    }

    /**
     * 从路径或目录字符串提取由近到远的父目录名称列表（最多 2 级）。
     */
    fun extractParentDirNames(parentPath: String?): List<String> {
        if (parentPath.isNullOrBlank()) return emptyList()
        val cleaned = parentPath.trimEnd('/', '\\')
        val segments = cleaned.split('/', '\\').filter { it.isNotBlank() }
        return segments.takeLast(2).reversed().filterNot {
            it.equals("storage", true) ||
                it.equals("emulated", true) ||
                it == "0" ||
                it.equals("Video", true) ||
                it.equals("Movies", true) ||
                it.equals("Download", true) ||
                it.equals("Downloads", true)
        }
    }

    // ── 内部工具 ──────────────────────────────────────────

    private fun decodeUrlIfNeeded(text: String): String {
        if (!text.contains('%')) return text
        return runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
    }

    private fun stripVideoExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext in VIDEO_EXTENSIONS) name.substring(0, dot) else name
    }

    private fun extractBracketEpisode(name: String): Int? {
        for (m in BRACKET_EP_REGEX.findAll(name)) {
            val num = m.groupValues[1].toIntOrNull() ?: continue
            if (isValidEpisodeNumber(num)) return num
        }
        return null
    }

    private fun extractLeadingEpisode(name: String): Pair<Int, String>? {
        val m = LEADING_EP_REGEX.find(name) ?: return null
        val num = m.groupValues[1].toIntOrNull() ?: return null
        val rest = m.groupValues[2].trim()
        if (!isValidEpisodeNumber(num) || rest.length < 2) return null
        return num to rest
    }

    private fun extractAttachedCjkEpisode(name: String): Int? {
        val cleaned = TECH_NOISE_REGEX.replace(CN_NOISE_REGEX.replace(name, " "), " ")
        for (m in ATTACHED_CJK_EP_REGEX.findAll(cleaned)) {
            val num = m.groupValues[2].toIntOrNull() ?: continue
            if (isValidEpisodeNumber(num)) return num
        }
        return null
    }

    private fun extractPureNumberEpisode(name: String): Int? {
        val cleaned = TECH_NOISE_REGEX.replace(CN_NOISE_REGEX.replace(name, " "), " ").trim()
        if (cleaned.matches(Regex("""^\d{1,4}$"""))) {
            return cleaned.toIntOrNull()?.takeIf { isValidEpisodeNumber(it) }
        }
        val trailing = Regex("""[\s._\-](\d{1,4})$""").find(cleaned)?.groupValues?.get(1)?.toIntOrNull()
        if (trailing != null && isValidEpisodeNumber(trailing)) {
            return trailing
        }
        return null
    }

    private fun isValidEpisodeNumber(num: Int): Boolean {
        if (num !in 1..1999) return false
        if (num in EXCLUDED_EPISODE_NUMBERS) return false
        if (num in 1950..2039) return false
        return true
    }

    private fun extractEpisodeFromEpisodeTitle(title: String): Int? {
        return CN_EP_REGEX.find(title)?.groupValues?.get(1)?.let { parseChineseOrArabicNumber(it) }
            ?: S_E_REGEX.find(title)?.groupValues?.get(2)?.toIntOrNull()
            ?: EP_TAG_REGEX.find(title)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""^\s*0*(\d{1,4})(?:\s|[.、:\-]|$)""").find(title)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun extractSeason(text: String): Int? {
        CN_SEASON_REGEX.find(text)?.let { m ->
            parseChineseOrArabicNumber(m.groupValues[1])?.let { return it }
        }
        EN_SEASON_REGEX.find(text)?.let { m ->
            m.groupValues[1].toIntOrNull()?.let { return it }
        }
        ORDINAL_SEASON_REGEX.find(text)?.let { m ->
            m.groupValues[1].toIntOrNull()?.let { return it }
        }
        PART_SEASON_REGEX.find(text)?.let { m ->
            m.groupValues[1].toIntOrNull()?.let { return it }
        }
        ROMAN_SEASON_REGEX.find(text)?.let { m ->
            parseRomanNumeral(m.groupValues[1])?.let { return it }
        }
        // 识别番剧名末尾紧贴的数字季数，如 "大王饶命3"、"庆余年2"、"斗破苍穹 4"
        val cleaned = text.trim()
        Regex("""[\u4e00-\u9fff]\s*([2-9])$""").find(cleaned)?.let { m ->
            m.groupValues[1].toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun parseRomanNumeral(token: String): Int? = when (token.uppercase(Locale.ROOT)) {
        "II" -> 2
        "III" -> 3
        "IV" -> 4
        "V" -> 5
        "VI" -> 6
        else -> null
    }

    private fun toChineseSeasonNumber(season: Int): String? = when (season) {
        1 -> "一"
        2 -> "二"
        3 -> "三"
        4 -> "四"
        5 -> "五"
        6 -> "六"
        7 -> "七"
        8 -> "八"
        9 -> "九"
        10 -> "十"
        else -> null
    }

    private fun extractSeasonFromDir(dirName: String): Int? {
        SEASON_DIR_REGEX.find(dirName.trim())?.let { m ->
            parseChineseOrArabicNumber(m.groupValues[1])?.let { return it }
        }
        return extractSeason(dirName)
    }

    private fun extractYear(text: String): Int? {
        return YEAR_REGEX.find(text)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun findBestSeriesDirName(parentDirNames: List<String>): String? {
        for (dir in parentDirNames) {
            val trimmed = dir.trim()
            if (trimmed.isBlank()) continue
            if (SEASON_DIR_REGEX.matches(trimmed)) continue
            return trimmed
        }
        return null
    }

    private fun extractPrimaryTitle(cleaned: String): String {
        if (cleaned.contains('/')) {
            val parts = cleaned.split('/').map { it.trim() }.filter { it.isNotBlank() }
            val cjkPart = parts.firstOrNull { containsCjk(it) }
            if (cjkPart != null) return cjkPart
            if (parts.isNotEmpty()) return parts.first()
        }
        val cjkLeading = Regex("""^([\u4e00-\u9fff][\u4e00-\u9fff0-9·：:\s]{1,}?)\s+[A-Za-z][A-Za-z0-9\s,'!\-]{3,}$""")
            .find(cleaned)?.groupValues?.get(1)?.trim()
        if (!cjkLeading.isNullOrBlank()) return cjkLeading
        return cleaned
    }

    private fun containsCjk(text: String): Boolean = text.any { it in '\u4e00'..'\u9fff' }

    /**
     * 智能清洗标题：
     * - 若标题由括号块主导（如 `【极影字幕社】【某科学的超电磁炮S】【05】【1080p】`），逐块分类保留剧名块、剔除字幕组/技术/集数块；
     * - 否则先剔除明确的噪声括号，再按季/集标记截断副标题和编码信息。
     */
    private fun cleanTitle(raw: String): String {
        val outsideBrackets = BRACKET_TOKEN_REGEX.replace(raw, " ").trim()
        val hasMeaningfulOutside = outsideBrackets.any { it.isLetterOrDigit() } &&
            cleanPlainSegment(outsideBrackets).length >= 2

        if (!hasMeaningfulOutside) {
            // 全括号分段命名（如 【极影字幕社】【某科学的超电磁炮S】【05】【1080p】 或 [2026][大王饶命][第三季][02]）
            val keptTokens = BRACKET_TOKEN_REGEX.findAll(raw)
                .map { it.groupValues[2].trim() }
                .filterNot { isNoiseBracketToken(it) }
                .map { cleanPlainSegment(it) }
                .filter { it.length >= 2 }
                .toList()
            if (keptTokens.isNotEmpty()) {
                return keptTokens.first()
            }
        }

        // 常规命名：仅剔除确认是字幕组/技术/年份/集数的括号块，以及紧贴开头的首个发布组标签
        var s = raw
        val firstMatch = BRACKET_TOKEN_REGEX.find(s)
        if (firstMatch != null && firstMatch.range.first == 0) {
            // 开头第一个括号块若是典型发布组（或后面还有实际剧名），剥离它
            s = s.removeRange(firstMatch.range).trimStart()
        }
        s = BRACKET_TOKEN_REGEX.replace(s) { m ->
            val inner = m.groupValues[2].trim()
            if (isNoiseBracketToken(inner)) " " else " $inner "
        }
        return cleanPlainSegment(s)
    }

    private fun isNoiseBracketToken(inner: String): Boolean {
        if (inner.isBlank()) return true
        if (inner.matches(Regex("""^\d{1,4}(?:v\d)?(?:\s*(?:END|完|话|話|集))?$""", RegexOption.IGNORE_CASE))) return true
        if (inner.matches(Regex("""^(?:19[5-9]\d|20[0-3]\d)$"""))) return true
        if (SEASON_DIR_REGEX.matches(inner)) return true
        if (FANSUB_OR_TECH_HINT_REGEX.containsMatchIn(inner)) return true
        return false
    }

    private fun cleanPlainSegment(input: String): String {
        var s = input
        // 截断 S01E02 / 1x02 / 第XX集 / EP05 / - 05 及其后的副标题和编码信息
        listOf(S_E_REGEX, X_SEASON_EP_REGEX, CN_SEASON_EP_REGEX, CN_EP_REGEX, EP_TAG_REGEX, DASH_EP_REGEX).forEach { regex ->
            val match = regex.find(s)
            if (match != null && match.range.first > 0) {
                s = s.substring(0, match.range.first)
            } else if (match != null) {
                s = regex.replace(s, " ")
            }
        }
        // 去除独立季数标签（季数已单独保存在 parsed.season 中）
        s = CN_SEASON_REGEX.replace(s, " ")
        s = EN_SEASON_REGEX.replace(s, " ")
        s = ORDINAL_SEASON_REGEX.replace(s, " ")
        s = PART_SEASON_REGEX.replace(s, " ")
        s = ROMAN_SEASON_REGEX.replace(s, " ")
        // 去除紧贴中文后的集数（如 "牧神记01" -> "牧神记"）
        s = ATTACHED_CJK_EP_REGEX.replace(s) { m ->
            val num = m.groupValues[2].toIntOrNull()
            if (num != null && isValidEpisodeNumber(num)) m.groupValues[1] else m.value
        }
        // 去除中英文常见技术参数词
        s = TECH_NOISE_REGEX.replace(s, " ")
        s = CN_NOISE_REGEX.replace(s, " ")
        // 去除年份括号或孤立年份
        s = Regex("""[\[【(]?(19[5-9]\d|20[0-3]\d)[\]】)]?""").replace(s, " ")
        // 分隔符归一化
        s = s.replace('_', ' ').replace('.', ' ')
        // 去除末尾独立集数数字（如 "海贼王 05" -> "海贼王"）
        s = Regex("""\s+\d{2,4}$""").replace(s, "")
        // 去除首尾孤立连字符或编号
        s = Regex("""^[\s\-]+|[\s\-]+$""").replace(s, "")
        s = Regex("""\s{2,}""").replace(s, " ").trim()
        return s
    }

    private fun normalizeForCompare(text: String): String {
        return text.lowercase(Locale.ROOT)
            .replace(Regex("""[\s\-_.:：·!！?？,，'’"“”()（）\[\]【】/\\《》]"""), "")
    }

    /**
     * 解析阿拉伯数字或中文数字（支持 1..999，例如 "一"、"十"、"十二"、"二十三"、"一百零五"）。
     */
    internal fun parseChineseOrArabicNumber(token: String): Int? {
        token.trim().toIntOrNull()?.let { return it }
        val s = token.trim()
        if (s.isEmpty()) return null
        val digitMap = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2,
            '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        var total = 0
        var current = 0
        var recognized = false
        for (ch in s) {
            when (ch) {
                '百' -> {
                    total += (if (current == 0) 1 else current) * 100
                    current = 0
                    recognized = true
                }
                '十' -> {
                    total += (if (current == 0) 1 else current) * 10
                    current = 0
                    recognized = true
                }
                else -> {
                    val d = digitMap[ch] ?: return null
                    current = d
                    recognized = true
                }
            }
        }
        return if (recognized) total + current else null
    }

    /** 归一化 Levenshtein 相似度，返回 [0.0, 1.0] */
    private fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val maxLen = max(a.length, b.length)
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return (1.0 - prev[b.length].toDouble() / maxLen).coerceIn(0.0, 1.0)
    }
}
