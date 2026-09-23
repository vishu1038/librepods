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

import android.content.Context
import android.content.Intent
import me.kavishdevar.librepods.bluetooth.AACPManager
import me.kavishdevar.librepods.bluetooth.BluetoothConnectionManager
import me.kavishdevar.librepods.data.Battery
import me.kavishdevar.librepods.data.BatteryComponent
import me.kavishdevar.librepods.data.BatteryStatus
import me.kavishdevar.librepods.services.ServiceManager

object AirPodsCommands {
    enum class Command {
        NOISE_CANCELLATION,
        TRANSPARENCY,
        ADAPTIVE,
        LISTENING_OFF,
        CONVERSATION_AWARENESS_ON,
        CONVERSATION_AWARENESS_OFF,
        CONVERSATION_AWARENESS_TOGGLE,
        BATTERY,
    }

    private val offWord = Regex("\\b(off|disable|stop|deactivate)\\b")
    private val onWord = Regex("\\b(on|enable|start|activate)\\b")
    // The AirPods mic runs over 16 kHz SCO; "noise cancellation" has come back as "voice/noise counselling".
    private val ancWord = Regex("\\b(anc|(noise|voice).?(cancel|counsel|council|consul)\\w*|noise.?control)\\b")

    /** Phrases to bias the speech recognizer toward. */
    val biasingPhrases = arrayListOf(
        "noise cancellation", "turn off noise cancellation", "transparency", "adaptive",
        "conversation awareness", "battery",
    )

    /** Maps a spoken phrase to an AirPods command, or null if it isn't one (so it can go to Gemini). */
    fun parse(spoken: String): Command? {
        val t = spoken.lowercase()
        val off = offWord.containsMatchIn(t)
        return when {
            "battery" in t || "charge" in t -> Command.BATTERY
            "conversation" in t -> when {
                off -> Command.CONVERSATION_AWARENESS_OFF
                onWord.containsMatchIn(t) -> Command.CONVERSATION_AWARENESS_ON
                else -> Command.CONVERSATION_AWARENESS_TOGGLE
            }
            off && (ancWord.containsMatchIn(t) || "transparen" in t || "adaptive" in t || "listening" in t) ->
                Command.LISTENING_OFF
            "transparen" in t -> Command.TRANSPARENCY
            "adaptive" in t -> Command.ADAPTIVE
            ancWord.containsMatchIn(t) -> Command.NOISE_CANCELLATION
            else -> null
        }
    }

    /** Runs the command and returns a short user-facing result. */
    fun run(context: Context, command: Command): String {
        val service = ServiceManager.getService()
        if (service == null || BluetoothConnectionManager.aacpSocket?.isConnected != true) {
            return context.getString(R.string.action_airpods_not_connected)
        }
        return when (command) {
            Command.NOISE_CANCELLATION -> setMode(context, 2, R.string.action_label_noise_cancellation)
            Command.TRANSPARENCY -> setMode(context, 3, R.string.action_label_transparency)
            Command.ADAPTIVE -> setMode(context, 4, R.string.action_label_adaptive)
            Command.LISTENING_OFF -> setMode(context, 1, R.string.action_label_listening_off)
            Command.CONVERSATION_AWARENESS_ON,
            Command.CONVERSATION_AWARENESS_OFF,
            Command.CONVERSATION_AWARENESS_TOGGLE -> {
                val enabled = service.aacpManager.getControlCommandStatus(
                    AACPManager.Companion.ControlCommandIdentifiers.CONVERSATION_DETECT_CONFIG
                )?.value?.firstOrNull() == 0x01.toByte()
                val target = when (command) {
                    Command.CONVERSATION_AWARENESS_ON -> true
                    Command.CONVERSATION_AWARENESS_OFF -> false
                    else -> !enabled
                }
                context.sendBroadcast(Intent("me.kavishdevar.librepods.CONVO_DETECT").apply {
                    setPackage(context.packageName)
                    putExtra("enabled", target)
                })
                context.getString(if (target) R.string.action_convo_on else R.string.action_convo_off)
            }
            Command.BATTERY -> batterySummary(context, service.getBattery())
        }
    }

    private fun setMode(context: Context, mode: Int, labelRes: Int): String {
        context.sendBroadcast(Intent("me.kavishdevar.librepods.SET_ANC_MODE").apply {
            setPackage(context.packageName)
            putExtra("mode", mode)
        })
        return context.getString(R.string.action_mode_set, context.getString(labelRes))
    }

    private fun batterySummary(context: Context, batteries: List<Battery>): String {
        fun level(component: Int, label: Int): String? =
            batteries.find { it.component == component && it.status != BatteryStatus.DISCONNECTED }
                ?.let { context.getString(label) + " " + it.level + "%" }
        return listOfNotNull(
            level(BatteryComponent.LEFT, R.string.left),
            level(BatteryComponent.RIGHT, R.string.right),
            level(BatteryComponent.CASE, R.string.case_alt),
        ).joinToString(", ").ifEmpty { context.getString(R.string.action_battery_unknown) }
    }
}
