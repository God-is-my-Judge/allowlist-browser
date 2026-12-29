package com.example.allowlistbrowser

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ScheduleTimeTest {
    private val utc = Instant.parse("2026-12-28T17:00:00Z")
    private val now = utc.atZone(ZoneId.of("America/Los_Angeles"))
    private val timed = Allowlist.Entry("timed.test")
    private val always = Allowlist.Entry("always.test")
    private val group = TimeGroup("Video", emptyList(), DailyLimit(1, 0))
    private val settings = Settings(listOf(timed, always), home = "", timeGroups = listOf(group),
        hours = mapOf(timed.host to group.name))

    @Test fun sameBootIncludesSleepAndSurvivesAProcessRestart() {
        val sample = TimeSample(utc.toEpochMilli(), 12_345L, 9)
        val later = Waiting.Clock(12_345L + 86_400_000L, 9)
        assertEquals(utc.plusSeconds(86_400L), TimeSample.restore(sample.encode(), later)?.read(later))
        assertNull(sample.read(Waiting.Clock(12_344L, 9)))
        assertNull(TimeSample.restore(sample.encode(), later.copy(boot = 10)))
        assertNull(TimeSample.restore(sample.copy(boot = -1).encode(), later.copy(boot = -1)))
        assertNull(TimeSample.restore("corrupt", later))
        assertNull(TimeSample.restore("0 0 9", later))
    }

    @Test fun unknownTimeClosesOnlyTimeDependentRoutesAndHoldsPauses() {
        val pause = Allowlist.Entry("pause.test")
        val rules = settings.copy(sites = settings.sites + pause, generalAccessGroup = group.name,
            siteBlockUntil = mapOf(pause to utc.plusSeconds(2)))
        val policy = rules.policy { null }
        assertTrue(policy.allowsPage("https://always.test/"))
        assertFalse(policy.generalAccessOpen())
        for (host in listOf(timed.host, pause.host, "unlisted.test")) {
            val url = "https://$host/"
            assertEquals(ScheduleTime.UNAVAILABLE, policy.pageProblem(url))
            assertFalse(policy.allowsPart(url))
            assertFalse(policy.allowsDownload(url))
            assertFalse(policy.allowsFrame(url))
        }
        assertFalse(rules.policy { now }.allowsPage("https://pause.test/"))
        assertTrue(rules.policy { now.plusSeconds(2) }.allowsPage("https://pause.test/"))
    }

    @Test fun offlineRestartKeepsOnlyEligibleClosedTabsAndNeverLoadsThem() {
        val policy = settings.policy { null }
        val url = "https://timed.test/"
        assertNull(policy.nextOpening(url))
        assertTrue(policy.keepClosedTab(url))
        assertFalse(policy.allowsPage(url))
        assertFalse(policy.keepClosedTab("https://other.test/"))
        assertFalse(settings.copy(blockedSites = listOf(timed)).policy { null }.keepClosedTab(url))
        val general = settings.copy(generalAccessGroup = group.name)
        assertTrue(general.policy { null }.keepClosedTab("https://other.test/"))
        assertFalse(general.policy(GeneralAccessPause.UntilPin) { null }.keepClosedTab("https://other.test/"))
    }

    @Test fun zoneChangesCannotRefillTimeEvenOnAnotherCalendarDayOrAfterRestart() {
        val first = DailyLimits(settings, now.toLocalDate(), asOf = now)
        first.update(listOf("https://timed.test/"), 100L, now)
        first.update(emptyList(), 60_100L, now.plusMinutes(1))
        val tokyo = now.plusHours(2).withZoneSameInstant(ZoneId.of("Asia/Tokyo"))
        assertNotEquals(now.toLocalDate(), tokyo.toLocalDate())
        val restored = DailyLimits(settings, tokyo.toLocalDate(), first.encode(), asOf = tokyo)
        assertEquals(0, restored.remainingMinutes(group.name))
        first.update(emptyList(), 60_100L, tokyo)
        assertEquals(restored.encode(), first.encode())
        val back = tokyo.withZoneSameInstant(now.zone)
        restored.update(emptyList(), 60_100L, back)
        assertEquals(0, restored.remainingMinutes(group.name))
        val midnight = back.toLocalDate().plusDays(1).atStartOfDay(back.zone)
        restored.update(emptyList(), 60_100L, midnight)
        assertEquals(1, restored.remainingMinutes(group.name))
    }

    @Test fun proxyCorrectsWallClockUsesZoneTransitionsAndWithholdsTimedHostsWithoutTime() {
        val projection = ProxyTime(now, -86_400_000L)
        assertTrue(projection.matches(ProxyTime(now.plusHours(1), -86_400_200L)))
        assertFalse(projection.matches(ProxyTime(now, 0)))
        assertFalse(projection.matches(projection.copy(at = now.withZoneSameInstant(ZoneId.of("UTC")))))
        val script = projection.script()
        assertTrue(script.contains("Date.now()+(-86400000)"))
        assertTrue(script.contains("getUTCHours()"))
        assertTrue(script.contains("o=-28800"))
        assertTrue(script.contains("o=-25200"))
        val pac = GeckoConfig.pac(settings.sites, timedAllows = listOf(group to listOf(timed)), clock = null)
        assertTrue(pac.indexOf("'timed.test'") < pac.indexOf("return 'PROXY"))
        assertTrue(pac.indexOf("return 'PROXY") < pac.indexOf("'always.test'"))
    }

    @Test fun offlineGridRejectsAmbiguousFixes() {
        val map = File("src/main/assets/zone-map.bin").inputStream().use { ZoneMap(it) }
        assertEquals("America/Los_Angeles", map.lookup(34.05, -118.24, 2500f)?.id)
        assertEquals("America/New_York", map.lookup(40.758, -73.987, 2500f)?.id)
        assertEquals("Asia/Tokyo", map.lookup(35.67, 139.65, 2000f)?.id)
        assertEquals("Europe/London", map.lookup(51.50, -0.13, 3000f)?.id)
        assertEquals("Asia/Kathmandu", map.lookup(27.71, 85.32, 2000f)?.id)
        assertNull(map.lookup(40.0, -114.04, 15_000f)) // Utah and Nevada
        assertNull(map.lookup(0.0, -140.0, 2000f))
        assertNull(map.lookup(45.0, 1.0, 100_000f))
        assertNull(map.lookup(Double.NaN, 0.0, 1f))
    }

    @Test fun codeIntervalIsReservedForOneActionOnly() {
        val target = "zone:true:Asia/Tokyo"
        assertTrue(Totp.canReserve(7, 6, 7, target, target))
        assertFalse(Totp.canReserve(7, 6, 7, target, "zone:false:Asia/Tokyo"))
        assertFalse(Totp.canReserve(7, 6, 7, "site.test", target))
        assertFalse(Totp.canReserve(7, 7, 7, target, target))
    }

    @Test fun afterARestartAnEarlierNetworkTimeIsNotTakenOnItsWord() {
        val known = utc.toEpochMilli()
        assertTrue(TimeSample.wentBack(known - 86_400_000L, known))
        assertTrue(TimeSample.wentBack(known - 3_600_000L, known))
        assertFalse("the clocks differ a little", TimeSample.wentBack(known - 60_000L, known))
        assertFalse(TimeSample.wentBack(known + 86_400_000L, known))
        assertFalse("nothing known yet", TimeSample.wentBack(known, 0L))
        // The floor comes from an earlier version's sample too, although that boot is over.
        val sample = TimeSample(known, 12_345L, 9).encode()
        assertNull(TimeSample.restore(sample, Waiting.Clock(20_000L, 10)))
        assertEquals(known, TimeSample.utcOf(sample))
        assertEquals(0L, TimeSample.utcOf("corrupt"))
        assertEquals(0L, TimeSample.utcOf(null))
    }

    @Test fun goingBackToADayKeepsItsMinutesSpent() {
        val url = "https://timed.test/"
        val first = DailyLimits(settings, now.toLocalDate(), asOf = now)
        first.update(listOf(url), 0L, now)
        first.update(emptyList(), 60_000L, now.plusMinutes(1))
        val earlier = now.minusDays(1)
        val back = DailyLimits(settings, earlier.toLocalDate(), first.encode(), asOf = earlier)
        assertEquals(0, back.remainingMinutes(group.name))
        assertFalse(settings.policy(limits = back) { earlier }.allowsPage(url))
        // Saved and read again on the earlier day, then midnight comes: a new day's minutes.
        val again = DailyLimits(settings, earlier.toLocalDate(), back.encode(), asOf = earlier.plusHours(1))
        assertEquals(0, again.remainingMinutes(group.name))
        assertEquals(1, DailyLimits(settings, now.toLocalDate(), again.encode(), asOf = now).remainingMinutes(group.name))
        assertEquals("damaged", 1, DailyLimits(settings, now.toLocalDate(), "soon\n", asOf = now).remainingMinutes(group.name))
    }
}
