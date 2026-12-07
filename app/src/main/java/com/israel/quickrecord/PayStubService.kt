package com.israel.quickrecord

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/**
 * Android only accepts a wallet app that is also a "tap to pay" app, so
 * QuickRecord declares this empty one. It never pays: it answers every
 * card terminal with "not found".
 */
class PayStubService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray =
        byteArrayOf(0x6A, 0x82.toByte())

    override fun onDeactivated(reason: Int) {}
}
