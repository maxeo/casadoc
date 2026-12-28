package net.maxeo.casadoc.vault

import net.maxeo.casadoc.vault.VaultSetup.Goal
import net.maxeo.casadoc.vault.VaultSetup.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** I passi per crearla: non c'è una strada che salti la verifica del codice o l'avviso di chi non lo vuole. */
class VaultSetupTest {
    private fun atCode(level: VaultLevel = VaultLevel.RECOMMENDED) = VaultSetup().apply {
        next()
        this.level = level
        next()
        if (level == VaultLevel.MAXIMUM) {
            password.write("una frase lunga", "una frase lunga")
            next()
        }
        assertEquals(Step.CODE, step)
    }

    private fun VaultSetup.copyGroups() = code!!.text.split("-").let { parts -> groups.forEachIndexed { i, g -> type(i, parts[g].lowercase() + " ") } }

    @Test fun withTheCode() {
        val s = atCode()
        assertNull(s.plan)
        s.makeCode()
        assertNull(s.plan)
        s.next()
        assertEquals(Step.CHECK, s.step)
        assertNull("non basta averlo visto", s.plan)
        s.copyGroups()
        assertNull("né averlo scritto", s.plan)
        assertTrue(s.verify())
        assertEquals(VaultLevel.RECOMMENDED, s.plan!!.level)
        assertSame(s.code, s.plan!!.code)
        assertNull(s.plan!!.password)
        s.done()
        assertEquals(Step.READY, s.step)
        assertNull(s.code)
        assertNull(s.plan)
    }

    @Test fun withoutTheCodeOnlyAfterTheWarning() {
        val s = atCode()
        assertThrows(IllegalStateException::class.java) { s.accept() }
        s.next()
        assertEquals("avanti non salta la scelta", Step.CODE, s.step)
        assertNull(s.plan)
        s.refuse()
        assertTrue(s.warning)
        assertNull(s.plan)
        s.reconsider()
        assertThrows(IllegalStateException::class.java) { s.accept() }
        assertNull(s.plan)
        s.refuse()
        s.accept()
        assertNotNull(s.plan)
        assertNull(s.plan!!.code)
    }

    /** Dopo aver rinunciato si cambia idea: allora conta solo il codice, ricontrollato. */
    @Test fun changingIdeaForgetsTheRisk() {
        val s = atCode()
        s.refuse()
        s.accept()
        s.makeCode()
        assertNull(s.plan)
    }

    @Test fun everyWalkEndsWithACheckOrAWarning() {
        // tutte le strade di sei mosse: quando c'è qualcosa da creare, o il codice è verificato o il rischio è stato letto
        val moves = listOf<Pair<String, (VaultSetup) -> Unit>>("avanti" to { it.next() }, "indietro" to { it.back() }, "codice" to { it.makeCode() }, "senza" to { it.refuse() },
            "accetta" to { it.accept() }, "ripensa" to { it.reconsider() }, "copia" to { it.copyGroups() }, "verifica" to { it.verify() })
        var made = 0
        fun walk(path: List<Int>) {
            val s = VaultSetup()
            var warned = false
            var copied = false
            for (i in path) {
                val step = s.step
                val warning = s.warning
                if (runCatching { moves[i].second(s) }.isFailure) return
                if (moves[i].first == "accetta") warned = warning
                if (moves[i].first == "verifica") copied = step == Step.CHECK
            }
            s.plan?.let {
                made++
                assertTrue(path.joinToString { moves[it].first }, if (it.code == null) warned else copied)
            }
            if (path.size < 7) for (i in moves.indices) walk(path + i)
        }
        walk(listOf(0, 0))
        assertTrue("$made", made > 10)
    }

    @Test fun wrongGroups() {
        val s = atCode()
        s.makeCode()
        s.next()
        s.copyGroups()
        val right = s.typed[1]
        s.type(1, "ZZZZ")
        assertFalse(s.verify())
        assertEquals(1, s.wrong)
        assertNull(s.plan)
        s.type(1, right)
        assertNull(s.wrong)
        assertTrue(s.verify())
    }

    /** Tornando a rivederlo il codice è lo stesso: potrebbe essere già stampato. */
    @Test fun theSameCodeGoingBack() {
        val s = atCode()
        s.makeCode()
        val code = s.code
        val groups = s.groups
        s.next()
        s.type(0, "ABCD")
        assertTrue(s.back())
        assertEquals(Step.SHOW, s.step)
        assertSame(code, s.code)
        assertTrue(s.back())
        s.makeCode()
        assertSame(code, s.code)
        s.next()
        assertEquals(listOf("", ""), s.typed.toList())
        assertEquals(groups, s.groups)
        assertEquals(2, groups.toSet().size)
    }

    @Test fun passwordForMaximumOnly() {
        val s = VaultSetup()
        s.next()
        s.level = VaultLevel.MAXIMUM
        s.next()
        assertEquals(Step.PASSWORD, s.step)
        s.password.write("corta", "corta")
        s.next()
        assertEquals(PasswordDraft.Problem.SHORT, s.password.problem)
        s.password.write("abbastanza", "abbastanze")
        s.next()
        assertEquals(PasswordDraft.Problem.DIFFERENT, s.password.problem)
        assertEquals(Step.PASSWORD, s.step)
        s.password.write(again = "abbastanza")
        assertNull(s.password.problem)
        s.next()
        s.refuse()
        s.accept()
        assertEquals("abbastanza", s.plan!!.password)
        // scesi di livello la password scritta non conta
        s.back()
        s.back()
        s.level = VaultLevel.EASY
        assertNull(s.plan!!.password)
        s.forget()
        assertEquals("", s.password.first)
        assertNull(s.plan)
    }

    @Test fun aCodeForOneThatExists() {
        val add = VaultSetup(Goal.ADD_CODE)
        assertEquals(Step.CODE, add.step)
        assertFalse("il primo passo: si esce", add.back())
        val new = VaultSetup(Goal.NEW_CODE)
        assertEquals(Step.SHOW, new.step)
        assertFalse(new.back())
        new.next()
        assertNull(new.plan)
        new.copyGroups()
        assertTrue(new.verify())
        assertSame(new.code, new.plan!!.code)
    }

    @Test fun whatIsWrongInACode() {
        val code = RecoveryCode.create().text
        assertNull(CodeMistake.of(code))
        assertNull(CodeMistake.of(code.lowercase().replace("-", " ")))
        assertEquals(CodeMistake.Length(0), CodeMistake.of(""))
        assertEquals(CodeMistake.Length(27), CodeMistake.of(code.dropLast(1)))
        val other = if (code[0] == '3') '4' else '3'
        assertNotEquals(code[0], other)
        // il primo carattere vale solo due bit utili, e i due di controllo scoprono gli altri: uno su mille può sfuggire, questi no
        assertEquals(CodeMistake.Typo, CodeMistake.of("U" + code.drop(1)))
    }
}
