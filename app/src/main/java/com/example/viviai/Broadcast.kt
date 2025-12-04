package com.example.viviai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.viviai.ui.theme.ViviaiTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

// --- Data Model ---
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val isUser: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val confidence: Float? = null,
    val language: String = "en"
) {
    val formattedTime: String
        get() = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
}

// --- Language Model ---
data class SupportedLanguage(
    val code: String,
    val name: String,
    val flag: String
)

val SUPPORTED_LANGUAGES = listOf(
    SupportedLanguage("en", "English", "🇺🇸"),
    SupportedLanguage("es", "Spanish", "🇪🇸"),
    SupportedLanguage("fr", "French", "🇫🇷"),
    SupportedLanguage("de", "German", "🇩🇪"),
    SupportedLanguage("zh", "Chinese", "🇨🇳"),
    SupportedLanguage("ja", "Japanese", "🇯🇵"),
    SupportedLanguage("ko", "Korean", "🇰🇷"),
    SupportedLanguage("hi", "Hindi", "🇮🇳"),
    SupportedLanguage("ar", "Arabic", "🇸🇦"),
    SupportedLanguage("ru", "Russian", "🇷🇺"),
    SupportedLanguage("pt", "Portuguese", "🇵🇹"),
    SupportedLanguage("it", "Italian", "🇮🇹")
)

