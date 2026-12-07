package com.pluskey.ui

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.pluskey.flow.FlowEngine

/** Target of home-screen flow shortcuts: starts the flow and closes straight away. */
class RunFlowActivity : Activity() {
    companion object { const val EXTRA = "flow" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA)
        if (id == null || !FlowEngine.startById(id, manual = true)) Toast.makeText(this, "That flow no longer exists", Toast.LENGTH_SHORT).show()
        finish()
    }
}
