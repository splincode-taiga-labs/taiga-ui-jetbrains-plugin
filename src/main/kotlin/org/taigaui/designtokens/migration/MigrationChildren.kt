package org.taigaui.designtokens.migration

/**
 * Keep a bounded set of live descendants observed while the command was running.
 * A child can outlive its parent and disappear from the root's descendant query.
 */
internal class MigrationChildren {
    private val observed = linkedSetOf<ProcessHandle>()

    fun observe(root: ProcessHandle): Boolean {
        observed.removeIf { !it.isAlive }
        if (root.isAlive) capture(root)
        return observed.size <= MAX_CHILDREN
    }

    private fun capture(root: ProcessHandle) {
        root.descendants().use { descendants ->
            descendants.limit(MAX_CHILDREN + 1L).forEach {
                if (observed.size <= MAX_CHILDREN) observed.add(it)
            }
        }
    }

    fun stop() {
        // Use the original ProcessHandles, never rediscover a process from its PID.
        // Destroy only live children observed under this invocation's root.
        val failed = observed.filter { it.isAlive && !it.destroyForcibly() && it.isAlive }
        check(failed.isEmpty()) { "Migration cleanup incomplete. Check the workspace." }
    }

    private companion object {
        const val MAX_CHILDREN = 64
    }
}