// --- Enhanced Speech Recognition Helper ---
class SpeechRecognitionHelper(
    private val context: Context,
    private val onSpeechResult: (String, Float) -> Unit,
    private val onSpeechError: (String, Int) -> Unit,
    private val onSpeechStateChanged: (Boolean, Boolean) -> Unit,
    private val onVolumeChanged: (Float) -> Unit,
    private val onPartialResult: (String) -> Unit
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var isSpeechRecognitionAvailable = false

    init {
        checkSpeechRecognitionAvailability()
    }

    private fun checkSpeechRecognitionAvailability() {
        isSpeechRecognitionAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        Log.d("SpeechRecognition", "Speech recognition available: $isSpeechRecognitionAvailable")

        if (!isSpeechRecognitionAvailable) {
            Log.e("SpeechRecognition", "❌ Speech recognition not available on this device")
        }
    }

    fun startListening(languageCode: String) {
        if (!isSpeechRecognitionAvailable) {
            onSpeechError("Speech recognition not available", -1)
            return
        }

        try {
            // Stop previous recognition if any
            stopListening()

            // Create new speech recognizer on UI thread
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)

            if (speechRecognizer == null) {
                Log.e("SpeechRecognition", "❌ Failed to create SpeechRecognizer")
                onSpeechError("Speech recognition service unavailable", -1)
                return
            }

            speechRecognizer?.setRecognitionListener(createRecognitionListener())

            // Fix language code format - ensure it's proper locale
            val properLanguageCode = when {
                languageCode.length == 2 -> when (languageCode) {
                    "en" -> "en-US"
                    "es" -> "es-ES"
                    "fr" -> "fr-FR"
                    "de" -> "de-DE"
                    "zh" -> "zh-CN"
                    "ja" -> "ja-JP"
                    "ko" -> "ko-KR"
                    "hi" -> "hi-IN"
                    "ar" -> "ar-SA"
                    "ru" -> "ru-RU"
                    "pt" -> "pt-PT"
                    "it" -> "it-IT"
                    else -> "$languageCode-US"
                }
                else -> languageCode
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, properLanguageCode)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, properLanguageCode)
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, properLanguageCode)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)

                // Critical: Set realistic timeouts
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)

                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)

                // EMULATOR FIX: Try offline mode first for emulators
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    // Check if running on emulator
                    val isEmulator = Build.FINGERPRINT.startsWith("generic") ||
                            Build.FINGERPRINT.startsWith("unknown") ||
                            Build.MODEL.contains("google_sdk") ||
                            Build.MODEL.contains("Emulator") ||
                            Build.MODEL.contains("Android SDK") ||
                            Build.MANUFACTURER.contains("Genymotion") ||
                            Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic")

                    // Prefer offline on emulator, online on real device
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, isEmulator)

                    Log.d("SpeechRecognition", "Emulator detected: $isEmulator, offline mode: $isEmulator")
                }
            }

            Log.d("SpeechRecognition", "✅ Starting listening with language: $properLanguageCode")
            speechRecognizer?.startListening(intent)

        } catch (e: Exception) {
            Log.e("SpeechRecognition", "❌ Failed to start listening: ${e.message}", e)
            onSpeechError("Failed to start: ${e.message}", -1)
            onSpeechStateChanged(false, false)
        }
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Log.d("SpeechRecognition", "✅ Ready for speech - Microphone is active")
                onSpeechStateChanged(true, false)
            }

            override fun onBeginningOfSpeech() {
                Log.d("SpeechRecognition", "🎤 Beginning of speech - Sound detected!")
                onSpeechStateChanged(true, true)
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Normalize volume to 0-10 range
                val normalizedVolume = ((rmsdB + 2f).coerceIn(0f, 10f))
                onVolumeChanged(normalizedVolume)
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                // Audio buffer received
            }

            override fun onEndOfSpeech() {
                Log.d("SpeechRecognition", "⏹️ End of speech")
                onSpeechStateChanged(true, false)
            }

            override fun onError(error: Int) {
                val errorMsg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error - Check microphone"
                    SpeechRecognizer.ERROR_CLIENT -> "Client error"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied"
                    SpeechRecognizer.ERROR_NETWORK -> "Network error - Check internet connection"
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected - Try speaking louder"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognition service busy - Try again"
                    SpeechRecognizer.ERROR_SERVER -> "Server error"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input detected"
                    else -> "Unknown error ($error)"
                }

                Log.e("SpeechRecognition", "❌ Error: $errorMsg (code: $error)")
                onSpeechError(errorMsg, error)
                onSpeechStateChanged(false, false)

                // Clean up
                try {
                    speechRecognizer?.destroy()
                } catch (e: Exception) {
                    Log.e("SpeechRecognition", "Error destroying recognizer", e)
                }
                speechRecognizer = null
            }

            override fun onResults(results: Bundle?) {
                try {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val confidenceScores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)

                    if (matches != null && matches.isNotEmpty()) {
                        val bestMatch = matches[0].trim()
                        val confidence = confidenceScores?.getOrNull(0) ?: 0.8f

                        Log.d("SpeechRecognition", "✅ Recognized: \"$bestMatch\" (${String.format("%.0f", confidence * 100)}%)")

                        if (bestMatch.isNotEmpty()) {
                            onSpeechResult(bestMatch, confidence)
                        } else {
                            onSpeechError("Empty result", SpeechRecognizer.ERROR_NO_MATCH)
                        }
                    } else {
                        Log.d("SpeechRecognition", "⚠️ No matches found")
                        onSpeechError("No speech recognized", SpeechRecognizer.ERROR_NO_MATCH)
                    }
                } catch (e: Exception) {
                    Log.e("SpeechRecognition", "❌ Error processing results", e)
                    onSpeechError("Error processing speech", -1)
                } finally {
                    onSpeechStateChanged(false, false)
                    try {
                        speechRecognizer?.destroy()
                    } catch (e: Exception) {
                        Log.e("SpeechRecognition", "Error in cleanup", e)
                    }
                    speechRecognizer = null
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                try {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partialText = matches?.firstOrNull()?.trim() ?: ""

                    if (partialText.isNotEmpty()) {
                        onPartialResult(partialText)
                        Log.d("SpeechRecognition", "📝 Partial: \"$partialText\"")
                    }
                } catch (e: Exception) {
                    // Ignore partial result errors
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {
                Log.v("SpeechRecognition", "Event: $eventType")
            }
        }
    }

    fun stopListening() {
        try {
            speechRecognizer?.stopListening()
            Log.d("SpeechRecognition", "Stopping listener")
        } catch (e: Exception) {
            Log.e("SpeechRecognition", "Error stopping", e)
        } finally {
            try {
                speechRecognizer?.destroy()
            } catch (e: Exception) {
                Log.e("SpeechRecognition", "Error destroying", e)
            }
            speechRecognizer = null
            onSpeechStateChanged(false, false)
        }
    }

    fun destroy() {
        stopListening()
    }
}

