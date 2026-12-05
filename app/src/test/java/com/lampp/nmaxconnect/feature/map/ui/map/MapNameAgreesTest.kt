package com.lampp.nmaxconnect.feature.map.ui.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class MapNameAgreesTest {
    private val resolver: MapTapResolver by lazy {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        unsafe.allocateInstance(MapTapResolver::class.java) as MapTapResolver
    }

    @Test
    fun nameAgrees_matchesExactAndNormalizedSpellingVariants() {
        assertTrue(resolver.nameAgrees("Starbucks", "starbucks"))
        assertTrue(resolver.nameAgrees("Café Joe's, LLC", "Cafe Joe"))
        assertTrue(resolver.nameAgrees("Barnes & Noble", "Barnes and Noble"))
    }

    @Test
    fun nameAgrees_matchesDescriptorTails() {
        assertTrue(resolver.nameAgrees("CVS", "CVS Pharmacy"))
        assertTrue(resolver.nameAgrees("Circle K", "Circle K | Gas Station"))
        assertTrue(resolver.nameAgrees("Wells Fargo", "Wells Fargo Bank"))
    }

    @Test
    fun nameAgrees_treatsTownWordsFromAddressAsGeneric() {
        // Without the city from the address, "FIT" alone is too short to claim "FIT House Davis".
        assertFalse(resolver.nameAgrees("FIT House", "FIT House Davis"))
        assertTrue(resolver.nameAgrees("FIT House", "FIT House Davis", "239 G St, Davis, CA 95616"))
    }

    @Test
    fun nameAgrees_matchesDistinctiveOverlapAndRejectsGenericOnlyMatches() {
        assertTrue(resolver.nameAgrees("The Local by Dunloe Brewing", "Dunloe Brewing - The Local"))
        assertFalse(resolver.nameAgrees("Russell Park Apartments", "Orchard Park Apartments"))
        assertFalse(resolver.nameAgrees("Havana Mini Mart", "Kobe Mini Mart"))
    }

    @Test
    fun nameAgrees_returnsFalseForNullOrBlankInputs() {
        assertFalse(resolver.nameAgrees("CVS", null))
        assertFalse(resolver.nameAgrees("CVS", "   "))
        assertFalse(resolver.nameAgrees("   ", "CVS"))
    }
}
