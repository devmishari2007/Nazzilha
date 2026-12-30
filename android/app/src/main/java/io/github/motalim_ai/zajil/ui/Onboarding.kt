package io.github.motalim_ai.zajil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads.AppPrefs

/**
 * First run (1.8.4): choose the language, then a few short pages about
 * what the app really does, with «تخطي» always there. Shown once; an
 * existing user updating is not treated as new (see AppPrefs), and the
 * pages can be replayed from Settings.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val c = Z.colors
    var page by remember { mutableIntStateOf(0) }
    // Page 0 is the language; then the four feature pages.
    val pages = listOf(
        Triple(LineIcon.Download, R.string.onb_welcome_title, R.string.onb_welcome_body),
        Triple(LineIcon.Reload, R.string.onb_resume_title, R.string.onb_resume_body),
        Triple(LineIcon.Video, R.string.onb_player_title, R.string.onb_player_body),
        Triple(LineIcon.Shield, R.string.onb_protect_title, R.string.onb_protect_body),
    )
    val last = pages.size
    ZBackground {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ZText(
                    stringResource(R.string.onb_skip),
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onDone)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    size = 15.sp, weight = FontWeight.SemiBold, color = c.muted,
                )
            }
            Spacer(Modifier.weight(1f))
            if (page == 0) {
                IconCircle(LineIcon.Languages, c.sel, c.accent, size = 92.dp, iconSize = 44.dp)
                Spacer(Modifier.height(26.dp))
                ZText(stringResource(R.string.onb_language_title), size = 26.sp, weight = FontWeight.Bold, align = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                ZText(
                    stringResource(R.string.onb_language_body),
                    Modifier.widthIn(max = 420.dp),
                    size = 15.5.sp, color = c.muted, align = TextAlign.Center,
                )
                Spacer(Modifier.height(28.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LanguageChoice("العربية", chosen = AppPrefs(context).prefs.value.appLanguage == "ar") {
                        chooseLanguage(context, "ar"); page = 1
                    }
                    LanguageChoice("English", chosen = AppPrefs(context).prefs.value.appLanguage == "en") {
                        chooseLanguage(context, "en"); page = 1
                    }
                }
            } else {
                val (icon, title, body) = pages[page - 1]
                IconCircle(icon, c.sel, c.accent, size = 92.dp, iconSize = 44.dp)
                Spacer(Modifier.height(26.dp))
                ZText(stringResource(title), size = 26.sp, weight = FontWeight.Bold, align = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                ZText(
                    stringResource(body),
                    Modifier.widthIn(max = 420.dp),
                    size = 15.5.sp, color = c.muted, align = TextAlign.Center,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (i in 0..last) {
                    Box(
                        Modifier.size(if (i == page) 22.dp else 8.dp, 8.dp)
                            .clip(CircleShape)
                            .background(if (i == page) c.accent else c.outline),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            MainButton(
                stringResource(if (page == last) R.string.onb_start else R.string.onb_next),
                onClick = { if (page == last) onDone() else page++ },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LanguageChoice(label: String, chosen: Boolean, onClick: () -> Unit) {
    val c = Z.colors
    Box(
        Modifier.clip(RoundedCornerShape(18.dp))
            .background(if (chosen) c.accent else c.sunken)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 30.dp, vertical = 16.dp),
    ) {
        ZText(label, size = 17.sp, weight = FontWeight.Bold, color = if (chosen) Color.White else c.ink)
    }
}

/** Stores the choice and applies it (system per-app language where Android has it). */
internal fun chooseLanguage(context: android.content.Context, tag: String) {
    AppPrefs(context).update { it.copy(appLanguage = tag) }
    setAppLanguage(context, tag)
}
