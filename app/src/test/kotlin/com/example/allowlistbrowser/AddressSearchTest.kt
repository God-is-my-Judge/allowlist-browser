package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressSearchTest {
    @Test fun braveComesRightAfterAddressOnly() {
        assertEquals(listOf("Address only", "Brave Search", "DuckDuckGo", "Google"), AddressSearch.entries.map { it.label })
    }

    @Test fun braveSearchesOnlyDuringGeneralAccess() {
        assertEquals("https://search.brave.com/search?q=psalm+23", AddressSearch.BRAVE.destination("psalm 23", generalOpen = true))
        assertEquals("psalm 23", AddressSearch.BRAVE.destination("psalm 23", generalOpen = false))
        assertEquals("example.org", AddressSearch.BRAVE.destination("example.org", generalOpen = true))
    }

    @Test fun savedChoicesSurviveTheNewOrder() {
        assertEquals(AddressSearch.DUCKDUCKGO, AddressSearch.from("DUCKDUCKGO"))
        assertEquals(AddressSearch.BRAVE, AddressSearch.from("BRAVE"))
        assertEquals(AddressSearch.BRAVE, AddressSearch.from(null))
        assertEquals(AddressSearch.OFF, AddressSearch.from("OFF"))
        assertEquals(AddressSearch.OFF, AddressSearch.from("unknown"))
        assertEquals("psalm 23", AddressSearch.from("OFF").destination("psalm 23", generalOpen = true))
    }
}
