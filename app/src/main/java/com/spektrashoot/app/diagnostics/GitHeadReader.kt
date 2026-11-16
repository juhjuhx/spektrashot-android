package com.spektrashoot.app.diagnostics

import java.io.File

/**
 * V16-04 / V17-01 — reads the real Git HEAD SHA from a Gradle root directory,
 * handling both plain repos and linked git worktrees.
 *
 * In a plain repo, `.git` is a directory; `.git/HEAD` contains either `ref: refs/heads/...`
 * or a raw 40-hex SHA.
 *
 * In a linked worktree, `.git` is a *file* containing `gitdir: /path/to/main/.git/worktrees/name`.
 * The actual git directory (with HEAD, refs, etc.) lives at that resolved path.
 * For linked worktrees, the `commondir` file in the worktree's git dir points to the main
 * repo's .git directory where refs actually live.
 *
 * Pure Kotlin, no Android classes — JVM-testable.
 */
object GitHeadReader {
    const val UNKNOWN = "UNKNOWN"
    private val SHA_REGEX = Regex("^[0-9a-f]{40}$")

    /** Reads the real HEAD SHA. Returns UNKNOWN if it cannot be determined. */
    fun readHeadSha(gradleRootDir: File): String = try {
        val gitFile = File(gradleRootDir, ".git")
        val gitDir = resolveGitDir(gitFile)

        val headContent = File(gitDir, "HEAD").readText().trim()
        val sha = if (headContent.startsWith("ref:")) {
            val ref = headContent.removePrefix("ref:").trim()
            // For linked worktrees, refs live in the main repo's .git directory
            // (indicated by commondir file in the worktree's git dir)
            val refsDir = findRefsDir(gitDir)
            File(refsDir, ref).readText().trim()
        } else headContent

        sha.takeIf { SHA_REGEX.matches(sha) } ?: UNKNOWN
    } catch (e: Exception) {
        UNKNOWN
    }

    /**
     * Resolves the actual .git directory.
     * - If `.git` is a directory → return it.
     * - If `.git` is a file starting with `gitdir:` → return the referenced path.
     * - Otherwise → return `.git` itself (caller will fail gracefully).
     */
    private fun resolveGitDir(gitFile: File): File {
        return if (!gitFile.exists() || gitFile.isDirectory) {
            gitFile
        } else {
            val content = gitFile.readText().trim()
            if (content.startsWith("gitdir:")) {
                File(content.removePrefix("gitdir:").trim())
            } else {
                gitFile
            }
        }
    }

    /**
     * Finds the directory where refs (refs/heads/...) actually live.
     * - If the gitDir has a `commondir` file → refs are in that common directory.
     * - Otherwise → refs are in the gitDir itself.
     */
    private fun findRefsDir(gitDir: File): File {
        val commondirFile = File(gitDir, "commondir")
        if (commondirFile.exists() && commondirFile.isFile) {
            val content = commondirFile.readText().trim()
            // commondir is a relative path from the worktree's git dir
            // Use absoluteFile to resolve relative path, then getCanonicalPath for Windows symlinks
            val resolved = File(gitDir, content).absoluteFile
            // Debug: System.err.println("GitHeadReader: gitDir=$gitDir, commondir=$content, resolved=$resolved, canonical=${resolved.canonicalFile}")
            return resolved
        }
        return gitDir
    }
}
