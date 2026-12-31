package au.phev.copilot.core.updater

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class ApkIntegrityVerifierTest {

    @Test
    fun `computes and matches SHA-256 hex case-insensitively`() {
        val payload = "au-phev-copilot-r2-apk-sample".toByteArray()
        val hex = ApkIntegrityVerifier.bytesToHexLower(
            MessageDigest.getInstance("SHA-256").digest(payload)
        )
        assertEquals(64, hex.length)
        assertTrue(ApkIntegrityVerifier.isSha256Match(hex.uppercase(), hex))
        assertFalse(ApkIntegrityVerifier.isSha256Match("0".repeat(64), hex))
        assertFalse(ApkIntegrityVerifier.isSha256Match(null, hex))
    }

    @Test
    fun `suppresses auto update prompt while driving or when version is ignored unless forced`() {
        // Driving > 5 km/h must NEVER interrupt driver with auto-update dialog
        assertFalse(
            ApkIntegrityVerifier.shouldPromptAutoUpdate(
                currentVersionCode = 1,
                remoteVersionCode = 2,
                ignoredVersionCode = 0,
                forceUpdate = true,
                isDrivingAtSpeed = true
            )
        )

        // Stationary & user ignored v2 -> do not auto-prompt optional update
        assertFalse(
            ApkIntegrityVerifier.shouldPromptAutoUpdate(
                currentVersionCode = 1,
                remoteVersionCode = 2,
                ignoredVersionCode = 2,
                forceUpdate = false,
                isDrivingAtSpeed = false
            )
        )

        // Stationary & forceUpdate = true -> overrides ignoredVersionCode
        assertTrue(
            ApkIntegrityVerifier.shouldPromptAutoUpdate(
                currentVersionCode = 1,
                remoteVersionCode = 2,
                ignoredVersionCode = 2,
                forceUpdate = true,
                isDrivingAtSpeed = false
            )
        )

        // Stationary & newer v3 arrives -> prompts normally
        assertTrue(
            ApkIntegrityVerifier.shouldPromptAutoUpdate(
                currentVersionCode = 1,
                remoteVersionCode = 3,
                ignoredVersionCode = 2,
                forceUpdate = false,
                isDrivingAtSpeed = false
            )
        )
    }
}
