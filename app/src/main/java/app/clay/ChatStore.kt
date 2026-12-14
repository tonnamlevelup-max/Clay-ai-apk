package app.clay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A message or e-mail for the user to review and send (opens the right app). */
data class ComposeRequest(val kind: String, val recipients: List<String>, val subject: String, val body: String)

object ChatStore {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val conversations = mutableStateListOf<Conversation>()
    val projects = mutableStateListOf<Project>()
    val memories = mutableStateListOf<MemoryItem>()
    val skills = mutableStateListOf<Skill>()

    var currentId by mutableStateOf<String?>(null)
    var isStreaming by mutableStateOf(false)
        private set
    var streamingMessageId by mutableStateOf<String?>(null)
        private set
    var incognitoMode by mutableStateOf(false)
    var pendingProjectId by mutableStateOf<String?>(null)
    val runningActionMessages = mutableStateListOf<String>()
    private val incognito = mutableStateListOf<Conversation>()

    private var streamJob: Job? = null
    private val pendingVariants = HashMap<String, List<String>>()
    private val agentRounds = HashMap<String, Int>()
    private var loaded = false

    val current: Conversation? get() = currentId?.let { id -> conversations.firstOrNull { it.id == id } ?: incognito.firstOrNull { it.id == id } }
    val isIncognitoActive: Boolean get() = current?.isIncognito ?: incognitoMode

    private fun index(id: String): Int = conversations.indexOfFirst { it.id == id }

    private fun update(id: String, change: (Conversation) -> Conversation) {
        val i = index(id)
        if (i >= 0) { conversations[i] = change(conversations[i]); return }
        val j = incognito.indexOfFirst { it.id == id }
        if (j >= 0) incognito[j] = change(incognito[j])
    }

    private fun conv(id: String): Conversation? = conversations.firstOrNull { it.id == id } ?: incognito.firstOrNull { it.id == id }

    private fun updateMessage(convId: String, msgId: String, change: (ChatMessage) -> ChatMessage) {
        update(convId) { c -> c.copy(messages = c.messages.map { if (it.id == msgId) change(it) else it }) }
    }

    // MARK: Persistence

    private val dir: File get() = ClayApp.instance.filesDir

    fun load() {
        if (loaded) return
        loaded = true
        fun <T> read(name: String, ser: kotlinx.serialization.KSerializer<T>): T? = try {
            File(dir, name).takeIf { it.exists() }?.readText()?.let { ClayJson.decodeFromString(ser, it) }
        } catch (e: Exception) { null }
        read("conversations.json", ListSerializer(Conversation.serializer()))?.let { conversations.addAll(it.sortedByDescending { c -> c.updatedAt }) }
        read("projects.json", ListSerializer(Project.serializer()))?.let { projects.addAll(it) }
        read("memory.json", ListSerializer(MemoryItem.serializer()))?.let { memories.addAll(it) }
        val savedSkills = read("skills.json", ListSerializer(Skill.serializer()))
        if (savedSkills == null) skills.addAll(BuiltInSkills.all()) else skills.addAll(savedSkills)
    }

    fun save() {
        val convs = conversations.toList()
        val projs = projects.toList()
        val mems = memories.toList()
        val sks = skills.toList()
        scope.launch(Dispatchers.IO) {
            try {
                File(dir, "conversations.json").writeText(ClayJson.encodeToString(ListSerializer(Conversation.serializer()), convs))
                File(dir, "projects.json").writeText(ClayJson.encodeToString(ListSerializer(Project.serializer()), projs))
                File(dir, "memory.json").writeText(ClayJson.encodeToString(ListSerializer(MemoryItem.serializer()), mems))
                File(dir, "skills.json").writeText(ClayJson.encodeToString(ListSerializer(Skill.serializer()), sks))
            } catch (e: Exception) { }
        }
    }

    // MARK: Conversations

    fun newChat(projectId: String? = null) {
        stop()
        currentId = null
        pendingProjectId = projectId
    }

    fun select(id: String) {
        currentId = id
        incognitoMode = false
    }

    fun delete(id: String) {
        conversations.removeAll { it.id == id }
        if (currentId == id) currentId = null
        save()
    }

    fun deleteAll() {
        conversations.clear()
        currentId = null
        save()
    }

