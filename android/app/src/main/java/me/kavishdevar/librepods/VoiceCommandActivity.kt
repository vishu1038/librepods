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

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import me.kavishdevar.librepods.AirPodsCommands.Command
import me.kavishdevar.librepods.services.ServiceManager
import me.kavishdevar.librepods.utils.MediaController

// Stem press-and-hold target: AirPods commands are handled here, anything else goes to Gemini.
class VoiceCommandActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var audioManager: AudioManager
    private lateinit var status: TextView
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var routedToAirPods = false
    private var pausedMedia = false
    private var commDeviceListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var started = false
    private var heard = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        audioManager = getSystemService(AudioManager::class.java)
        setContentView(buildUi())

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            begin()
        } else {
            finishWith(getString(R.string.voice_mic_permission_needed), 2000)
        }
    }

    private fun begin() {
        if (started) return
        started = true
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Log.w(TAG, "No speech recognizer; opening the assistant directly")
            openAssistant()
            return
        }
        if (audioManager.isMusicActive && ServiceManager.getService() != null) {
            MediaController.sendPause(true)
            pausedMedia = true
        }
        routeMicToAirPods { startListening() }
    }

    // HFP/SCO so the AirPods mic is used; without it the recognizer hears the phone's own mic.
    private fun routeMicToAirPods(then: () -> Unit) {
        val sco = audioManager.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (sco == null || !audioManager.setCommunicationDevice(sco)) {
            Log.d(TAG, "AirPods mic unavailable; using the phone mic")
            then()
            return
        }
        routedToAirPods = true
        var proceeded = false
        val proceed = {
            if (!proceeded) {
                proceeded = true
                commDeviceListener?.let { audioManager.removeOnCommunicationDeviceChangedListener(it) }
                commDeviceListener = null
                then()
            }
        }
        commDeviceListener = AudioManager.OnCommunicationDeviceChangedListener { device ->
            if (device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) handler.post(proceed)
        }.also { audioManager.addOnCommunicationDeviceChangedListener(mainExecutor, it) }
        if (audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) handler.post(proceed)
        handler.postDelayed(proceed, SCO_TIMEOUT_MS)
    }

    private fun startListening() {
        status.text = getString(R.string.voice_listening)
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    if (heard) return
                    heard = true
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    Log.d(TAG, "Heard: $text")
                    if (text.isNullOrBlank()) didntCatch() else handle(text)
                }

                override fun onError(error: Int) {
                    if (heard) return
                    heard = true
                    Log.d(TAG, "Recognizer error $error")
                    didntCatch()
                }

                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, AirPodsCommands.biasingPhrases)
            })
        }
    }

    private fun handle(text: String) {
        releaseMic()
        val command = AirPodsCommands.parse(text)
        if (command == null) {
            askGemini(text)
            return
        }
        val result = AirPodsCommands.run(this, command)
        val connected = result != getString(R.string.action_airpods_not_connected)
        resumeMedia()
        if (command == Command.BATTERY || !connected) speakThenFinish(result) else finishWith(result, 900)
    }

    private fun askGemini(text: String) {
        status.text = getString(R.string.voice_asking_gemini)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            setPackage(GEMINI_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Gemini can't take shared text; opening the assistant instead", e)
            openAssistant()
            return
        }
        finish()
    }

    private fun openAssistant() {
        releaseMic()
        resumeMedia()
        try {
            startActivity(Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No assistant available", e)
        }
        finish()
    }

    private fun didntCatch() {
        releaseMic()
        resumeMedia()
        finishWith(getString(R.string.voice_didnt_catch), 1200)
    }

    private fun speakThenFinish(message: String) {
        status.text = message
        handler.postDelayed({ finish() }, TTS_TIMEOUT_MS)
        tts = TextToSpeech(this) { initStatus ->
            if (initStatus != TextToSpeech.SUCCESS) return@TextToSpeech
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { handler.post { finish() } }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { handler.post { finish() } }
            })
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "librepods-voice")
        }
    }

    private fun finishWith(message: String, delayMs: Long) {
        status.text = message
        handler.postDelayed({ finish() }, delayMs)
    }

    private fun releaseMic() {
        recognizer?.destroy()
        recognizer = null
        commDeviceListener?.let { audioManager.removeOnCommunicationDeviceChangedListener(it) }
        commDeviceListener = null
        if (routedToAirPods) {
            audioManager.clearCommunicationDevice()
            routedToAirPods = false
        }
    }

    private fun resumeMedia() {
        if (pausedMedia) {
            pausedMedia = false
            // Give A2DP a moment to come back from SCO so playback doesn't start on the phone speaker.
            handler.postDelayed({ MediaController.sendPlay() }, 600)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        releaseMic()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun buildUi(): FrameLayout {
        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
        status = TextView(this).apply {
            text = getString(R.string.voice_listening)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(16f), dp(24f), dp(16f))
            background = GradientDrawable().apply {
                cornerRadius = dp(28f).toFloat()
                setColor(Color.argb(230, 28, 28, 30))
            }
        }
        return FrameLayout(this).apply {
            addView(status, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(96f) })
            setOnClickListener { finish() }
        }
    }

    companion object {
        private const val TAG = "VoiceCommandActivity"
        private const val REQUEST_MIC = 1
        private const val SCO_TIMEOUT_MS = 1500L
        private const val TTS_TIMEOUT_MS = 8000L
        private const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    }
}
