package org.tarasec.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PendingLinkRulesTest {
    private val origin: (String) -> String? = { a -> if (a.startsWith("http")) a.trimEnd('/') else "http://" + a.trimEnd('/') }

    @Test fun enteredAddressIsKeptWithoutAName() {
        assertEquals(listOf(PendingLink("100.68.126.0")), PendingLinkRules.add(emptyList(), " 100.68.126.0/ "))
    }

    @Test fun blankAddressIsNotKept() {
        assertEquals(emptyList<PendingLink>(), PendingLinkRules.add(emptyList(), "  "))
    }

    @Test fun reEnteringAnAddressKeepsOneEntryAndItsName() {
        val named = PendingLinkRules.add(emptyList(), "100.68.126.0", "dbserver1")
        assertEquals(listOf(PendingLink("100.68.126.0", "dbserver1")), PendingLinkRules.add(named, "100.68.126.0"))
    }

    @Test fun aNameFromDiscoveryIsAdded() {
        val list = PendingLinkRules.add(emptyList(), "db.example.org")
        assertEquals(listOf(PendingLink("db.example.org", "dbserver1")), PendingLinkRules.add(list, "DB.example.org", "dbserver1"))
    }

    @Test fun removeForgetsOnlyThatAddress() {
        val list = PendingLinkRules.add(PendingLinkRules.add(emptyList(), "10.0.0.1"), "10.0.0.2")
        assertEquals(listOf(PendingLink("10.0.0.2")), PendingLinkRules.remove(list, "10.0.0.1/"))
    }

    @Test fun anAddressThatIsLinkedIsNotShownAsPending() {
        val list = PendingLinkRules.add(PendingLinkRules.add(emptyList(), "100.68.126.0"), "100.68.67.5")
        assertEquals(listOf(PendingLink("100.68.67.5")), PendingLinkRules.visible(list, listOf("http://100.68.126.0"), origin))
    }

    @Test fun aStepOutcomeIsKeptOnTheEntry() {
        val list = PendingLinkRules.note(PendingLinkRules.add(emptyList(), "100.68.126.0", "dbserver1"), "100.68.126.0/", "Request created")
        assertEquals(listOf(PendingLink("100.68.126.0", "dbserver1", "Request created")), list)
        assertEquals("Request created", PendingLinkRules.add(list, "100.68.126.0").single().lastStep)
    }

    @Test fun aStepOutcomeForAnUnlistedAddressIsIgnored() {
        val list = PendingLinkRules.add(emptyList(), "10.0.0.1")
        assertEquals(list, PendingLinkRules.note(list, "10.0.0.2", "failed"))
    }

    @Test fun theListIsBounded() {
        var list = emptyList<PendingLink>()
        repeat(PendingLinkRules.MAX + 5) { list = PendingLinkRules.add(list, "10.0.0.$it") }
        assertEquals(PendingLinkRules.MAX, list.size)
        assertEquals("10.0.0.${PendingLinkRules.MAX + 4}", list.last().address)
    }
}
