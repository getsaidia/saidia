// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.testbed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives PokeClaw's task callbacks for the comparison (phase 5) and logs them with the other
 * events. PokeClaw's RUN_TASK broadcast takes return_action/return_package and answers there
 * with status (accepted, completed, failed, cancelled, blocked, rejected), result (its answer)
 * and error (io.agents.pokeclaw.automation.ExternalAutomationContract, v0.7.1).
 */
class ResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        EventLog(context.filesDir).add(
            "agent_result",
            "request_id" to intent.getStringExtra("request_id"),
            "status" to intent.getStringExtra("status"),
            "result" to intent.getStringExtra("result"),
            "error" to intent.getStringExtra("error"),
        )
    }

    companion object {
        const val ACTION = "com.matthias.valet.testbed.AGENT_RESULT"
    }
}
