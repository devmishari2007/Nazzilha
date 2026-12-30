package io.github.motalim_ai.zajil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.video.Platform
import io.github.motalim_ai.zajil.video.Social

/**
 * «سوشيال ميديا» (1.4): every platform the bundled extractor really
 * supports, an Instagram-stories mode, and paste-a-link with automatic
 * platform detection. Private content needs the user's own sign-in in
 * the in-app browser; nothing here bypasses privacy.
 */
@Composable
fun SocialSheet(
    onDownload: (String) -> Unit,
    onBrowse: (String) -> Unit,
    onDismiss: () -> Unit,
    instagramSignedIn: Boolean = false,
) {
    val c = Z.colors
    var link by rememberSaveable { mutableStateOf("") }
    var story by rememberSaveable { mutableStateOf("") }
    var storyBad by rememberSaveable { mutableStateOf(false) }
    val detected = Social.platformOf(link)
    ZSheet(onDismiss = onDismiss, label = stringResource(R.string.social)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetTitle(stringResource(R.string.social)) { SheetClose(onDismiss) }
            ZText(stringResource(R.string.social_hint), size = 13.5.sp, color = c.muted)

            // Instagram stories first: the user's named wish.
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.purpleBg).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlatformIcon(PlatformIconKind.Stories, size = 40.dp)
                    ZText(stringResource(R.string.stories_title), size = 16.5.sp, weight = FontWeight.Bold)
                }
                ZField(story, { story = it; storyBad = false }, stringResource(R.string.stories_hint), icon = LineIcon.Link)
                if (storyBad) ZText(stringResource(R.string.stories_bad), size = 13.sp, color = c.red)
                MainButton(stringResource(R.string.stories_download), onClick = {
                    val url = Social.storyUrl(story)
                    if (url == null) storyBad = true else {
                        onDownload(url)
                        onDismiss()
                    }
                }, modifier = Modifier.fillMaxWidth(), icon = LineIcon.Download)
                // Honest session state (1.5): Instagram asks for a session
                // for stories even on public accounts; apps that seem to
                // need none use their own accounts, which we never do.
                ZText(
                    stringResource(if (instagramSignedIn) R.string.stories_signed_in else R.string.stories_not_signed_in),
                    size = 13.sp,
                    weight = FontWeight.SemiBold,
                    color = if (instagramSignedIn) c.green else c.amber,
                )
                if (!instagramSignedIn) {
                    QuietButton(
                        stringResource(R.string.stories_open_instagram),
                        onClick = { onBrowse("https://www.instagram.com/"); onDismiss() },
                        modifier = Modifier.fillMaxWidth(),
                        icon = LineIcon.Globe,
                    )
                }
                ZText(stringResource(R.string.stories_note), size = 12.5.sp, color = c.muted)
                ZText(stringResource(R.string.stories_no_login_truth), size = 12.5.sp, color = c.muted)
            }

            ZField(link, { link = it }, stringResource(R.string.social_paste), icon = LineIcon.Link)
            if (detected != null) {
                ZText(stringResource(R.string.social_detected, detected.title), size = 13.sp, color = c.green)
            }
            MainButton(
                stringResource(R.string.social_download),
                onClick = {
                    if (link.isNotBlank()) {
                        onDownload(link.trim())
                        onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = link.isNotBlank(),
                icon = LineIcon.Download,
            )

            Platform.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { platform ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                .clickable(role = Role.Button) {
                                    onBrowse(platform.home)
                                    onDismiss()
                                }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PlatformIcon(platform.iconKind(), size = 56.dp)
                            ZText(
                                platform.title, size = 12.sp, maxLines = 2,
                                align = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            ZText(stringResource(R.string.social_open), Modifier.padding(bottom = 4.dp), size = 12.5.sp, color = c.faint)
        }
    }
}
