package org.qbitx.wallet

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qbitx.wallet.data.KeyManager
import java.io.File
import java.security.MessageDigest

/** Run write on the shipped preview APK, then read after installing the release APK over it. */
class StableUpgradeProbe {
    @Test
    fun previewAccountsAndSigningSurviveInPlaceUpgrade() {
        val phase = InstrumentationRegistry.getArguments().getString("qbxStableUpgradePhase")
        assumeTrue(phase == "write" || phase == "read")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val version = context.packageManager.getPackageInfo(context.packageName, 0)
        val manager = KeyManager(context)
        val evidence = File(context.filesDir, "stable-upgrade-test-digest")
        val mnemonic = List(23) { "abandon" }.joinToString(" ") + " art"

        if (phase == "write") {
            assertEquals("1.6.10-fee-options-preview", version.versionName)
            assertFalse("Use an empty test installation", manager.hasWallet())
            manager.restoreSeed(mnemonic, "Public test wallet")
            manager.confirmSeed()
        } else {
            assertEquals("0.1.0", version.versionName)
        }

        val accounts = manager.listWallets()
        assertEquals(2, accounts.size)
        assertTrue(accounts.all { it.witnessAddress.startsWith("dil1q") })
        val digest = MessageDigest.getInstance("SHA-256")
        val message = "Q-BitX release upgrade signing test".toByteArray()
        for (account in accounts) {
            manager.setActiveWallet(account.id)
            assertEquals(mnemonic, manager.exportSeed())
            digest.update(account.toString().toByteArray())
            digest.update(requireNotNull(manager.exportBackup()).toByteArray())
            val signature = requireNotNull(manager.sign(message))
            assertTrue(manager.verify(signature, message))
            assertFalse(manager.verify(signature, byteArrayOf(0)))
        }

        val actual = digest.digest()
        if (phase == "write") {
            evidence.writeBytes(actual)
        } else {
            assertArrayEquals(evidence.readBytes(), actual)
        }
    }
}
