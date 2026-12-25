package net.maxeo.casadoc.edit

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PagesGoalTest {
    /** Scritto e riletto è lo stesso, anche con spazi e a capo nei nomi. */
    @Test fun survivesWriting() {
        for (goal in listOf(PagesGoal.New(NewPlace.Documents(null)), PagesGoal.New(NewPlace.Documents("abc")), PagesGoal.New(NewPlace.Phone(File("/storage/a b\nc/è"), File("/storage"))),
            PagesGoal.Attach("doc 1"), PagesGoal.Append("doc", "item"), PagesGoal.Append(null, "/data/a + b.pdf"))) assertEquals(goal, PagesGoal.decode(goal.encoded()))
    }
}
