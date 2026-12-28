package fr.josetorres.listecourses.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import fr.josetorres.listecourses.dictated

private const val SILENT = 20_000L

/** Ce qui empêche une dictée, en clair (ART-9, HLG-7). */
fun dictationError(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Rien n'a été compris. Réessayez, ou saisissez l'article."
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
        "Sans réseau, la dictée demande la reconnaissance vocale du français sur le téléphone."
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Pour dicter, autorisez le microphone dans les réglages du téléphone."
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
        "La dictée en français n'est pas disponible sur ce téléphone."
    else -> "La dictée n'a pas abouti. Réessayez, ou saisissez l'article."
}

/**
 * Écoute une phrase, et une seule : Android reconnaît sa fin et rend le texte (ART-8). Rien n'est enregistré (GEN-11).
 * Le français installé sur le téléphone passe d'abord ; sinon, le service vocal du téléphone, qui peut utiliser le réseau.
 */
class Dictation(private val context: Context, private val heard: (String) -> Unit, private val failed: (String) -> Unit) {
    var listening by mutableStateOf(false)
        private set

    /** Le microphone est ouvert : parler plus tôt ne serait pas entendu. */
    var ready by mutableStateOf(false)
        private set

    /** Ce qui est compris jusqu'ici. */
    var partial by mutableStateOf("")
        private set

    private val clock = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var local = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    private val remote = SpeechRecognizer.isRecognitionAvailable(context)
    val available = local || remote
    val allowed get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun start() {
        stop()
        listening = true
        val new = if (local && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = new
        new.setRecognitionListener(Ear(new))
        new.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1),
        )
        // Un service vocal qui ne répond plus ne garde pas le microphone
        clock.postDelayed({ fail(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) }, SILENT)
    }

    /** Annule l'écoute sans rien ajouter. */
    fun stop() {
        clock.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        listening = false
        ready = false
        partial = ""
    }

    private fun fail(code: Int) {
        stop()
        failed(dictationError(code))
    }

    private inner class Ear(private val mine: SpeechRecognizer) : RecognitionListener {
        private var spoken = false

        override fun onResults(results: Bundle?) {
            if (recognizer !== mine) return
            val text = dictated(results.best())
            if (text.isEmpty()) return fail(SpeechRecognizer.ERROR_NO_MATCH)
            stop()
            heard(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (recognizer === mine) partialResults.best().let { if (it.isNotBlank()) partial = it }
        }

        override fun onError(error: Int) {
            if (recognizer !== mine) return
            val understood = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (local && remote && !spoken && !understood) {
                local = false // Le français n'est pas installé sur le téléphone
                return start()
            }
            fail(error)
        }

        override fun onBeginningOfSpeech() {
            spoken = true
        }

        override fun onReadyForSpeech(params: Bundle?) {
            if (recognizer === mine) ready = true
        }

        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

private fun Bundle?.best() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

/** Quitter l'écran ou l'application arrête l'écoute (ART-8). */
@Composable
fun rememberDictation(heard: (String) -> Unit, failed: (String) -> Unit): Dictation {
    val context = LocalContext.current.applicationContext
    val onHeard by rememberUpdatedState(heard)
    val onFailed by rememberUpdatedState(failed)
    val dictation = remember { Dictation(context, { onHeard(it) }, { onFailed(it) }) }
    LifecycleStartEffect(dictation) { onStopOrDispose { dictation.stop() } }
    return dictation
}

/** L'appui sur le microphone : écouter, ou annuler l'écoute. L'autorisation est demandée au premier appui (ART-10). */
@Composable
fun dictationSwitch(dictation: Dictation, refused: (String) -> Unit): () -> Unit {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) dictation.start() else refused(dictationError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
    }
    return {
        when {
            dictation.listening -> dictation.stop()
            dictation.allowed -> dictation.start()
            else -> ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
