package com.spektrashoot.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.spektrashoot.app.library.PendingCapturePolicy
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * R97-V9-T3 — 進程死亡（第 1 段：死亡那一側）。
 *
 * ## 為什麼需要兩個 class、兩次 instrumentation
 *
 * 「OS 在進程死亡後釋放 FileLock」這句話，只能用真的死一個進程來證明。
 * 在同一個進程裡把鎖關掉再開，證明的是「我關了鎖」，不是「OS 收回了鎖」。
 *
 * 所以這裡刻意讓 instrumentation 進程**自殺**：
 *
 *  1. 本 class 取得發布鎖，在鎖內留下 0-byte 佔位與一個 marker，
 *     然後呼叫 `Process.killProcess(myPid())`。
 *  2. 這一步會讓 `am instrument` 回報 `Process crashed.` —— 那是**預期**的，
 *     不是測試失敗。run 1 的日誌被保存下來當證據。
 *  3. 接著由 [ProcessDeathRecoveryInstrumentedTest] 在新的進程裡驗證
 *     鎖已被 OS 釋放、佔位仍可回收、之後的發布成功。
 *
 * 這兩段由 `scripts/process-death-acceptance.sh` 串起來，順序不能顛倒。
 *
 * ## 為什麼要 assumeTrue 守門
 *
 * 這個測試會**殺掉整個 instrumentation 進程**。如果它留在預設的
 * 全量套件裡，任何人跑一次 `am instrument`（不帶參數）都會在跑到它時
 * 讓整套測試死掉，回報 `Process crashed.` —— 看起來像產品崩潰，
 * 實際上是測試設計的副作用。我第一版就是這樣，全量套件直接陣亡。
 *
 * 所以它預設 **skip**，只有驗收腳本明確傳入
 * `-e processDeathWriter true` 時才真的執行。這樣就不可能誤觸。
 */
@RunWith(AndroidJUnit4::class)
class ProcessDeathWriterInstrumentedTest {

    companion object {
        const val ROOT_DIR = "process_death_acceptance"
        const val TARGET_NAME = "photo_1.jpg.pending.json"
        const val MARKER_NAME = "writer_held_lock.marker"
        const val BYSTANDER_NAME = "unrelated_bystander.txt"
        const val BYSTANDER_CONTENT = "this file must survive a foreign process death"

        /** 只有驗收腳本會傳這個參數；缺省不存在。 */
        const val OPT_IN_ARG = "processDeathWriter"

        fun optedIn(): Boolean =
            InstrumentationRegistry.getArguments().getString(OPT_IN_ARG) == "true"

        fun root(context: Context): File = File(context.filesDir, ROOT_DIR)
        fun target(context: Context): File = File(root(context), TARGET_NAME)
        fun marker(context: Context): File = File(root(context), MARKER_NAME)
        fun bystander(context: Context): File = File(root(context), BYSTANDER_NAME)
    }

    @Test
    fun acquirePublishLockThenDieOwningIt() {
        assumeTrue(
            "skipped: this test kills the instrumentation process. " +
                "Run scripts/process-death-acceptance.sh, which passes -e $OPT_IN_ARG true.",
            optedIn()
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = root(context)
        dir.mkdirs()

        // 清掉上一輪的痕跡，讓這次的證據是乾淨的。
        dir.listFiles()?.forEach { it.delete() }

        val target = target(context)
        val marker = marker(context)
        val bystander = bystander(context)

        // 一個與本次發布完全無關的檔案：死掉的 writer 不該波及它。
        bystander.writeText(BYSTANDER_CONTENT)

        var reachedBlock = false
        PendingCapturePolicy.withPublishLock(target) {
            reachedBlock = true
            // 佔位：這正是 publishByExclusiveCreateThenRename 在 crash 前
            // 會留下的東西（createNewFile 成功、改名尚未發生）。
            target.createNewFile()
            marker.writeText("lock held by pid ${android.os.Process.myPid()}")

            // 死在鎖內。OS 必須在這一刻之後釋放 FileLock。
            // 這個呼叫不會返回，所以後面刻意不寫任何東西 —— 舊版在這裡
            // 留了一個 Thread.sleep(5000)，那是永遠到不了的死程式碼，
            // 會被 OpenCodeReview 的死程式碼規則判為缺陷。
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        // 若 killProcess 沒能結束進程（例如被攔截），這裡會失敗 ——
        // 那表示本測試沒有真正證明任何事，必須讓它紅。
        assertTrue(
            "the writer process must have died inside the publish lock; " +
                "reachedBlock=$reachedBlock markerExists=${marker.exists()}",
            !reachedBlock
        )
    }
}
