package com.invictus.kodex.ai.settings

import com.invictus.kodex.ui.components.KodexAlertDialog
import android.app.Application
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.invictus.kodex.ai.agent.AiUsage
import com.invictus.kodex.ai.keys.AiKeyStore
import com.invictus.kodex.ai.prefs.AiPrefs
import com.invictus.kodex.ai.provider.AiErrorPresenter
import com.invictus.kodex.feature.settings.settingsSearchTarget
import com.invictus.kodex.ai.provider.AiException
import com.invictus.kodex.ai.provider.AiMessage
import com.invictus.kodex.ai.provider.AiModel
import com.invictus.kodex.ai.provider.AiProvider
import com.invictus.kodex.ai.provider.GeminiProvider
import com.invictus.kodex.ai.provider.KeyTier
import com.invictus.kodex.ai.provider.ModelAdvisor
import com.invictus.kodex.ai.provider.AiRequest
import com.invictus.kodex.ai.provider.ModelInfo
import com.invictus.kodex.ai.provider.ModelCatalog
import com.invictus.kodex.ai.provider.ProviderPresets
import com.invictus.kodex.ai.provider.ProviderRegistry
import com.invictus.kodex.ai.usage.UsageLedger
import com.invictus.kodex.ai.usage.UsageStore
import com.invictus.kodex.ai.usage.UsageView
import com.invictus.kodex.ai.ui.chat.AiTag
import com.invictus.kodex.ai.ui.chat.TierTag
import com.invictus.kodex.ui.icons.XIcons
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.invictus.kodex.R
import androidx.compose.ui.platform.LocalContext
import com.invictus.kodex.ai.ui.chat.AgentChatViewModel
import com.invictus.kodex.ai.ui.chat.MemorySheet
import com.invictus.kodex.feature.settings.SettingsSectionHeader
import com.invictus.kodex.ai.agent.GlobalMemoryDocs
import com.invictus.kodex.ai.agent.MemoryDocs
import kotlinx.coroutines.flow.map
import java.io.File

