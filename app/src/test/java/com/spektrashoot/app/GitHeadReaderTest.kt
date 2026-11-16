package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.GitHeadReader
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * V16-04 RED — GitHeadReader worktree support.
 *
 * Pins down the real defect: `gitHeadSha()` in app/build.gradle.kts reads
 * `.git/HEAD` and handles `ref:` symlinks, but a linked git worktree's `.git`
 * is a *file* containing `gitdir: /path/to/.git/worktrees/name`. The naive
 * read returns UNKNOWN in every linked worktree instead of the real SHA.
 *
 * Pure JVM — no Android classes, no Gradle Plugin API — runs in
 * :app:testDebugUnitTest without instrumentation.
 */
class GitHeadReaderTest {

    /** Creates a temp dir with .git/HEAD = "ref: refs/heads/main" and refs/heads/main = <sha>. */
    private fun plainRepo(tmpDir: Path, sha: String): File {
        val gitDir = tmpDir.resolve(".git").toFile()
        File(gitDir, "refs/heads/main").parentFile.mkdirs()
        File(gitDir, "HEAD").writeText("ref: refs/heads/main\n")
        File(gitDir, "refs/heads/main").writeText(sha)
        return tmpDir.toFile()
    }

    /** Creates a temp dir whose .git is a *file* with "gitdir: <actualGitDir>". */
    private fun linkedWorktree(tmpDir: Path, actualGitDir: File): File {
        tmpDir.toFile().mkdirs()
        File(tmpDir.toString() + "/.git").writeText("gitdir: ${actualGitDir.absolutePath}\n")
        return tmpDir.toFile()
    }

    private val realSha = "ed4e09ede67c57dd1c97a6fc9bd999414cce3949"

    // ---- Plain repo (regression guard) ----

    @Test
    fun readsRealShaFromPlainRepository() {
        val tmp = Files.createTempDirectory("githread-plain")
        try {
            val root = plainRepo(tmp, realSha)
            assertEquals(realSha, GitHeadReader.readHeadSha(root))
        } finally {
            deleteRecursively(tmp)
        }
    }

    // ---- Linked worktree via gitdir: file (the bug being fixed) ----

    @Test
    fun resolvesGitdirWorktreeFileAndReadsRealSha() {
        val actualGitDir = Files.createTempDirectory("githread-actual").toFile()
        File(actualGitDir, "HEAD").writeText("ref: refs/heads/main\n")
        File(actualGitDir, "refs/heads").mkdirs()
        File(actualGitDir, "refs/heads/main").writeText(realSha)

        val tmp = Files.createTempDirectory("githread-linked")
        try {
            val root = linkedWorktree(tmp, actualGitDir)
            assertEquals(realSha, GitHeadReader.readHeadSha(root))
        } finally {
            deleteRecursively(tmp)
            deleteRecursively(actualGitDir.toPath())
        }
    }

    @Test
    fun gitdirWorktreeReturnsUnknownWhenActualRepoHeadMissing() {
        val tmp = Files.createTempDirectory("githread-broken").toFile()
        tmp.mkdirs()
        File(tmp, ".git").writeText("gitdir: /nonexistent/path/.git\n")
        assertEquals("UNKNOWN", GitHeadReader.readHeadSha(tmp))
    }

    // ---- Missing / malformed ----

    @Test
    fun returnsUnknownWhenGitHeadDoesNotExist() {
        val tmp = Files.createTempDirectory("githread-nogit").toFile()
        tmp.mkdirs()
        assertEquals("UNKNOWN", GitHeadReader.readHeadSha(tmp))
    }

    @Test
    fun returnsUnknownWhenHeadContainsNeitherRefNorSha() {
        val tmp = Files.createTempDirectory("githread-badhead").toFile()
        tmp.mkdirs()
        File(tmp, ".git").mkdir()
        File(File(tmp, ".git"), "HEAD").writeText("garbage\n")
        assertEquals("UNKNOWN", GitHeadReader.readHeadSha(tmp))
    }

    @Test
    fun returnsUnknownWhenShaIsMalformed() {
        val tmp = Files.createTempDirectory("githread-badsha").toFile()
        tmp.mkdirs()
        File(tmp, ".git").mkdir()
        File(File(tmp, ".git"), "HEAD").writeText("not-a-sha\n")
        assertEquals("UNKNOWN", GitHeadReader.readHeadSha(tmp))
    }

    private fun deleteRecursively(path: Path) {
        try {
            Files.walk(path)
                .sorted(java.util.Collections.reverseOrder())
                .forEach { p -> p.toFile().delete() }
        } catch (_: Exception) {
            // Best-effort cleanup on temp dirs
        }
    }
}
