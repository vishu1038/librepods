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
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import me.kavishdevar.librepods.AirPodsCommands.Command

// Headless target for the launcher-icon app shortcuts.
class AirPodsActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val command = actions[intent?.action]
        Log.d(TAG, "Action requested: ${intent?.action} -> $command")
        if (command != null) {
            Toast.makeText(this, AirPodsCommands.run(this, command), Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    companion object {
        private const val TAG = "AirPodsActionActivity"
        const val ACTION_PREFIX = "me.kavishdevar.librepods.action."

        private val actions = mapOf(
            ACTION_PREFIX + "NOISE_CANCELLATION" to Command.NOISE_CANCELLATION,
            ACTION_PREFIX + "TRANSPARENCY" to Command.TRANSPARENCY,
            ACTION_PREFIX + "ADAPTIVE" to Command.ADAPTIVE,
            ACTION_PREFIX + "LISTENING_OFF" to Command.LISTENING_OFF,
            ACTION_PREFIX + "CONVERSATION_AWARENESS" to Command.CONVERSATION_AWARENESS_TOGGLE,
            ACTION_PREFIX + "BATTERY" to Command.BATTERY,
        )
    }
}
