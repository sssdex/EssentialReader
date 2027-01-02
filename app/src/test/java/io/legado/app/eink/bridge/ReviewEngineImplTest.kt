package io.legado.app.eink.bridge

import android.app.Application
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 原生段评引擎的 URL 识别、两端 JSON 解析与文本/时间归一化测试。
 * 使用 Robolectric 提供真实 org.json 实现。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReviewEngineImplTest {
    @Test fun chapterMarkersOverrideSharedParagraphPath() {
        val base = "https://moyue.app/get_para_review?book_id=a&item_id=b"
        for (marker in listOf("mode=chapter", "tag=本章说", "tag=%25E6%259C%25AC%25E7%25AB%25A0%25E8%25AF%25B4")) {
            assertEquals(marker, "本章说", ReviewEngineImpl.recognize("$base&$marker")?.label)
        }
        assertEquals("段评", ReviewEngineImpl.recognize("$base&para=0")?.label)
    }

    @Test fun encodedChapterLinksPreserveIds() {
        val url = "https://v7.qingtian618.com/get_review/?book_id=a%2Bb%3D&amp;item_id=c%26d&#38;source=七猫"
        for (value in listOf(url, android.net.Uri.encode(url))) {
            val parsed = parseReviewUrl(value)
            assertEquals(ReviewKind.CHAPTER, parsed?.kind)
            assertEquals("a+b=", parsed?.query?.get("book_id"))
            assertEquals("c&d", parsed?.query?.get("item_id"))
            assertEquals("七猫", ReviewEngineImpl.recognize(value)?.sourceTag)
        }
    }

    @Test fun chapterActionHintSurvivesNavigation() {
        val url = "https://moyue.app/static/para_review.html?item_id=c&book_id=b"
        for (action in listOf(
            "openReview ( '$url', '墨阅', '本章说' )",
            "java.showReadingBrowser('$url','墨阅本章说')",
            "java.startBrowser(\"$url\", \"本章说\")",
            "godOpen('$url','本章说')",
            "openReview('/static/para_review.html?item_id=c&book_id=b','墨阅','本章说')",
        )) {
            val link = extractReviewActionUrl(action)
            assertEquals(action, "本章说", link?.let(ReviewEngineImpl::recognize)?.label)
            assertEquals(ReviewKind.CHAPTER, parseReviewUrl(link!!)!!.kind)
        }
    }

    @Test fun chapterImagesEnterPendingNativeRoute() {
        val my = "http://moyue.app/static/para_review.html?mode=chapter&tag=%E6%9C%AC%E7%AB%A0%E8%AF%B4&book_id=1&item_id=1_2"
        val gy = "https://v7.qingtian618.com/get_review?book_id=a&item_id=b&source=番茄"
        for ((action, label) in listOf(
            "openReview('$my','墨阅','本章说')" to "本章说",
            "showCmt('$gy','番茄','本章说' )" to "章节互动",
            "java.showBrowser('$gy', null)" to "章节互动",
            "java.startBrowserDp('$gy','番茄本章说')" to "章节互动",
        )) {
            try {
                assertTrue(ReviewEngineImpl.open(extractReviewActionUrl(action)!!))
                val request = ReviewEngineImpl.pendingOpen.value!!
                assertEquals(label, request.label)
                assertEquals(ReviewKind.CHAPTER, parseReviewUrl(request.url)?.kind)
            } finally {
                ReviewEngineImpl.consumePendingOpen()
            }
        }
    }

    @Test fun rejectUnrelatedAndDynamicActions() {
        val link = "https://v1.qingtian618.com/get_review?book_id=1&item_id=2"
        assertNull(extractReviewActionUrl("notshowCmt('$link')"))
        assertNull(extractReviewActionUrl("showCmt('$link' + variable)"))
        assertNull(extractReviewActionUrl("if (loggedIn) showCmt('$link')"))
        assertNull(ReviewEngineImpl.recognize("javascript://v1.qingtian618.com/get_review?book_id=1&item_id=2"))
        assertNull(ReviewEngineImpl.recognize("https://moyue.app/get_review?book_id=1"))
        assertNull(ReviewEngineImpl.recognize("https://other.example/get_review?book_id=1&item_id=2"))
    }

    @Test fun forumRoutesAndReplyCursors() {
        val engine = ReviewEngineImpl
        assertEquals("latest", engine.forumFeed("forum_latest"))
        assertEquals("author", engine.forumFeed("forum_author"))
        assertEquals("hot", engine.forumFeed("forum_recommend"))
        val base = "https://example.org"
        val post = engine.topicRepliesUrl(base, "3", "forum_latest", "45", "abc")
        assertTrue(post.contains("/forum/recommend/comments?") && post.contains("post_id=45"))
        assertTrue(post.contains("cursor=abc"))
        val topic = engine.topicRepliesUrl(base, "3", "forum_author", "topic:45", null)
        assertTrue(topic.contains("/forum/topic/comments?") && topic.contains("topic_id=45"))
        val author = engine.topicRepliesUrl(base, "3", "author_say", "45", null)
        assertTrue(author.contains("/author/comments?") && author.contains("topic_id=45"))
    }

    @Test fun authorCommentsAcceptDirectAndWrappedReplies() {
        val data = org.json.JSONObject("""{"data_list":[{"text":"first"},{"comment":{"text":"second"}}]}""")
        assertEquals(listOf("first", "second"), ReviewEngineImpl.parseForumReplies(data).map { it.content })
    }


    @Test
    fun `识别墨阅段评与本章说链接`() {
        val para = "http://moyue.app/get_para_review?book_id=1049003034&item_id=1049003034_901524856&para=1&source=%E7%B2%BE%E5%93%81%E9%99%90%E5%85%8D&total=114"
        val req = ReviewEngineImpl.recognize(para)
        assertNotNull(req)
        assertEquals("墨阅", req!!.sourceTag)
        assertEquals("段评", req.label)
        val parsed = parseReviewUrl(para)!!
        assertEquals(ReviewPlatform.MOYUE, parsed.platform)
        assertEquals(ReviewKind.PARAGRAPH, parsed.kind)
        assertEquals("https://moyue.app", parsed.origin)

        val chapter = "http://moyue.app/static/para_review.html?mode=chapter&tag=%E6%9C%AC%E7%AB%A0%E8%AF%B4&book_id=1049003034&item_id=1049003034_901524856&source=%E7%B2%BE%E5%93%81%E9%99%90%E5%85%8D"
        val chapterReq = ReviewEngineImpl.recognize(chapter)!!
        assertEquals("本章说", chapterReq.label)
        assertEquals(ReviewKind.CHAPTER, parseReviewUrl(chapter)!!.kind)
    }

    @Test
    fun `识别光遇段评与章节互动链接`() {
        val para = "https://v7.qingtian618.com/get_para_review?book_id=NzU5MjI3OTkwMDA0MDQ2NTQzMw&ssionid=&item_id=7601088452913791512&para=3&source=%E7%95%AA%E8%8C%84&author_user_id=7002587268191884552&item_version=1c440e2688239bef7fd0d1fe58eca6ea_1_036a851d3f548a3"
        val parsed = parseReviewUrl(para)!!
        assertEquals(ReviewPlatform.GUANGYU, parsed.platform)
        assertEquals(ReviewKind.PARAGRAPH, parsed.kind)
        assertEquals("https://v7.qingtian618.com", parsed.origin)
        assertEquals("3", parsed.query["para"])
        assertEquals("番茄", parsed.query["source"])
        val req = ReviewEngineImpl.recognize(para)!!
        assertEquals("番茄", req.sourceTag)
        assertEquals("段评", req.label)

        val chapter = "https://v7.qingtian618.com/get_review?book_id=NzU5MjI3OTkwMDA0MDQ2NTQzMw&item_id=7601088452913791512&source=%E7%95%AA%E8%8C%84"
        val chapterParsed = parseReviewUrl(chapter)!!
        assertEquals(ReviewKind.CHAPTER, chapterParsed.kind)
        assertEquals("章节互动", ReviewEngineImpl.recognize(chapter)!!.label)
    }

    @Test
    fun `非评论链接不被原生段评接管`() {
        assertNull(ReviewEngineImpl.recognize("https://example.com/login?url=abc"))
        assertNull(ReviewEngineImpl.recognize("https://v7.qingtian618.com/pay?chapter=1"))
        assertNull(ReviewEngineImpl.recognize("not a url"))
    }

    @Test
    fun `解析墨阅嵌套评论字段`() {
        val array = JSONArray(
            """
            [
              {"comment":{
                "comment_id":"1342565257382330368",
                "common":{
                  "content":{"image":"","text":"槐诗（即答）"},
                  "create_timestamp":1795518677320,
                  "user_info":{"base_info":{"is_author":false,"is_vip":true,"user_avatar":"https://x/a.jpg","user_name":"书友A"}}
                },
                "floor":5,
                "is_god":true,
                "root_review_id":"1342565257382330368",
                "stat":{"digg_count":7,"reply_count":2}
              }}
            ]
            """.trimIndent()
        )
        val list = ReviewEngineImpl.parseCommentArray(array)
        assertEquals(1, list.size)
        val c = list[0]
        assertEquals("1342565257382330368", c.id)
        assertEquals("书友A", c.author)
        assertEquals("VIP", c.badge)
        assertEquals("槐诗（即答）", c.content)
        assertEquals(5, c.floor)
        assertTrue(c.isGod)
        assertEquals(7, c.likes)
        assertEquals(2, c.replyCount)
        assertTrue(c.time.isNotBlank())
    }

    @Test
    fun `解析番茄段评秒级时间与配图数`() {
        val array = JSONArray(
            """
            [
              {"comment":{
                "comment_id":"7658292066526511934",
                "common":{
                  "content":{"image_data_list":{"image_data":[{"web_url":"u1"},{"web_url":"u2"}]},"text":"也可以认为是无限模拟[偷笑]"},
                  "create_timestamp":1783086800,
                  "user_info":{"base_info":{"user_name":"读者B"},"user_tag":{"is_author":true,"is_vip":false}}
                },
                "stat":{"digg_count":12,"reply_count":3}
              }}
            ]
            """.trimIndent()
        )
        val c = ReviewEngineImpl.parseCommentArray(array).single()
        assertEquals("读者B", c.author)
        assertEquals("作者", c.badge)
        assertEquals("也可以认为是无限模拟[偷笑]", c.content)
        assertEquals(2, c.imageCount)
        assertEquals(12, c.likes)
        assertEquals(3, c.replyCount)
    }

    @Test
    fun `解析光遇扁平通用段评字段`() {
        val array = JSONArray(
            """
            [
              {"comment_id":"7665358194210865945",
               "content":"我都时间回溯了[笑]",
               "like_count":67,"reply_count":1,
               "create_time":"15小时前","create_timestamp":1784730648,
               "user":{"user_name":"Fanana-"}}
            ]
            """.trimIndent()
        )
        val c = ReviewEngineImpl.parseCommentArray(array).single()
        assertEquals("7665358194210865945", c.id)
        assertEquals("Fanana-", c.author)
        assertEquals("我都时间回溯了[笑]", c.content)
        assertEquals(67, c.likes)
        assertEquals(1, c.replyCount)
        assertTrue(c.time.isNotBlank())
    }

    @Test
    fun `解析光遇章评扁平评论与论坛帖子内容`() {
        val array = JSONArray(
            """
            [
              {"comment":{"comment_id":"7659032199883621182",
                "text":"笑死我了[笑]","digg_count":6,"reply_count":0,
                "create_timestamp":1783334234,
                "user_info":{"base_info":{"user_name":"番茄读者"}}}},
              {"data_type":3,"post_data":{"post_id":"p1",
                "content":"{\"skeleton\":{\"data\":\"<p>第一段</p><p>第二段</p>\"}}",
                "create_time":1783141425,"digg_cnt":306,"reply_cnt":5,
                "user_info":{"user_name":"作者甲"}}}
            ]
            """.trimIndent()
        )
        val list = ReviewEngineImpl.parseGuangyuChapterItems(array)
        assertEquals(2, list.size)
        assertEquals("番茄读者", list[0].author)
        assertEquals("笑死我了[笑]", list[0].content)
        assertEquals(6, list[0].likes)
        assertEquals("作者甲", list[1].author)
        assertEquals("第一段 第二段", list[1].content)
        assertEquals(306, list[1].likes)
        assertEquals(5, list[1].replyCount)
    }

    @Test
    fun `解析楼中楼回复含被回复人`() {
        val moyue = JSONArray(
            """
            [
              {"comment":{"comment_id":"1334324648351760384",
                "common":{"content":{"text":"打卡"},"create_timestamp":1793553963022,
                  "user_info":{"base_info":{"user_name":"书友C"}}},
                "stat":{"digg_count":0,"reply_count":0}}}
            ]
            """.trimIndent()
        )
        val m = ReviewEngineImpl.parseReplyArray(moyue).single()
        assertEquals("书友C", m.author)
        assertEquals("打卡", m.content)

        val gy = JSONArray(
            """
            [
              {"reply_id":"r1","Common":{"content":{"text":"回复内容"},
                "create_timestamp":1783086800,
                "user_info":{"base_info":{"user_name":"回复者"}}},
                "stat":{"digg_count":4},
                "reply_to_user_info":{"base_info":{"user_name":"被回复者"}}}
            ]
            """.trimIndent()
        )
        val g = ReviewEngineImpl.parseReplyArray(gy).single()
        assertEquals("回复者", g.author)
        assertEquals("被回复者", g.replyTo)
        assertEquals("回复内容", g.content)
        assertEquals(4, g.likes)
    }

    @Test
    fun `评论文本归一化去除HTML与骨架JSON`() {
        assertEquals("第一段 第二段", normalize("{\"skeleton\":{\"data\":\"<p>第一段</p><p>第二段</p>\"}}"))
        assertEquals("你好", normalize("{\"materials\":[{\"type\":\"text\",\"data\":{\"content\":\"你好\"}}]}"))
        assertEquals("普通文本 & 符号", normalize("普通文本 &amp; 符号"))
        assertEquals("", normalize("   "))
    }

    @Test
    fun `时间戳秒与毫秒均能格式化`() {
        val now = 1_790_000_000_000L // 2026-09-ish
        val twoHoursAgoSec = (now - 2 * 3_600_000L) / 1000
        assertEquals("2小时前", ReviewEngineImpl.formatReviewTime(twoHoursAgoSec, now))
        assertEquals("2小时前", ReviewEngineImpl.formatReviewTime(now - 2 * 3_600_000L, now))
        assertEquals("刚刚", ReviewEngineImpl.formatReviewTime(now, now))
        val fixed = ReviewEngineImpl.formatReviewTime(1_700_000_000_000L, now)
        assertFalse(fixed.contains("小时前"))
        assertTrue(fixed.matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")))
    }

    @Test
    fun `从图片点击动作中提取评论 URL`() {
        val gy = "showCmt('https://v7.qingtian618.com/get_para_review?book_id=a&item_id=b&para=1&source=番茄', '番茄' ,'段评')"
        assertEquals(
            "https://v7.qingtian618.com/get_para_review?book_id=a&item_id=b&para=1&source=番茄",
            extractReviewActionUrl(gy),
        )
        val my = "openReview('http://moyue.app/get_para_review?book_id=1&item_id=2&para=3&source=x','墨阅','段评')"
        assertEquals(
            "http://moyue.app/get_para_review?book_id=1&item_id=2&para=3&source=x",
            extractReviewActionUrl(my),
        )
        assertNull(extractReviewActionUrl("javascript:void(0)"))
    }

    private fun normalize(raw: String): String = ReviewEngineImpl.normalizeReviewContent(raw)
}
