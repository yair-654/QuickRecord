package com.israel.quickrecord

import android.app.PendingIntent
import android.content.Intent
import android.service.quickaccesswallet.GetWalletCardsCallback
import android.service.quickaccesswallet.GetWalletCardsRequest
import android.service.quickaccesswallet.GetWalletCardsResponse
import android.service.quickaccesswallet.QuickAccessWalletService
import android.service.quickaccesswallet.SelectWalletCardRequest

/**
 * Double-press power, with the screen off and the phone locked.
 *
 * Android 16 lets the user point double-press power at the "wallet" app
 * instead of the camera. QuickRecord registers as a wallet (it has no cards)
 * so that gesture opens the recording window. The camera, and its lock-screen
 * shortcut, are left alone.
 */
class WalletService : QuickAccessWalletService() {

    override fun getGestureTargetActivityPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            this, 5,
            Intent(this, RecordActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(RecordService.EXTRA_SOURCE, Recorder.SOURCE_POWER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    override fun onWalletCardsRequested(request: GetWalletCardsRequest, callback: GetWalletCardsCallback) {
        callback.onSuccess(GetWalletCardsResponse(emptyList(), 0))
    }

    override fun onWalletCardSelected(request: SelectWalletCardRequest) {}

    override fun onWalletDismissed() {}
}
