package com.headswap.desk.dex

/** Used under the gateway monitor; a producer cannot carry display IDs across generations. */
internal class DelegatedInputRegistry {
    data class Entry(val id: Int, val token: Any, val parent: Int?, var width: Int, var height: Int,
        val fullscreen: Boolean = false)
    private var expectedParentToken: Any? = null
    private var generation = 0L
    private var fullscreenAllowed = false
    private val displays = mutableMapOf<Int, Entry>()

    fun begin(generation: Long, parentToken: Any, allowFullscreen: Boolean = false) {
        require(generation > 0)
        check(this.generation == 0L) { "The previous display is still active" }
        this.generation = generation
        fullscreenAllowed = allowFullscreen
        expectedParentToken = parentToken
        displays.clear()
    }

    fun deactivate() { generation = 0; expectedParentToken = null; displays.clear() }

    fun registeredDisplayIds(): Set<Int> = displays.keys.toSet()

    fun requirePendingParent(token: Any) {
        check(generation > 0 && token == expectedParentToken && displays.isEmpty()) {
            "The display session has already ended or is registered"
        }
    }

    fun requireParent(expectedGeneration: Long): Entry {
        check(generation > 0 && generation == expectedGeneration) { "The display session has ended" }
        return checkNotNull(displays.values.singleOrNull { it.parent == null && it.token == expectedParentToken })
    }

    fun registerParent(id: Int, token: Any, width: Int, height: Int) {
        requireParentGeometry(id, width, height)
        check(generation > 0 && token == expectedParentToken) { "The display session has already ended" }
        check(displays.isEmpty()) { "The primary display is already registered" }
        displays[id] = Entry(id, token, null, width, height)
    }

    fun registerChild(parent: Int, id: Int, token: Any, width: Int, height: Int, fullscreen: Boolean = false) {
        require(id > 0) { "The phone’s primary display is not allowed" }
        EmbeddedDisplayPolicy.requireDimensions(width, height)
        check(generation > 0 && displays[parent]?.parent == null && displays.containsKey(parent)) { "The parent display is unavailable" }
        if (fullscreen) check(fullscreenAllowed) { "A full-screen window requires DriveDeck" }
        check(id != parent && !displays.containsKey(id) && token != expectedParentToken &&
            displays.values.none { it.token == token }) { "Invalid widget display" }
        EmbeddedDisplayPolicy.requireCapacity(displays.values.count { it.parent != null && it.fullscreen == fullscreen }, fullscreen)
        requireChildBudget(id, width, height, fullscreen)
        displays[id] = Entry(id, token, parent, width, height, fullscreen)
    }

    fun requireDisplay(id: Int, token: Any): Entry {
        require(id > 0) { "The phone’s primary display is not allowed" }
        check(generation > 0) { "The display session has ended" }
        return checkNotNull(displays[id]?.takeIf { it.token == token }) { "The display does not belong to this session" }
    }

    fun resize(id: Int, token: Any, width: Int, height: Int) {
        val entry = requireDisplay(id, token)
        if (entry.parent == null) requireParentGeometry(id, width, height)
        else requireChildBudget(id, width, height, entry.fullscreen)
        entry.width = width
        entry.height = height
    }

    fun unregister(id: Int, token: Any) {
        val entry = displays[id] ?: return
        check(entry.token == token) { "Wrong display owner" }
        if (entry.parent == null) displays.clear() else displays.remove(id)
    }

    private fun requireChildBudget(id: Int, width: Int, height: Int, fullscreen: Boolean) {
        EmbeddedDisplayPolicy.requirePixelBudget(displays.values.filter { it.parent != null && it.id != id && it.fullscreen == fullscreen }
            .sumOf { it.width.toLong() * it.height }, width, height, fullscreen)
    }

    private fun requireParentGeometry(id: Int, width: Int, height: Int) {
        require(id > 0 && com.headswap.desk.aa.DesktopGeometryPolicy.accepts(width, height)) { "Invalid separate display size" }
    }
}
