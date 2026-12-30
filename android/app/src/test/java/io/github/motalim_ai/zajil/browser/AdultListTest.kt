package io.github.motalim_ai.zajil.browser

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultListTest {
    private fun list(vararg domains: String): AdultList {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            domains.map { AdultList.shaPrefix(it) }.sorted().forEach { data.writeLong(it) }
        }
        return AdultList.read(ByteArrayInputStream(out.toByteArray()))
    }

    @Test
    fun a_listed_domain_and_its_subdomains_are_blocked() {
        val adult = list("blocked-example.com", "www.only-www.example.net")
        assertTrue(adult.matches("blocked-example.com"))
        assertTrue(adult.matches("www.blocked-example.com"))
        assertTrue(adult.matches("deep.sub.blocked-example.com"))
        assertTrue(adult.matches("BLOCKED-EXAMPLE.COM."))
        assertTrue(adult.matches("www.only-www.example.net"))
        assertFalse(adult.matches("only-www.example.net"))
        assertFalse(adult.matches("example.com"))
        assertFalse(adult.matches("notblocked-example.com"))
        assertFalse(adult.matches("com"))
        assertFalse(adult.matches(""))
        assertEquals(2, adult.size)
    }

    @Test
    fun the_guard_is_on_by_default_and_can_be_turned_off() {
        val settings = GuardSettings()
        assertTrue(settings.active(Guard.Adult, "anything.example"))
        val off = settings.copy(on = settings.on - Guard.Adult)
        assertFalse(off.active(Guard.Adult, "anything.example"))
    }
}
