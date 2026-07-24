package com.example

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RestaurantMenu
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.AppDatabase
import com.example.data.ChatMessageEntity
import com.example.data.ChatRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class NicoMode(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    CHAT("Chat", Icons.Default.Message),
    LIVE("Live", Icons.Default.Call),
    IMAGE("Imagen", Icons.Default.Image),
    VIDEO("Video", Icons.Default.VideoLibrary),
    CODE("Apps/Juegos", Icons.Default.Code),
    TRANSLATOR("Traductor", Icons.Default.Translate),
    TUTOR("Tutor", Icons.Default.School),
    RECIPES("Recetas", Icons.Default.RestaurantMenu),
    WRITING("Redacción", Icons.Default.EditNote)
}

data class ChatMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String = "",
    val isUser: Boolean = false,
    val imageData: String? = null
)

fun ChatMessageEntity.toChatMessage(): ChatMessage {
    return ChatMessage(id = this.id, text = this.text, isUser = this.isUser, imageData = this.imageData)
}

fun ChatMessage.toEntity(): ChatMessageEntity {
    return ChatMessageEntity(id = this.id, text = this.text, isUser = this.isUser, imageData = this.imageData)
}

class NicoViewModel(private val repository: ChatRepository) : ViewModel() {
    val messages: StateFlow<List<ChatMessage>> = repository.allMessages
        .map { list -> list.map { it.toChatMessage() } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _currentMode = MutableStateFlow(NicoMode.CHAT)
    val currentMode: StateFlow<NicoMode> = _currentMode.asStateFlow()
    
    private val _currentLanguage = MutableStateFlow("Español")
    val currentLanguage: StateFlow<String> = _currentLanguage.asStateFlow()

    fun setLanguage(language: String) {
        _currentLanguage.value = language
    }
    
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun setMode(mode: NicoMode) {
        _currentMode.value = mode
    }

    fun sendMessage(text: String) {
        if (text.isBlank() || _isLoading.value) return
        
        val userMsg = ChatMessage(text = text, isUser = true)
        val history = messages.value.toList()
        
        _isLoading.value = true

        viewModelScope.launch {
            repository.insert(userMsg.toEntity())
            
            val responseMsg = try {
                when (_currentMode.value) {
                    NicoMode.CHAT -> handleChat(text, history)
                    NicoMode.LIVE -> handleLive(text, history)
                    NicoMode.IMAGE -> handleImageGeneration(text)
                    NicoMode.VIDEO -> handleVideoGeneration(text)
                    NicoMode.CODE -> handleCodeGeneration(text)
                    NicoMode.TRANSLATOR -> handleTranslator(text, history)
                    NicoMode.TUTOR -> handleTutor(text, history)
                    NicoMode.RECIPES -> handleRecipes(text, history)
                    NicoMode.WRITING -> handleWriting(text, history)
                }
            } catch (e: java.net.SocketTimeoutException) {
                ChatMessage(text = "La respuesta está tardando demasiado. Intenta nuevamente.")
            } catch (e: retrofit2.HttpException) {
                ChatMessage(text = "Hubo un error de conexión (${e.code()}). Intenta de nuevo.")
            } catch (e: Exception) {
                ChatMessage(text = "Hubo un error al procesar tu solicitud: ${e.message}")
            }
            repository.insert(responseMsg.toEntity())
            _isLoading.value = false
        }
    }
    
    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    private fun buildContents(prompt: String, history: List<ChatMessage>): List<Content> {
        val contents = mutableListOf<Content>()
        var lastRole: String? = null
        for (msg in history) {
            val role = if (msg.isUser) "user" else "model"
            if (role != lastRole) {
                contents.add(Content(role = role, parts = listOf(Part(text = msg.text))))
                lastRole = role
            } else {
                if (contents.isNotEmpty()) {
                    val lastContent = contents.last()
                    contents[contents.size - 1] = lastContent.copy(parts = lastContent.parts + Part(text = "\n\n" + msg.text))
                }
            }
        }
        
        val promptRole = "user"
        if (promptRole != lastRole) {
            contents.add(Content(role = promptRole, parts = listOf(Part(text = prompt))))
        } else {
            if (contents.isNotEmpty()) {
                val lastContent = contents.last()
                contents[contents.size - 1] = lastContent.copy(parts = lastContent.parts + Part(text = "\n\n" + prompt))
            } else {
                contents.add(Content(role = promptRole, parts = listOf(Part(text = prompt))))
            }
        }
        
        return contents
    }

    private suspend fun handleChat(prompt: String, history: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val lang = _currentLanguage.value
        val request = GenerateContentRequest(
            contents = buildContents(prompt, history),
            systemInstruction = Content(parts = listOf(Part(text = "Eres Nico AI, un asistente amigable y útil. Responde de manera clara y concisa en el idioma: $lang.")))
        )
        val response = RetrofitClient.service.generateContent(BuildConfig.GEMINI_API_KEY, request)
        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "Lo siento, no pude procesar eso."
        ChatMessage(text = responseText)
    }

    private suspend fun handleLive(prompt: String, history: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val lang = _currentLanguage.value
        val request = GenerateContentRequest(
            contents = buildContents(prompt, history),
            systemInstruction = Content(parts = listOf(Part(text = "Eres Nico AI en una llamada de voz. Responde de forma muy conversacional, natural, directa y concisa, como si estuvieras hablando por teléfono. Usa muletillas naturales de vez en cuando. Habla estrictamente en: $lang.")))
        )
        val response = RetrofitClient.service.generateContent(BuildConfig.GEMINI_API_KEY, request)
        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "No pude escuchar bien, ¿puedes repetir?"
        ChatMessage(text = responseText)
    }

    private suspend fun handleImageGeneration(prompt: String): ChatMessage = withContext(Dispatchers.IO) {
        ChatMessage(text = "¡Para crear imágenes necesitas crear una cuenta de Nico AI! Únete para desbloquear esta función.")
    }

    private suspend fun handleVideoGeneration(prompt: String): ChatMessage = withContext(Dispatchers.IO) {
        ChatMessage(text = "¡Para crear videos necesitas crear una cuenta de Nico AI! Únete para desbloquear esta función.")
    }

    private suspend fun handleCodeGeneration(prompt: String): ChatMessage = withContext(Dispatchers.IO) {
        ChatMessage(text = "¡Para programar apps y juegos necesitas crear una cuenta de Nico AI! Únete para desbloquear esta función.")
    }

    private suspend fun handleTranslator(prompt: String, history: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val lang = _currentLanguage.value
        val request = GenerateContentRequest(
            contents = buildContents(prompt, history),
            systemInstruction = Content(parts = listOf(Part(text = "Eres Nico AI, un traductor políglota experto. Traduce el texto que el usuario te dé al idioma solicitado, o si no especifica, al $lang. Mantén el tono y el contexto. Responde en $lang si es una pregunta general.")))
        )
        val response = RetrofitClient.service.generateContent(BuildConfig.GEMINI_API_KEY, request)
        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "No pude traducir el texto."
        ChatMessage(text = responseText)
    }

    private suspend fun handleTutor(prompt: String, history: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val lang = _currentLanguage.value
        val request = GenerateContentRequest(
            contents = buildContents(prompt, history),
            systemInstruction = Content(parts = listOf(Part(text = "Eres Nico AI, un tutor paciente y didáctico. Explica conceptos complejos de manera sencilla, usando analogías y ejemplos claros. Responde en el idioma: $lang.")))
        )
        val response = RetrofitClient.service.generateContent(BuildConfig.GEMINI_API_KEY, request)
        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "No pude procesar la consulta de estudio."
        ChatMessage(text = responseText)
    }

    private suspend fun handleRecipes(prompt: String, history: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val lang = _currentLanguage.value
        val request = GenerateContentRequest(
            contents = buildContents(prompt, history),
            systemInstruction = Content(parts = listOf(Part(text = "Eres Nico AI, un chef experto. Da recetas de cocina, instrucciones paso a paso, tiempos de cocción y consejos culinarios basados en lo que pida el usuario. Responde en el idioma: $lang.")))
        )
        val response = RetrofitClient.service.generateContent(BuildConfig.GEMINI_API_KEY, request)
        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "No pude encontrar una receta para eso."
        ChatMessage(text = responseText)
    }

    private suspend fun handleWriting(prompt: String, history: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val lang = _currentLanguage.value
        val request = GenerateContentRequest(
            contents = buildContents(prompt, history),
            systemInstruction = Content(parts = listOf(Part(text = "Eres Nico AI, un asistente de redacción experto. Ayuda a redactar correos, ensayos, poemas o cualquier texto con excelente ortografía, gramática y estilo en el idioma: $lang.")))
        )
        val response = RetrofitClient.service.generateContent(BuildConfig.GEMINI_API_KEY, request)
        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: "No pude generar el texto."
        ChatMessage(text = responseText)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val database = AppDatabase.getDatabase(this)
        val repository = ChatRepository(database.chatDao())
        
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                NicoApp(repository)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NicoApp(repository: ChatRepository) {
    val viewModel: NicoViewModel = viewModel(factory = NicoViewModelFactory(repository))
    
    val messages by viewModel.messages.collectAsState()
    val currentMode by viewModel.currentMode.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val keyboardController = LocalSoftwareKeyboardController.current
    
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showAuthDialog by remember { mutableStateOf(false) }
    if (showAuthDialog) {
        AuthDialog(onDismiss = { showAuthDialog = false })
    }

    var showSettingsDialog by remember { mutableStateOf(false) }
    if (showSettingsDialog) {
        SettingsDialog(viewModel = viewModel, onDismiss = { showSettingsDialog = false })
    }

    val speechRecognizerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val recognizedText = results?.get(0)
            if (!recognizedText.isNullOrEmpty()) {
                inputText = recognizedText
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Spacer(Modifier.height(16.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable { scope.launch { drawerState.close() }; showAuthDialog = true },
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.AccountCircle,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(
                                "Únete a Nico AI",
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Desbloquea todo el poder",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Historial", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(messages.filter { it.isUser }.reversed()) { msg ->
                        NavigationDrawerItem(
                            label = { 
                                Text(
                                    text = msg.text, 
                                    maxLines = 1, 
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium
                                ) 
                            },
                            selected = false,
                            onClick = { 
                                scope.launch { drawerState.close() } 
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                        )
                    }
                }
                Row(modifier = Modifier.padding(16.dp)) {
                    Button(
                        onClick = { viewModel.clearHistory() },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)
                    ) {
                        Text("Borrar Historial", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Background Gradient
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.background,
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f),
                                MaterialTheme.colorScheme.background
                            )
                        )
                    )
            )

            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.systemBars
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    // Modern Glass Header
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(24.dp),
                        shadowElevation = 0.dp,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f), CircleShape)
                                        .size(44.dp)
                                ) {
                                    Icon(Icons.Default.Menu, contentDescription = "Menú", tint = MaterialTheme.colorScheme.onSurface)
                                }
                                Spacer(modifier = Modifier.width(16.dp))
                                Image(
                                    painter = painterResource(id = R.drawable.logo_dentro_de_la_app),
                                    contentDescription = "Nico AI Avatar",
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .shadow(12.dp, CircleShape, spotColor = MaterialTheme.colorScheme.primary),
                                    contentScale = ContentScale.Crop
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column {
                                    Text(
                                        "Nico AI", 
                                        style = MaterialTheme.typography.titleMedium, 
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        "Siempre en línea \u2728", 
                                        style = MaterialTheme.typography.labelMedium, 
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { showSettingsDialog = true },
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                        .size(40.dp)
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = "Configuración", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                IconButton(
                                    onClick = { showAuthDialog = true },
                                    modifier = Modifier
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
                                            ),
                                            CircleShape
                                        )
                                        .size(40.dp)
                                ) {
                                    Icon(Icons.Default.AccountCircle, contentDescription = "Cuenta", tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }

                    ModeSelector(
                        currentMode = currentMode,
                        onModeSelected = { viewModel.setMode(it) }
                    )
                    
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (messages.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(32.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.logo_dentro_de_la_app),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(120.dp)
                                        .clip(CircleShape)
                                        .shadow(32.dp, CircleShape, spotColor = MaterialTheme.colorScheme.primary),
                                    contentScale = ContentScale.Crop
                                )
                                Spacer(modifier = Modifier.height(24.dp))
                                Text(
                                    text = "¿Qué vamos a crear hoy?",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Elige un modo arriba o simplemente escríbeme lo que necesites.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                contentPadding = PaddingValues(vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                items(messages, key = { it.id }) { msg ->
                                    MessageBubble(message = msg, modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = tween(300)))
                                }
                                if (isLoading) {
                                    item {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(8.dp),
                                            horizontalArrangement = Arrangement.Start,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Image(
                                                painter = painterResource(id = R.drawable.logo_dentro_de_la_app),
                                                contentDescription = null,
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .shadow(8.dp, CircleShape, spotColor = MaterialTheme.colorScheme.primary),
                                                contentScale = ContentScale.Crop
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Surface(
                                                shape = RoundedCornerShape(20.dp),
                                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)),
                                                modifier = Modifier.height(40.dp)
                                            ) {
                                                Box(modifier = Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(20.dp),
                                                        strokeWidth = 2.5.dp,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    
                    // Hyper Modern Input Area
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp)
                            .imePadding()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(32.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                            shadowElevation = 16.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BasicTextField(
                                    value = inputText,
                                    onValueChange = { inputText = it },
                                    modifier = Modifier.weight(1f),
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 4,
                                    decorationBox = { innerTextField ->
                                        if (inputText.isEmpty()) {
                                            Text(
                                                text = getPlaceholderText(currentMode),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                style = MaterialTheme.typography.bodyLarge
                                            )
                                        }
                                        innerTextField()
                                    }
                                )
                                
                                Spacer(modifier = Modifier.width(8.dp))
                                
                                IconButton(
                                    onClick = {
                                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        }
                                        speechRecognizerLauncher.launch(intent)
                                    },
                                    modifier = Modifier
                                        .size(44.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), CircleShape)
                                ) {
                                    Icon(Icons.Default.Mic, contentDescription = "Dictar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)))
                                        .clickable(enabled = inputText.isNotBlank() && !isLoading) {
                                            viewModel.sendMessage(inputText)
                                            inputText = ""
                                            keyboardController?.hide()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Enviar", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AuthDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(32.dp),
        title = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.AccountCircle,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = Color.White
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Únete a Nico AI",
                    fontWeight = FontWeight.Black,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Text(
                "Desbloquea todo el potencial de la IA: creación de imágenes, videos, programación de apps y mucho más. ¡Todo en un solo lugar y de manera instantánea!",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp)
            ) {
                Text("Crear Cuenta Gratuita", fontWeight = FontWeight.ExtraBold, fontSize = MaterialTheme.typography.titleMedium.fontSize)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Text("Ya tengo cuenta", fontWeight = FontWeight.Bold)
            }
        }
    )
}

fun getPlaceholderText(mode: NicoMode): String = when (mode) {
    NicoMode.CHAT -> "Escribe tu mensaje..."
    NicoMode.LIVE -> "Habla con Nico..."
    NicoMode.IMAGE -> "Imagina algo y descríbelo..."
    NicoMode.VIDEO -> "¿Qué video tienes en mente?"
    NicoMode.CODE -> "Describe la app que quieres crear..."
    NicoMode.TRANSLATOR -> "¿Qué deseas traducir?"
    NicoMode.TUTOR -> "¿Qué tema quieres estudiar hoy?"
    NicoMode.RECIPES -> "¿Qué ingredientes tienes?"
    NicoMode.WRITING -> "¿Sobre qué quieres escribir?"
}

@Composable
fun ModeSelector(
    currentMode: NicoMode,
    onModeSelected: (NicoMode) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 24.dp)
    ) {
        items(NicoMode.entries) { mode ->
            val isSelected = currentMode == mode
            
            val bgColor by animateColorAsState(
                targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                label = "bgColor"
            )
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "contentColor"
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = bgColor,
                contentColor = contentColor,
                onClick = { onModeSelected(mode) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = mode.icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    AnimatedVisibility(visible = isSelected) {
                        Text(
                            text = mode.title,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MessageBubble(message: ChatMessage, modifier: Modifier = Modifier) {
    val isUser = message.isUser
    
    val userGradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary
        )
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isUser) {
            Image(
                painter = painterResource(id = R.drawable.logo_dentro_de_la_app),
                contentDescription = null,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .shadow(4.dp, CircleShape, spotColor = MaterialTheme.colorScheme.primary),
                contentScale = ContentScale.Crop
            )
            Spacer(modifier = Modifier.width(12.dp))
        }

        val shape = if (isUser) {
            RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp)
        } else {
            RoundedCornerShape(24.dp, 24.dp, 24.dp, 6.dp)
        }

        Box(
            modifier = Modifier
                .clip(shape)
                .then(
                    if (isUser) Modifier.background(userGradient)
                    else Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                )
                .then(
                    if (!isUser) Modifier.border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), shape)
                    else Modifier
                )
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .widthIn(max = 300.dp)
        ) {
            Column {
                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        color = if (isUser) Color.White else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                        lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.2f
                    )
                }
                
                if (message.imageData != null) {
                    if (message.text.isNotBlank()) Spacer(modifier = Modifier.height(12.dp))
                    val bitmap = remember(message.imageData) {
                        decodeBase64ToBitmap(message.imageData)
                    }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Imagen generada",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }
        }
    }
}

fun decodeBase64ToBitmap(base64Str: String): Bitmap? {
    return try {
        val decodedBytes = Base64.decode(base64Str, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
    } catch (e: Exception) {
        null
    }
}

@Composable
fun SettingsDialog(viewModel: NicoViewModel, onDismiss: () -> Unit) {
    val languages = listOf("Español", "Inglés", "Chino", "Ruso", "Español (LATAM)", "Portugués")
    val currentLanguage by viewModel.currentLanguage.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configuración - Idioma", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                languages.forEach { language ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setLanguage(language) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = language == currentLanguage,
                            onClick = { viewModel.setLanguage(language) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = language)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        }
    )
}
