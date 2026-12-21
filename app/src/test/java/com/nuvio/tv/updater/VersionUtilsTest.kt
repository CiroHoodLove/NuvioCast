package com.nuvio.tv.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionUtilsTest {
    @Test
    fun `stable release is newer than its prerelease`() {
        assertTrue(VersionUtils.isRemoteNewer("1.1.0", "1.1.0-rc.2"))
    }

    @Test
    fun `beta identifiers use numeric ordering`() {
        assertTrue(VersionUtils.isRemoteNewer("1.1.0-beta.10", "1.1.0-beta.9"))
    }

    @Test
    fun `prerelease for a later minor is newer than current stable`() {
        assertTrue(VersionUtils.isRemoteNewer("1.1.0-beta.1", "1.0.3"))
    }

    @Test
    fun `stable channel patch is not newer than later minor beta`() {
        assertFalse(VersionUtils.isRemoteNewer("1.0.4", "1.1.0-beta.2"))
    }

    @Test
    fun `version prefix and build metadata do not affect precedence`() {
        assertFalse(VersionUtils.isRemoteNewer("v1.0.0+18", "1.0.0+17"))
    }

    @Test
    fun `invalid remote version is not offered`() {
        assertFalse(VersionUtils.isRemoteNewer("latest", "1.0.0"))
    }

    @Test
    fun `current beta naming is recognized as prerelease`() {
        assertTrue(VersionUtils.isPrerelease("0.8.12-beta"))
    }

    @Test
    fun `stable install on test channel is offered a same-base test build`() {
        assertTrue(
            VersionUtils.isOfferable(
                remote = "v1.2.0-beta.6.26",
                local = "1.2.0",
                channel = UpdateChannel.BETA,
                remoteVersionCode = 108606,
                localVersionCode = 108605
            )
        )
    }

    @Test
    fun `test build with an older version code is never offered`() {
        // Published before the installed stable: Android would refuse the install.
        assertFalse(
            VersionUtils.isOfferable(
                remote = "v1.2.0-beta.6.26",
                local = "1.2.0",
                channel = UpdateChannel.BETA,
                remoteVersionCode = 108604,
                localVersionCode = 108605
            )
        )
    }

    @Test
    fun `test install on stable channel is offered an older-base stable as a revert`() {
        assertTrue(
            VersionUtils.isOfferable(
                remote = "v1.2.0",
                local = "1.2.1-beta.6.30",
                channel = UpdateChannel.STABLE,
                remoteVersionCode = 108611,
                localVersionCode = 108610
            )
        )
        assertFalse(
            VersionUtils.isOfferable(
                remote = "v1.2.0",
                local = "1.2.1-beta.6.30",
                channel = UpdateChannel.STABLE,
                remoteVersionCode = 108605,
                localVersionCode = 108610
            )
        )
    }

    @Test
    fun `stable channel never offers a prerelease and equal versions are not offered`() {
        assertFalse(
            VersionUtils.isOfferable("v1.3.0-beta.1", "1.2.0", UpdateChannel.STABLE)
        )
        assertFalse(
            VersionUtils.isOfferable("v1.2.0-beta.6.24", "1.2.0-beta.6.24", UpdateChannel.BETA)
        )
    }

    @Test
    fun `version code is read from release notes`() {
        assertEquals(
            108603L,
            VersionUtils.parseVersionCode("Notes.\n\nSource: abc123\nVersionCode: 108603")
        )
        assertNull(VersionUtils.parseVersionCode("Notes without a code."))
        assertNull(VersionUtils.parseVersionCode(null))
    }

    @Test
    fun `downloaded revert and test builds stay installable`() {
        assertTrue(VersionUtils.isInstallableTag("v1.2.0", "1.2.1-beta.6.30"))
        assertTrue(VersionUtils.isInstallableTag("v1.2.0-beta.6.26", "1.2.0"))
        assertFalse(VersionUtils.isInstallableTag("v1.2.0", "1.2.0"))
        assertFalse(VersionUtils.isInstallableTag("v1.1.0-beta.3", "1.2.0"))
    }
}
