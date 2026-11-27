package com.feldman.scholix.ui

import org.junit.Assert.*
import org.junit.Test

class MoeWebSessionTest {
    @Test fun onlyEducationHostsAreReset() {
        assertTrue(MoeWebSession.isMoeHost("lgn.edu.gov.il"))
        assertTrue(MoeWebSession.isMoeHost("WEBTOP.smartschool.co.il."))
        assertTrue(MoeWebSession.isMoeHost("timetable.shahaf.info"))
        assertFalse(MoeWebSession.isMoeHost("login.microsoftonline.com"))
        assertFalse(MoeWebSession.isMoeHost("lemida.biu.ac.il"))
        assertFalse(MoeWebSession.isMoeHost("accounts.google.com"))
        assertFalse(MoeWebSession.isMoeHost("gov.il"))
        assertFalse(MoeWebSession.isMoeHost("notedu.gov.il"))
        assertFalse(MoeWebSession.isMoeHost(null))
    }
    @Test fun cookieNamesComeFromTheHeaderWithoutValues() {
        assertEquals(listOf("a", "b_c"), MoeWebSession.cookieNames("a=1; b_c=x=y; a=2"))
        assertEquals(emptyList<String>(), MoeWebSession.cookieNames(null))
    }
    @Test fun expiriesStopAtTheEducationParentDomain() {
        val values = MoeWebSession.expiries("sid", "lgn.edu.gov.il")
        assertTrue(values.all { it.startsWith("sid=; Max-Age=0") })
        assertTrue(values.any { it.endsWith("Domain=.lgn.edu.gov.il") })
        assertTrue(values.any { it.endsWith("Domain=.edu.gov.il") })
        assertFalse(values.any { it.contains("Domain=.gov.il") })
        assertFalse(values.any { it.contains("Domain=.il") })
    }
}