class AiSettingsViewModel(
    private val app: Application,
    private val prefs: AiPrefs = AiPrefs(app),
    private val keyStore: AiKeyStore = AiKeyStore(app),
) : ViewModel() {

    sealed interface TestState {
        data object Idle : TestState
        data object Testing : TestState
        data class Ok(val millis: Long, val model: String) : TestState
        data class Failed(val title: String, val detail: String) : TestState
    }

    val providerId: StateFlow<String> = prefs.providerId.stateIn(viewModelScope, SharingStarted.Eagerly, "claude")
    val customModel: StateFlow<String> = prefs.customModel.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val consent: StateFlow<Boolean> = prefs.consentGranted.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val globs: StateFlow<String> = prefs.excludeGlobs.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val autoApply: StateFlow<Boolean> = prefs.autoApply.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val memoryEnabled: StateFlow<Boolean> = prefs.memoryEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val notifyOnDone: StateFlow<Boolean> = prefs.notifyOnDone.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Universal memory + instructions (not tied to any project), edited in the sheet opened from the settings row. */
    val globalDocs: MemoryDocs = GlobalMemoryDocs(app, prefs, viewModelScope)

    private val _modelId = MutableStateFlow("")
    val modelId: StateFlow<String> = _modelId.asStateFlow()

    private val _models = MutableStateFlow<List<AiModel>>(emptyList())
    /** Dropdown contents: curated defaults, replaced by the live catalogue once it loads. */
    val models: StateFlow<List<AiModel>> = _models.asStateFlow()
    private var modelsJob: Job? = null

    private val _providersVersion = MutableStateFlow(0)
    /** Bumped when a custom provider is added or removed, so the provider list recomposes. */
    val providersVersion: StateFlow<Int> = _providersVersion.asStateFlow()

    /** Plan of the saved key as far as we can tell, and the model that suits it best. */
    data class TierInfo(val override: String = "", val effective: KeyTier = KeyTier.UNKNOWN, val detecting: Boolean = false)

    private val _tier = MutableStateFlow(TierInfo())
    val tier: StateFlow<TierInfo> = _tier.asStateFlow()
    private val _recommended = MutableStateFlow<ModelAdvisor.Pick?>(null)
    val recommended: StateFlow<ModelAdvisor.Pick?> = _recommended.asStateFlow()

    private val _hasKey = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val hasKey: StateFlow<Map<String, Boolean>> = _hasKey.asStateFlow()

    private val _test = MutableStateFlow<TestState>(TestState.Idle)
    val test: StateFlow<TestState> = _test.asStateFlow()

    private val _keyHint = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Masked tail of each saved key ("••••a1b2"), so the user can tell which key is stored without revealing it. */
    val keyHint: StateFlow<Map<String, String>> = _keyHint.asStateFlow()

    val usage: StateFlow<AiUsage.Snapshot> = AiUsage.state
    val ledger = UsageStore.ledger
    val dailyLimits = UsageStore.limits

    fun setDailyLimit(provider: String, model: String, limit: Int) = UsageStore.setDailyLimit(provider, model, limit)

    private val _messages = MutableStateFlow<String?>(null)
    val messages: StateFlow<String?> = _messages.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            prefs.migrateRetiredModels()
            prefs.providerId.collect { p ->
                _modelId.value = prefs.modelId(p).first()
                loadModels(p)
            }
        }
    }

    /** Shows the last known list at once (cache, else the small fallback), then swaps in the live one if a key is saved. */
    private fun loadModels(providerId: String) {
        modelsJob?.cancel()
        val provider = ProviderRegistry.byId(providerId)
        _models.value = ModelCatalog.models(provider)
        modelsJob = viewModelScope.launch {
            publishTier(provider, detecting = false)
            val key = keyStore.get(provider.id) ?: return@launch
            val list = ModelCatalog.refresh(provider, key, force = true)
            _models.value = list
            if (provider.id == "gemini") detectTierIfNeeded(provider, key, list)
            publishTier(provider, detecting = false)
            // A saved model the provider no longer lists is switched to the best current one.
            val live = ModelCatalog.cached(provider.id)
            val saved = _modelId.value
            if (customModel.value.isBlank() && live.isNotEmpty() && saved.isNotBlank() && live.none { it.id == saved }) {
                _recommended.value?.let { selectModel(it.model.id) }
            }
        }
    }

    private suspend fun publishTier(provider: AiProvider, detecting: Boolean) {
        val tierNow = prefs.effectiveTier(provider.id)
        _tier.value = TierInfo(prefs.tierOverride(provider.id).first(), tierNow, detecting)
        _recommended.value = ModelAdvisor.recommend(provider.id, _models.value, tierNow)
    }

    /** One tiny request to the newest Pro model tells a free Gemini key from a paid one (see [GeminiProvider.probeTier]). */
    private suspend fun detectTierIfNeeded(provider: AiProvider, key: String, models: List<AiModel>) {
        if (prefs.tierOverride(provider.id).first().isNotEmpty()) return
        if (prefs.tierDetected(provider.id).first().isNotEmpty()) return
        val pro = models.filter { ModelAdvisor.isPro(it.id) && ModelAdvisor.isStable(it.id) }
            .maxByOrNull { ModelAdvisor.version(it.id) } ?: return
        val gemini = provider as? GeminiProvider ?: return
        publishTier(provider, detecting = true)
        val result = runCatching { gemini.probeTier(key, pro.id) }.getOrDefault(KeyTier.UNKNOWN)
        when (result) {
            KeyTier.PAID -> prefs.setTierDetected(provider.id, "paid")
            KeyTier.FREE -> prefs.setTierDetected(provider.id, "free")
            KeyTier.UNKNOWN -> Unit
        }
    }

    /** "" = auto-detect, "free" or "paid" = the person's choice. */
    fun setTierOverride(v: String) {
        val provider = ProviderRegistry.byId(providerId.value)
        viewModelScope.launch {
            prefs.setTierOverride(provider.id, v)
            if (v.isEmpty()) prefs.setTierDetected(provider.id, "")
            if (v.isEmpty()) loadModels(provider.id) else publishTier(provider, detecting = false)
        }
    }

    fun refresh() {
        _hasKey.value = ProviderRegistry.all.associate { it.id to (keyStore.get(it.id) != null) }
        _keyHint.value = ProviderRegistry.all.mapNotNull { p ->
            keyStore.get(p.id)?.takeIf { it.isNotBlank() }?.let { p.id to "••••" + it.takeLast(4) }
        }.toMap()
    }

    fun resetUsage() {
        AiUsage.reset()
    }

    fun messageHandled() {
        _messages.value = null
    }

    fun selectProvider(id: String) {
        _test.value = TestState.Idle
        viewModelScope.launch {
            prefs.setProviderId(id)
            _modelId.value = prefs.modelId(id).first()
        }
    }

    fun selectModel(model: String) {
        _modelId.value = model
        viewModelScope.launch { prefs.setModelId(providerId.value, model) }
    }

    fun setCustomModel(v: String) {
        viewModelScope.launch { prefs.setCustomModel(v) }
    }

    fun setConsent(v: Boolean) {
        viewModelScope.launch { prefs.setConsentGranted(v) }
    }

    fun setAutoApply(v: Boolean) {
        viewModelScope.launch { prefs.setAutoApply(v) }
    }

    fun setNotifyOnDone(v: Boolean) {
        viewModelScope.launch { prefs.setNotifyOnDone(v) }
    }

    fun setMemoryEnabled(v: Boolean) {
        viewModelScope.launch { prefs.setMemoryEnabled(v) }
    }

    fun setGlobs(v: String) {
        viewModelScope.launch { prefs.setExcludeGlobs(v) }
    }

    fun saveKey(provider: String, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        keyStore.put(provider, trimmed)
        viewModelScope.launch { prefs.setTierDetected(provider, "") }
        refresh()
        _messages.value = app.getString(R.string.ai_settings_key_saved_for, ProviderRegistry.byId(provider).displayName)
        if (provider == providerId.value) loadModels(provider)
    }

    fun clearKey(provider: String) {
        keyStore.remove(provider)
        viewModelScope.launch { prefs.setTierDetected(provider, "") }
        refresh()
        if (provider == providerId.value) loadModels(provider)
    }

    fun addCustomProvider(name: String, baseUrl: String, key: String) {
        val def = ProviderRegistry.addCustom(app, name, baseUrl)
        if (def == null) {
            _messages.value = app.getString(R.string.ai_settings_custom_invalid)
            return
        }
        if (key.isNotBlank()) keyStore.put(def.id, key.trim())
        _providersVersion.value++
        refresh()
        selectProvider(def.id)
    }

    fun removeCustomProvider(id: String) {
        keyStore.remove(id)
        viewModelScope.launch {
            if (providerId.value == id) selectProvider("claude")
            ProviderRegistry.removeCustom(app, id)
            _providersVersion.value++
            refresh()
        }
    }

    fun testConnection() {
        val provider = ProviderRegistry.byId(providerId.value)
        val key = keyStore.get(provider.id)
        if (key == null) {
            _test.value = TestState.Failed(app.getString(R.string.ai_settings_no_key_saved), app.getString(R.string.ai_settings_paste_key_hint, provider.displayName))
            return
        }
        val model = _modelId.value.ifEmpty { _models.value.firstOrNull()?.id ?: provider.defaultModels.firstOrNull()?.id.orEmpty() }
        if (model.isEmpty()) {
            _test.value = TestState.Failed(app.getString(R.string.ai_settings_pick_model_first), app.getString(R.string.ai_settings_pick_model_first_hint))
            return
        }
        _test.value = TestState.Testing
        viewModelScope.launch {
            val started = System.nanoTime()
            _test.value = try {
                provider.complete(
                    key, model,
                    AiRequest(
                        messages = listOf(AiMessage("user", "Reply with exactly: OK")),
                        maxOutputTokens = 16, temperature = 0.0, model = model,
                    ),
                )
                TestState.Ok((System.nanoTime() - started) / 1_000_000, model)
            } catch (e: AiException) {
                val info = AiErrorPresenter.describe(e.error, provider.displayName)
                TestState.Failed(info.title, info.explanation)
            } catch (e: Exception) {
                TestState.Failed(app.getString(R.string.ai_settings_test_failed), e.message ?: app.getString(R.string.ai_settings_unexpected_error))
            }
        }
    }

    companion object {
        fun factory(app: Application) = viewModelFactory {
            initializer { AiSettingsViewModel(app) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsScreen(vm: AiSettingsViewModel, onBack: () -> Unit) {
    val providerId by vm.providerId.collectAsState()
    val modelId by vm.modelId.collectAsState()
    val models by vm.models.collectAsState()
    val customModel by vm.customModel.collectAsState()
    val consent by vm.consent.collectAsState()
    val globs by vm.globs.collectAsState()
    val autoApply by vm.autoApply.collectAsState()
    val memoryEnabled by vm.memoryEnabled.collectAsState()
    val notifyOnDone by vm.notifyOnDone.collectAsState()
    var showGlobalMemory by remember { mutableStateOf(false) }
    val aiEnabled = com.invictus.kodex.ai.AiSwitch.enabled
    val appContext = LocalContext.current.applicationContext
    val hasKey by vm.hasKey.collectAsState()
    val keyHint by vm.keyHint.collectAsState()
    val test by vm.test.collectAsState()
    val tierInfo by vm.tier.collectAsState()
    val recommended by vm.recommended.collectAsState()
    val clipboard = LocalClipboardManager.current
    val usage by vm.usage.collectAsState()
    val ledger by vm.ledger.collectAsState()
    val dailyLimits by vm.dailyLimits.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); nowMs = System.currentTimeMillis() } }
    val snackbar = remember { SnackbarHostState() }
    val message by vm.messages.collectAsState()
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.messageHandled() }
    }

    val provider = ProviderRegistry.byId(providerId)
    var keyDraft by remember(providerId) { mutableStateOf("") }
    var reveal by remember(providerId) { mutableStateOf(false) }
    var showAllModels by remember(providerId) { mutableStateOf(false) }
    val keySaved = hasKey[providerId] == true
    val providersVersion by vm.providersVersion.collectAsState()
    val providers = remember(providersVersion) { ProviderRegistry.all }
    var showAddProvider by remember { mutableStateOf(false) }
    var modelQuery by remember(providerId) { mutableStateOf("") }
    val modelList = models.ifEmpty { ModelCatalog.models(provider) }
    val selectedId = modelId.ifEmpty { modelList.firstOrNull()?.id.orEmpty() }
    val activeId = customModel.trim().ifEmpty { selectedId }
    val activeModel = modelList.firstOrNull { it.id == activeId } ?: provider.defaultModels.firstOrNull { it.id == activeId }
    val ready = keySaved && consent

    if (showAddProvider) {
        AddProviderDialog(
            onDismiss = { showAddProvider = false },
            onAdd = { name, url, key -> vm.addCustomProvider(name, url, key); showAddProvider = false },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(XIcons.ArrowBack, contentDescription = stringResource(R.string.ai_settings_back))
                    }
                },
                title = { Text(stringResource(R.string.ai_settings_ai_assistant)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---- enable AI (master switch) ----
            SectionCard(stringResource(R.string.settings_ai_enable), XIcons.AutoAwesome, null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_ai_enable_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Switch(checked = aiEnabled, onCheckedChange = { com.invictus.kodex.ai.AiSwitch.set(appContext, it) })
                }
                if (aiEnabled) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.ai_settings_allow_ai_in_projects), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.ai_settings_when_on_selected_code_and, provider.displayName),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = consent, onCheckedChange = { vm.setConsent(it) })
                    }
                }
            }
            if (!aiEnabled) {
                InfoNote(stringResource(R.string.ai_settings_off_note))
            } else {
                // ---- status hero ----
                Surface(shape = RoundedCornerShape(24.dp), color = Color.Transparent) {
                    Column(
                        Modifier
                            .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer)))
                            .padding(18.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(XIcons.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(
                                    activeModel?.label ?: activeId,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    provider.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                                )
                            }
                            AiTag(
                                if (ready) stringResource(R.string.ai_settings_ready) else stringResource(R.string.ai_settings_setup_needed),
                                container = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                content = if (ready) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        HeroCheck(keySaved, if (keySaved) stringResource(R.string.ai_settings_api_key_saved) else stringResource(R.string.ai_settings_add_an_api_key_to))
                        HeroCheck(consent, if (consent) stringResource(R.string.ai_settings_ai_allowed_in_projects) else stringResource(R.string.ai_settings_turn_on_allow_ai_in))
                        activeModel?.let { HeroCheck(true, stringResource(R.string.ai_settings_context_window, ModelInfo.contextLabel(it.maxContextChars))) }
                        HeroUsage(
                            view = UsageLedger.view(ledger, dailyLimits, providerId, activeId, nowMs),
                            nowMs = nowMs,
                            contextTokens = usage.lastRequestTokens,
                            contextWindowTokens = activeModel?.let { it.maxContextChars / 4 } ?: 0,
                            resetsOnPacific = providerId == "gemini",
                        )
                    }
                }

                SettingsSectionHeader(stringResource(R.string.ai_settings_group_model))

                // ---- provider ----
                var showAllProviders by remember { mutableStateOf(false) }
                val topProviders = providers.take(3)
                // The picked provider always stays visible, even when it is further down the list.
                val shownProviders = if (showAllProviders) providers else topProviders + providers.filter { it.id == providerId && it !in topProviders }
                SectionCard(stringResource(R.string.ai_settings_provider), XIcons.Cloud, stringResource(R.string.ai_settings_who_runs_the_model_each)) {
                    shownProviders.forEach { p ->
                        SelectableRow(
                            selected = p.id == providerId,
                            onClick = { vm.selectProvider(p.id) },
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (hasKey[p.id] == true) stringResource(R.string.ai_settings_key_saved, keyHint[p.id].orEmpty()) else stringResource(R.string.ai_settings_no_key_yet),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val count = ModelCatalog.models(p).size
                            if (count > 0) {
                                AiTag(
                                    stringResource(R.string.ai_settings_models, count),
                                    container = MaterialTheme.colorScheme.surfaceVariant,
                                )
                            }
                            if (ProviderRegistry.isCustom(p.id)) {
                                IconButton(onClick = { vm.removeCustomProvider(p.id) }) {
                                    Icon(XIcons.Delete, contentDescription = stringResource(R.string.ai_settings_remove))
                                }
                            }
                        }
                    }
                    if (providers.size > topProviders.size) {
                        TextButton(onClick = { showAllProviders = !showAllProviders }) {
                            Text(if (showAllProviders) stringResource(R.string.ai_settings_show_fewer) else stringResource(R.string.ai_settings_show_all_providers, providers.size))
                        }
                    }
                    TextButton(onClick = { showAddProvider = true }) {
                        Icon(XIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.ai_settings_add_custom_provider), modifier = Modifier.padding(start = 6.dp))
                    }
                }

                // ---- model ----
                SectionCard(
                    stringResource(R.string.ai_settings_model),
                    XIcons.Tune,
                    stringResource(R.string.ai_settings_bigger_models_reason_better_but),
                ) {
                    recommended?.let { r ->
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.ai_settings_recommended_for_key), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Text(r.model.label, style = MaterialTheme.typography.titleSmall)
                                Text(r.model.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(r.reason, style = MaterialTheme.typography.bodySmall)
                                if (r.model.id == activeId) {
                                    Text(stringResource(R.string.ai_settings_recommended_in_use), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                } else {
                                    FilledTonalButton(onClick = { vm.setCustomModel(""); vm.selectModel(r.model.id) }) { Text(stringResource(R.string.ai_settings_use_recommended)) }
                                }
                            }
                        }
                    }
                    if (providerId == "gemini" && keySaved) {
                        Text(stringResource(R.string.ai_settings_key_plan), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = tierInfo.override.isEmpty(), onClick = { vm.setTierOverride("") }, label = { Text(stringResource(R.string.ai_settings_plan_auto)) })
                            FilterChip(selected = tierInfo.override == "free", onClick = { vm.setTierOverride("free") }, label = { Text(stringResource(R.string.ai_settings_plan_free)) })
                            FilterChip(selected = tierInfo.override == "paid", onClick = { vm.setTierOverride("paid") }, label = { Text(stringResource(R.string.ai_settings_plan_paid)) })
                        }
                        if (tierInfo.override.isEmpty()) {
                            Text(
                                when {
                                    tierInfo.detecting -> stringResource(R.string.ai_settings_plan_detecting)
                                    tierInfo.effective == KeyTier.PAID -> stringResource(R.string.ai_settings_plan_detected_paid)
                                    tierInfo.effective == KeyTier.FREE -> stringResource(R.string.ai_settings_plan_detected_free)
                                    else -> stringResource(R.string.ai_settings_plan_detected_unknown)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    val visible = if (showAllModels) ModelCatalog.search(modelList, modelQuery)
                    else ModelCatalog.featured(modelList, selectedId, emptyList(), provider.defaultModels)
                    if (modelList.isEmpty()) {
                        InfoNote(stringResource(R.string.ai_settings_no_models_yet))
                    }
                    if (showAllModels) {
                        OutlinedTextField(
                            value = modelQuery,
                            onValueChange = { modelQuery = it },
                            label = { Text(stringResource(R.string.ai_comp_search_models)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    visible.forEach { m ->
                        SelectableRow(selected = m.id == selectedId, onClick = { vm.selectModel(m.id) }) {
                            Column(Modifier.weight(1f)) {
                                Text(m.label, style = MaterialTheme.typography.titleSmall)
                                Text(m.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ModelInfo.tier(m.id)?.let { TierTag(it) }
                                    if (m.maxContextChars > 0) AiTag(ModelInfo.contextLabel(m.maxContextChars))
                                }
                            }
                        }
                    }
                    if (modelList.size > visible.size || showAllModels) {
                        TextButton(onClick = { showAllModels = !showAllModels; modelQuery = "" }) {
                            Text(if (showAllModels) stringResource(R.string.ai_settings_show_fewer) else stringResource(R.string.ai_settings_show_all_models, modelList.size))
                        }
                    }
                    if (customModel.isNotBlank()) {
                        InfoNote(
                            stringResource(R.string.ai_settings_a_custom_model_id_is, customModel.trim()),
                            warn = true,
                        )
                    }
                    SyncedTextField(
                        value = customModel,
                        onValueChange = { vm.setCustomModel(it) },
                        label = { Text(stringResource(R.string.ai_settings_custom_model_id_optional)) },
                        supportingText = { Text(stringResource(R.string.ai_settings_for_a_model_that_isn)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // ---- key & connection ----
                SectionCard(stringResource(R.string.ai_settings_api_key_connection), XIcons.Key, stringResource(R.string.ai_settings_stored_encrypted_on_this_device, provider.displayName)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (keySaved) XIcons.CheckCircle else XIcons.ErrorCircle,
                            contentDescription = null,
                            tint = if (keySaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            if (keySaved) stringResource(R.string.ai_settings_key_saved_2, keyHint[providerId].orEmpty()) else stringResource(R.string.ai_settings_no_key_saved_for, provider.displayName),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 8.dp).weight(1f),
                        )
                        (KEY_URLS[providerId] ?: ProviderPresets.all.firstOrNull { it.id == providerId }?.keyUrl)?.let { url ->
                            TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
                                Text(stringResource(R.string.ai_settings_get_a_key))
                                Icon(XIcons.OpenInNew, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                            }
                        }
                    }
                    if (providerId == "ollama") InfoNote(stringResource(R.string.ai_settings_ollama_key_note))
                    ProviderRegistry.customDef(providerId)?.let { InfoNote(it.baseUrl) }
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text(if (keySaved) stringResource(R.string.ai_settings_replace_key) else stringResource(R.string.ai_settings_paste_api_key)) },
                        singleLine = true,
                        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { reveal = !reveal }) {
                                Icon(if (reveal) XIcons.VisibilityOff else XIcons.Visibility, contentDescription = if (reveal) stringResource(R.string.ai_settings_hide_key) else stringResource(R.string.ai_settings_show_key))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { keyDraft = it } }) {
                            Icon(XIcons.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.ai_settings_paste), modifier = Modifier.padding(start = 6.dp))
                        }
                        Button(onClick = { vm.saveKey(providerId, keyDraft); keyDraft = "" }, enabled = keyDraft.isNotBlank()) {
                            Text(stringResource(R.string.ai_settings_save_key))
                        }
                        if (keySaved) {
                            OutlinedButton(onClick = { vm.clearKey(providerId) }) { Text(stringResource(R.string.ai_settings_remove)) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = { vm.testConnection() }, enabled = test !is AiSettingsViewModel.TestState.Testing) {
                            Text(stringResource(R.string.ai_settings_test_connection))
                        }
                        if (test is AiSettingsViewModel.TestState.Testing) {
                            CircularProgressIndicator(Modifier.padding(start = 12.dp).size(20.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.ai_settings_contacting, provider.displayName), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    when (val t = test) {
                        is AiSettingsViewModel.TestState.Ok -> StatusPanel(
                            ok = true,
                            title = stringResource(R.string.ai_settings_connected_ms, t.millis),
                            detail = stringResource(R.string.ai_settings_accepted_your_key_and_answered, provider.displayName, t.model),
                        )
                        is AiSettingsViewModel.TestState.Failed -> StatusPanel(ok = false, title = t.title, detail = t.detail)
                        else -> Unit
                    }
                }

                SettingsSectionHeader(stringResource(R.string.ai_settings_group_memory))

                // ---- universal memory + instructions ----
                SectionCard(stringResource(R.string.ai_settings_universal), XIcons.Psychology, stringResource(R.string.ai_settings_universal_sub)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showGlobalMemory = true }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.ai_settings_memory), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    stringResource(R.string.ai_settings_memory_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(XIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp).size(20.dp))
                        }
                        Switch(checked = memoryEnabled, onCheckedChange = { vm.setMemoryEnabled(it) })
                    }
                }
                if (showGlobalMemory) {
                    MemorySheet(docs = vm.globalDocs, onDismiss = { showGlobalMemory = false })
                }

                SettingsSectionHeader(stringResource(R.string.ai_settings_group_editing_privacy))

                // ---- editing ----
                SectionCard(stringResource(R.string.ai_settings_editing), XIcons.Edit, stringResource(R.string.ai_settings_editing_sub)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.ai_settings_auto_apply), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.ai_settings_auto_apply_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoApply, onCheckedChange = { vm.setAutoApply(it) })
                    }
                }

                // ---- notifications ----
                SectionCard(stringResource(R.string.ai_settings_notifications), XIcons.Notifications, stringResource(R.string.ai_settings_notifications_sub)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.ai_settings_notify_done), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.ai_settings_notify_done_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = notifyOnDone, onCheckedChange = { vm.setNotifyOnDone(it) })
                    }
                }

                // ---- privacy ----
                SectionCard(stringResource(R.string.ai_settings_privacy), XIcons.Visibility, stringResource(R.string.ai_settings_you_decide_what_the_assistant)) {
                    SyncedTextField(
                        value = globs,
                        onValueChange = { vm.setGlobs(it) },
                        label = { Text(stringResource(R.string.ai_settings_never_send_files_matching)) },
                        supportingText = { Text(stringResource(R.string.ai_settings_comma_separated_e_g_env)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    InfoNote(stringResource(R.string.ai_settings_obvious_secrets_api_keys_tokens))
                }

                SettingsSectionHeader(stringResource(R.string.ai_settings_group_usage))

                // ---- usage ----
                SectionCard(stringResource(R.string.ai_settings_usage_this_session), XIcons.Bolt, stringResource(R.string.ai_settings_counted_since_the_app_started)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile(stringResource(R.string.ai_settings_requests), usage.requests.toString(), Modifier.weight(1f))
                        StatTile(stringResource(R.string.ai_settings_limit_hits), usage.rateLimitHits.toString(), Modifier.weight(1f), warn = usage.rateLimitHits > 0)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile(stringResource(R.string.ai_settings_sent_est), "~" + ModelInfo.formatTokens(usage.inputTokens), Modifier.weight(1f))
                        StatTile(stringResource(R.string.ai_settings_received_est), "~" + ModelInfo.formatTokens(usage.outputTokens), Modifier.weight(1f))
                    }
                    val total = usage.inputTokens + usage.outputTokens
                    if (total > 0) {
                        LinearProgressIndicator(
                            progress = { usage.inputTokens.toFloat() / total },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            trackColor = MaterialTheme.colorScheme.tertiaryContainer,
                        )
                        Text(
                            stringResource(R.string.ai_settings_sent_vs_received_every_agent),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    usage.lastRateLimitAt?.let { at ->
                        val agoSec = ((System.currentTimeMillis() - at) / 1000).toInt().coerceAtLeast(0)
                        InfoNote(
                            if (usage.lastRateLimitDaily) stringResource(R.string.ai_settings_last_limit_daily, AiErrorPresenter.formatWait(agoSec))
                            else usage.lastRateLimitWaitSec?.let {
                                stringResource(R.string.ai_settings_last_limit_short_waited, AiErrorPresenter.formatWait(agoSec), AiErrorPresenter.formatWait(it))
                            } ?: stringResource(R.string.ai_settings_last_limit_short, AiErrorPresenter.formatWait(agoSec)),
                            warn = true,
                        )
                    }
                    SyncedTextField(
                        value = dailyLimits[UsageLedger.key(providerId, activeId)]?.toString().orEmpty(),
                        onValueChange = { vm.setDailyLimit(providerId, activeId, it.filter(Char::isDigit).take(7).toIntOrNull() ?: 0) },
                        label = { Text(stringResource(R.string.ai_settings_daily_request_limit_optional)) },
                        supportingText = { Text(stringResource(R.string.ai_settings_your_plan_s_real_cap)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = { vm.resetUsage() }, enabled = usage.requests > 0 || usage.rateLimitHits > 0) { Text(stringResource(R.string.ai_settings_reset_counters)) }
                }

                // ---- limits explainer ----
                var limitsOpen by remember { mutableStateOf(false) }
                SectionCard(stringResource(R.string.ai_settings_understanding_rate_limits), XIcons.Info, null, onHeaderClick = { limitsOpen = !limitsOpen }, trailing = {
                    Icon(if (limitsOpen) XIcons.KeyboardArrowUp else XIcons.KeyboardArrowDown, contentDescription = null)
                }) {
                    if (limitsOpen) {
                        LimitPoint(stringResource(R.string.ai_settings_short_term_limit), stringResource(R.string.ai_settings_too_many_requests_in_a))
                        LimitPoint(stringResource(R.string.ai_settings_daily_quota), stringResource(R.string.ai_settings_a_per_day_cap_common))
                        LimitPoint(stringResource(R.string.ai_settings_why_agents_hit_limits), stringResource(R.string.ai_settings_one_message_can_trigger_many))
                        LimitPoint(stringResource(R.string.ai_settings_what_to_do), stringResource(R.string.ai_settings_use_the_model_chip_in))
                    } else {
                        Text(stringResource(R.string.ai_settings_tap_to_see_what_the), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AddProviderDialog(onDismiss: () -> Unit, onAdd: (name: String, baseUrl: String, key: String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    val urlOk = ProviderRegistry.normalizeBaseUrl(url) != null
    KodexAlertDialog(
        glyph = com.invictus.kodex.ui.icons.XIcons.Add,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_settings_add_custom_provider)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.ai_settings_custom_provider_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text(stringResource(R.string.ai_settings_custom_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url, onValueChange = { url = it }, singleLine = true,
                    label = { Text(stringResource(R.string.ai_settings_custom_base_url)) },
                    placeholder = { Text("https://api.example.com/v1") },
                    isError = url.isNotBlank() && !urlOk,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, singleLine = true,
                    label = { Text(stringResource(R.string.ai_settings_paste_api_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, url, key) }, enabled = name.isNotBlank() && urlOk) {
                Text(stringResource(R.string.ai_settings_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_settings_cancel)) } },
    )
}

private val KEY_URLS = mapOf(
    "claude" to "https://console.anthropic.com/settings/keys",
    "openai" to "https://platform.openai.com/api-keys",
    "gemini" to "https://aistudio.google.com/app/apikey",
)

@Composable
private fun SectionCard(
    title: String,
    icon: ImageVector,
    subtitle: String?,
    onHeaderClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.settingsSearchTarget(title),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().then(if (onHeaderClick != null) Modifier.clickable { onHeaderClick() } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp)) }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun SelectableRow(selected: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(10.dp))
            content()
        }
    }
}

@Composable
private fun HeroCheck(ok: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Icon(
            if (ok) XIcons.CheckCircle else XIcons.ErrorCircle,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Today / this month / last-request-vs-window block for the status card. Token numbers are estimates. */
@Composable
private fun HeroUsage(view: UsageView, nowMs: Long, contextTokens: Int, contextWindowTokens: Int, resetsOnPacific: Boolean) {
    val onHero = MaterialTheme.colorScheme.onPrimaryContainer
    HorizontalDivider(Modifier.padding(vertical = 10.dp), color = onHero.copy(alpha = 0.2f))
    val limit = view.dailyLimit
    Text(
        if (limit != null) stringResource(R.string.ai_usage_today_limit, view.day.requests, limit, ModelInfo.formatTokens(view.day.tokens))
        else stringResource(R.string.ai_usage_today, view.day.requests, ModelInfo.formatTokens(view.day.tokens)),
        style = MaterialTheme.typography.bodyMedium, color = onHero, fontWeight = FontWeight.Medium,
    )
    view.dailyFraction?.let { f ->
        val warn = f >= 0.8f
        LinearProgressIndicator(
            progress = { f.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = if (warn) MaterialTheme.colorScheme.error else onHero,
            trackColor = onHero.copy(alpha = 0.15f),
        )
    }
    view.resetAtMillis?.let { at ->
        Text(
            stringResource(R.string.ai_usage_resets, UsageLedger.formatRemaining(at - nowMs)) +
                (if (resetsOnPacific) stringResource(R.string.ai_usage_resets_pacific) else "") +
                (if (view.limitIsCustom) "" else stringResource(R.string.ai_usage_limit_guess)),
            style = MaterialTheme.typography.labelSmall, color = onHero.copy(alpha = 0.75f), modifier = Modifier.padding(top = 4.dp),
        )
    }
    Text(
        stringResource(R.string.ai_usage_month, view.month.requests, ModelInfo.formatTokens(view.month.tokens)),
        style = MaterialTheme.typography.bodySmall, color = onHero, modifier = Modifier.padding(top = 8.dp),
    )
    if (contextWindowTokens > 0 && contextTokens > 0) {
        Text(
            stringResource(R.string.ai_settings_last_request_of_window, ModelInfo.formatTokens(contextTokens.toLong()), ModelInfo.formatTokens(contextWindowTokens.toLong())),
            style = MaterialTheme.typography.bodySmall, color = onHero.copy(alpha = 0.85f), modifier = Modifier.padding(top = 2.dp),
        )
    }
    Text(
        stringResource(R.string.ai_settings_the_k_figure_is_the),
        style = MaterialTheme.typography.labelSmall, color = onHero.copy(alpha = 0.6f), modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier, warn: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (warn) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusPanel(ok: Boolean, title: String, detail: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top) {
            val fg = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
            Icon(if (ok) XIcons.CheckCircle else XIcons.ErrorCircle, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Column(Modifier.padding(start = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = fg)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = fg)
            }
        }
    }
}

@Composable
private fun InfoNote(text: String, warn: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (warn) MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surface,
    ) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.Top) {
            Icon(XIcons.Info, contentDescription = null, modifier = Modifier.size(16.dp).padding(top = 1.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun LimitPoint(title: String, body: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Text field backed by an async store (DataStore). Typing edits local state immediately and the store
 * is written behind it; binding the field straight to the store's flow drops characters and moves the
 * cursor, because each keystroke renders the previous, stale value. Store updates are only adopted
 * while the field isn't focused (initial load, external changes).
 */
@Composable
private fun SyncedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 1,
    supportingText: (@Composable () -> Unit)? = null,
) {
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!focused) text = value }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onValueChange(it) },
        label = label,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        supportingText = supportingText,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
    )
}
