package io.github.motalim_ai.zajil.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Publisher
import io.github.motalim_ai.zajil.downloads.RemoteZip
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Remote ZIP sheet (1.6): the entries of a direct .zip link, fetched
 * one at a time with Range requests instead of the whole archive.
 */
@Composable
fun RemoteZipSheet(url: String, totalSize: Long?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Z.colors
    val units = sizeUnits()
    var entries by remember { mutableStateOf<List<RemoteZip.Entry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(url) {
        val size = totalSize ?: withContext(Dispatchers.IO) {
            context.downloads.probe(url).getOrNull()?.size?.toLong()
        }
        val listed = if (size != null) {
            withContext(Dispatchers.IO) { RemoteZip.list(url, size) }
        } else {
            null
        }
        if (listed == null) failed = true else entries = listed
    }
    ZSheet(onDismiss = onDismiss, label = "تصفح الأرشيف عن بعد") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ZText("تصفح الأرشيف عن بعد", size = 18.sp, weight = FontWeight.Bold)
            ZText(
                "نزّل ملفًا واحدًا من داخل الـzip دون تحميل الأرشيف كله.",
                size = 13.sp,
                color = c.muted,
            )
            when {
                failed -> ZText(
                    "الموقع ما يدعم التحميل الجزئي لهذا الأرشيف، أو صيغته غير مدعومة. نزّل الأرشيف كاملًا كالمعتاد.",
                    size = 14.sp,
                    color = c.red,
                )
                entries == null -> ZText("نقرأ قائمة الملفات…", size = 14.sp, color = c.muted)
                else -> LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries!!.filter { !it.isDirectory }) { entry ->
                        Row(
                            Modifier.fillMaxWidth().card(16.dp).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                ZText(entry.name.substringAfterLast('/'), size = 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
                                ZText(
                                    "${Units.size(entry.size, units)} · ${entry.name}",
                                    size = 12.sp,
                                    color = c.muted,
                                    maxLines = 1,
                                )
                            }
                            SoftButton(
                                if (busy == entry.name) "…" else "نزّل",
                                if (entry.supported && busy == null) {
                                    {
                                        busy = entry.name
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                val safe = entry.name.substringAfterLast('/')
                                                    .replace(Regex("[^\\w.\\- ]"), "_")
                                                    .ifBlank { "file" }
                                                val temp = File(context.cacheDir, safe)
                                                val fetched = RemoteZip.fetch(url, entry, temp)
                                                if (fetched) {
                                                    Publisher.publish(
                                                        context,
                                                        temp,
                                                        context.downloads.prefs.prefs.value,
                                                    ) != null
                                                } else {
                                                    false
                                                }
                                            }
                                            busy = null
                                            Toast.makeText(
                                                context,
                                                if (ok) "نُزّل وحُفظ بمجلده" else "ما قدرنا نجيب هذا الملف وحده",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                            if (ok) onDismiss()
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