    fun rename(id: String, title: String) { update(id) { it.copy(title = title.trim().ifEmpty { it.title }) }; save() }
    fun toggleStar(id: String) { update(id) { it.copy(isStarred = !it.isStarred) }; save() }
    fun move(id: String, projectId: String?) { update(id) { it.copy(projectId = projectId) }; save() }
    fun setTheme(id: String, theme: String) { update(id) { it.copy(theme = theme) }; save() }

    // MARK: Projects, memory, skills

    fun addProject(p: Project) { projects.add(0, p); save() }
    fun updateProject(p: Project) { val i = projects.indexOfFirst { it.id == p.id }; if (i >= 0) projects[i] = p; save() }
    fun deleteProject(id: String) {
        projects.removeAll { it.id == id }
        for (i in conversations.indices) if (conversations[i].projectId == id) conversations[i] = conversations[i].copy(projectId = null)
        save()
    }
    fun project(id: String?): Project? = id?.let { pid -> projects.firstOrNull { it.id == pid } }

    fun addMemory(text: String) {
        val t = text.trim()
        if (t.isEmpty() || memories.any { it.text.equals(t, ignoreCase = true) }) return
        memories.add(MemoryItem(text = t))
        save()
    }
    fun deleteMemory(id: String) { memories.removeAll { it.id == id }; save() }

    fun addSkill(s: Skill) { skills.add(s); save() }
    fun updateSkill(s: Skill) { val i = skills.indexOfFirst { it.id == s.id }; if (i >= 0) skills[i] = s; save() }
    fun deleteSkill(id: String) { skills.removeAll { it.id == id }; save() }
    fun skillMatches(q: String): List<Skill> = skills.filter { it.isEnabled && (it.command.startsWith(q.lowercase()) || it.name.lowercase().contains(q.lowercase())) }

    // MARK: Sending

