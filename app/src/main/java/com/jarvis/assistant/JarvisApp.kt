package com.jarvis.assistant

import android.app.Application
import com.jarvis.assistant.security.SecurityManager
import com.jarvis.assistant.audio.BatteryVoiceMonitor
import com.jarvis.assistant.audio.VoskModelManager
import com.jarvis.assistant.automation.calling.SmartVoiceCaller
import com.jarvis.assistant.automation.command.CommandExecutor
import com.jarvis.assistant.automation.contacts.ContactResolver
import com.jarvis.assistant.automation.instagram.InstagramVoiceController
import com.jarvis.assistant.automation.notifications.SmartNotificationReaderManager
import com.jarvis.assistant.automation.phone.PhoneControlManager
import com.jarvis.assistant.automation.whatsapp.WhatsAppAssistant
import com.jarvis.assistant.automation.whatsapp.WhatsAppAutomationManager
import com.jarvis.assistant.automation.youtube.YouTubeAutomationManager
import com.jarvis.assistant.companion.ProactiveCompanionManager
import com.jarvis.assistant.data.memory.MemoryDatabase
import com.jarvis.assistant.data.memory.MemoryManager
import com.jarvis.assistant.data.memory.MemoryRepository
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.preferences.YouTubePreferences
import com.jarvis.assistant.data.repository.ChatRepository
import com.jarvis.assistant.nexus.brain.JarvisBrainEngine
import com.jarvis.assistant.nexus.memory.NexusMemoryEngine
import com.jarvis.assistant.personality.PersonalityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class JarvisApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var preferences: AppPreferences
        private set

    lateinit var chatRepository: ChatRepository
        private set

    lateinit var memoryDatabase: MemoryDatabase
        private set

    lateinit var memoryRepository: MemoryRepository
        private set

    lateinit var memoryManager: MemoryManager
        private set

    lateinit var youTubePreferences: YouTubePreferences
        private set

    lateinit var youTubeAutomationManager: YouTubeAutomationManager
        private set

    lateinit var contactResolver: ContactResolver
        private set

    lateinit var phoneControlManager: PhoneControlManager
        private set

    lateinit var whatsAppAssistant: WhatsAppAssistant
        private set

    lateinit var whatsAppAutomationManager: WhatsAppAutomationManager
        private set

    lateinit var instagramVoiceController: InstagramVoiceController
        private set

    lateinit var batteryVoiceMonitor: BatteryVoiceMonitor
        private set

    lateinit var proactiveCompanionManager: ProactiveCompanionManager
        private set

    lateinit var smartNotificationReaderManager: SmartNotificationReaderManager
        private set

    lateinit var smartVoiceCaller: SmartVoiceCaller
        private set

    lateinit var commandExecutor: CommandExecutor
        private set

    lateinit var nexusMemoryEngine: NexusMemoryEngine
        private set

    lateinit var jarvisBrainEngine: JarvisBrainEngine
        private set

    lateinit var personalityManager: PersonalityManager
        private set

    override fun onCreate() {
        super.onCreate()
        SecurityManager.verify(this)
        instance = this
        preferences = AppPreferences(this)
        chatRepository = ChatRepository(preferences)

        // Memory System
        memoryDatabase = MemoryDatabase.getInstance(this)
        memoryRepository = MemoryRepository(memoryDatabase.memoryDao())
        memoryManager = MemoryManager(memoryRepository, preferences, chatRepository, appScope)

        // Automation Systems
        youTubePreferences = YouTubePreferences(this)
        youTubeAutomationManager = YouTubeAutomationManager(this, youTubePreferences)
        contactResolver = ContactResolver(this)
        phoneControlManager = PhoneControlManager(this, contactResolver)
        whatsAppAssistant = WhatsAppAssistant(this, contactResolver)
        whatsAppAutomationManager = WhatsAppAutomationManager(this, preferences)
        instagramVoiceController = InstagramVoiceController(this, preferences, phoneControlManager)
        proactiveCompanionManager = ProactiveCompanionManager(this)
        personalityManager = PersonalityManager.getInstance(this)
        smartNotificationReaderManager = SmartNotificationReaderManager(this)
        smartVoiceCaller = SmartVoiceCaller(this, contactResolver)
        batteryVoiceMonitor = BatteryVoiceMonitor(this, proactiveCompanionManager.settings)
        batteryVoiceMonitor.stop()
        proactiveCompanionManager.syncBackgroundExecution()

        // Command Engine
        commandExecutor = CommandExecutor(
            phoneManager = phoneControlManager,
            youtubeManager = youTubeAutomationManager,
            whatsappAssistant = whatsAppAssistant,
            memoryManager = memoryManager
        )

        // JARVIS NEXUS Engines (Memory + Brain)
        nexusMemoryEngine = NexusMemoryEngine.create(
            context = this,
            repository = memoryRepository,
            legacyManager = memoryManager,
            preferences = preferences
        )
        jarvisBrainEngine = JarvisBrainEngine(
            memoryEngine = nexusMemoryEngine,
            preferences = preferences,
            commandExecutor = commandExecutor
        )
        appScope.launch(Dispatchers.IO) {
            nexusMemoryEngine.enforceExpirationPolicies()
        }

        VoskModelManager.init(this, CoroutineScope(Dispatchers.Default))

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivities = 0
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                com.jarvis.assistant.util.ThemeManager.applyTheme(activity)
            }
            override fun onActivityStarted(activity: android.app.Activity) {
                startedActivities++
                if (startedActivities == 1) {
                    _isAppForeground.value = true
                    proactiveCompanionManager.syncBackgroundExecution()
                }
            }
            override fun onActivityResumed(activity: android.app.Activity) {
                currentResumedActivity = activity
                com.jarvis.assistant.util.ThemeManager.applyTheme(activity)
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                if (currentResumedActivity === activity) {
                    currentResumedActivity = null
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) _isAppForeground.value = false
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {
                if (currentResumedActivity === activity) {
                    currentResumedActivity = null
                }
            }
        })
    }

    var currentResumedActivity: android.app.Activity? = null
        private set

    fun moveAppToBack(): Boolean {
        val act = currentResumedActivity ?: return false
        return try {
            act.moveTaskToBack(true)
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private val _isAppForeground = MutableStateFlow(false)
        val isAppForeground: StateFlow<Boolean> = _isAppForeground.asStateFlow()

        lateinit var instance: JarvisApp
            private set
    }
}

