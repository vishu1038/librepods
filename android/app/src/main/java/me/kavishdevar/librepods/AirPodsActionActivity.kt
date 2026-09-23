/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import me.kavishdevar.librepods.bluetooth.AACPManager
import me.kavishdevar.librepods.data.BatteryComponent
import me.kavishdevar.librepods.data.BatteryStatus
import me.kavishdevar.librepods.services.ServiceManager
import me.kavishdevar.librepods.bluetooth.BluetoothConnectionManager

// Headless target for app shortcuts and launcher aliases, so Gemini ("open AirPods Transparency") and
// the launcher can drive listening modes without AppFunctions, which Gemini doesn't expose to sideloaded apps.
class AirPodsActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent?.action?.takeIf { it.startsWith(ACTION_PREFIX) }
            ?: aliasActions[intent?.component?.className?.substringAfterLast('.')]
        Log.d(TAG, "Action requested: $action (component=${intent?.component?.className})")
        val message = if (action == null) null else perform(action)
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun perform(action: String): String {
        val service = ServiceManager.getService()
        if (service == null || BluetoothConnectionManager.aacpSocket?.isConnected != true) {
            return getString(R.string.action_airpods_not_connected)
        }
        return when (action) {
            ACTION_NOISE_CANCELLATION -> setMode(2, R.string.action_label_noise_cancellation)
            ACTION_TRANSPARENCY -> setMode(3, R.string.action_label_transparency)
            ACTION_ADAPTIVE -> setMode(4, R.string.action_label_adaptive)
            ACTION_LISTENING_OFF -> setMode(1, R.string.action_label_listening_off)
            ACTION_CONVERSATION_AWARENESS -> {
                val enabled = service.aacpManager.getControlCommandStatus(
                    AACPManager.Companion.ControlCommandIdentifiers.CONVERSATION_DETECT_CONFIG
                )?.value?.firstOrNull() == 0x01.toByte()
                sendBroadcast(Intent("me.kavishdevar.librepods.CONVO_DETECT").apply {
                    setPackage(packageName)
                    putExtra("enabled", !enabled)
                })
                getString(if (enabled) R.string.action_convo_off else R.string.action_convo_on)
            }
            ACTION_BATTERY -> batterySummary(service.getBattery())
            else -> getString(R.string.action_unknown)
        }
    }

    private fun setMode(mode: Int, labelRes: Int): String {
        sendBroadcast(Intent("me.kavishdevar.librepods.SET_ANC_MODE").apply {
            setPackage(packageName)
            putExtra("mode", mode)
        })
        return getString(R.string.action_mode_set, getString(labelRes))
    }

    private fun batterySummary(batteries: List<me.kavishdevar.librepods.data.Battery>): String {
        fun level(component: Int, label: Int): String? =
            batteries.find { it.component == component && it.status != BatteryStatus.DISCONNECTED }
                ?.let { getString(label) + " " + it.level + "%" }
        return listOfNotNull(
            level(BatteryComponent.LEFT, R.string.left),
            level(BatteryComponent.RIGHT, R.string.right),
            level(BatteryComponent.CASE, R.string.case_alt),
        ).joinToString(", ").ifEmpty { getString(R.string.action_battery_unknown) }
    }

    companion object {
        private const val TAG = "AirPodsActionActivity"
        const val ACTION_PREFIX = "me.kavishdevar.librepods.action."
        const val ACTION_NOISE_CANCELLATION = ACTION_PREFIX + "NOISE_CANCELLATION"
        const val ACTION_TRANSPARENCY = ACTION_PREFIX + "TRANSPARENCY"
        const val ACTION_ADAPTIVE = ACTION_PREFIX + "ADAPTIVE"
        const val ACTION_LISTENING_OFF = ACTION_PREFIX + "LISTENING_OFF"
        const val ACTION_CONVERSATION_AWARENESS = ACTION_PREFIX + "CONVERSATION_AWARENESS"
        const val ACTION_BATTERY = ACTION_PREFIX + "BATTERY"

        private val aliasActions = mapOf(
            "NoiseCancellationAlias" to ACTION_NOISE_CANCELLATION,
            "TransparencyAlias" to ACTION_TRANSPARENCY,
            "AdaptiveAlias" to ACTION_ADAPTIVE,
            "ListeningOffAlias" to ACTION_LISTENING_OFF,
            "ConversationAwarenessAlias" to ACTION_CONVERSATION_AWARENESS,
            "BatteryAlias" to ACTION_BATTERY,
        )
    }
}