// --- Enhanced ViewModel with Physical Device Support ---
class VoiceChatViewModel : ViewModel() {
    private val _messages = mutableStateListOf<ChatMessage>()
    val messages: List<ChatMessage> = _messages

    var isListening by mutableStateOf(false)
    var isUserSpeaking by mutableStateOf(false)
    var speechText by mutableStateOf("")
    var errorMessage by mutableStateOf("")
    var volumeLevel by mutableStateOf(0f)
    var selectedLanguage by mutableStateOf(SUPPORTED_LANGUAGES.first())
    var isConnected by mutableStateOf(true)
    var showLanguageSelector by mutableStateOf(false)
    var showPermissionDialog by mutableStateOf(false)

    private var speechHelper: SpeechRecognitionHelper? = null
    private var lastRecognitionStartTime = 0L

    init {
        _messages.add(
            ChatMessage(
                text = "Hello! I'm your AI Translator. Tap the microphone and speak in any language.",
                isUser = false
            )
        )
    }

    fun initializeSpeechRecognition(context: Context) {
        Log.d("ViewModel", "Initializing speech recognition")

        speechHelper = SpeechRecognitionHelper(
            context = context,
            onSpeechResult = { text, confidence ->
                viewModelScope.launch {
                    speechText = text
                    errorMessage = "" // Clear any errors
                    sendMessage(text, confidence)
                    isListening = false
                    isUserSpeaking = false
                }
            },
            onSpeechError = { error, errorCode ->
                viewModelScope.launch {
                    errorMessage = error
                    isListening = false
                    isUserSpeaking = false
                    volumeLevel = 0f

                    Log.e("ViewModel", "Speech error: $error (code: $errorCode)")
                }
            },
            onSpeechStateChanged = { listening, speaking ->
                viewModelScope.launch {
                    isListening = listening
                    isUserSpeaking = speaking
                    if (!listening) {
                        volumeLevel = 0f
                    }

                    Log.d("ViewModel", "State changed - Listening: $listening, Speaking: $speaking")
                }
            },
            onVolumeChanged = { volume ->
                viewModelScope.launch {
                    volumeLevel = volume
                }
            },
            onPartialResult = { partialText ->
                viewModelScope.launch {
                    speechText = partialText
                }
            }
        )
    }

    fun startListening(context: Context) {
        Log.d("ViewModel", "=== START LISTENING CALLED ===")

        // Check permissions first
        if (!hasRecordPermission(context)) {
            errorMessage = "Microphone permission required"
            showPermissionDialog = true
            Log.e("ViewModel", "❌ No microphone permission")
            return
        }

        // Check network
        if (!checkNetworkConnectivity(context)) {
            errorMessage = "No internet connection. Speech recognition requires internet."
            isConnected = false
            Log.e("ViewModel", "❌ No network connection")
            return
        }

        // Prevent rapid calls
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastRecognitionStartTime < 500) {
            Log.w("ViewModel", "⚠️ Ignoring rapid call")
            return
        }
        lastRecognitionStartTime = currentTime

        // Initialize if needed
        if (speechHelper == null) {
            Log.d("ViewModel", "Initializing speech helper")
            initializeSpeechRecognition(context)
        }

        // Reset states
        speechText = ""
        errorMessage = ""
        isConnected = true
        volumeLevel = 0f

        // Log device info
        logDeviceInfo(context)

