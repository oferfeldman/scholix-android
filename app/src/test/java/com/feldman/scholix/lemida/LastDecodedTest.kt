package com.feldman.scholix.lemida

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class LastDecodedTest {
    @Test fun theSameSavedTextIsDecodedOnceAndGivesBackTheSameList() {
        var decodes = 0
        val cache = LastDecoded { raw: String -> decodes++; LemidaParser.decode(raw) }
        val saved = """[{"id":"101:assign:9","courseId":101,"course":"Synthetic course","title":"Exercise 1","type":"assign","url":"https://lemida.biu.ac.il/mod/assign/view.php?id=9","due":""}]"""
        val first = cache.of(saved)
        // An equal copy of the text, as preferences give after reloading from disk.
        val second = cache.of(String(saved.toCharArray()))
        assertSame(first, second)
        assertEquals(1, decodes)
    }

    @Test fun changedTextIsDecodedAgain() {
        var decodes = 0
        val cache = LastDecoded { raw: String -> decodes++; LemidaMaterial.decode(raw) }
        val before = cache.of("[]")
        val after = cache.of("""[{"id":"m1","courseId":1,"course":"Synthetic","title":"Slides","type":"resource","url":"https://lemida.biu.ac.il/mod/resource/view.php?id=1"}]""")
        assertNotSame(before, after)
        assertEquals(2, decodes)
    }
}
