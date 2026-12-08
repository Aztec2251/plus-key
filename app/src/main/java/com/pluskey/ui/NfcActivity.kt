package com.pluskey.ui

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import com.pluskey.flow.FlowEngine

/** Receives NFC tag scans and hands them to flows ("NFC tag scanned"). Shows nothing. */
class NfcActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val tag = intent.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG)
        val id = tag?.id?.joinToString("") { "%02X".format(it) }.orEmpty()
        if (id.isNotEmpty()) FlowEngine.emit("t_nfc", mapOf("tag" to id))
        finish()
        overridePendingTransition(0, 0)
    }
}
