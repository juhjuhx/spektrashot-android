package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.GitHeadReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * V17-01 / V18-FIX — verifies [GitHeadReader] against a *real* linked git worktree.
 *
 * Earlier revision of this test hardcoded the SHA of the commit that happened to be
 * HEAD when it was written (`adbd4da…`). That made the test a time bomb: every later
 * commit broke it, and because `ci-local.sh` let Gradle report `:app:testDebugUnitTest`
 * as UP-TO-DATE, the breakage stayed invisible in the gate receipt.
 *
 * The test now derives the expectation from `git rev-parse HEAD` at runtime, so it
 * tracks the real HEAD instead of a frozen literal. If `git` is unavailable the test
 * is skipped rather than failed — absence of the tool is not evidence of a defect.
 */
class WorktreeGitHeadTest {

    private val root: File = File("..").canonicalFile

    private fun git(vararg args: String): String? = try {
        val proc = ProcessBuilder(listOf("git") + args)
            .directory(root)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
        if (proc.waitFor(30, TimeUnit.SECONDS) && proc.exitValue() == 0) out else null
    } catch (e: Exception) {
        null
    }

    @Test
    fun readsRealShaFromActualLinkedWorktree() {
        val expectedSha = git("rev-parse", "HEAD")
        assumeTrue("git unavailable — cannot establish expected HEAD", expectedSha != null)
        assertTrue("git rev-parse HEAD did not return a 40-hex SHA: $expectedSha", expectedSha!!.matches(Regex("^[0-9a-f]{40}$")))

        val actualSha = GitHeadReader.readHeadSha(root)

        println("Root: ${root.absolutePath}")
        println("Expected (git rev-parse HEAD): $expectedSha")
        println("Actual   (GitHeadReader):      $actualSha")
        assertEquals(expectedSha, actualSha)
    }

    /**
     * The whole point of V17-01 was linked-worktree support. If this worktree is not
     * actually linked (`.git` is a directory), the previous test proves nothing about
     * commondir resolution — so state that explicitly instead of implying coverage.
     */
    @Test
    fun worktreeIsLinkedAndUsesCommondir() {
        val dotGit = File(root, ".git")
        assumeTrue("not a linked worktree — .git is a directory", dotGit.isFile)

        val gitDirText = dotGit.readText().trim()
        assertTrue("unexpected .git file content: $gitDirText", gitDirText.startsWith("gitdir:"))

        val gitDir = File(gitDirText.removePrefix("gitdir:").trim())
        assertTrue("linked worktree git dir does not exist: $gitDir", gitDir.isDirectory)

        val commondir = File(gitDir, "commondir")
        assertTrue("linked worktree is missing commondir: $commondir", commondir.isFile)

        val resolvedCommon = File(gitDir, commondir.readText().trim()).absoluteFile
        assertTrue("resolved commondir does not exist: $resolvedCommon", resolvedCommon.isDirectory)

        // GitHeadReader must reach the same commit through commondir as git itself does.
        val expectedSha = git("rev-parse", "HEAD")
        assumeTrue("git unavailable — cannot cross-check commondir resolution", expectedSha != null)
        assertEquals(expectedSha, GitHeadReader.readHeadSha(root))
    }
}