        // Start listening
        Log.d("ViewModel", "🎤 Calling speechHelper.startListening()")
        speechHelper?.startListening(selectedLanguage.code)
    }

    fun stopListening() {
        Log.d("ViewModel", "Stop listening called")
        speechHelper?.stopListening()
        isListening = false
        isUserSpeaking = false
        volumeLevel = 0f
    }

    private fun logDeviceInfo(context: Context) {
        Log.d("DeviceInfo", "=====================================")
        Log.d("DeviceInfo", "Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        Log.d("DeviceInfo", "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        Log.d("DeviceInfo", "Speech Available: ${SpeechRecognizer.isRecognitionAvailable(context)}")
        Log.d("DeviceInfo", "Language: ${selectedLanguage.name} (${selectedLanguage.code})")
        Log.d("DeviceInfo", "Network: $isConnected")
        Log.d("DeviceInfo", "Package: ${context.packageName}")
        Log.d("DeviceInfo", "=====================================")
    }

    private fun hasRecordPermission(context: Context): Boolean {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        Log.d("Permission", "RECORD_AUDIO permission: $hasPermission")
        return hasPermission
    }

    fun checkNetworkConnectivity(context: Context): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = connectivityManager.activeNetwork
            if (network == null) {
                isConnected = false
                Log.d("Network", "No active network")
                return false
            }

            val capabilities = connectivityManager.getNetworkCapabilities(network)
            if (capabilities == null) {
                isConnected = false
                Log.d("Network", "No network capabilities")
                return false
            }

            isConnected = (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

            Log.d("Network", "Connected: $isConnected")
        } else {
            @Suppress("DEPRECATION")
            val networkInfo = connectivityManager.activeNetworkInfo
            isConnected = networkInfo?.isConnectedOrConnecting == true
            Log.d("Network", "Connected (legacy): $isConnected")
        }

        return isConnected
    }

    fun sendMessage(userQuery: String, confidence: Float = 0f) {
        if (userQuery.isBlank()) return

        val userMessage = ChatMessage(
            text = userQuery,
            isUser = true,
            confidence = confidence,
            language = selectedLanguage.code
        )
        _messages.add(userMessage)

        simulateAIResponse(userQuery)
    }

    private fun simulateAIResponse(userQuery: String) {
        val streamingMessageId = UUID.randomUUID().toString()
        _messages.add(ChatMessage(id = streamingMessageId, text = "", isUser = false))

        val aiResponse = generateTranslationResponse(userQuery)

        viewModelScope.launch {
            var displayedText = ""
            for (char in aiResponse) {
                displayedText += char
                val index = _messages.indexOfFirst { it.id == streamingMessageId }
                if (index != -1) {
                    _messages[index] = _messages[index].copy(text = displayedText)
                }
                delay(20L)
            }
        }
    }

    private fun generateTranslationResponse(query: String): String {
        val lowerQuery = query.lowercase(Locale.getDefault())

        return when {
            lowerQuery.contains("hello") || lowerQuery.contains("hi") ->
                "Hello! I heard you say: \"$query\". I'm working as your AI translator!"

            lowerQuery.contains("thank") ->
                "You're welcome! You said: \"$query\""

            else ->
                "I understood: \"$query\". Your speech was recognized successfully in ${selectedLanguage.name}!"
        }
    }

    fun setLanguage(language: SupportedLanguage) {
        selectedLanguage = language
        stopListening()
        showLanguageSelector = false
        speechText = "Language set to ${language.name} ${language.flag}"

        viewModelScope.launch {
            delay(2000)
            speechText = ""
        }
    }

    fun clearChat() {
        _messages.clear()
        _messages.add(
            ChatMessage(
                text = "Chat cleared. Ready to translate!",
                isUser = false
            )
        )
    }

    fun handlePermissionResult(isGranted: Boolean) {
        showPermissionDialog = false
        if (!isGranted) {
            errorMessage = "Microphone permission is required for voice input"
        }
    }

    public override fun onCleared() {
        speechHelper?.destroy()
        super.onCleared()
    }
}
// --- COMPOSE UI COMPONENTS ---