    fun send(text: String, images: List<ImageAttachment> = emptyList(), files: List<FileAttachment> = emptyList(), skillId: String? = null) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && images.isEmpty() && files.isEmpty()) return
        if (isStreaming) return
        var convId = currentId
        if (convId == null || conv(convId) == null) {
            val c = Conversation(projectId = if (incognitoMode) null else pendingProjectId, isIncognito = incognitoMode)
            if (incognitoMode) incognito.add(0, c) else conversations.add(0, c)
            pendingProjectId = null
            convId = c.id
            currentId = c.id
        }
        val isFirst = conv(convId)?.messages?.isEmpty() ?: true
        agentRounds[convId] = 0
        val msg = ChatMessage(role = Role.USER, text = trimmed, images = images, files = files, skillId = skillId)
        update(convId) { it.copy(messages = it.messages + msg, updatedAt = now(), title = if (isFirst) fallbackTitle(trimmed) else it.title) }
        // Newest chats on top.
        val i = index(convId)
        if (i > 0) { val c = conversations.removeAt(i); conversations.add(0, c) }
        save()
        startStreaming(convId, generateTitle = isFirst)
    }

    fun stop() {
        streamJob?.cancel()
    }

    fun regenerate() {
        val id = currentId ?: return
        if (isStreaming) return
        val c = conv(id) ?: return
        val last = c.messages.lastOrNull() ?: return
        if (last.role != Role.ASSISTANT) { startStreaming(id, false); return }
        val previous = (if (last.variants.isEmpty()) listOf(last.text) else last.variants).filter { it.isNotEmpty() }
        update(id) { it.copy(messages = it.messages.dropLast(1)) }
        startStreaming(id, false, previous)
    }

    fun selectVariant(messageId: String, i: Int) {
        val id = currentId ?: return
        updateMessage(id, messageId) { m ->
            if (i in m.variants.indices) m.copy(variantIndex = i, text = m.variants[i], actionResults = emptyMap()) else m
        }
        save()
    }

    /** Replaces a user message and asks again from there. */
    fun edit(messageId: String, newText: String) {
        val id = currentId ?: return
        if (isStreaming) return
        val c = conv(id) ?: return
        val i = c.messages.indexOfFirst { it.id == messageId }
        if (i < 0) return
        val kept = c.messages.take(i) + c.messages[i].copy(text = newText.trim())
        update(id) { it.copy(messages = kept) }
        save()
        startStreaming(id, false)
    }

    private fun withActionResults(m: ChatMessage): ChatMessage {
        if (m.role != Role.ASSISTANT || m.actionResults.isEmpty()) return m
        val notes = m.actionResults.keys.sortedBy { it.toIntOrNull() ?: 0 }.mapNotNull { k ->
            val r = m.actionResults[k] ?: return@mapNotNull null
            val state = if (r.undone) "undone by the user" else when (r.status) { "done" -> "done"; "ready" -> "waiting for the user to tap"; else -> "failed" }
            "action #$k: $state" + if (r.detail.isEmpty()) "" else " (${r.detail})"
        }
        return m.copy(text = m.text + "\n\n[Clay app: ${notes.joinToString("; ")}]")
    }

    private fun startStreaming(convId: String, generateTitle: Boolean, previousVariants: List<String> = emptyList()) {
        val c = conv(convId) ?: return
        val s = AppSettings
        var history = c.messages.filter { !it.isError }.map { withActionResults(it) }
        val project = project(c.projectId)
        val route = s.route(history)
        val needs = PromptNeeds.detect(history)
        val wantsLocation = s.locationEnabled && s.agentEnabled && PromptNeeds.wantsLocation(history)
        val isAuto = s.currentModel.isAuto

        var extras = ""
        if (s.memoryEnabled && memories.isNotEmpty() && !c.isIncognito) {
            extras += "\n\nWhat you remember about the user from previous chats (use it naturally when relevant; don't list it or mention having memory unless asked):\n" +
                memories.joinToString("\n") { "- " + it.text }
        }
        if (project != null) {
            extras += "\n\nThis chat belongs to the user's project \"${project.name}\"."
            if (project.instructions.isNotBlank()) extras += "\nProject instructions (follow them in every reply):\n${project.instructions.trim()}"
            if (project.files.isNotEmpty()) {
                extras += "\nThe project's reference files are attached at the start of the conversation. Use them as background knowledge."
                history = listOf(ChatMessage(role = Role.USER, text = trf("[ไฟล์อ้างอิงของโปรเจกต์ %@]", project.name), files = project.files)) + history
            }
        }
        val used = history.mapNotNull { it.skillId }.toSet()
        val active = skills.filter { it.id in used }
        val auto = if (s.skillsAuto) skills.filter { it.isEnabled && it.id !in used } else emptyList()
        extras += SkillPrompt.block(active, auto)

        fun label(m: ModelOption) = if (isAuto) "Auto · ${m.name}" else m.name
        fun request(m: ModelOption) = ChatRequest(
            model = m.id, provider = m.provider, apiKey = s.apiKey(m.provider),
            system = Prompts.system(m, needs) + extras, messages = history,
            maxTokens = s.maxTokens, showThinking = s.showThinking,
            webSearch = s.webSearch && m.provider.supportsWebSearch,
        )

        val placeholder = ChatMessage(role = Role.ASSISTANT, modelName = label(route.primary))
        update(convId) { it.copy(messages = it.messages + placeholder) }
        val messageId = placeholder.id
        if (previousVariants.isNotEmpty()) pendingVariants[messageId] = previousVariants

        var first = request(route.primary)
        var second = route.fallback?.let { request(it) }
        val secondLabel = route.fallback?.let { label(it) }

        isStreaming = true
        streamingMessageId = messageId
        streamJob = scope.launch {
            var failure: Throwable? = null
            if (wantsLocation) {
                val place = try { LocationProvider.context(allowPrompt = true) } catch (e: Throwable) { null }
                if (place != null) {
                    first = first.copy(system = first.system + "\n\n" + place)
                    val s2 = second
                    if (s2 != null) second = s2.copy(system = s2.system + "\n\n" + place)
                }
            }
            var req = first
            while (true) {
                failure = null
                try {
                    AIService.stream(req).collect { e ->
                        when (e) {
                            is StreamEvent.Text -> updateMessage(convId, messageId) { it.copy(text = it.text + e.text) }
                            is StreamEvent.Thinking -> updateMessage(convId, messageId) { it.copy(thinking = it.thinking + e.text) }
                            is StreamEvent.Searching -> updateMessage(convId, messageId) { if (e.query in it.searchQueries) it else it.copy(searchQueries = it.searchQueries + e.query) }
                            is StreamEvent.Sources -> updateMessage(convId, messageId) { m ->
                                m.copy(sources = m.sources + e.links.filter { l -> m.sources.none { it.url == l.url } })
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    failure = e
                } catch (e: Throwable) {
                    failure = e
                }
                // Fall back silently if the first model failed before writing anything.
                val written = conv(convId)?.messages?.firstOrNull { it.id == messageId }?.text?.isNotEmpty() ?: true
                val next = second
                if (failure != null && failure !is kotlinx.coroutines.CancellationException && !written && next != null) {
                    second = null
                    req = next
                    updateMessage(convId, messageId) { it.copy(modelName = secondLabel, thinking = "") }
                    continue
                }
                break
            }
            finish(convId, messageId, failure, generateTitle, first)
        }
    }

    private fun finish(convId: String, messageId: String, error: Throwable?, generateTitle: Boolean, req: ChatRequest) {
        val cancelled = error is kotlinx.coroutines.CancellationException
        val msg = conv(convId)?.messages?.firstOrNull { it.id == messageId }
        LiveStatus.replyFinished(msg?.text ?: "", error != null && !cancelled)
        if (error != null && !cancelled) {
            updateMessage(convId, messageId) { m ->
                if (m.text.isEmpty()) m.copy(text = error.message ?: tr("เกิดข้อผิดพลาด"), isError = true) else m
            }
        }
        if (msg != null && msg.text.isEmpty() && cancelled) {
            update(convId) { c -> c.copy(messages = c.messages.filter { it.id != messageId }) }
        }
        // Keep earlier answers as variants.
        pendingVariants.remove(messageId)?.let { prev ->
            updateMessage(convId, messageId) { m ->
                if (m.isError) m else { val all = prev + m.text; m.copy(variants = all, variantIndex = all.size - 1) }
            }
        }
        isStreaming = false
        streamingMessageId = null
        streamJob = null
        update(convId) { it.copy(updatedAt = now()) }
        save()
        if (error == null) {
            if (generateTitle && conv(convId)?.isIncognito == false) makeTitle(convId, req)
            if (AppSettings.memoryEnabled && conv(convId)?.isIncognito == false) updateMemories(convId, messageId, req)
            if (AppSettings.agentEnabled) runAgentActions(convId, messageId)
        }
    }

    private fun fallbackTitle(text: String): String {
        val first = text.lineSequence().firstOrNull() ?: ""
        if (first.isEmpty()) return tr("รูปภาพ")
        return if (first.length > 40) first.take(40) + "…" else first
    }

    private fun makeTitle(convId: String, base: ChatRequest) {
        val firstUser = conv(convId)?.messages?.firstOrNull { it.role == Role.USER } ?: return
        val snippet = firstUser.text.take(1500).ifEmpty { firstUser.files.firstOrNull()?.let { "(a file named ${it.displayName})" } ?: "(an image)" }
        val req = base.copy(
            showThinking = false, webSearch = false, maxTokens = 2000,
            system = "You write very short chat titles. Reply with the title only: at most 6 words, same language as the user's message, no quotes, no trailing punctuation.",
            messages = listOf(ChatMessage(role = Role.USER, text = "Write a title for a chat that starts with this message:\n\n$snippet")),
        )
        scope.launch {
            val raw = try { AIService.complete(req) } catch (e: Exception) { return@launch }
            val title = raw.trim().trim('"', '\'', '“', '”', '#', '*').lineSequence().firstOrNull()?.trim() ?: return@launch
            if (title.isEmpty()) return@launch
            update(convId) { it.copy(title = title.take(60)) }
            save()
        }
    }

    private fun updateMemories(convId: String, replyId: String, base: ChatRequest) {
        val c = conv(convId) ?: return
        val ri = c.messages.indexOfFirst { it.id == replyId }
        if (ri <= 0) return
        val reply = c.messages[ri]
        val user = c.messages.take(ri).lastOrNull { it.role == Role.USER && !it.isHidden } ?: return
        if (user.text.length < 6 || reply.isError) return
        val existing = if (memories.isEmpty()) "(empty)" else memories.joinToString("\n") { "- " + it.text }
        val req = base.copy(
            showThinking = false, webSearch = false, maxTokens = 2000,
            system = """
                You maintain a long-term memory about the user for their personal AI assistant.
                From the latest exchange, extract NEW lasting facts worth remembering in future chats: the user's name, job, location, preferences, ongoing projects, goals, important personal details, or anything the user explicitly asks you to remember. Ignore one-off requests, general knowledge, temporary details, and anything already in memory.
                Write each new fact as one short sentence in the user's language, each line starting with "- ".
                If there is nothing new worth remembering, reply exactly: NONE
            """.trimIndent(),
            messages = listOf(ChatMessage(role = Role.USER, text = "Current memory:\n$existing\n\nLatest exchange:\nUser: ${user.text.take(2000)}\nAssistant: ${Parser.strip(reply.text).take(1500)}")),
        )
        scope.launch {
            val raw = try { AIService.complete(req) } catch (e: Exception) { return@launch }
            raw.lines().map { it.trim() }.filter { it.startsWith("- ") || it.startsWith("* ") }
                .map { it.drop(2).trim() }.filter { it.isNotEmpty() && it.length < 300 }.take(5)
                .forEach { addMemory(it) }
        }
    }

    // MARK: Agent

    private fun locate(messageId: String): Pair<String, ChatMessage>? {
        for (c in conversations + incognito) c.messages.firstOrNull { it.id == messageId }?.let { return c.id to it }
        return null
    }

    private fun setResult(messageId: String, index: Int, result: AgentResult) {
        val (convId, _) = locate(messageId) ?: return
        updateMessage(convId, messageId) { it.copy(actionResults = it.actionResults + (index.toString() to result)) }
    }

    fun isRunningActions(messageId: String) = messageId in runningActionMessages

    private fun runAgentActions(convId: String, messageId: String) {
        val msg = locate(messageId)?.second ?: return
        if (msg.role != Role.ASSISTANT || msg.isError) return
        val actions = Parser.actions(msg.text).filter { it.isComplete && msg.actionResults[it.index.toString()] == null }
        if (actions.isEmpty()) return
        runningActionMessages.add(messageId)
        scope.launch {
            val reports = ArrayList<String>()
            var opened = false
            for (a in actions) {
                val allowOpen = AppSettings.agentAutoOpen && !opened
                val out = AgentExecutor.run(a, allowOpen, "$messageId#${a.index}")
                if (out.opened) opened = true
                setResult(messageId, a.index, out.result)
                if (a.kind.isRead) out.report?.let { reports.add("Result of action #${a.index} (${a.type}):\n$it") }
            }
            runningActionMessages.remove(messageId)
            save()
            val rounds = agentRounds[convId] ?: 0
            if (reports.isEmpty() || rounds >= 3 || isStreaming) return@launch
            agentRounds[convId] = rounds + 1
            update(convId) { it.copy(messages = it.messages + ChatMessage(role = Role.USER, text = Prompts.resultsMessage(reports), isHidden = true)) }
            save()
            startStreaming(convId, false)
        }
    }

    /** The user tapped a card button (open, retry, allow). */
    suspend fun performAction(messageId: String, index: Int) {
        val (convId, msg) = locate(messageId) ?: return
        val action = Parser.actions(msg.text).firstOrNull { it.index == index } ?: return
        val out = AgentExecutor.run(action, true, "$messageId#$index", confirmed = true)
        setResult(messageId, index, out.result)
        save()
        val c = conv(convId) ?: return
        if (action.kind.isRead && out.report != null && !isStreaming && c.messages.lastOrNull()?.id == messageId) {
            update(convId) { it.copy(messages = it.messages + ChatMessage(role = Role.USER, text = Prompts.resultsMessage(listOf("Result of action #$index (${action.type}):\n${out.report}")), isHidden = true)) }
            save()
            startStreaming(convId, false)
        }
    }

    fun undoAction(messageId: String, index: Int) {
        val msg = locate(messageId)?.second ?: return
        val r = msg.actionResults[index.toString()] ?: return
        val action = Parser.actions(msg.text).firstOrNull { it.index == index } ?: return
        val undoId = r.undoId ?: return
        scope.launch {
            if (AgentExecutor.undo(action.kind, undoId)) {
                setResult(messageId, index, r.copy(undone = true))
                save()
            }
        }
    }

    /** Keyword search over saved chats (not the current one). */
    fun searchChats(query: String): Pair<String, Int> {
        val q = query.lowercase().trim()
        if (q.isEmpty()) return "(empty query)" to 0
        val terms = (listOf(q) + q.split(Regex("\\s+")).filter { it.length >= 2 }).distinct()
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.US)
        data class Hit(val c: Conversation, val score: Int, val excerpts: List<String>)
        val hits = ArrayList<Hit>()
        for (c in conversations) {
            if (c.id == currentId) continue
            var score = 0
            val title = c.title.lowercase()
            for (t in terms) if (title.contains(t)) score += if (t == q) 6 else 3
            val excerpts = ArrayList<String>()
            for (m in c.messages) {
                if (m.isHidden || m.isError) continue
                val text = Parser.strip(m.text)
                val lower = text.lowercase()
                val term = terms.firstOrNull { lower.contains(it) } ?: continue
                score += if (term == q) 3 else 1
                if (excerpts.size < 3) {
                    val at = lower.indexOf(term)
                    val from = (at - 160).coerceAtLeast(0)
                    val to = (at + term.length + 220).coerceAtMost(text.length)
                    if (from < to) excerpts.add((if (m.role == Role.USER) "User: " else "Clay: ") + (if (from > 0) "…" else "") + text.substring(from, to).replace("\n", " ") + if (to < text.length) "…" else "")
                }
            }
            if (score > 0) hits.add(Hit(c, score, excerpts))
        }
        val top = hits.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.c.updatedAt }).take(5)
        if (top.isEmpty()) return "No past chats match \"$query\"." to 0
        val sb = StringBuilder("Past chats matching \"$query\":")
        for (h in top) {
            sb.append("\n\n• \"${h.c.title}\" (${fmt.format(Date(h.c.updatedAt))})")
            for (e in h.excerpts) sb.append("\n  ").append(e)
        }
        return sb.toString() to top.size
    }

    // MARK: Voice

    fun voiceExtras(): String {
        val s = AppSettings
        val c = current
        var extras = ""
        if (s.memoryEnabled && memories.isNotEmpty() && c?.isIncognito != true) {
            extras += "\n\nWhat you remember about the user from previous chats (use it naturally when relevant):\n" + memories.joinToString("\n") { "- " + it.text }
        }
        project(c?.projectId ?: pendingProjectId)?.let { p ->
            extras += "\n\nThis chat belongs to the user's project \"${p.name}\"."
            if (p.instructions.isNotBlank()) extras += "\nProject instructions:\n${p.instructions.trim()}"
        }
        val recent = (c?.messages ?: emptyList()).filter { !it.isError && it.text.isNotEmpty() && !it.isHidden }.takeLast(12)
        if (recent.isNotEmpty()) {
            extras += "\n\nThe conversation so far (continue from it naturally):\n"
            for (m in recent) {
                val t = Parser.strip(m.text)
                extras += (if (m.role == Role.USER) "User: " else "Clay: ") + (if (t.length > 400) t.take(400) + "…" else t) + "\n"
            }
        }
        return extras
    }

    fun appendVoiceTurn(user: String, assistant: String, modelName: String) {
        var convId = currentId
        if (convId == null || conv(convId) == null) {
            val c = Conversation(title = fallbackTitle(user.ifEmpty { tr("คุยด้วยเสียง") }), projectId = pendingProjectId)
            conversations.add(0, c)
            pendingProjectId = null
            convId = c.id
            currentId = c.id
        }
        val add = ArrayList<ChatMessage>()
        if (user.isNotEmpty()) add.add(ChatMessage(role = Role.USER, text = user))
        if (assistant.isNotEmpty()) add.add(ChatMessage(role = Role.ASSISTANT, text = assistant, modelName = modelName))
        update(convId) { it.copy(messages = it.messages + add, updatedAt = now()) }
        save()
    }
}

