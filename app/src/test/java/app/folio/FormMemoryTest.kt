package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormMemoryTest {
    @Test fun answersComeBackForTheSameKindOfField() {
        var saved = ""
        val m = FormMemory(null) { saved = it }
        m.remember("First name", "Rohan")
        m.remember("Email", "me@example.com")
        assertEquals(listOf("Rohan"), m.suggest("first_name", ""))
        assertEquals(listOf("Rohan"), m.suggest("FirstName2", "ro"))
        // another field offers it only once two letters are typed
        assertEquals(emptyList<String>(), m.suggest("Guardian", "R"))
        assertEquals(listOf("Rohan"), m.suggest("Guardian", "Ro"))
        // it survives a restart
        assertEquals(listOf("me@example.com"), FormMemory(saved) {}.suggest("E-mail", ""))
    }

    @Test fun newestFirstAndNoRepeats() {
        val m = FormMemory(null) {}
        for (v in listOf("A1", "B2", "A1", "C3")) m.remember("City", v)
        assertEquals(listOf("C3", "A1", "B2"), m.suggest("city", ""))
        assertEquals(listOf("A1"), m.suggest("city", "a"))
    }

    @Test fun longAndManyLineAnswersAreNotKept() {
        val m = FormMemory(null) {}
        m.remember("Notes", "line one\nline two")
        m.remember("Notes", "x".repeat(200))
        assertTrue(m.isEmpty)
        m.remember("Notes", "short")
        m.forget()
        assertTrue(m.isEmpty)
    }
}