@Composable
fun LanguageSelectorDialog(
    selectedLanguage: SupportedLanguage,
    onLanguageSelected: (SupportedLanguage) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Language", style = MaterialTheme.typography.titleMedium) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
            ) {
                items(SUPPORTED_LANGUAGES) { language ->
                    LanguageItem(
                        language = language,
                        isSelected = language.code == selectedLanguage.code,
                        onClick = { onLanguageSelected(language) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
fun LanguageItem(
    language: SupportedLanguage,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFFE0F2FE) else Color.White
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 2.dp else 0.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = language.flag,
                fontSize = 24.sp,
                modifier = Modifier.width(40.dp)
            )

            Text(
                text = language.name,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )

            if (isSelected) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_check),
                    contentDescription = "Selected",
                    tint = Color(0xFF0EA5E9),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun ConnectionWarning() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_warning),
                contentDescription = "Warning",
                tint = Color(0xFF856404),
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "No internet connection. Some features may not work.",
                color = Color(0xFF856404),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun VoiceInputSection(
    isListening: Boolean,
    isUserSpeaking: Boolean,
    speechText: String,
    errorMessage: String,
    volumeLevel: Float,
    selectedLanguage: SupportedLanguage,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    Column(
        modifier = modifier.padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Current language display
        LanguageChip(selectedLanguage)

        Spacer(modifier = Modifier.height(8.dp))

        // Status indicators
        if (isListening) {
            StatusIndicator(isUserSpeaking)
        }

        // Speech text display
        if (speechText.isNotBlank() &&
            speechText != "Speak now..." &&
            speechText != "No speech recognized") {

            SpeechTextDisplay(
                text = speechText,
                isUserSpeaking = isUserSpeaking
            )
        }

        // Error message
        if (errorMessage.isNotBlank()) {
            ErrorMessageDisplay(errorMessage)
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Voice Input Button with Visualization
        VoiceButtonWithVisualization(
            isListening = isListening,
            isUserSpeaking = isUserSpeaking,
            volumeLevel = volumeLevel,
            density = density,
            onStartListening = onStartListening,
            onStopListening = onStopListening
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Instructions
        InstructionText(isListening, isUserSpeaking, volumeLevel)
    }
}

@Composable
fun LanguageChip(language: SupportedLanguage) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE0F2FE)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = language.flag,
                fontSize = 16.sp
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = language.name,
                color = Color(0xFF0C4A6E),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
fun StatusIndicator(isUserSpeaking: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (isUserSpeaking) Color(0xFF10B981).copy(alpha = 0.1f)
                else Color(0xFF3B82F6).copy(alpha = 0.1f)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Animated pulse dot
        val pulse by rememberInfiniteTransition().animateFloat(
            initialValue = 0.8f,
            targetValue = 1.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(1000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            )
        )

        Box(modifier = Modifier.size(12.dp)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = if (isUserSpeaking) Color(0xFF10B981) else Color(0xFF3B82F6),
                    radius = size.minDimension / 2 * pulse
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = if (isUserSpeaking) "🎤 Speaking..." else "👂 Listening...",
            color = if (isUserSpeaking) Color(0xFF10B981) else Color(0xFF3B82F6),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 12.sp
        )
    }
}

@Composable
fun SpeechTextDisplay(text: String, isUserSpeaking: Boolean) {
    Card(
        modifier = Modifier
            .fillMaxWidth(0.9f)
            .padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isUserSpeaking) Color(0xFFD1FAE5) else Color.White
        ),
        elevation = CardDefaults.cardElevation(2.dp),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "You said:",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF64748B)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = Color(0xFF1E293B)
            )
        }
    }
}

