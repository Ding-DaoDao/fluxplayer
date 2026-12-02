package com.fluxplayer.app.core.data.danmaku

import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.EpisodeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTitleParserTest {

    @Test
    fun parseFansubAnimeFilename() {
        val parsed = VideoTitleParser.parse("[Lilith-Raws] 葬送的芙莉莲 - 05 [Baha][WEB-DL][1080p][AVC AAC][CHT].mp4")
        assertFalse(parsed.shouldSkip)
        assertEquals("葬送的芙莉莲", parsed.seriesTitle)
        assertEquals(5, parsed.episode)
        assertNull(parsed.season)
    }

    @Test
    fun parseSeasonEpisodeStandard() {
        val parsed = VideoTitleParser.parse("Attack.on.Titan.S02E03.1080p.BluRay.x265.10bit.mkv")
        assertFalse(parsed.shouldSkip)
        assertEquals("Attack on Titan", parsed.seriesTitle)
        assertEquals(2, parsed.season)
        assertEquals(3, parsed.episode)
    }

    @Test
    fun parseXStyleSeasonEpisode() {
        val parsed = VideoTitleParser.parse("Breaking.Bad.2x05.1080p.WEB-DL.mkv")
        assertFalse(parsed.shouldSkip)
        assertEquals("Breaking Bad", parsed.seriesTitle)
        assertEquals(2, parsed.season)
        assertEquals(5, parsed.episode)
    }

    @Test
    fun parseAttachedChineseEpisodeNumber() {
        val parsed = VideoTitleParser.parse("牧神记01.mp4")
        assertFalse(parsed.shouldSkip)
        assertEquals("牧神记", parsed.seriesTitle)
        assertEquals(1, parsed.episode)

        val parsedLong = VideoTitleParser.parse("凡人修仙传128 4K 臻彩 60帧.mkv")
        assertFalse(parsedLong.shouldSkip)
        assertEquals("凡人修仙传", parsedLong.seriesTitle)
        assertEquals(128, parsedLong.episode)
    }

    @Test
    fun parseChineseWordEpisodeNumbers() {
        val parsed = VideoTitleParser.parse("大王饶命 第二十三集 国语中字 高码率.mp4")
        assertFalse(parsed.shouldSkip)
        assertEquals("大王饶命", parsed.seriesTitle)
        assertEquals(23, parsed.episode)
    }

    @Test
    fun parseAttachedSeasonWithEpisode() {
        val parsed = VideoTitleParser.parse("庆余年2 第05集 4K 杜比视界.mp4")
        assertFalse(parsed.shouldSkip)
        assertEquals("庆余年", parsed.seriesTitle)
        assertEquals(2, parsed.season)
        assertEquals(5, parsed.episode)
    }

    @Test
    fun parseNumericFilenameFallsBackToParentDirSkippingSeasonDir() {
        val parsed = VideoTitleParser.parse(
            rawName = "08.mkv",
            parentDirNames = listOf("Season 2", "鬼灭之刃 (2021)"),
        )
        assertFalse(parsed.shouldSkip)
        assertEquals("鬼灭之刃", parsed.seriesTitle)
        assertEquals(2, parsed.season)
        assertEquals(8, parsed.episode)
        assertEquals(2021, parsed.year)
    }

    @Test
    fun parseChineseSeasonAndEpisode() {
        val parsed = VideoTitleParser.parse("庆余年 第二季 第12集 4K.mp4")
        assertFalse(parsed.shouldSkip)
        assertEquals("庆余年", parsed.seriesTitle)
        assertEquals(2, parsed.season)
        assertEquals(12, parsed.episode)
    }

    @Test
    fun buildsFallbackKeywordsForBilingualAndSubtitleTitles() {
        val bilingual = VideoTitleParser.parse("牧神记 / Tales of Herding Gods 第01集.mp4")
        val kw1 = VideoTitleParser.buildSearchKeywords(bilingual)
        assertEquals("牧神记", kw1.first())

        val withSubtitle = VideoTitleParser.parse("鬼灭之刃：游郭篇 第03集 1080p.mkv")
        val kw2 = VideoTitleParser.buildSearchKeywords(withSubtitle)
        assertTrue(kw2.contains("鬼灭之刃：游郭篇"))
        assertTrue(kw2.contains("鬼灭之刃"))

        val season2 = VideoTitleParser.parse("庆余年2 第05集.mp4")
        val kw3 = VideoTitleParser.buildSearchKeywords(season2)
        assertEquals(listOf("庆余年", "庆余年 第二季"), kw3)
    }

    @Test
    fun matchesDawangRaomingSeason3OverEarlierSeasons() {
        val parsed = VideoTitleParser.parse("大王饶命.S03E02.2160p.mp4")
        assertFalse(parsed.shouldSkip)
        assertEquals("大王饶命", parsed.seriesTitle)
        assertEquals(3, parsed.season)
        assertEquals(2, parsed.episode)
        assertEquals(listOf("大王饶命", "大王饶命 第三季"), VideoTitleParser.buildSearchKeywords(parsed))

        val s1 = AnimeMatch(animeId = 1, title = "大王饶命", episodeCount = 12)
        val s2 = AnimeMatch(animeId = 2, title = "大王饶命2", episodeCount = 12)
        val s3Num = AnimeMatch(animeId = 3, title = "大王饶命3", episodeCount = 16)
        val s3Cn = AnimeMatch(animeId = 4, title = "大王饶命 第三季", episodeCount = 16)

        val scoreS1 = VideoTitleParser.scoreAnimeMatch(parsed, s1)
        val scoreS2 = VideoTitleParser.scoreAnimeMatch(parsed, s2)
        val scoreS3Num = VideoTitleParser.scoreAnimeMatch(parsed, s3Num)
        val scoreS3Cn = VideoTitleParser.scoreAnimeMatch(parsed, s3Cn)

        assertTrue("Expected 大王饶命3 ($scoreS3Num) > S1 ($scoreS1)", scoreS3Num > scoreS1)
        assertTrue("Expected 大王饶命3 ($scoreS3Num) > S2 ($scoreS2)", scoreS3Num > scoreS2)
        assertTrue("Expected 大王饶命 第三季 ($scoreS3Cn) > S1 ($scoreS1)", scoreS3Cn > scoreS1)
    }

    @Test
    fun parseMultiBracketFansubAndBookTitleAndLeadingEpisode() {
        val multiBracket = VideoTitleParser.parse("【极影字幕社】★7月新番【某科学的超电磁炮S】【05】【GB_MP4】【1280X720】.mp4")
        assertFalse(multiBracket.shouldSkip)
        assertEquals("某科学的超电磁炮S", multiBracket.seriesTitle)
        assertEquals(5, multiBracket.episode)

        val yearBracket = VideoTitleParser.parse("[2026][大王饶命][第三季][02].mp4")
        assertFalse(yearBracket.shouldSkip)
        assertEquals("大王饶命", yearBracket.seriesTitle)
        assertEquals(3, yearBracket.season)
        assertEquals(2, yearBracket.episode)

        val bookTitle = VideoTitleParser.parse("《牧神记》第05集 4K.mp4")
        assertFalse(bookTitle.shouldSkip)
        assertEquals("牧神记", bookTitle.seriesTitle)
        assertEquals(5, bookTitle.episode)

        val leadingEp = VideoTitleParser.parse("02.大王饶命.mp4")
        assertFalse(leadingEp.shouldSkip)
        assertEquals("大王饶命", leadingEp.seriesTitle)
        assertEquals(2, leadingEp.episode)

        val romanSeason = VideoTitleParser.parse("进击的巨人 III - 04.mkv")
        assertFalse(romanSeason.shouldSkip)
        assertEquals("进击的巨人", romanSeason.seriesTitle)
        assertEquals(3, romanSeason.season)
        assertEquals(4, romanSeason.episode)
    }

    @Test
    fun infersCommonSeriesFromPlaylistSiblingsWhenFilenameIsNumeric() {
        val parsed = VideoTitleParser.parse(
            rawName = "02.mp4",
            parentDirNames = emptyList(),
            siblingTitles = listOf("大王饶命_01.mp4", "大王饶命_03.mp4", "大王饶命_04.mp4"),
        )
        assertFalse(parsed.shouldSkip)
        assertEquals("大王饶命", parsed.seriesTitle)
        assertEquals(2, parsed.episode)
    }

    @Test
    fun skipsCameraAndScreenRecordingFiles() {
        assertTrue(VideoTitleParser.parse("VID_20250101_123456.mp4").shouldSkip)
        assertTrue(VideoTitleParser.parse("Screenrecorder-2025-05-01.mp4").shouldSkip)
        assertTrue(VideoTitleParser.parse("1714521600123.mp4").shouldSkip)
    }

    @Test
    fun scoresSeasonAndTitleAccurately() {
        val parsed = VideoTitleParser.parse("进击的巨人 S02E04.mkv")
        val s1 = AnimeMatch(animeId = 1, title = "进击的巨人", episodeCount = 25)
        val s2 = AnimeMatch(animeId = 2, title = "进击的巨人 第二季", episodeCount = 12)
        val unrelated = AnimeMatch(animeId = 3, title = "海贼王", episodeCount = 1000)

        val scoreS1 = VideoTitleParser.scoreAnimeMatch(parsed, s1)
        val scoreS2 = VideoTitleParser.scoreAnimeMatch(parsed, s2)
        val scoreUnrelated = VideoTitleParser.scoreAnimeMatch(parsed, unrelated)

        assertTrue("Expected S2 ($scoreS2) > S1 ($scoreS1)", scoreS2 > scoreS1)
        assertTrue("Expected S2 ($scoreS2) >= 0.7", scoreS2 >= 0.7)
        assertTrue("Expected unrelated ($scoreUnrelated) < 0.3", scoreUnrelated < 0.3)
    }

    @Test
    fun findsBestEpisodeIgnoringSpecials() {
        val parsed = VideoTitleParser.parse("[Sub] 示例番剧 [02].mkv")
        val episodes = listOf(
            EpisodeInfo(episodeId = 10, animeId = 1, title = "SP01 特别篇", episodeNumber = 1),
            EpisodeInfo(episodeId = 11, animeId = 1, title = "第1集 开始", episodeNumber = 1),
            EpisodeInfo(episodeId = 12, animeId = 1, title = "第2集 旅途", episodeNumber = 2),
        )
        val matched = VideoTitleParser.findBestEpisode(parsed, episodes)
        assertEquals(12, matched?.episodeId)
    }
}
