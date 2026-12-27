package org.qbitx.wallet

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.qbitx.wallet.ui.*
import org.qbitx.wallet.ui.theme.QBitXWalletTheme
import org.qbitx.wallet.crypto.*
import org.qbitx.wallet.data.WalletInfo
import java.io.File

@RunWith(AndroidJUnit4::class)
class EcosystemDesignTest {
    @get:Rule val compose=createAndroidComposeRule<AuditPreviewActivity>()
    private val pub=DilithiumNative().generateKeypairFromSeed(SeedWallet.keySeed(SeedWallet.fromEntropy(ByteArray(32))))!![0]
    private val legacy=AddressUtils.pubkeyToAddress(pub)
    private val native=AddressUtils.pubkeyToWitnessAddress(pub)
    @Test fun dashboardAndReceiveMatchEcosystemAndRenderAllAddresses() {
        compose.setContent {
            QBitXWalletTheme { WalletScreen(
                state=WalletUiState(hasWallet=true,address=legacy,witnessAddress=native,balance=12.5,
                    nodeConnected=true,chain="main",blockHeight=244089,activeWalletName="Main wallet",
                    syncWaitSeconds=12,balanceUpdatedAt=1,
                    wallets=listOf(WalletInfo(0,"Main wallet",legacy))),
                onCreateWallet={},onImportWallet={},onNavigateToSend={},onNavigateToReceive={},
                onNavigateToSettings={},onNavigateToHistory={},onRefresh={},onSwitchWallet={},onAddWallet={}) }
        }
        compose.onNodeWithText("Q-Bit",substring=true).assertIsDisplayed()
        compose.onNodeWithText("12.50000000").assertIsDisplayed()
        compose.onNodeWithText("Balance updated:",substring=true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Syncing automatically. Next request in 12 s…").performScrollTo().assertIsDisplayed()
        screenshot("wallet-dashboard")
    }
    @Test fun seedScreenHasAll24WordsAndRequiresCorrectBackupProof() {
        val seed=SeedWallet.fromEntropy(ByteArray(32))
        var confirmed=false
        compose.setContent { QBitXWalletTheme { SeedBackupScreen(seed) { confirmed=true } } }
        compose.onAllNodesWithText("abandon",useUnmergedTree=true).assertCountEquals(23)
        screenshot("wallet-seed")
        compose.onNodeWithText("I wrote down all 24 words").performScrollTo().performClick()
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithTag("seed_word_12").assertIsNotEnabled()
        compose.onNodeWithTag("seed_word_4").performTextInput("wrong")
        compose.onNodeWithContentDescription("Incorrect").assertExists()
        compose.onNodeWithTag("seed_word_12").assertIsNotEnabled()
        compose.onNodeWithTag("seed_word_4").performTextReplacement("ABANDON")
        compose.onNodeWithTag("seed_word_12").assertIsEnabled().performTextInput("ABANDON")
        compose.onNodeWithTag("seed_word_20").assertIsEnabled().performTextInput("ABANDON")
        compose.onNodeWithText("Continue").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
        org.junit.Assert.assertFalse(confirmed)
        compose.onNodeWithText("Yes, I must provide my seed phrase").performScrollTo().performClick()
        compose.onNodeWithText("Repeat").performScrollTo().performClick()
        compose.onNodeWithText("No, they are scammers").performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        compose.onNodeWithText("The Q-BitX team can recover my wallet and funds").performScrollTo().performClick()
        compose.onNodeWithText("Repeat").performScrollTo().performClick()
        compose.onNodeWithText("No, they are scammers").performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        compose.onNodeWithText("The team cannot recover my access").performScrollTo().performClick()
        org.junit.Assert.assertFalse(confirmed)
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        org.junit.Assert.assertTrue(confirmed)
    }
    @Test fun importAvailableWithoutDeletingExistingWallet() {
        compose.setContent { QBitXWalletTheme {
            SettingsScreen(state=WalletUiState(hasWallet=true,address=legacy,witnessAddress=native),
                onConnect={},onExportBackup={""},onDeleteWallet={},onBack={},onSetPin={},onRemovePin={},
                onRenameWallet={},onDeleteActiveWallet={},onSwitchWallet={},onAddWallet={},onImportWallet={})
        } }
        compose.onNodeWithText("Import Wallet").performScrollTo().performClick()
        compose.onNodeWithText("Import from file (wallet.dat)").performScrollTo().assertIsDisplayed()
    }
    @Test fun receiveShowsNativeAddressAndQrInEcosystemStyle() {
        compose.setContent { QBitXWalletTheme { ReceiveScreen(legacy,native,{}) } }
        compose.onNodeWithText(native).assertExists()
        for(address in listOf(legacy,native)) {
            val bitmap=generateQrCode(address)!!
            val pixels=IntArray(bitmap.width*bitmap.height)
            bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
            val source=com.google.zxing.RGBLuminanceSource(bitmap.width,bitmap.height,pixels)
            val decoded=com.google.zxing.qrcode.QRCodeReader().decode(
                com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source)))
            org.junit.Assert.assertEquals(address,decoded.text)
            bitmap.recycle()
        }
        screenshot("wallet-receive")
    }
    @Test fun sendRequiresConfirmationAndPassesExactUserIntent() {
        var request:Pair<String,Double>?=null
        compose.setContent { QBitXWalletTheme {
            SendScreen(WalletUiState(hasWallet=true,balance=12.5,nodeConnected=true,address=legacy,witnessAddress=native),
                onSend={address,amount,_ ->request=address to amount},onBack={})
        } }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(native)
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("1.25")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        compose.onNodeWithText(context.getString(R.string.btn_send)).performScrollTo().performClick()
        org.junit.Assert.assertNull(request)
        compose.onAllNodesWithText(native).assertCountEquals(2)
        screenshot("wallet-send-confirmation")
        compose.onNodeWithText(context.getString(R.string.btn_confirm)).performClick()
        org.junit.Assert.assertEquals(native,request!!.first)
        org.junit.Assert.assertEquals(1.25,request!!.second,0.0)
    }
    private fun screenshot(name:String) {
        compose.waitForIdle()
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=File(context.getExternalFilesDir(null),"audit-screenshots").also { it.mkdirs() }
        val node=if(name=="wallet-send-confirmation") compose.onNode(isDialog()) else compose.onRoot()
        node.captureToImage().asAndroidBitmap().let { bitmap ->
            File(dir,"$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
    }
}