@Composable
fun ErrorMessageDisplay(message: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth(0.8f)
            .padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF2F2)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_error),
                contentDescription = "Error",
                tint = Color(0xFFDC2626),
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = message,
                color = Color(0xFFDC2626),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun VoiceButtonWithVisualization(
    isListening: Boolean,
    isUserSpeaking: Boolean,
    volumeLevel: Float,
    density: androidx.compose.ui.unit.Density,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(200.dp)
    ) {
        // Background visualization circles
        if (isListening) {
            val circles = 3
            repeat(circles) { index ->
                val animatedRadius by animateFloatAsState(
                    targetValue = if (isUserSpeaking) {
                        (60.dp).toPx(density) + (volumeLevel * (8 + index * 4))
                    } else {
                        (60.dp).toPx(density) + (index * 10)
                    },
                    animationSpec = tween(durationMillis = 200)
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            drawContent()
                            drawCircle(
                                color = when {
                                    isUserSpeaking -> Color(0x2210B981)
                                    else -> Color(0x223B82F6)
                                },
                                radius = animatedRadius,
                                center = center
                            )
                        }
                )
            }
        }

        // Main voice button
        FloatingActionButton(
            onClick = {
                if (!isListening) {
                    Log.d("VoiceButton", "🎤 Start listening")
                    onStartListening()
                } else {
                    Log.d("VoiceButton", "⏹️ Stop listening")
                    onStopListening()
                }
            },
            modifier = Modifier.size(120.dp),
            containerColor = when {
                isUserSpeaking -> Color(0xFF10B981)
                isListening -> Color(0xFF3B82F6)
                else -> Color(0xFF7C3AED)
            },
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = if (isListening) 12.dp else 8.dp
            )
        ) {
            Icon(
                painter = painterResource(
                    id = if (isListening) R.drawable.ic_stop
                    else R.drawable.ic_mic
                ),
                contentDescription = if (isListening) "Stop listening" else "Start speaking",
                modifier = Modifier.size(56.dp),
                tint = Color.White
            )
        }
    }
}

// Extension function to convert Dp to Px
private fun Dp.toPx(density: androidx.compose.ui.unit.Density): Float {
    return density.run { this@toPx.toPx() }
}

@Composable
fun InstructionText(
    isListening: Boolean,
    isUserSpeaking: Boolean,
    volumeLevel: Float
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = when {
                isUserSpeaking -> "🎤 Speaking... Keep talking"
                isListening -> "👂 Listening... Speak clearly"
                else -> "🎤 Tap microphone to speak"
            },
            style = MaterialTheme.typography.titleMedium,
            color = when {
                isUserSpeaking -> Color(0xFF10B981)
                isListening -> Color(0xFF3B82F6)
                else -> Color(0xFF1E293B)
            }
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = when {
                isUserSpeaking -> "Volume: ${String.format("%.1f", volumeLevel)}"
                isListening -> "Will auto-stop after 2 seconds of silence"
                else -> "Supports ${SUPPORTED_LANGUAGES.size} languages"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF64748B),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun ChatList(
    messages: List<ChatMessage>,
    scrollState: androidx.compose.foundation.lazy.LazyListState,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        state = scrollState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(messages) { message ->
            MessageBubble(message)
        }
    }
}

@Composable
fun MessageBubble(message: ChatMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start,
            modifier = Modifier
                .fillMaxWidth(0.85f)
                .padding(horizontal = 4.dp)
        ) {
            // Time and confidence
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = message.formattedTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp
                )

                if (message.isUser && message.confidence != null) {
                    Text(
                        text = "${String.format("%.0f", message.confidence * 100)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Message bubble
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (message.isUser) {
                        Color(0xFF06B6D4)
                    } else {
                        Color(0xFFF1F5F9)
                    }
                ),
                shape = when {
                    message.isUser -> RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 4.dp,
                        bottomStart = 16.dp,
                        bottomEnd = 16.dp
                    )
                    else -> RoundedCornerShape(
                        topStart = 4.dp,
                        topEnd = 16.dp,
                        bottomStart = 16.dp,
                        bottomEnd = 16.dp
                    )
                },
                elevation = CardDefaults.cardElevation(1.dp)
            ) {
                Text(
                    text = if (message.text.isEmpty()) "▋" else message.text,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    color = if (message.isUser) Color.White else Color(0xFF1E293B),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
    }
}

