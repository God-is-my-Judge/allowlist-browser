package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrequentTest {
    private val day = 20_000L
    private var clock = 1_000L
    private fun Frequent.at(d: Long, url: String, title: String = "") = visit(url, title, d, clock++)

    @Test fun aSiteUsedEveryDayBeatsOneDayOfManyVisits() {
        var f = Frequent()
        for (d in 0 until 14) f = f.at(day + d, "https://worship.example/album", "Album")
        repeat(60) { f = f.at(day + 13, "https://m.youtube.com/watch?v=$it") }
        assertEquals(listOf("worship.example", "m.youtube.com"), f.top(day + 13).map { it.host })
        // YouTube on most days catches up.
        for (d in 14 until 28) { f = f.at(day + d, "https://m.youtube.com/"); f = f.at(day + d, "https://m.youtube.com/") }
        assertEquals("m.youtube.com", f.top(day + 27).first().host)
    }

    @Test fun recentDaysCountMoreAndOldOnesFade() {
        val f = Frequent().at(day, "https://a.example/").at(day + 20, "https://b.example/")
        assertEquals(listOf("b.example", "a.example"), f.top(day + 20).map { it.host })
        assertEquals(1.0, f.score("b.example", day + 20), 1e-9)
        assertTrue(f.score("a.example", day + 20) < 0.5)
        assertEquals("four weeks on, gone", listOf("b.example"), f.top(day + 28).map { it.host })
        assertEquals(emptyList<Frequent.Item>(), f.top(day + 48))
    }

    @Test fun eachSiteOpensItsFrontPageNamedForTheSite() {
        var f = Frequent()
        f = f.at(day, "https://m.youtube.com/", "YouTube")
        repeat(6) { f = f.at(day, "https://m.youtube.com/watch?v=1", "Zelda - All Memories - YouTube") }
        f = f.at(day, "https://m.youtube.com/watch?v=2", "Hymns live - YouTube")
        assertEquals("not the video watched most", Frequent.Item("m.youtube.com", "https://m.youtube.com/", "YouTube"), f.top(day).single())
        // As visited most recently: the www. host, the port.
        assertEquals("https://www.example.org/", Frequent.frontPage("https://www.example.org/a/b?c=d#e"))
        assertEquals("http://localhost:8765/", Frequent.frontPage("http://localhost:8765/auto.html"))
    }

    @Test fun aSitesNameIsWhatItsTitlesShareElseItsFrontPagesTitle() {
        fun page(url: String, title: String) = Frequent.Page(url, title, 1, 0)
        val front = "https://www.blueletterbible.org/"
        assertEquals("Blue Letter Bible", Frequent.name(listOf(page("${front}a", "John 3 (KJV) - Blue Letter Bible"),
            page("${front}b", "Search | Bible Search \u2014 Blue Letter Bible")), front))
        assertEquals("one page: its front page's own title", "Bible Search and Study Tools - Blue Letter Bible",
            Frequent.name(listOf(page(front, "Bible Search and Study Tools - Blue Letter Bible")), front))
        assertEquals("the same title twice is one title", "", Frequent.name(listOf(page("${front}a", "Same - A"), page("${front}b", "Same - A")), front))
        assertEquals("nothing shared, front page not visited: the host shows", "",
            Frequent.name(listOf(page("${front}a", "One - A"), page("${front}b", "Two - B")), front))
        assertEquals("a hyphen inside a word isn't a separator", "",
            Frequent.name(listOf(page("${front}a", "Long-suffering"), page("${front}b", "Well-suffering")), front))
    }

    @Test fun whereTheFrontPageDoesntOpenTheMostVisitedPageDoes() {
        var f = Frequent()
        repeat(3) { f = f.at(day, "https://www.worship.example/album", "Album") }
        f = f.at(day, "https://worship.example/shop", "Shop")
        val noFront = { url: String -> !url.endsWith(".example/") }
        assertEquals(Frequent.Item("worship.example", "https://www.worship.example/album", "Album"), f.top(day, allowed = noFront).single())
        assertEquals("a page the list doesn't open is skipped", "https://worship.example/shop",
            f.top(day) { noFront(it) && !it.endsWith("album") }.single().url)
        assertEquals("no page opens: the site is left out", emptyList<Frequent.Item>(), f.top(day) { false })
    }

    @Test fun oneVisitADayCountsAsADayAndTiesGoToVisits() {
        var f = Frequent().at(day, "https://a.example/").at(day, "https://a.example/")
        f = f.at(day, "https://b.example/")
        assertEquals(f.score("a.example", day), f.score("b.example", day), 1e-9)
        assertEquals(listOf("a.example", "b.example"), f.top(day).map { it.host })
    }

    @Test fun pagesVisitedOnceFallOffAndTheFavouriteStays() {
        var f = Frequent()
        repeat(5) { f = f.at(day, "https://m.youtube.com/") }
        repeat(30) { f = f.at(day, "https://m.youtube.com/shorts/$it"); f = f.at(day, "https://m.youtube.com/") }
        val site = f.sites.getValue("m.youtube.com")
        assertEquals(Frequent.PAGES, site.pages.size)
        assertEquals("https://m.youtube.com/", f.top(day).single().url)
    }

    @Test fun titlesUpdateWithoutCountingAVisit() {
        val f = Frequent().at(day, "https://m.youtube.com/watch?v=1", "YouTube")
        val g = f.retitle("https://m.youtube.com/watch?v=1", "A song\tlive")
        fun Frequent.title() = sites.getValue("m.youtube.com").pages.single().title
        assertEquals("A song live", g.title())
        assertEquals(1, g.sites.getValue("m.youtube.com").visits)
        assertEquals(f, f.retitle("https://m.youtube.com/watch?v=2", "Other"))
        assertEquals("a blank title keeps the old one", "A song live", g.at(day, "https://m.youtube.com/watch?v=1", "").title())
    }

    @Test fun onlyWebPagesAndTheMostRecentSitesAreKept() {
        assertEquals(Frequent(), Frequent().at(day, "about:blank"))
        var f = Frequent()
        repeat(Frequent.MAX_SITES + 5) { f = f.at(day, "https://site$it.example/") }
        assertEquals(Frequent.MAX_SITES, f.sites.size)
        assertTrue("site0.example" !in f.sites)
    }

    @Test fun theClockGoingBackStillCountsTheDay() {
        val f = Frequent().at(day + 5, "https://a.example/").at(day + 3, "https://a.example/")
        assertEquals(1.0 + (1.0 - 0.75 * 2 / 28), f.score("a.example", day + 5), 1e-9)
    }

    @Test fun aRemovedSiteStaysOffUntilUndoneAndKeepsItsPlace() {
        var f = Frequent().at(day, "https://a.example/").at(day, "https://a.example/x").at(day, "https://b.example/")
        f = f.hide("a.example")
        assertEquals(listOf("b.example"), f.top(day).map { it.host })
        repeat(5) { f = f.at(day + 1, "https://a.example/") }
        assertEquals("visits don't bring it back", listOf("b.example"), f.top(day + 1).map { it.host })
        assertEquals(f, Frequent.decode(f.encode()))
        assertEquals("Undo: back in its place", listOf("a.example", "b.example"), f.unhide("a.example").top(day + 1).map { it.host })
        var many = Frequent()
        for (n in 0..Frequent.MAX_HIDDEN) many = many.hide("s$n.example")
        assertEquals(Frequent.MAX_HIDDEN, many.hidden.size)
        assertEquals("the latest kept", "s${Frequent.MAX_HIDDEN}.example", many.hidden.last())
    }

    @Test fun savedAndRead() {
        var f = Frequent()
        f = f.at(day, "https://a.example/one", "One").at(day + 2, "https://a.example/two", "Two words")
        f = f.at(day + 2, "https://b.example/", "")
        assertEquals(f, Frequent.decode(f.encode()))
        assertEquals(Frequent(), Frequent.decode("site x\npage 1 2 https://y.example/\nnonsense"))
        val damaged = Frequent.decode("site a.example 1 1 1 1\npage 1 1 https://elsewhere.example/\tNo\n")
        assertEquals("a page from another site is dropped", emptyList<Frequent.Page>(), damaged.sites.getValue("a.example").pages)
    }

    @Test fun frequentComesFirstByDefault() {
        assertEquals(listOf(StartFirst.FREQUENT, StartFirst.BOOKMARKS, StartFirst.SITES), StartFirst.of(null).order())
        assertEquals(StartFirst.FREQUENT, StartFirst.of("unknown"))
    }

    @Test fun theChosenSectionComesFirst() {
        assertEquals(listOf(StartFirst.BOOKMARKS, StartFirst.SITES, StartFirst.FREQUENT), StartFirst.of("bookmarks").order())
        assertEquals(listOf(StartFirst.FREQUENT, StartFirst.BOOKMARKS, StartFirst.SITES), StartFirst.of("frequent").order())
        assertEquals(listOf(StartFirst.SITES, StartFirst.BOOKMARKS, StartFirst.FREQUENT), StartFirst.of("sites").order())
    }
}
