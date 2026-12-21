package com.nuvio.tv.livetv.mui

import com.nuvio.tv.livetv.crash.AddFromPhoneServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gate A (Surface 6 spec section 8): step machine, guide-skip rule, origin return,
 * validation parity and the strict token fork. Pure JVM. */
class FirstRunStateMachineTest {

    private fun machine(origin: FirstRunOrigin = FirstRunOrigin.LIVE_TV, existing: Boolean = false) =
        FirstRunStateMachine(origin, existing, allowPhoneEditDetails = false)

    @Test
    fun `welcome only with no playlist`() {
        assertEquals(FirstRunStep.Welcome, machine(existing = false).state.step)
        assertEquals(FirstRunStep.SourceChoice, machine(existing = true).state.step)
    }

    @Test
    fun `welcome to source choice to form`() {
        val m = machine()
        m.onGetStarted()
        assertEquals(FirstRunStep.SourceChoice, m.state.step)
        m.onSelectSource(FirstRunSource.XTREAM)
        assertEquals(FirstRunStep.Form(FirstRunSource.XTREAM), m.state.step)
    }

    @Test
    fun `phone source goes to from phone`() {
        val m = machine()
        m.onGetStarted()
        m.onSelectSource(FirstRunSource.PHONE)
        assertEquals(FirstRunStep.FromPhone, m.state.step)
    }

    @Test
    fun `guide listings skip the guide step`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.M3U)
        m.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        m.onPlaylistImportSucceeded(guideListingCount = 1200, guideError = null, isAddon = false)
        assertEquals(FirstRunStep.GuideFound, m.state.step)
        m.onGuideFoundComplete()
        assertEquals(FirstRunStep.EntryShimmer, m.state.step)
    }

    @Test
    fun `no listings shows the guide step and skip enters`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.M3U)
        m.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        m.onPlaylistImportSucceeded(guideListingCount = 0, guideError = null, isAddon = false)
        assertEquals(FirstRunStep.GuideStep, m.state.step)
        m.onSkipGuide()
        assertEquals(FirstRunStep.EntryShimmer, m.state.step)
    }

    @Test
    fun `addon source always shows the guide step`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.ADDON)
        m.onSubmitForm(FirstRunSource.ADDON, "Addon", emptyMap())
        m.onPlaylistImportSucceeded(guideListingCount = 500, guideError = null, isAddon = true)
        assertEquals(FirstRunStep.GuideStep, m.state.step)
    }

    @Test
    fun `guide error shows guide failure with skip`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.M3U)
        m.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        m.onPlaylistImportSucceeded(guideListingCount = 0, guideError = "timeout", isAddon = false)
        assertTrue(m.state.step is FirstRunStep.GuideError)
        m.onSkipGuide()
        assertEquals(FirstRunStep.EntryShimmer, m.state.step)
    }

    @Test
    fun `import failure offers retry and edit details for tv forms`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.M3U)
        m.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        m.onImportFailed("HTTP 403")
        val step = m.state.step as FirstRunStep.ImportError
        assertTrue(step.canEditDetails)
        m.onEditDetails()
        assertEquals(FirstRunStep.Form(FirstRunSource.M3U), m.state.step)
    }

    @Test
    fun `strict fork - phone import failure offers no edit details`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.PHONE)
        m.onPhoneAccepted(FirstRunSource.M3U, "List")
        m.onImportFailed("HTTP 403")
        val step = m.state.step as FirstRunStep.ImportError
        assertFalse(step.canEditDetails)
    }

    @Test
    fun `finish returns to its own origin`() {
        val live = machine(FirstRunOrigin.LIVE_TV)
        live.onGetStarted(); live.onSelectSource(FirstRunSource.M3U)
        live.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        live.onPlaylistImportSucceeded(10, null, false)
        live.onGuideFoundComplete()
        live.onFirstRowsArrived()
        assertEquals(FirstRunStep.Finished(FirstRunOrigin.LIVE_TV), live.state.step)

        val sports = machine(FirstRunOrigin.SPORTS)
        sports.onGetStarted(); sports.onSelectSource(FirstRunSource.M3U)
        sports.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        sports.onPlaylistImportSucceeded(10, null, false)
        sports.onGuideFoundComplete()
        sports.onFirstRowsArrived()
        assertEquals(FirstRunStep.Finished(FirstRunOrigin.SPORTS), sports.state.step)
    }

    @Test
    fun `validation - mac normalisation and scheme prefix`() {
        assertEquals("00:1A:2B:3C:4D:5E", FirstRunValidation.normalizeMac("001a2b3c4d5e"))
        assertEquals("http://example.com/list.m3u", FirstRunValidation.normalizeHttpUrl("example.com/list.m3u"))
        assertEquals("https://example.com/list.m3u", FirstRunValidation.normalizeHttpUrl("https://example.com/list.m3u"))
    }

    @Test
    fun `strict token fork - default policy`() {
        assertEquals(AddFromPhoneServer.TokenPolicy.STRICT_EXPIRE_ON_ACCEPT, AddFromPhoneServer.DEFAULT_TOKEN_POLICY)
        assertFalse(AddFromPhoneServer.TokenFork.exposesStatusEndpoint(AddFromPhoneServer.DEFAULT_TOKEN_POLICY))
        assertFalse(AddFromPhoneServer.TokenFork.includesPollingInPage(AddFromPhoneServer.DEFAULT_TOKEN_POLICY))
        assertFalse(AddFromPhoneServer.TokenFork.allowsEditDetails(AddFromPhoneServer.DEFAULT_TOKEN_POLICY))
    }

    @Test
    fun `token is 128 bit hex`() {
        val token = AddFromPhoneServer.randomToken()
        assertEquals(32, token.length)
        assertTrue(token.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `focus order - tiles never wrap and badges are not focusable`() {
        assertEquals(0, FirstRunFocusOrder.moveTileIndex(0, -1))
        assertEquals(4, FirstRunFocusOrder.moveTileIndex(4, 1))
        assertEquals(2, FirstRunFocusOrder.moveTileIndex(1, 1))
        assertFalse(FirstRunFocusOrder.BADGES_FOCUSABLE)
        assertEquals(listOf("name", "address", "add_guide", "skip"), FirstRunFocusOrder.guideStepOrder)
    }

    @Test
    fun `back transitions follow the spec`() {
        val m = machine()
        assertFalse(m.onBack()) // Welcome: Live TV Back
        m.onGetStarted()
        m.onSelectSource(FirstRunSource.M3U)
        assertTrue(m.onBack())
        assertEquals(FirstRunStep.SourceChoice, m.state.step)
        assertTrue(m.onBack())
        assertEquals(FirstRunStep.Welcome, m.state.step)
    }

    @Test
    fun `back on guide step is skip`() {
        val m = machine()
        m.onGetStarted(); m.onSelectSource(FirstRunSource.M3U)
        m.onSubmitForm(FirstRunSource.M3U, "List", mapOf("url" to "http://x/list.m3u"))
        m.onPlaylistImportSucceeded(0, null, false)
        assertEquals(FirstRunStep.GuideStep, m.state.step)
        assertTrue(m.onBack())
        assertEquals(FirstRunStep.EntryShimmer, m.state.step)
    }
}