object SkillPrompt {
    fun block(active: List<Skill>, automatic: List<Skill>): String {
        val sb = StringBuilder()
        if (active.isNotEmpty()) {
            sb.append("\n\nThe user turned on these skills for this chat. Follow their instructions:")
            for (s in active) sb.append("\n<skill name=\"${s.name}\">\n${s.instructions}\n</skill>")
        }
        if (automatic.isNotEmpty()) {
            sb.append("\n\nAvailable skills. When the user's request clearly matches one, follow that skill's instructions without mentioning it:")
            for (s in automatic) sb.append("\n<skill name=\"${s.name}\" use_when=\"${s.summary}\">\n${s.instructions}\n</skill>")
        }
        return sb.toString()
    }
}

object BuiltInSkills {
    fun all(): List<Skill> = listOf(
        Skill(name = tr("อีเมลทางการ"), command = "email", emoji = "✉️", summary = tr("เขียนหรือปรับอีเมลให้สุภาพ เป็นทางการ พร้อมหัวเรื่อง"), isBuiltIn = true,
            instructions = "Write a professional email in the user's language.\n- Start with a clear subject line (\"Subject:\" / \"เรื่อง:\").\n- Use a polite greeting and closing suited to the recipient.\n- Keep paragraphs short; put the main request or point in the first paragraph.\n- If key details are missing (recipient, date, purpose), make sensible placeholders in [brackets].\n- After the email, offer one shorter alternative version."),
        Skill(name = tr("สรุปเอกสาร"), command = "summary", emoji = "📝", summary = tr("สรุปข้อความ บทความ หรือไฟล์ที่แนบให้สั้น ชัด เป็นข้อๆ"), isBuiltIn = true,
            instructions = "Summarize the provided text or attached document.\n1. One-sentence TL;DR.\n2. Key points as 3–7 bullets, most important first.\n3. \"สิ่งที่ต้องทำต่อ / Action items\" if any actions, deadlines or decisions appear.\nKeep numbers, names and dates exactly as written. Do not add information that is not in the source."),
        Skill(name = tr("แคปชันขายของ"), command = "caption", emoji = "🛍️", summary = tr("เขียนแคปชันโพสต์ขายของสำหรับ Facebook / IG / TikTok"), isBuiltIn = true,
            instructions = "Write social-media sales captions in Thai unless asked otherwise.\n- Give 3 options with different angles (benefit-led, story-led, promotion-led).\n- Each: a hook in the first line, 2–4 short lines, a clear call to action, and 3–6 relevant hashtags.\n- Use emojis naturally but not excessively. Never invent prices, discounts or claims the user didn't give."),
        Skill(name = tr("ตรวจโค้ด Roblox"), command = "roblox", emoji = "🎮", summary = tr("เขียน อธิบาย และหาบั๊กสคริปต์ Lua สำหรับ Roblox Studio"), isBuiltIn = true,
            instructions = "You are an expert Roblox (Luau) developer.\n- Say where each script goes (ServerScriptService, StarterPlayerScripts, ReplicatedStorage, etc.) and whether it is a Script, LocalScript or ModuleScript.\n- Use modern APIs (task.wait, task.spawn, RemoteEvents for client-server).\n- Never trust the client: validate RemoteEvent input on the server.\n- When reviewing code, list bugs first, then performance and security issues, then the fixed code.\n- Comment the code and explain in Thai."),
        Skill(name = tr("ตาราง CSV"), command = "csv", emoji = "📊", summary = tr("สร้างตารางข้อมูลเป็นไฟล์ CSV เปิดใน Excel / Numbers ได้"), isBuiltIn = true,
            instructions = "Produce the requested table as a downloadable CSV file using <file name=\"name.csv\">...</file>.\n- First row is a header. Use commas; wrap values containing commas or quotes in double quotes.\n- Use plain numbers in numeric columns so formulas work.\n- Before the file, show a short preview of the first rows as a Markdown table and explain the columns."),
        Skill(name = tr("แปลภาษา"), command = "translate", emoji = "🌐", summary = tr("แปลไทย ⇄ อังกฤษ (หรือภาษาอื่น) ให้เป็นธรรมชาติ"), isBuiltIn = true,
            instructions = "Translate the user's text. If it is Thai, translate to English; otherwise translate to Thai, unless the user names a language.\n- Give the natural translation first.\n- Then 1–2 short notes on tone, idioms or alternative wording when useful.\n- Keep formatting, names and numbers unchanged."),
    )
}
