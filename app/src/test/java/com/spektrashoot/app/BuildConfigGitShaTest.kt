package com.spektrashoot.app

import com.spektrashoot.app.BuildConfig
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V19-06 — the APK must be able to name the commit it was built from.
 *
 * `app/build.gradle.kts` bakes `BuildConfig.GIT_SHA` at configure time by reading
 * `.git` itself. That reader had the same linked-worktree defect [GitHeadReader]
 * had before V17-01: a linked worktree's `HEAD` says `ref: refs/heads/<branch>`
 * but the ref file lives in the *common* dir (`commondir`), not in the worktree
 * gitdir. The read threw, the catch returned "", and every APK built from a
 * worktree shipped `GIT_SHA = ""` — silently unattributable.
 *
 * What this test asserts, and why it is not "equals current HEAD":
 *
 *   Asserting equality with `git rev-parse HEAD` would make this test break on
 *   every commit made after a build, which is the exact time-bomb V18-FIX-01
 *   removed from WorktreeGitHeadTest. The stable invariant is that the field is
 *   a syntactically valid 40-hex SHA — that is what proves the ref was actually
 *   resolved rather than silently swallowed. Attributing an APK to a *specific*
 *   commit is the build receipt's job, not this test's.
 */
class BuildConfigGitShaTest {

    @Test
    fun gitShaIsAResolvedCommitNotSilentlyEmpty() {
        val sha = BuildConfig.GIT_SHA
        println("BuildConfig.GIT_SHA = '$sha'")

        assertTrue(
            "BuildConfig.GIT_SHA is empty — the build could not resolve the Git HEAD, " +
                "so this APK cannot name its own source commit. A linked worktree keeps " +
                "refs in the common dir; reading them from the worktree gitdir fails.",
            sha.isNotEmpty()
        )
        assertTrue(
            "BuildConfig.GIT_SHA is not a 40-hex SHA: '$sha'",
            sha.matches(Regex("^[0-9a-f]{40}$"))
        )
    }
}