// --- Main COMPOSE UI Screen ---
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceTranslatorScreen(
    viewModel: VoiceChatViewModel = viewModel()
) {
    val context = LocalContext.current
    val scrollState = rememberLazyListState()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.handlePermissionResult(isGranted)
        if (isGranted) {
            viewModel.startListening(context)
        }
    }

    // Initialize speech recognition on first load
    LaunchedEffect(Unit) {
        viewModel.initializeSpeechRecognition(context)
    }

    LaunchedEffect(viewModel.messages.size) {
        if (viewModel.messages.isNotEmpty()) {
            scrollState.animateScrollToItem(viewModel.messages.size - 1)
        }
    }

    // Check network periodically
    LaunchedEffect(key1 = Unit) {
        while (true) {
            viewModel.checkNetworkConnectivity(context)
            delay(5000) // Check every 5 seconds
        }
    }

    // Show permission dialog if needed
    if (viewModel.showPermissionDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.showPermissionDialog = false },
            title = { Text("Microphone Permission Required") },
            text = { Text("This app needs microphone access to recognize your speech. Please grant the permission in settings.") },
            confirmButton = {
                Button(
                    onClick = {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                ) {
                    Text("Grant Permission")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.showPermissionDialog = false }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("AI Translator", color = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        if (!viewModel.isConnected) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_wifi_off),
                                contentDescription = "No connection",
                                tint = Color(0xFFFF6B6B),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF1E293B),
                    titleContentColor = Color.White
                ),
                actions = {
                    // Language selector
                    IconButton(
                        onClick = { viewModel.showLanguageSelector = true }
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_language),
                            contentDescription = "Select language",
                            tint = Color.White
                        )
                    }

                    // Clear chat
                    IconButton(
                        onClick = { viewModel.clearChat() }
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_delete),
                            contentDescription = "Clear chat",
                            tint = Color.White
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(Color(0xFFF8FAFC))
            ) {
                // Language Selector Dialog
                if (viewModel.showLanguageSelector) {
                    LanguageSelectorDialog(
                        selectedLanguage = viewModel.selectedLanguage,
                        onLanguageSelected = { viewModel.setLanguage(it) },
                        onDismiss = { viewModel.showLanguageSelector = false }
                    )
                }

                // Chat History
                ChatList(
                    messages = viewModel.messages,
                    scrollState = scrollState,
                    modifier = Modifier.weight(1f)
                )

                // Connection Warning
                if (!viewModel.isConnected) {
                    ConnectionWarning()
                }

                // Voice Input Area
                VoiceInputSection(
                    isListening = viewModel.isListening,
                    isUserSpeaking = viewModel.isUserSpeaking,
                    speechText = viewModel.speechText,
                    errorMessage = viewModel.errorMessage,
                    volumeLevel = viewModel.volumeLevel,
                    selectedLanguage = viewModel.selectedLanguage,
                    onStartListening = {
                        if (ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            viewModel.startListening(context)
                        } else {
                            viewModel.showPermissionDialog = true
                        }
                    },
                    onStopListening = { viewModel.stopListening() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

// --- Main Activity for COMPOSE ---
class Broadcast : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            ViviaiTheme {
                VoiceTranslatorScreen()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // We don't need to access viewModel here anymore
    }

    override fun onResume() {
        super.onResume()
        // We don't need to access viewModel here anymore
    }
}

// --- Preview Function ---
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun VoiceTranslatorPreview() {
    ViviaiTheme {
        VoiceTranslatorScreen()
    }
}