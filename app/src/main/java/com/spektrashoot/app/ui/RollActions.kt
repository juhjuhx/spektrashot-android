package com.spektrashoot.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.PhotoEntity
import kotlinx.coroutines.launch

@Composable
internal fun ProjectAction(vm: SpektraShotViewModel, rollId: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    fun run(operation: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try {
                operation()
                vm.refreshRolls()
                android.widget.Toast.makeText(context, if (rollId == null) "已另建還原卷" else "已寫入備份", android.widget.Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.widget.Toast.makeText(context, "操作失敗：請檢查原片、配方、備份完整性與空間", android.widget.Toast.LENGTH_LONG).show()
            } finally { working = false }
        }
    }
    if (rollId == null) {
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) run { vm.filmRollRepository.restore(uri) }
        }
        var confirm by remember { mutableStateOf(false) }
        TextButton(enabled = !working, onClick = { confirm = true }) { Text(if (working) "還原中" else "還原新卷") }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            text = { Text("只選自己的 .spkroll 備份。還原會另建一卷，不改拍攝目的地。") },
            confirmButton = { TextButton(onClick = { confirm = false; pick.launch(arrayOf("*/*")) }) { Text("選擇檔案") } })
    } else {
        val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) run { vm.filmRollRepository.backup(rollId, uri) }
        }
        TextButton(enabled = !working, onClick = { create.launch("roll-$rollId.spkroll") }) {
            Text(if (working) "備份中" else "備份含原片")
        }
    }
}

@Composable
internal fun Singles(vm: SpektraShotViewModel, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var shots by remember { mutableStateOf<List<PhotoEntity>?>(null) }
    var chosen by remember { mutableStateOf<PhotoEntity?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(vm) {
        try { shots = vm.filmRollRepository.getUnassignedPhotos() }
        catch (e: android.database.SQLException) { note = "單張讀取失敗" }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("單張 · 不換卷") }, text = {
        Column {
            Text(note)
            val photo = chosen
            if (photo == null) {
                if (shots?.isEmpty() == true) Text("尚無單張")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(shots.orEmpty(), key = { it.photoId }) { shot ->
                        Row {
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                if (vm.openFrameInDarkroom(shot)) dismiss() else note = "缺少原片"
                            }) { Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(shot.captureTimestamp))) }
                            TextButton(onClick = { chosen = shot }) { Text("歸卷") }
                        }
                    }
                }
            } else {
                Text("選擇可拍卷，新增一格並保留單張原片")
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(vm.rollList.filter { FilmRollStatus.canExpose(it.status) && it.remainingCount > 0 }) { roll ->
                        TextButton(enabled = !busy, onClick = {
                            if (!busy) {
                                busy = true
                                scope.launch {
                                    try {
                                        vm.filmRollRepository.copySingle(photo, roll.rollId)
                                        vm.refreshRolls(); note = "已加入 ${roll.rollName}"; chosen = null
                                    } catch (e: Exception) {
                                        if (e is kotlinx.coroutines.CancellationException) throw e
                                        note = "無法歸卷，請檢查餘張與原片"
                                    } finally { busy = false }
                                }
                            }
                        }) { Text("${roll.rollName} · 餘 ${roll.remainingCount}") }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("返回") } })
}
