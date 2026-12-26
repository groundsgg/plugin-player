package gg.grounds.player.settings

import gg.grounds.i18n.Prefix
import gg.grounds.i18n.SystemMessageRenderer
import gg.grounds.i18n.Translations
import gg.grounds.player.settings.PlayerSettingsClient.Flag
import java.util.Locale
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.function.Supplier
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.audience.ForwardingAudience
import net.kyori.adventure.identity.Identity
import net.kyori.adventure.key.Key
import net.kyori.adventure.pointer.Pointer
import net.kyori.adventure.pointer.Pointers
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.slf4j.LoggerFactory

/**
 * `/settings`: the player's network settings, drawn inside a vanilla dialog body with the
 * grounds-global PackSet's menu fonts.
 *
 * Stored settings are loaded when the menu opens and written on each accepted change. Preview cards
 * have no mutation action. The click updates the menu straight away and the write follows off the
 * tick thread. A failed response leaves the change unconfirmed until the player explicitly checks
 * the stored value.
 *
 * Language changes notify the local server and proxy after storage commits; region applies on next
 * login.
 *
 * The same menu on every server: it builds text and a [SettingsDialog], and [platform] shows it
 * with the engine's own dialog API (Minestom or Paper).
 */
class SettingsMenu<P : Audience>(
    private val platform: SettingsPlatform<P>,
    private val client: PlayerSettingsClient,
    private val messages: Translations,
    /** Region codes that are up right now; only the lobby knows, elsewhere the list is empty. */
    private val liveRegions: () -> Collection<String> = { emptyList() },
    /** Runs after a language choice was stored; the tag is null for "follow the client". */
    private val onLanguageSaved: (P, String?) -> Unit = { _, _ -> },
    /** This server's voice chat, or null when it has none. Read per use: modules install late. */
    private val voiceChat: () -> VoiceSettings? = { null },
    private val onSidebarSaved: (P, Boolean) -> Unit = { _, _ -> },
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(SettingsMenu::class.java)

    /** Internal injection point; existing public constructor signatures remain unchanged. */
    internal var feedbackScheduler: SettingsFeedbackScheduler = ExecutorSettingsFeedbackScheduler()
        set(value) {
            field.close()
            field = value
        }

    private val requests = PlayerSettingsWorkQueue()
    private val tokens = ClickTokens()
    private val sessions = ConcurrentHashMap<UUID, Session<P>>()
    @Volatile private var closed = false

    private class Session<P>(val player: P, val id: UUID) {
        val tokenOwner: UUID = UUID.randomUUID()
        @Volatile var read: Read? = null
        var state: State? = null
        var back: (() -> Unit)? = null
        var uiState = SettingsUiState(Tab.GENERAL)
        var knownLanguage: SettingsLanguage? = null
        var languageSource: SettingsLanguage? = null
    }

    /** Local per-send locale overlay; all delivery and capability checks keep their real owner. */
    private class FeedbackAudience(val recipient: Audience, locale: Locale) :
        ForwardingAudience.Single {
        private val localized =
            recipient.pointers().toBuilder().withStatic(Identity.LOCALE, locale).build()

        override fun audience(): Audience = recipient

        override fun pointers(): Pointers = localized

        override fun <T : Any> get(pointer: Pointer<T>): Optional<T> = localized.get(pointer)

        override fun <T : Any> getOrDefault(pointer: Pointer<T>, defaultValue: T?): T? =
            localized.get(pointer).orElse(defaultValue)

        override fun <T : Any> getOrDefaultFrom(
            pointer: Pointer<T>,
            defaultValue: Supplier<out T>,
        ): T = localized.get(pointer).orElseGet(defaultValue)
    }

    private class Read(var tab: Tab, var openingShown: Boolean = false)

    internal class Change<T>(val value: T)

    internal enum class SaveStatus {
        IDLE,
        SAVING,
        SAVED,
        UNCONFIRMED,
        CHECKING,
    }

    internal class Setting<T>(var confirmed: T) {
        var revision = 0L
        var latest: Change<T>? = null
        var status = SaveStatus.IDLE
        var feedbackGeneration = 0L
        var feedbackTask: AutoCloseable? = null
        val pending = ArrayDeque<Change<T>>()
        val value: T
            get() =
                pending.lastOrNull().let { pending ->
                    if (pending != null) pending.value
                    else if (status == SaveStatus.UNCONFIRMED || status == SaveStatus.CHECKING)
                        requireNotNull(latest).value
                    else confirmed
                }
    }

    internal class State(
        language: Int,
        region: String?,
        friendRequests: Boolean,
        privateMessages: Boolean,
        var tab: Tab = Tab.GENERAL,
        /** Region codes that were up when the menu opened, for the region tab's tooltips. */
        val live: Set<String> = emptySet(),
        /** Legacy local preview state; read-only preview cards expose no mutation action. */
        val previews: MutableMap<Preview, Boolean> =
            Preview.entries.associateWith { true }.toMutableMap(),
        globalChat: Boolean = true,
        voice: VoicePreferences = VoicePreferences(partyVoice = true, hints = true),
        /** The player's voice when the menu opened; null when this server has no voice chat. */
        val voiceStatus: VoiceStatus? = null,
        mentionSounds: Boolean = true,
        sidebar: Boolean = true,
        alerts: Map<Alert, Boolean> = Alert.entries.associateWith { true },
    ) {
        val language = Setting(language)
        val region = Setting(region)
        val partyVoice = Setting(voice.partyVoice)
        val voiceHints = Setting(voice.hints)
        val voice
            get() = VoicePreferences(partyVoice.value, voiceHints.value)

        val flags =
            mapOf(
                Flag.FRIEND_REQUESTS to Setting(friendRequests),
                Flag.PRIVATE_MESSAGES to Setting(privateMessages),
                Flag.GLOBAL_CHAT to Setting(globalChat),
                Flag.MENTION_SOUNDS to Setting(mentionSounds),
                Flag.SIDEBAR to Setting(sidebar),
            ) +
                alerts
                    .mapKeys { (alert, _) -> alert.flag }
                    .mapValues { (_, value) -> Setting(value) }
    }

    /**
     * The six visible categories. General, region, social and alerts are persisted. Chat and
     * gameplay still contain a few preview rows alongside their persisted settings.
     */
    enum class Tab(
        internal val label: SettingsMessage,
        internal val previews: List<Preview> = emptyList(),
    ) {
        GENERAL(SettingsMessage.SETTINGS_GENERAL),
        /** The world map ([RegionTab]); `/region` opens the menu here. */
        REGION(SettingsMessage.SETTINGS_TAB_REGION),
        SOCIAL(SettingsMessage.SETTINGS_SOCIAL),
        CHAT(SettingsMessage.SETTINGS_TAB_CHAT, listOf(Preview.CHAT_FILTER)),
        ALERTS(SettingsMessage.SETTINGS_TAB_ALERTS),
        GAMEPLAY(
            SettingsMessage.SETTINGS_TAB_GAMEPLAY,
            listOf(Preview.PARTICLES, Preview.AUTO_REQUEUE),
        );

        internal val key: Key =
            Key.key(ClickTokens.NAMESPACE, "menu/settings/tab/${name.lowercase()}")
    }

    /** A setting with no backend. The renderer shows its read-only preview label and tooltip. */
    internal enum class Preview(val title: SettingsMessage, val hint: SettingsMessage) {
        CHAT_FILTER(
            SettingsMessage.SETTINGS_CHAT_FILTER,
            SettingsMessage.SETTINGS_CHAT_FILTER_HINT,
        ),
        PARTICLES(SettingsMessage.SETTINGS_PARTICLES, SettingsMessage.SETTINGS_PARTICLES_HINT),
        AUTO_REQUEUE(
            SettingsMessage.SETTINGS_AUTO_REQUEUE,
            SettingsMessage.SETTINGS_AUTO_REQUEUE_HINT,
        );

        val key: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/preview/${name.lowercase()}")
    }

    internal enum class Alert(
        val flag: Flag,
        val title: SettingsMessage,
        val hint: SettingsMessage,
    ) {
        FRIEND_ALERTS(
            Flag.FRIEND_ALERTS,
            SettingsMessage.SETTINGS_FRIEND_ALERTS,
            SettingsMessage.SETTINGS_FRIEND_ALERTS_HINT,
        ),
        PARTY_INVITES(
            Flag.PARTY_INVITES,
            SettingsMessage.SETTINGS_PARTY_INVITES,
            SettingsMessage.SETTINGS_PARTY_INVITES_HINT,
        ),
        MATCH_SOUND(
            Flag.MATCH_SOUND,
            SettingsMessage.SETTINGS_MATCH_SOUND,
            SettingsMessage.SETTINGS_MATCH_SOUND_HINT,
        );

        val key: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/${flag.path}")
    }

    fun open(player: P, tab: Tab = Tab.GENERAL) = open(player, tab, showOpening = false)

    /** The advancement shortcut needs the real dialog before its settings have loaded. */
    fun openShortcut(player: P) = open(player, Tab.GENERAL, showOpening = true)

    fun openFromHub(player: P, back: () -> Unit) =
        open(player, Tab.GENERAL, showOpening = false, back = back)

    private fun open(player: P, tab: Tab, showOpening: Boolean, back: (() -> Unit)? = null) =
        onOwner(player) {
            val id = platform.id(player)
            val session =
                sessions.compute(id) { _, prior ->
                    if (prior?.player === player) prior
                    else {
                        prior?.let {
                            cancelFeedback(it.state)
                            tokens.forget(it.tokenOwner)
                        }
                        Session(player, id)
                    }
                } ?: return@onOwner
            session.back = back
            session.uiState = SettingsUiState(tab)
            session.state?.tab = tab
            session.read?.let {
                it.tab = tab
                if (showOpening) showOpening(session, it)
                return@onOwner
            }
            val read = Read(tab)
            val languageSource = platform.language(player)
            session.read = read
            if (showOpening || back != null) showOpening(session, read)
            // Showing the dialog may synchronously close it or replace this connection.
            if (!registered(session) || session.read !== read) return@onOwner
            val result =
                requests.submit(id) { worker ->
                    load(id, worker) { registered(session) && session.read === read }
                }
            if (result == null) {
                session.read = null
                failedOpen(session)
                sendFeedback(session, SettingsMessage.SETTINGS_UNAVAILABLE)
                return@onOwner
            }
            result.whenComplete { state, failure ->
                if (session.read !== read) return@whenComplete
                onSession(session) {
                    if (session.read !== read) return@onSession
                    session.read = null
                    if (failure != null) {
                        logger.warn("Failed to load settings (playerId={})", id, failure)
                        failedOpen(session)
                        sendFeedback(session, SettingsMessage.SETTINGS_UNAVAILABLE)
                    } else {
                        state.tab = read.tab
                        session.uiState = SettingsUiState(read.tab)
                        session.state = state
                        rememberLanguage(session, state.language.confirmed, languageSource)
                        show(session, state)
                    }
                }
            }
        }

    private fun failedOpen(session: Session<P>) {
        val home = session.back
        if (home == null) platform.openFailed(session.player)
        else {
            forget(session.player)
            home()
        }
    }

    private fun load(id: UUID, worker: Executor, current: () -> Boolean): CompletableFuture<State> {
        fun <T> read(request: PlayerSettingsClient.Request<T>): CompletableFuture<T> =
            if (current()) client.sendAsync(request, worker)
            else CompletableFuture.failedFuture(CancellationException())

        val player = read(client.readPlayerSnapshot(id))
        val social = read(client.readSocialSnapshot(id))
        // Keep the player's lane until both snapshots settle, including after a failed read.
        // A later save must not race unfinished requests from this snapshot.
        return CompletableFuture.allOf(player, social)
            .thenApplyAsync(
                {
                    if (!current()) throw CancellationException()
                    val personal = player.join()
                    val network = social.join()
                    State(
                        language = languageIndex(personal.locale),
                        region = personal.region,
                        friendRequests = network.friendRequests,
                        privateMessages = network.privateMessages,
                        live = liveRegions().map { it.lowercase() }.toSet(),
                        globalChat = network.globalChat,
                        mentionSounds = network.mentionSounds,
                        sidebar = personal.sidebar,
                        alerts =
                            mapOf(
                                Alert.FRIEND_ALERTS to network.friendAlerts,
                                Alert.PARTY_INVITES to network.partyInvites,
                                Alert.MATCH_SOUND to network.matchSounds,
                            ),
                        voice = network.voice,
                        voiceStatus = voiceChat()?.status(id),
                    )
                },
                worker,
            )
    }

    /** Handles a custom click. Other handlers can claim keys outside this menu. */
    fun onClick(player: P, key: Key): Boolean {
        if (key != CLOSE && !tokens.owns(key)) return false
        onOwner(player) {
            val session =
                sessions[platform.id(player)]?.takeIf { it.player === player } ?: return@onOwner
            if (key == CLOSE) {
                closeView(session)
                return@onOwner
            }
            val action = tokens.consume(session.tokenOwner, key) ?: return@onOwner
            if (action == BACK) {
                val returnToHub = session.back ?: return@onOwner
                runCatching { player.playSound(CLICK_SOUND) }
                forget(player)
                returnToHub()
                return@onOwner
            }
            if (action == SettingsRenderer.CLOSE_MENU) {
                runCatching { player.playSound(CLICK_SOUND) }
                closeView(session)
                return@onOwner
            }
            val state = session.state ?: return@onOwner
            // A click on the visible dialog takes precedence over a pending refresh of that dialog.
            session.read = null
            runCatching { player.playSound(CLICK_SOUND) }
            handleAction(session, state, action)
        }
        return true
    }

    private fun handleAction(session: Session<P>, state: State, action: Key) {
        val player = session.player
        val id = session.id
        when (action) {
            in CHECK_ACTIONS -> {
                when (val original = CHECK_ACTIONS.getValue(action)) {
                    SettingsRenderer.OPEN_LANGUAGE -> {
                        val source = platform.language(player)
                        check(
                            session,
                            state,
                            state.language,
                            { stored -> rememberLanguage(session, stored, source) },
                        ) { worker ->
                            client.sendAsync(client.readPlayerSnapshot(id), worker).thenApply {
                                languageIndex(it.locale)
                            }
                        }
                    }
                    RegionTab.AUTOMATIC ->
                        check(session, state, state.region) { worker ->
                            client.sendAsync(client.readPlayerSnapshot(id), worker).thenApply {
                                it.region
                            }
                        }
                    PARTY_VOICE,
                    VOICE_HINTS -> {
                        val party = original == PARTY_VOICE
                        check(session, state, if (party) state.partyVoice else state.voiceHints) {
                            worker ->
                            client.sendAsync(client.readSocialSnapshot(id), worker).thenApply {
                                if (party) it.voice.partyVoice else it.voice.hints
                            }
                        }
                    }
                    else -> {
                        val flag = FLAG_ACTIONS.getValue(original)
                        check(session, state, state.flags.getValue(flag)) { worker ->
                            if (flag == Flag.SIDEBAR)
                                client.sendAsync(client.readPlayerSnapshot(id), worker).thenApply {
                                    it.sidebar
                                }
                            else
                                client.sendAsync(client.readSocialSnapshot(id), worker).thenApply {
                                    snapshot ->
                                    when (flag) {
                                        Flag.FRIEND_REQUESTS -> snapshot.friendRequests
                                        Flag.PRIVATE_MESSAGES -> snapshot.privateMessages
                                        Flag.GLOBAL_CHAT -> snapshot.globalChat
                                        Flag.MENTION_SOUNDS -> snapshot.mentionSounds
                                        Flag.FRIEND_ALERTS -> snapshot.friendAlerts
                                        Flag.PARTY_INVITES -> snapshot.partyInvites
                                        Flag.MATCH_SOUND -> snapshot.matchSounds
                                        Flag.SIDEBAR -> error("Sidebar belongs to player snapshot")
                                    }
                                }
                        }
                    }
                }
            }
            SettingsRenderer.OPEN_LANGUAGE -> {
                session.uiState = session.uiState.copy(modal = SettingsModal.Language)
                show(session, state)
            }
            SettingsRenderer.CLOSE_MODAL -> {
                session.uiState = session.uiState.copy(modal = null)
                show(session, state)
            }
            in LANGUAGE_ACTIONS -> {
                if (session.uiState.modal != SettingsModal.Language) return
                val language = LANGUAGE_ACTIONS.getValue(action)
                session.uiState = session.uiState.copy(modal = null)
                if (language == state.language.value) {
                    show(session, state)
                    return
                }
                val code = LANGUAGES[language].code
                save(
                    session,
                    state,
                    state.language,
                    language,
                    { client.sendAsync(client.writeLocale(id, code), it) },
                ) {
                    rememberLanguage(session, language, platform.language(player))
                    notifySaved(session, "local language") { onLanguageSaved(player, code) }
                    notifySaved(session, "proxy language") {
                        platform.sendPluginMessage(player, LOCALE_CHANNEL, ByteArray(0))
                    }
                }
            }
            SettingsRenderer.MANUAL_REGION -> {
                session.uiState = session.uiState.copy(choosingManualRegion = true)
                show(session, state)
            }
            RegionTab.AUTOMATIC,
            in RegionTab.PICKS -> {
                session.uiState = session.uiState.copy(choosingManualRegion = false)
                val region = RegionTab.PICKS[action]?.code
                if (region == state.region.value) show(session, state)
                else
                    save(
                        session,
                        state,
                        state.region,
                        region,
                        { client.sendAsync(client.writeRegion(id, region), it) },
                    )
            }
            in FLAG_ACTIONS -> {
                val flag = FLAG_ACTIONS.getValue(action)
                val setting = state.flags.getValue(flag)
                val enabled = !setting.value
                save(
                    session,
                    state,
                    setting,
                    enabled,
                    { client.sendAsync(client.writeFlag(id, flag, enabled), it) },
                ) {
                    when (flag) {
                        Flag.GLOBAL_CHAT,
                        Flag.MENTION_SOUNDS ->
                            notifySaved(session, "proxy chat settings") {
                                platform.sendPluginMessage(
                                    player,
                                    CHAT_SETTINGS_CHANNEL,
                                    ByteArray(0),
                                )
                            }
                        Flag.SIDEBAR ->
                            notifySaved(session, "local sidebar") {
                                onSidebarSaved(player, enabled)
                            }
                        else -> Unit
                    }
                }
            }
            PARTY_VOICE,
            VOICE_HINTS -> {
                val party = action == PARTY_VOICE
                val setting = if (party) state.partyVoice else state.voiceHints
                val enabled = !setting.value
                save(
                    session,
                    state,
                    setting,
                    enabled,
                    { worker ->
                        // Merge only this click into the stored pair. Read after earlier writes,
                        // including those that failed.
                        client.sendAsync(client.readVoice(id), worker).thenCompose { current ->
                            val merged =
                                if (party) current.copy(partyVoice = enabled)
                                else current.copy(hints = enabled)
                            client
                                .sendAsync(client.writeVoice(id, merged), worker)
                                .thenApplyAsync(
                                    {
                                        // Voice reconciliation may publish NATS presence. Keep it
                                        // on the
                                        // worker, with the same exact-owner check as the game
                                        // callbacks.
                                        notifySaved(session, "local voice preferences") {
                                            (voiceChat() as? ConnectionVoiceSettings)
                                                ?.preferencesChanged(player, merged)
                                        }
                                        merged
                                    },
                                    worker,
                                )
                        }
                    },
                ) { committed ->
                    state.partyVoice.confirmed = committed.partyVoice
                    state.voiceHints.confirmed = committed.hints
                }
            }
            else -> {
                Tab.entries
                    .firstOrNull { it.key == action }
                    ?.let {
                        state.tab = it
                        session.uiState = SettingsUiState(it)
                    }
                show(session, state)
            }
        }
    }

    private fun closeView(session: Session<P>) {
        cancelFeedback(session.state)
        session.read = null
        session.state = null
        tokens.forget(session.tokenOwner)
        platform.close(session.player)
    }

    private fun sendFeedback(session: Session<P>, key: SettingsMessage) {
        val current = platform.language(session.player)
        val known =
            if (current == session.languageSource) session.knownLanguage ?: current
            else current ?: session.knownLanguage
        val locale =
            if (known?.stored != null) known.effective
            else current?.client ?: messages.localeOf(session.player)
        messages.send(FeedbackAudience(session.player, locale), key)
    }

    fun forget(player: P) {
        sessions.computeIfPresent(platform.id(player)) { _, session ->
            if (session.player !== player) session
            else {
                cancelFeedback(session.state)
                tokens.forget(session.tokenOwner)
                null
            }
        }
    }

    override fun close() {
        closed = true
        sessions.values.forEach {
            cancelFeedback(it.state)
            tokens.forget(it.tokenOwner)
        }
        sessions.clear()
        requests.close()
        feedbackScheduler.close()
    }

    private fun registered(session: Session<P>): Boolean =
        !closed && sessions[session.id] === session

    private fun onOwner(player: P, action: () -> Unit) {
        if (closed || !platform.isCurrent(player)) return
        platform.dispatch(player) { if (!closed && platform.isCurrent(player)) action() }
    }

    private fun onSession(session: Session<P>, action: () -> Unit) {
        if (!registered(session)) return
        onOwner(session.player) { if (registered(session)) action() }
    }

    private fun notifySaved(session: Session<P>, notification: String, action: () -> Unit) {
        if (!registered(session) || !platform.isCurrent(session.player)) return
        try {
            action()
        } catch (failure: Exception) {
            logger.warn(
                "Stored setting notification failed (playerId={}, notification={})",
                session.id,
                notification,
                failure,
            )
        }
    }

    private fun <T, R> save(
        session: Session<P>,
        state: State,
        setting: Setting<T>,
        value: T,
        write: (Executor) -> CompletableFuture<R>,
        afterCommit: (R) -> Unit = {},
    ) {
        val result = requests.submit(session.id, write)
        if (result == null) {
            sendFeedback(session, SettingsMessage.SETTINGS_SAVE_BUSY)
            show(session, state)
            return
        }
        invalidateFeedback(setting)
        val change = Change(value)
        setting.pending.addLast(change)
        setting.latest = change
        setting.revision++
        setting.status = SaveStatus.SAVING
        show(session, state)
        result.whenComplete { committed, failure ->
            onSession(session) {
                setting.pending.remove(change)
                if (failure == null) {
                    setting.confirmed = value
                    if (setting.latest === change) setting.status = SaveStatus.SAVED
                    afterCommit(committed)
                    if (setting.latest === change && session.state === state)
                        scheduleSavedFeedback(session, state, setting, change)
                } else {
                    if (setting.latest === change) {
                        setting.status = SaveStatus.UNCONFIRMED
                        if (session.read == null) {
                            if (session.state === state)
                                sendFeedback(session, SettingsMessage.SETTINGS_SAVE_FAILED)
                            else if (session.state == null)
                                sendFeedback(session, SettingsMessage.SETTINGS_SAVE_FAILED_CLOSED)
                        }
                    }
                    logger.warn("Setting save unconfirmed (playerId={})", session.id, failure)
                }
                if (session.state === state) show(session, state)
            }
        }
    }

    private fun invalidateFeedback(setting: Setting<*>) {
        setting.feedbackGeneration++
        setting.feedbackTask?.close()
        setting.feedbackTask = null
    }

    private fun cancelFeedback(state: State?) {
        if (state == null) return
        (listOf(state.language, state.region, state.partyVoice, state.voiceHints) +
                state.flags.values)
            .forEach(::invalidateFeedback)
    }

    private fun <T> scheduleSavedFeedback(
        session: Session<P>,
        state: State,
        setting: Setting<T>,
        change: Change<T>,
    ) {
        invalidateFeedback(setting)
        val generation = setting.feedbackGeneration
        val revision = setting.revision
        setting.feedbackTask =
            feedbackScheduler.schedule(2000) {
                onSession(session) {
                    if (
                        session.state !== state ||
                            setting.feedbackGeneration != generation ||
                            setting.revision != revision ||
                            setting.latest !== change ||
                            setting.status != SaveStatus.SAVED ||
                            setting.pending.isNotEmpty()
                    )
                        return@onSession
                    setting.feedbackTask = null
                    setting.status = SaveStatus.IDLE
                    // Tab/modal revisions do not own persistence feedback. Redraw only the current
                    // UI.
                    if (session.read == null) show(session, state)
                }
            }
    }

    /** An explicit check shares the player's FIFO lane but never submits a write. */
    private fun <T> check(
        session: Session<P>,
        state: State,
        setting: Setting<T>,
        afterRead: (T) -> Unit = {},
        read: (Executor) -> CompletableFuture<T>,
    ) {
        if (setting.status != SaveStatus.UNCONFIRMED || setting.pending.isNotEmpty()) return
        val revision = setting.revision
        val result =
            requests.submit(session.id) { worker ->
                if (registered(session) && session.state === state) read(worker)
                else CompletableFuture.failedFuture(CancellationException())
            }
        if (result == null) {
            sendFeedback(session, SettingsMessage.SETTINGS_SAVE_BUSY)
            show(session, state)
            return
        }
        setting.status = SaveStatus.CHECKING
        show(session, state)
        result.whenComplete { stored, failure ->
            onSession(session) {
                if (session.state !== state || session.read != null || setting.revision != revision)
                    return@onSession
                if (failure == null) {
                    setting.confirmed = stored
                    setting.latest = null
                    setting.status = SaveStatus.IDLE
                    afterRead(stored)
                } else {
                    setting.status = SaveStatus.UNCONFIRMED
                    logger.warn("Setting check failed (playerId={})", session.id, failure)
                }
                show(session, state)
            }
        }
    }

    /** Local opening presentation only; a changed platform snapshot takes precedence. */
    private fun rememberLanguage(session: Session<P>, index: Int, source: SettingsLanguage?) {
        val stored = LANGUAGES[index].code
        val client = source?.client ?: messages.localeOf(session.player)
        session.languageSource = source
        session.knownLanguage =
            SettingsLanguage(stored, stored?.let(Locale::forLanguageTag) ?: client, client)
    }

    private fun showOpening(session: Session<P>, read: Read) {
        if (read.openingShown) return
        read.openingShown = true
        session.state = null
        tokens.forget(session.tokenOwner)
        val current = platform.language(session.player)
        val language =
            if (current == session.languageSource) session.knownLanguage ?: current else current
        val text = textFor(messages, language?.effective ?: messages.localeOf(session.player))
        val canvas = openingLayout(read.tab, text, language?.let { languageIndex(it.stored) })
        val fromHub = session.back != null
        val opening =
            dialog(
                canvas,
                tokens.revision(session.tokenOwner),
                text,
                fromHub,
                platform::outlineHover,
            )
        if (fromHub) platform.show(session.player, opening)
        else platform.showOpening(session.player, opening)
    }

    private fun show(session: Session<P>, state: State) {
        val player = session.player
        val text =
            textFor(
                messages,
                LANGUAGES[state.language.value].code?.let(Locale::forLanguageTag)
                    ?: platform.language(player)?.client
                    ?: messages.localeOf(player),
            )
        platform.show(
            player,
            dialog(
                SettingsRenderer.render(state, session.uiState, SettingsRenderer.metrics, text),
                tokens.revision(session.tokenOwner),
                text,
                session.back != null,
                platform::outlineHover,
            ),
        )
    }

    internal class Language(val name: String, val code: String?)

    companion object {
        /** Named in their own language. Codes match the proxy's `/lang` (plugin-player). */
        internal val LANGUAGES =
            listOf(Language("Client default", null)) +
                gg.grounds.i18n.SupportedLocales.ALL.map {
                    Language(gg.grounds.i18n.SupportedLocales.displayName(it, it), it.language)
                }

        /** Region codes are continents (`<code>.geo.<domain>`); unknown ones show as the code. */
        private val REGION_NAMES =
            mapOf(
                "eu" to SettingsMessage.SETTINGS_REGION_EU,
                "na" to SettingsMessage.SETTINGS_REGION_NA,
                "sa" to SettingsMessage.SETTINGS_REGION_SA,
                "as" to SettingsMessage.SETTINGS_REGION_AS,
                "oc" to SettingsMessage.SETTINGS_REGION_OC,
                "af" to SettingsMessage.SETTINGS_REGION_AF,
            )

        /**
         * The menu's text, its chat lines in the Settings category. [chatFontReady] says whether
         * the player's pack can draw the category's logo.
         */
        fun messages(chatFontReady: (Audience) -> Boolean): Translations =
            Translations.forBundleWithSystemRenderer(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
                SystemMessageRenderer.withLogoReadiness { audience ->
                    chatFontReady((audience as? FeedbackAudience)?.recipient ?: audience)
                },
                prefix = Prefix.category("Settings"),
            )

        /** The menu draws plain strings: [key] rendered in [locale], markup dropped. */
        internal fun textFor(messages: Translations, locale: Locale): (SettingsMessage) -> String =
            { key ->
                PlainTextComponentSerializer.plainText().serialize(messages.render(key, locale))
            }

        private val CLICK_SOUND =
            Sound.sound(Key.key("minecraft:ui.button.click"), Sound.Source.MASTER, 1.0f, 1.0f)
        private val BACK = Key.key(ClickTokens.NAMESPACE, "menu/back")
        private val CLOSE: Key = Key.key(ClickTokens.NAMESPACE, "menu/close")

        /**
         * plugin-player on the proxy listens here: an empty message makes it read the player's
         * language from service-player again instead of keeping what it cached at join.
         */
        private const val LOCALE_CHANNEL = "grounds:locale"
        /** The same for plugin-chat and the global chat setting. */
        private const val CHAT_SETTINGS_CHANNEL = "grounds:chat-settings"
        private val LANGUAGE_ACTIONS =
            LANGUAGES.indices.associateBy(SettingsRenderer::languageChoice)
        private val FRIEND_REQUESTS: Key =
            Key.key(ClickTokens.NAMESPACE, "menu/settings/friend-requests")
        private val PRIVATE_MESSAGES: Key =
            Key.key(ClickTokens.NAMESPACE, "menu/settings/private-messages")
        private val SIDEBAR: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/sidebar")
        private val MENTION_SOUNDS: Key =
            Key.key(ClickTokens.NAMESPACE, "menu/settings/mention-sounds")
        private val GLOBAL_CHAT: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/global-chat")
        private val PARTY_VOICE: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/party-voice")
        private val VOICE_HINTS: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/voice-hints")
        private val FLAG_ACTIONS =
            mapOf(
                FRIEND_REQUESTS to Flag.FRIEND_REQUESTS,
                PRIVATE_MESSAGES to Flag.PRIVATE_MESSAGES,
                GLOBAL_CHAT to Flag.GLOBAL_CHAT,
                MENTION_SOUNDS to Flag.MENTION_SOUNDS,
                SIDEBAR to Flag.SIDEBAR,
            ) + Alert.entries.associate { it.key to it.flag }

        private val CHECK_ACTIONS =
            (FLAG_ACTIONS.keys +
                    listOf(
                        SettingsRenderer.OPEN_LANGUAGE,
                        RegionTab.AUTOMATIC,
                        PARTY_VOICE,
                        VOICE_HINTS,
                    ))
                .associateBy(SettingsRenderer::checkAction)

        /**
         * Extra body width beyond the canvas. The client wraps body text at less than the declared
         * width, and a canvas line reaches the full canvas width while laying out its click spans;
         * without slack every line wraps once.
         */
        private const val BODY_SLACK = 32

        // The unconfirmed opening state uses the same dark panel text as the ready renderer.
        private val DARK: TextColor = TextColor.color(0x404040)
        internal const val X = 13

        /**
         * A stored tag such as `de-DE` matches by language; anything unknown shows as the client's.
         */
        internal fun languageIndex(locale: String?): Int {
            if (locale == null) return 0
            val language = Locale.forLanguageTag(locale).language
            return LANGUAGES.indexOfFirst { it.code == language }.coerceAtLeast(0)
        }

        internal fun regionName(code: String?, text: (SettingsMessage) -> String): String =
            if (code == null) text(SettingsMessage.SETTINGS_NEAREST)
            else REGION_NAMES[code]?.let(text) ?: code.uppercase()

        internal fun layout(state: State, text: (SettingsMessage) -> String): BodyCanvas =
            SettingsRenderer.render(
                state,
                SettingsUiState(state.tab),
                SettingsRenderer.metrics,
                text,
            )

        internal fun openingLayout(
            tab: Tab,
            text: (SettingsMessage) -> String,
            language: Int? = null,
        ): BodyCanvas =
            SettingsRenderer.render(
                    State(language ?: 0, null, true, true, tab = tab),
                    SettingsUiState(tab),
                    SettingsRenderer.metrics,
                    text,
                )
                .apply {
                    elements.removeAll {
                        it is Element.Hit && it.action != SettingsRenderer.CLOSE_MENU
                    }
                    if (language == null) {
                        val top = SettingsRenderer.metrics.contentTop
                        elements.removeAll { it is Element.Label && it.y >= top }
                        label(
                            text(SettingsMessage.SETTINGS_LOADING),
                            49,
                            top + 18,
                            DARK,
                            shadow = false,
                        )
                    }
                }

        /** The voice row's value: where the player's voice is, or why there is none. */
        internal fun voiceName(status: VoiceStatus?, text: (SettingsMessage) -> String): String =
            when {
                status == null -> text(SettingsMessage.SETTINGS_VOICE_UNAVAILABLE)
                !status.connected -> text(SettingsMessage.SETTINGS_VOICE_DISCONNECTED)
                else -> status.group ?: text(SettingsMessage.SETTINGS_VOICE_NEARBY)
            }

        internal fun dialog(
            canvas: BodyCanvas,
            clickKey: (Key) -> Key,
            text: (SettingsMessage) -> String,
            fromHub: Boolean = false,
            outlineHover: (Component) -> net.kyori.adventure.text.event.HoverEvent<*>? = { null },
        ): SettingsDialog {
            // Modal backdrops have no hub font. Only the popup owns navigation until it closes.
            if (fromHub && !canvas.hasModal) {
                canvas.art(MenuArt.hubBack, 12, 9)
                canvas.button(
                    12,
                    9,
                    18,
                    18,
                    BACK,
                    Component.text(text(SettingsMessage.SETTINGS_BACK)),
                )
            }
            return SettingsDialog(
                title = Component.text(text(SettingsMessage.SETTINGS_TITLE)),
                body = canvas.render(clickKey, outlineHover),
                width = canvas.width + BODY_SLACK,
                done = Component.text(text(SettingsMessage.SETTINGS_DONE)),
                close = CLOSE,
                titleInBody = true,
            )
        }
    }
}
